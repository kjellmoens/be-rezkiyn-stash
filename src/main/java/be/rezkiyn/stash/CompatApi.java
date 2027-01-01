package be.rezkiyn.stash;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.javalin.Javalin;
import io.javalin.http.Context;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A second API under /v3 for tools that were written for the "v3" read-it-later API (add, get, send and the
 * two login calls). The call names, the parameters and the layout of the answers follow that API, so such a
 * tool only needs another base address. The access token is the API token of a user; the consumer key is
 * accepted and not checked.
 */
public final class CompatApi {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Database db;
    private final Fetcher fetcher;
    private static final String USER = "v3user";
    /**
     * Request tokens of the login flow: code -> the user who approved it, 0 while nobody did. Kept in memory;
     * a restart ends a login that is half done.
     */
    private final Map<String, Long> codes = new ConcurrentHashMap<>();

    public CompatApi(Database db, Fetcher fetcher) {
        this.db = db;
        this.fetcher = fetcher;
    }

    public void register(Javalin app) {
        for (String path : List.of("/v3/add", "/v3/get", "/v3/send")) {
            app.before(path, ctx -> {
                Database.User user = db.userByToken(str(params(ctx).get("access_token")));
                if (user == null) {
                    user = db.openUser();
                }
                if (user == null) {
                    ctx.header("X-Error-Code", "107").header("X-Error", "The access token is not valid");
                    throw new io.javalin.http.UnauthorizedResponse("The access token is not valid");
                }
                ctx.attribute(USER, user);
            });
        }
        app.post("/v3/add", this::add);
        app.get("/v3/add", this::add);
        app.post("/v3/get", this::get);
        app.get("/v3/get", this::get);
        app.post("/v3/send", this::send);
        app.get("/v3/send", this::send);
        app.post("/v3/oauth/request", this::oauthRequest);
        app.post("/v3/oauth/authorize", this::oauthAuthorize);
        app.get("/auth/authorize", this::authorizePage);
        app.post("/auth/authorize", this::authorizeSubmit);
    }

    // --- add, get, send --------------------------------------------------------------------------

