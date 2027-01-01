package be.rezkiyn.stash;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Gives every link one tag by itself: the one of the user's own list that the page is about.
 * Every user has a list (Tools in the web page): one line per tag, "tag: what belongs to it". A user without a
 * list gets no tags by itself.
 * A language model picks the tag: the one the user set with an API key of their own, else the one of the
 * server, when it has one. A link is asked about once: the answer is kept, also when nothing fits, so a
 * tag that the user removes does not come back. A link that already has a tag of the list keeps it and is not
 * asked about. Dead links are left alone.
 */
public final class Tagger implements AutoCloseable {

    /** The model behind the tagger: gives the answer text to a question. */
    interface Model {
        String ask(String system, String user) throws IOException, InterruptedException;
    }

    private static final Logger LOG = LoggerFactory.getLogger(Tagger.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern FACET = Pattern.compile("\"(?:facet|tag)\"\\s*:\\s*\"([^\"]*)\"");
    /** Characters of article text in a question: enough to know the subject, and it fits a small model. */
    static final int TEXT_CHARS = 6000;
    /** Tags in one list at most: more does not fit the question of a small model. */
    static final int MAX_FACETS = 200;

    private final Database db;
    /** The model of the server, for the users who did not bring one; null when the server has none. */
    private final Model model;
    private final int backlogPerHour;
    private final boolean allowPrivate;
    private final Set<Long> waiting = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService pool = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "tagger");
        t.setDaemon(true);
        return t;
    });

    /**
     * {@code model}: the model of the server, or null. {@code backlogPerHour}: how many older links without an
     * answer it takes up each hour. {@code allowPrivate}: a user may point to a model inside the private network.
     */
    Tagger(Database db, Model model, int backlogPerHour, boolean allowPrivate) {
        this.db = db;
        this.model = model;
        this.backlogPerHour = backlogPerHour;
        this.allowPrivate = allowPrivate;
    }

    /** True when the server has a model of its own. */
    public boolean hasServerModel() {
        return model != null;
    }

    /** The model for a user: their own when they set one, else the server's; null when there is neither. */
    Model modelFor(Database.ModelSettings own) throws IOException {
        if (own == null || !own.isSet()) {
            return model;
        }
        String host;
        try {
            host = URI.create(own.url()).getHost();
        } catch (IllegalArgumentException e) {
            throw new IOException("The address of the model is not valid");
        }
        if (!allowPrivate && Fetcher.isPrivate(host)) {
            throw new IOException("The address of the model is inside a private network, and this Stash does not call those");
        }
        return own.provider().equals("anthropic") ? new Anthropic(own.url(), own.key(), own.model())
                : new OpenAi(own.url(), own.key(), own.model());
    }

    /**
     * Asks the user's model one small question, to see that the address, the key and the model name work.
     * Gives what the model answered; throws with the reason when it did not.
     */
    public String test(long userId) throws IOException, InterruptedException, java.sql.SQLException {
        Model m = modelFor(db.modelOf(userId));
        if (m == null) {
            throw new IOException("There is no model: fill in an address, a key and a model name");
        }
        Map<String, String> sample = parseFacets("cooking: recipes and food\ntravel: trips and holidays");
        String answer = m.ask(systemPrompt(sample), question(new Database.Subject(userId, "https://example.org/pasta",
                "A quick tomato pasta", "example.org", "A recipe for a weekday dinner.", "Boil the pasta. Fry garlic"
                + " in olive oil, add tomatoes and basil, and mix.", List.of(), "")));
        String tag = facetIn(answer, sample.keySet());
        if (tag == null) {
            throw new IOException("The model answered, but not with a tag of the list: " + answer.strip());
        }
        return tag;
    }

    /**
     * Takes up the links that have no answer yet, the newest first, a number of them now and every hour: the
     * links from before the user had a list, and a link whose question failed. A new link does not wait for
     * this: the fetcher hands it over when its download is over.
     */
    public void start() {
        pool.scheduleAtFixedRate(this::queuePending, 0, 1, TimeUnit.HOURS);
    }

    /** Takes up a number of links without an answer now: a user just changed the list. */
    public void takeUp() {
        pool.submit(this::queuePending);
    }

    public void queue(long id) {
        if (waiting.add(id)) {
            pool.submit(() -> {
                waiting.remove(id);
                tag(id);
            });
        }
    }

    private void queuePending() {
        try {
            List<Long> ids = db.untaggedIds(model != null);
            if (!ids.isEmpty()) {
                LOG.info("{} links have no tag of their user's list yet; taking up {}", ids.size(), Math.min(ids.size(), backlogPerHour));
            }
            ids.stream().limit(backlogPerHour).forEach(this::queue);
        } catch (Exception e) {
            LOG.warn("could not list the links without an answer: {}", e.toString());
        }
    }

    /** Asks the model about one link and stores the answer. A failure stores nothing, so the link is asked again later. */
    void tag(long id) {
        try {
            Database.Subject s = db.subjectOf(id);
            if (s == null) {
                return;   // deleted, already asked, still downloading, dead, nothing to go on, or a user without a list
            }
            Map<String, String> facets = parseFacets(s.facets());
            if (facets.isEmpty()) {
                return;
            }
            for (String tag : s.tags()) {
                if (facets.containsKey(tag)) {
                    db.setAutoTag(id, tag);   // it has a facet already
                    return;
                }
            }
            Model m = modelFor(db.modelOf(s.userId()));
            if (m == null) {
                return;   // no model of the user and none of the server
            }
            String facet = facetIn(m.ask(systemPrompt(facets), question(s)), facets.keySet());
            if (facet == null) {
                LOG.warn("no usable answer for {}", s.url());
                return;
            }
            db.setAutoTag(id, facet);
            LOG.info("tag {} for {}", facet.isEmpty() ? "(none)" : facet, s.url());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            LOG.warn("tagging failed for link {}: {}", id, e.toString());
        }
    }

    // --- the list -----------------------------------------------------------------------------

    /**
     * The user's list: one tag per line, "tag" or "tag: what belongs to it". Empty lines and lines that start
     * with # are skipped. The tag is kept in lower case, as every tag of Stash.
     */
    static Map<String, String> parseFacets(String text) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String line : (text == null ? "" : text).split("\\R")) {
            String l = line.strip();
            if (l.isEmpty() || l.startsWith("#") || out.size() >= MAX_FACETS) {
                continue;
            }
            int colon = l.indexOf(':');
            String tag = token(colon < 0 ? l : l.substring(0, colon));
            if (!tag.isEmpty() && tag.length() <= 50) {
                out.putIfAbsent(tag, colon < 0 ? "" : l.substring(colon + 1).strip());
            }
        }
        return out;
    }

    /** 'Party Person' -> 'party person': the spelling of a tag. */
    static String token(String tag) {
        return tag == null ? "" : tag.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    /** Only the letters and digits, to compare a tag with what the model wrote ("music-fan", "MusicFan"). */
    private static String bare(String word) {
        return word.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "");
    }

    static String systemPrompt(Map<String, String> facets) {
        StringBuilder b = new StringBuilder("""
                You sort the web pages that one person saved to read later.
                Each page gets one tag from this person's own list: the tag that says best what the page is about.
                The tags, some with a note on what belongs to them:
                """);
        facets.forEach((token, description) ->
                b.append("- ").append(token).append(description.isEmpty() ? "" : ": " + description).append('\n'));
        b.append("""

                Answer with one JSON object and nothing else: {"tag": "<a tag from the list, spelled exactly as there>"}.
                Go by the subject of the page, not by single words in it.
                Answer {"tag": "none"} only when no tag of the list fits at all.""");
        return b.toString();
    }

    static String question(Database.Subject s) {
        String text = s.text().length() > TEXT_CHARS ? s.text().substring(0, TEXT_CHARS) : s.text();
        return "Address: " + s.url() + "\nSite: " + s.site() + "\nTitle: " + s.title() + "\nSummary: " + s.excerpt()
                + "\n\nText:\n" + text + "\n\nAnswer with the JSON object: the one tag for this page.";
    }

    /**
     * The tag in the model's answer: a tag of the list, "" when the model says none fits, and null when the
     * answer is not usable (no JSON, or a word that is not on the list).
     */
    static String facetIn(String answer, Set<String> facets) {
        Matcher m = FACET.matcher(answer == null ? "" : answer);
        if (!m.find()) {
            return null;
        }
        String word = bare(m.group(1));
        if (word.equals("none")) {
            return "";
        }
        for (String f : facets) {
            if (bare(f).equals(word)) {
                return f;
            }
        }
        return null;
    }

    @Override
    public void close() {
        pool.shutdownNow();
    }

    /** An API in the shape of the OpenAI chat API: POST {base}/chat/completions. */
    static final class OpenAi implements Model {
        private final String base;
        private final String key;
        private final String modelName;
        private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(30)).build();

        OpenAi(String base, String key, String modelName) {
            this.base = base.replaceAll("/+$", "");
            this.key = key;
            this.modelName = modelName;
        }

        @Override
        public String ask(String system, String user) throws IOException, InterruptedException {
            ObjectNode body = JSON.createObjectNode().put("model", modelName).put("temperature", 0);
            body.putArray("messages").addObject().put("role", "system").put("content", system);
            ((com.fasterxml.jackson.databind.node.ArrayNode) body.get("messages")).addObject().put("role", "user").put("content", user);
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + "/chat/completions"))
                    .timeout(Duration.ofSeconds(660)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
            if (!key.isEmpty()) {
                request.header("Authorization", "Bearer " + key);
            }
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                String body2 = response.body();
                throw new IOException("the model API answered " + response.statusCode() + ": "
                        + (body2.length() > 300 ? body2.substring(0, 300) : body2));
            }
            return JSON.readTree(response.body()).path("choices").path(0).path("message").path("content").asText("");
        }
    }

    /** The Messages API of Anthropic: POST {base}/messages. */
    static final class Anthropic implements Model {
        private final String base;
        private final String key;
        private final String modelName;
        private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(30)).build();

        Anthropic(String base, String key, String modelName) {
            this.base = base.replaceAll("/+$", "");
            this.key = key;
            this.modelName = modelName;
        }

        @Override
        public String ask(String system, String user) throws IOException, InterruptedException {
            ObjectNode body = JSON.createObjectNode().put("model", modelName).put("max_tokens", 200).put("system", system);
            body.putArray("messages").addObject().put("role", "user").put("content", user);
            HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/messages"))
                    .timeout(Duration.ofSeconds(120)).header("Content-Type", "application/json")
                    .header("x-api-key", key).header("anthropic-version", "2023-06-01")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            JsonNode answer = JSON.readTree(response.body());
            if (response.statusCode() / 100 != 2) {
                throw new IOException("the model API answered " + response.statusCode() + ": "
                        + answer.path("error").path("message").asText(response.body()));
            }
            StringBuilder text = new StringBuilder();
            for (JsonNode block : answer.path("content")) {
                if (block.path("type").asText().equals("text")) {
                    text.append(block.path("text").asText());
                }
            }
            return text.toString();
        }
    }

    /** model-api (be-rezkiyn/model-api): one question, one answer. What answers the caller is set there. */
    static final class ModelApi implements Model {
        private final String url;
        private final String caller;
        private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(30)).build();

        ModelApi(String url, String caller) {
            this.url = url.replaceAll("/+$", "");
            this.caller = caller;
        }

        @Override
        public String ask(String system, String user) throws IOException, InterruptedException {
            ObjectNode body = JSON.createObjectNode().put("caller", caller).put("system", system).put("user", user)
                    .put("json", true).put("maxTokens", 60);
            HttpRequest request = HttpRequest.newBuilder(URI.create(url + "/v1/chat")).timeout(Duration.ofSeconds(660))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new IOException("model-api " + response.statusCode() + ": " + response.body());
            }
            return JSON.readTree(response.body()).path("text").asText("");
        }
    }
}
