package be.rezkiyn.stash;

import java.nio.file.Files;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Starts the app. All settings come from environment variables (see README.md). */
public final class Main {

    private static final Logger LOG = LoggerFactory.getLogger(Main.class);

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(env("WEB_PORT", "8080"));
        Path dbPath = Path.of(env("DB_PATH", "data/stash.db")).toAbsolutePath();
        Files.createDirectories(dbPath.getParent());
        Database db = new Database(dbPath.toString());
        // The first user comes from these settings; the other users are made in the web page.
        db.firstUser(env("APP_USER", "admin"), env("APP_PASSWORD", ""), env("API_TOKEN", ""));
        if (db.openUser() != null) {
            LOG.warn("The only user has no password: anyone who can reach this address can read and change the list."
                    + " Set a password under Tools in the web page, or set APP_PASSWORD.");
        }
        // False: Stash does not download pages, or call a user's model, inside the private network of the server.
        boolean allowPrivate = Boolean.parseBoolean(env("ALLOW_PRIVATE_ADDRESSES", "false"));
        Fetcher fetcher = new Fetcher(db, allowPrivate);
        // The model of the server, for the users who do not bring a key of their own.
        Tagger.Model model = null;
        if (!env("LLM_BASE_URL", "").isEmpty()) {
            model = "anthropic".equals(env("LLM_PROVIDER", "openai"))
                    ? new Tagger.Anthropic(env("LLM_BASE_URL", ""), env("LLM_API_KEY", ""), env("LLM_MODEL", ""))
                    : new Tagger.OpenAi(env("LLM_BASE_URL", ""), env("LLM_API_KEY", ""), env("LLM_MODEL", ""));
        } else if (!env("MODEL_API_URL", "").isEmpty()) {
            model = new Tagger.ModelApi(env("MODEL_API_URL", ""), env("MODEL_API_CALLER", "stash"));
        } else {
            LOG.info("LLM_BASE_URL is not set: only users with a model of their own get tags by themselves.");
        }
        Tagger tagger = new Tagger(db, model, Integer.parseInt(env("TAGGER_BACKLOG_PER_HOUR", "100")), allowPrivate);
        fetcher.afterFetch(tagger::queue);
        tagger.start();
        fetcher.queuePending();
        new WebApp(db, fetcher, Boolean.parseBoolean(env("ALLOW_SIGNUP", "false")), tagger).start(port);
        LOG.info("Stash listens on port {}, database {}", port, dbPath);
    }

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v.trim();
    }
}