    private void add(Context ctx) throws Exception {
        Map<String, Object> p = params(ctx);
        long me = me(ctx);
        Database.Added added = db.add(me, WebApp.normalizeUrl(str(p.get("url"))), str(p.get("title")),
                tagList(p.get("tags")), "unread", now(), true);
        if (added.created()) {
            fetcher.queue(added.id());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("item", item(db.get(me, added.id())));
        out.put("status", 1);
        ctx.json(out);
    }

    private void get(Context ctx) throws Exception {
        Map<String, Object> p = params(ctx);
        String favorite = str(p.get("favorite"));
        List<Map<String, Object>> rows = db.find(me(ctx), str(p.get("state")),
                favorite.isEmpty() ? null : favorite.equals("1"),
                str(p.get("tag")), str(p.get("search")), str(p.get("domain")), number(p.get("since"), 0),
                str(p.get("sort")), (int) number(p.get("count"), 0), (int) number(p.get("offset"), 0));
        Map<String, Object> list = new LinkedHashMap<>();
        int sortId = 0;
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = item(row);
            item.put("sort_id", sortId++);
            list.put(item.get("item_id").toString(), item);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", rows.isEmpty() ? 2 : 1);
        out.put("complete", 1);
        out.put("list", rows.isEmpty() ? List.of() : list);   // an empty answer is a list, as tools expect
        out.put("error", null);
        out.put("search_meta", Map.of("search_type", "normal"));
        out.put("since", now());
        ctx.json(out);
    }

    private void send(Context ctx) throws Exception {
        Object raw = params(ctx).get("actions");
        if (raw instanceof String s) {
            raw = JSON.readValue(s, List.class);
        }
        if (!(raw instanceof List<?> actions)) {
            throw new IllegalArgumentException("Give a list of actions");
        }
        List<Object> results = new ArrayList<>();
        for (Object o : actions) {
            try {
                results.add(o instanceof Map<?, ?> a ? act(me(ctx), a) : false);
            } catch (Exception e) {
                results.add(false);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("action_results", results);
        out.put("status", 1);
        ctx.json(out);
    }

    /** Does one action of a send call. The answer is true, false, or the item for "add". */
    private Object act(long me, Map<?, ?> a) throws Exception {
        String action = str(a.get("action"));
        if (action.equals("add")) {
            Database.Added added = db.add(me, WebApp.normalizeUrl(str(a.get("url"))), str(a.get("title")),
                    tagList(a.get("tags")), "unread", now(), true);
            if (added.created()) {
                fetcher.queue(added.id());
            }
            return item(db.get(me, added.id()));
        }
        if (action.equals("tag_rename")) {
            return db.renameTag(me, str(a.get("old_tag")), str(a.get("new_tag")));
        }
        if (action.equals("tag_delete")) {
            return db.renameTag(me, str(a.get("tag")), "");
        }
        long id = number(a.get("item_id"), -1);
        Map<String, Object> row = db.get(me, id);
        if (row == null) {
            return false;
        }
        @SuppressWarnings("unchecked")
        Set<String> tags = new LinkedHashSet<>((List<String>) row.get("tags"));
        switch (action) {
            case "archive" -> { return db.update(me, id, "archived", null, null, null); }
            case "readd" -> { return db.update(me, id, "unread", null, null, null); }
            case "favorite" -> { return db.update(me, id, null, true, null, null); }
            case "unfavorite" -> { return db.update(me, id, null, false, null, null); }
            case "delete" -> { return db.delete(me, id); }
            case "tags_add" -> tags.addAll(Database.cleanTags(tagList(a.get("tags"))));
            case "tags_remove" -> tags.removeAll(Database.cleanTags(tagList(a.get("tags"))));
            case "tags_replace" -> { tags.clear(); tags.addAll(tagList(a.get("tags"))); }
            case "tags_clear" -> tags.clear();
            default -> { return false; }
        }
        return db.update(me, id, null, null, null, tags);
    }

    /** One link in the layout of the v3 API: item_id first, and numbers as text. */
    static Map<String, Object> item(Map<String, Object> row) {
        String id = row.get("id").toString();
        boolean archived = "archived".equals(row.get("status"));
        String added = row.get("addedAt").toString();
        String image = str(row.get("image"));
        int words = (int) row.get("wordCount");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("item_id", id);
        m.put("resolved_id", id);
        m.put("given_url", row.get("url"));
        m.put("given_title", row.get("title"));
        m.put("favorite", Boolean.TRUE.equals(row.get("favorite")) ? "1" : "0");
        m.put("status", archived ? "1" : "0");
        m.put("time_added", added);
        m.put("time_updated", added);
        m.put("time_read", archived ? added : "0");
        m.put("time_favorited", "0");
        m.put("sort_id", 0);
        m.put("resolved_title", row.get("title"));
        m.put("resolved_url", row.get("url"));
        m.put("excerpt", row.get("excerpt"));
        m.put("is_article", words > 0 ? "1" : "0");
        m.put("is_index", "0");
        m.put("has_video", "0");
        m.put("has_image", image.isEmpty() ? "0" : "1");
        m.put("word_count", String.valueOf(words));
        m.put("time_to_read", words / 220);
        if (!image.isEmpty()) {
            m.put("top_image_url", image);
        }
        @SuppressWarnings("unchecked")
        List<String> tags = (List<String>) row.get("tags");
        if (!tags.isEmpty()) {
            Map<String, Object> t = new LinkedHashMap<>();
            for (String tag : tags) {
                t.put(tag, Map.of("item_id", id, "tag", tag));
            }
            m.put("tags", t);
        }
        return m;
    }

    // --- login flow ------------------------------------------------------------------------------

    /** Step 1: the tool asks for a request token. */
    private void oauthRequest(Context ctx) throws Exception {
        String code = randomText();
        codes.put(code, 0L);
        answer(ctx, Map.of("code", code));
    }

    /** Step 2: the person opens this page and gives the name and the password of their account. */
    private void authorizePage(Context ctx) {
        ctx.html(page(str(ctx.queryParam("request_token")), str(ctx.queryParam("redirect_uri")), ""));
    }

    private void authorizeSubmit(Context ctx) throws Exception {
        String code = str(ctx.formParam("request_token"));
        String back = str(ctx.formParam("redirect_uri"));
        Database.User user = db.openUser();
        if (user == null) {
            user = db.login(str(ctx.formParam("user")), str(ctx.formParam("password")));
        }
        if (user == null || !codes.containsKey(code)) {
            Thread.sleep(700);   // slows down guessing
            ctx.status(401).html(page(code, back, user != null ? "This request is not known. Start again in the tool."
                    : "Wrong name or password."));
            return;
        }
        codes.put(code, user.id());
        if (back.isEmpty()) {
            ctx.html("<!DOCTYPE html><meta charset=\"utf-8\"><title>Stash</title><p>Access is given. Go back to the tool.</p>");
        } else {
            ctx.redirect(back);
        }
    }

    /** Step 3: the tool swaps the approved request token for the access token. */
    private void oauthAuthorize(Context ctx) throws Exception {
        String code = str(params(ctx).get("code"));
        Long approvedBy = codes.get(code);
        Database.User user = approvedBy == null || approvedBy == 0 ? null : db.user(approvedBy);
        if (user == null) {
            ctx.header("X-Error-Code", "158").header("X-Error", "The person did not give access yet");
            ctx.status(403).result("403 Forbidden");
            return;
        }
        codes.remove(code);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("access_token", user.token());
        out.put("username", user.name());
        answer(ctx, out);
    }

    private static String page(String code, String back, String error) {
        return "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>Stash</title>"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<link rel=\"stylesheet\" href=\"/style.css\"></head><body style=\"padding:1.5rem;max-width:26rem;margin:auto\">"
                + "<h1>Give a tool access to Stash</h1><p class=\"meta\">The tool can then read and change all your links.</p>"
                + (error.isEmpty() ? "" : "<p class=\"error\">" + esc(error) + "</p>")
                + "<form method=\"post\" action=\"/auth/authorize\" id=\"login-form\">"
                + "<input type=\"hidden\" name=\"request_token\" value=\"" + esc(code) + "\">"
                + "<input type=\"hidden\" name=\"redirect_uri\" value=\"" + esc(back) + "\">"
                + "<input type=\"text\" name=\"user\" placeholder=\"Name\" autocomplete=\"username\">"
                + "<input type=\"password\" name=\"password\" placeholder=\"Password\" autocomplete=\"current-password\">"
                + "<button type=\"submit\">Give access</button></form></body></html>";
    }

    // --- helpers ---------------------------------------------------------------------------------

    /** The parameters of a call: a JSON body, or a form, or the query string. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> params(Context ctx) {
        Map<String, Object> p = new LinkedHashMap<>();
        ctx.queryParamMap().forEach((k, v) -> p.put(k, v.isEmpty() ? "" : v.get(0)));
        String type = str(ctx.contentType()).toLowerCase();
        String body = ctx.body();
        if (type.contains("json") || body.stripLeading().startsWith("{")) {
            try {
                p.putAll(JSON.readValue(body, Map.class));
            } catch (Exception e) {
                throw new IllegalArgumentException("The request body is not valid JSON");
            }
        } else if (!body.isBlank()) {
            ctx.formParamMap().forEach((k, v) -> p.put(k, v.isEmpty() ? "" : v.get(0)));
        }
        return p;
    }

    /** JSON when the tool asks for it with X-Accept, as a form otherwise. */
    private static void answer(Context ctx, Map<String, Object> values) {
        if (str(ctx.header("X-Accept")).contains("json") || str(ctx.contentType()).contains("json")) {
            ctx.json(values);
            return;
        }
        StringBuilder sb = new StringBuilder();
        values.forEach((k, v) -> sb.append(sb.isEmpty() ? "" : "&").append(k).append('=')
                .append(URLEncoder.encode(String.valueOf(v), StandardCharsets.UTF_8)));
        ctx.contentType("application/x-www-form-urlencoded").result(sb.toString());
    }

    private static long me(Context ctx) {
        Database.User user = ctx.attribute(USER);
        return user.id();
    }

    private static String randomText() {
        return Passwords.randomToken();
    }

    private static List<String> tagList(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List<?> list) {
            list.forEach(x -> out.add(str(x)));
        } else if (o != null && !o.toString().isBlank()) {
            out.addAll(List.of(o.toString().split(",")));
        }
        return out;
    }

    private static long number(Object o, long fallback) {
        try {
            return o == null || o.toString().isBlank() ? fallback : (long) Double.parseDouble(o.toString().trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static long now() {
        return Instant.now().getEpochSecond();
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString();
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
