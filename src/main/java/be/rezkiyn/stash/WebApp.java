package be.rezkiyn.stash;

import io.javalin.Javalin;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import io.javalin.http.ForbiddenResponse;
import io.javalin.http.NotFoundResponse;
import io.javalin.http.UnauthorizedResponse;
import io.javalin.http.staticfiles.Location;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** The HTTP side: the static page and the JSON API under /api. */
public final class WebApp {

    private static final String COOKIE = "stash_session";
    private static final String USER = "user";
    private static final Pattern TRACKING = Pattern.compile("^(utm_[a-z_]+|fbclid|gclid|mc_cid|mc_eid|igshid)$");

    private final Database db;
    private final Fetcher fetcher;
    private final boolean signup;
    private final Tagger tagger;

    /**
     * {@code signup}: anyone who can reach the page may make an account. {@code tagger}: gives the tags; it
     * knows whether the server has a model of its own.
     */
    public WebApp(Database db, Fetcher fetcher, boolean signup, Tagger tagger) {
        this.db = db;
        this.fetcher = fetcher;
        this.signup = signup;
        this.tagger = tagger;
    }

    public Javalin start(int port) {
        Javalin app = Javalin.create(cfg -> {
            cfg.staticFiles.add("/public", Location.CLASSPATH);
            cfg.http.maxRequestSize = 64L * 1024 * 1024;
            cfg.showJavalinBanner = false;
        });

        app.before(ctx -> {
            ctx.header("X-Content-Type-Options", "nosniff");
            ctx.header("Referrer-Policy", "no-referrer");
            ctx.header("Content-Security-Policy", "default-src 'self'; img-src * data:; media-src *;"
                    + " style-src 'self' 'unsafe-inline'; frame-ancestors 'none'");
        });
        app.before("/api/*", ctx -> {
            Database.User user = who(ctx);
            if (user != null) {
                ctx.attribute(USER, user);
            }
            String path = ctx.path();
            if (user == null && !path.equals("/api/login") && !path.equals("/api/session") && !path.equals("/api/signup")) {
                throw new UnauthorizedResponse("Log in first");
            }
            if (path.startsWith("/api/users") && (user == null || !user.admin())) {
                throw new ForbiddenResponse("Only an administrator manages the users");
            }
        });

        // For Kubernetes: reads the database, so it tests the service and not only the port. Needs no login.
        app.get("/healthz", ctx -> {
            db.ping();
            ctx.result("ok");
        });

        app.get("/api/session", ctx -> {
            Database.User user = ctx.attribute(USER);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("loginNeeded", db.openUser() == null);
            out.put("loggedIn", user != null);
            out.put("user", user == null ? "" : user.name());
            out.put("admin", user != null && user.admin());
            out.put("signup", signup);
            ctx.json(out);
        });
        app.post("/api/login", this::login);
        app.post("/api/signup", this::signUp);
        app.post("/api/logout", ctx -> {
            String token = ctx.cookie(COOKIE);
            if (token != null) {
                db.removeSession(token);
            }
            ctx.header("Set-Cookie", COOKIE + "=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax");
            ctx.json(Map.of("ok", true));
        });

        app.get("/api/items", ctx -> ctx.json(db.list(me(ctx).id(), ctx.queryParam("view"), ctx.queryParam("tag"),
                ctx.queryParam("q"), intParam(ctx, "limit", 30), intParam(ctx, "offset", 0))));
        app.post("/api/items", this::addItem);
        app.get("/api/items/{id}", ctx -> ctx.json(found(db.get(me(ctx).id(), id(ctx)))));
        app.patch("/api/items/{id}", this::updateItem);
        app.delete("/api/items/{id}", ctx -> {
            if (!db.delete(me(ctx).id(), id(ctx))) {
                throw new NotFoundResponse();
            }
            ctx.json(Map.of("ok", true));
        });
        app.post("/api/items/{id}/refetch", ctx -> {
            long id = id(ctx);
            found(db.get(me(ctx).id(), id));
            db.markPending(id);
            fetcher.queue(id);
            ctx.json(Map.of("ok", true));
        });
        app.get("/api/tags", ctx -> ctx.json(db.tagCounts(me(ctx).id())));
        app.get("/api/counts", ctx -> ctx.json(db.counts(me(ctx).id())));
        app.post("/api/import", this::importFile);
        app.get("/api/export", ctx -> {
            ctx.header("Content-Disposition", "attachment; filename=\"stash-export.json\"");
            ctx.json(db.exportAll(me(ctx).id()));
        });

        app.get("/api/account", ctx -> ctx.json(account(db.user(me(ctx).id()))));
        // The services and models that Tools offers. The list is in the database; models.json fills it the first time.
        app.get("/api/models", ctx -> ctx.contentType("application/json").result(models()));
        app.put("/api/models", ctx -> {
            if (!me(ctx).admin()) throw new ForbiddenResponse("Only an administrator changes the list of models");
            db.setSetting("models", JSON.writeValueAsString(checkedModels(body(ctx))));
            ctx.contentType("application/json").result(models());
        });
        app.delete("/api/models", ctx -> {
            if (!me(ctx).admin()) throw new ForbiddenResponse("Only an administrator changes the list of models");
            db.setSetting("models", defaultModels());
            ctx.contentType("application/json").result(models());
        });
        app.patch("/api/account", this::changeAccount);
        app.post("/api/account/token", ctx -> {
            db.newToken(me(ctx).id());
            ctx.json(account(db.user(me(ctx).id())));
        });

        app.post("/api/account/model/test", ctx -> {
            try {
                ctx.json(Map.of("ok", true, "detail", "The model works: it gave the tag “" + tagger.test(me(ctx).id())
                        + "” to a sample page about cooking."));
            } catch (java.io.IOException e) {
                ctx.json(Map.of("ok", false, "detail", e.getMessage() == null ? e.toString() : e.getMessage()));
            }
        });

        app.get("/api/users", ctx -> {
            Map<Long, Long> links = db.linkCounts();
            List<Map<String, Object>> out = new ArrayList<>();
            for (Database.User u : db.users()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", u.id());
                m.put("name", u.name());
                m.put("admin", u.admin());
                m.put("links", links.getOrDefault(u.id(), 0L));
                out.add(m);
            }
            ctx.json(out);
        });
        app.post("/api/users", ctx -> {
            Map<String, Object> body = body(ctx);
            Database.User made = db.createUser(str(body.get("name")), str(body.get("password")),
                    Boolean.TRUE.equals(body.get("admin")));
            ctx.status(201).json(Map.of("id", made.id(), "name", made.name(), "admin", made.admin()));
        });
        app.patch("/api/users/{id}", ctx -> {
            found(db.user(id(ctx)));
            db.setPassword(id(ctx), str(body(ctx).get("password")));
            ctx.json(Map.of("ok", true));
        });
        app.delete("/api/users/{id}", ctx -> {
            if (id(ctx) == me(ctx).id()) {
                throw new IllegalArgumentException("You cannot delete yourself");
            }
            if (!db.deleteUser(id(ctx))) {
                throw new NotFoundResponse();
            }
            ctx.json(Map.of("ok", true));
        });

        // The second API, under /v3, for tools written for the "v3" read-it-later API.
        new CompatApi(db, fetcher).register(app);

        app.exception(IllegalArgumentException.class, (e, ctx) -> ctx.status(400).json(Map.of("title", e.getMessage())));
        return app.start(port);
    }

    // --- handlers ------------------------------------------------------------------------------

    private void login(Context ctx) throws Exception {
        Map<String, Object> body = body(ctx);
        Database.User user = db.login(str(body.get("user")), str(body.get("password")));
        if (user == null) {
            Thread.sleep(700);   // slows down guessing
            throw new UnauthorizedResponse("Wrong name or password");
        }
        startSession(ctx, user);
        ctx.json(Map.of("ok", true, "user", user.name()));
    }

    private void signUp(Context ctx) throws Exception {
        if (!signup) {
            throw new ForbiddenResponse("Ask the administrator of this Stash for an account");
        }
        Map<String, Object> body = body(ctx);
        Thread.sleep(700);   // slows down a program that makes accounts
        Database.User user = db.createUser(str(body.get("user")), str(body.get("password")), false);
        startSession(ctx, user);
        ctx.status(201).json(Map.of("ok", true, "user", user.name()));
    }

    private void startSession(Context ctx, Database.User user) throws Exception {
        String token = Passwords.randomToken();
        db.addSession(token, user.id());
        boolean https = "https".equalsIgnoreCase(ctx.header("X-Forwarded-Proto")) || "https".equals(ctx.scheme());
        ctx.header("Set-Cookie", COOKIE + "=" + token + "; Path=/; Max-Age=31536000; HttpOnly; SameSite=Lax"
                + (https ? "; Secure" : ""));
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

    private static String defaultModels() throws java.io.IOException {
        try (java.io.InputStream in = WebApp.class.getResourceAsStream("/models.json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private String models() throws Exception {
        String saved = db.setting("models");
        if (saved == null) {
            saved = defaultModels();
            db.setSetting("models", saved);
        }
        return saved;
    }

    /** Keeps of a list of services only what Stash knows: name, provider, url and the names of the models. */
    private static Map<String, Object> checkedModels(Map<String, Object> body) {
        if (!(body.get("services") instanceof List<?> list) || list.isEmpty()) throw new BadRequestResponse("Give a list \"services\"");
        List<Map<String, Object>> services = new ArrayList<>();
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m)) throw new BadRequestResponse("Every service is an object");
            String name = m.get("name") instanceof String s ? s.trim() : "";
            String url = m.get("url") instanceof String s ? s.trim() : "";
            if (name.isEmpty()) throw new BadRequestResponse("Every service needs a name");
            if (!url.isEmpty() && !url.matches("(?i)https?://\\S+")) throw new BadRequestResponse("The address of " + name + " must start with http:// or https://");
            List<String> models = new ArrayList<>();
            if (m.get("models") instanceof List<?> ms) for (Object x : ms) if (x instanceof String s && !s.isBlank()) models.add(s.trim());
            Map<String, Object> service = new LinkedHashMap<>();
            service.put("name", name);
            service.put("provider", "anthropic".equals(m.get("provider")) ? "anthropic" : "openai");
            service.put("url", url);
            service.put("models", models);
            services.add(service);
        }
        return Map.of("services", services);
    }

    private Map<String, Object> account(Database.User user) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", user.name());
        out.put("admin", user.admin());
        out.put("token", user.token());
        out.put("hasPassword", user.hasPassword());
        out.put("facets", user.facets());
        out.put("serverModel", tagger.hasServerModel());
        try {
            // The key itself never leaves the server again: only whether there is one, and how it ends.
            Database.ModelSettings m = db.modelOf(user.id());
            Map<String, Object> model = new LinkedHashMap<>();
            model.put("provider", m.provider().isEmpty() ? "openai" : m.provider());
            model.put("url", m.url());
            model.put("model", m.model());
            model.put("keySet", !m.key().isEmpty());
            model.put("keyEnd", m.key().length() > 8 ? m.key().substring(m.key().length() - 4) : "");
            out.put("model", model);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
        return out;
    }

    /** Changes the password (the old one is asked, when there is one) or the list for the tagger. */
    private void changeAccount(Context ctx) throws Exception {
        Map<String, Object> body = body(ctx);
        Database.User user = db.user(me(ctx).id());
        if (body.containsKey("password")) {
            if (user.hasPassword() && db.login(user.name(), str(body.get("oldPassword"))) == null) {
                Thread.sleep(700);
                throw new IllegalArgumentException("The old password is not right");
            }
            db.setPassword(user.id(), str(body.get("password")));
            startSession(ctx, user);   // the other sessions ended; this browser stays logged in
        }
        if (body.containsKey("facets")) {
            String facets = str(body.get("facets"));
            if (facets.length() > 20_000) {
                throw new IllegalArgumentException("The list is too long");
            }
            db.setFacets(user.id(), facets);
            tagger.takeUp();
        }
        if (body.get("model") instanceof Map<?, ?> m) {
            Database.ModelSettings old = db.modelOf(user.id());
            String provider = "anthropic".equals(str(m.get("provider"))) ? "anthropic" : "openai";
            String url = str(m.get("url")).trim().replaceAll("/+$", "");
            String name = str(m.get("model")).trim();
            // An empty key in the request keeps the key that is there; "clear" removes everything.
            String key = m.containsKey("key") && !str(m.get("key")).isBlank() ? str(m.get("key")).trim() : old.key();
            if (Boolean.TRUE.equals(m.get("clear")) || (url.isEmpty() && name.isEmpty())) {
                db.setModel(user.id(), new Database.ModelSettings("", "", "", ""));
            } else {
                if (!url.matches("(?i)^https?://[^\\s]+$") || name.isEmpty() || url.length() > 300 || name.length() > 100
                        || key.length() > 500) {
                    throw new IllegalArgumentException("Give the address of the API (https://...) and the name of the model");
                }
                db.setModel(user.id(), new Database.ModelSettings(provider, url, key, name));
            }
            tagger.takeUp();
        }
        ctx.json(account(db.user(user.id())));
    }

    private void addItem(Context ctx) throws Exception {
        Map<String, Object> body = body(ctx);
        long me = me(ctx).id();
        String url = normalizeUrl(str(body.get("url")));
        Database.Added added = db.add(me, url, str(body.get("title")), strings(body.get("tags")), "unread",
                Instant.now().getEpochSecond(), true);
        if (added.created()) {
            fetcher.queue(added.id());
        }
        Map<String, Object> out = new LinkedHashMap<>(db.get(me, added.id()));
        out.put("created", added.created());
        ctx.status(added.created() ? 201 : 200).json(out);
    }

    private void updateItem(Context ctx) throws Exception {
        Map<String, Object> body = body(ctx);
        long me = me(ctx).id();
        long id = id(ctx);
        Object favorite = body.get("favorite");
        boolean ok = db.update(me, id,
                body.containsKey("status") ? str(body.get("status")) : null,
                favorite instanceof Boolean b ? b : null,
                body.containsKey("title") ? str(body.get("title")) : null,
                body.containsKey("tags") ? strings(body.get("tags")) : null);
        if (!ok) {
            throw new NotFoundResponse();
        }
        ctx.json(db.get(me, id));
    }

    private void importFile(Context ctx) throws Exception {
        List<Importer.Entry> entries = Importer.parse(new String(ctx.bodyAsBytes(), StandardCharsets.UTF_8));
        int imported = 0;
        int skipped = 0;
        for (Importer.Entry e : entries) {
            String url;
            try {
                url = normalizeUrl(e.url());
            } catch (IllegalArgumentException bad) {
                skipped++;
                continue;
            }
            Database.Added added = db.add(me(ctx).id(), url, e.title(), e.tags(), e.status(), e.addedAt(), false);
            if (added.created()) {
                imported++;
                fetcher.queue(added.id());
            } else {
                skipped++;
            }
        }
        ctx.json(Map.of("imported", imported, "skipped", skipped));
    }

    // --- helpers -------------------------------------------------------------------------------

    /**
     * Who asks: the owner of the API token, else the owner of the session, else the only user when that user
     * has no password (Stash is then open). Null: nobody.
     */
    private Database.User who(Context ctx) throws Exception {
        String auth = ctx.header("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) {
            Database.User byToken = db.userByToken(auth.substring(7));
            if (byToken != null) {
                return byToken;
            }
        }
        Database.User bySession = db.userBySession(ctx.cookie(COOKIE));
        return bySession != null ? bySession : db.openUser();
    }

    private static Database.User me(Context ctx) {
        Database.User user = ctx.attribute(USER);
        if (user == null) {
            throw new UnauthorizedResponse("Log in first");
        }
        return user;
    }

    /** Checks the address, adds https:// when the scheme is missing, and drops tracking parameters and the fragment. */
    static String normalizeUrl(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) {
            throw new IllegalArgumentException("Give a web address");
        }
        if (!s.matches("(?i)^[a-z][a-z0-9+.-]*://.*")) {
            s = "https://" + s;
        }
        try {
            URI u = new URI(s.replace(" ", "%20"));
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
            if (!(scheme.equals("http") || scheme.equals("https")) || u.getHost() == null || !u.getHost().contains(".")) {
                throw new IllegalArgumentException("Only http and https addresses can be saved");
            }
            String query = u.getRawQuery();
            if (query != null) {
                List<String> keep = new ArrayList<>();
                for (String part : query.split("&")) {
                    String name = part.contains("=") ? part.substring(0, part.indexOf('=')) : part;
                    if (!part.isEmpty() && !TRACKING.matcher(name.toLowerCase()).matches()) {
                        keep.add(part);
                    }
                }
                query = keep.isEmpty() ? null : String.join("&", keep);
            }
            String path = u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath();
            return scheme + "://" + u.getRawAuthority().toLowerCase() + path + (query == null ? "" : "?" + query);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("This is not a valid web address");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> body(Context ctx) {
        try {
            Map<String, Object> m = ctx.bodyAsClass(Map.class);
            return m == null ? Map.of() : m;
        } catch (Exception e) {
            throw new BadRequestResponse("The request body must be JSON");
        }
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString();
    }

    private static List<String> strings(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List<?> list) {
            for (Object x : list) {
                out.add(str(x));
            }
        } else if (o instanceof String s) {
            out.addAll(List.of(s.split(",")));
        }
        return out;
    }

    private static long id(Context ctx) {
        try {
            return Long.parseLong(ctx.pathParam("id"));
        } catch (NumberFormatException e) {
            throw new NotFoundResponse();
        }
    }

    private static int intParam(Context ctx, String name, int fallback) {
        try {
            String v = ctx.queryParam(name);
            return v == null ? fallback : Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static <T> T found(T value) {
        if (value == null) {
            throw new NotFoundResponse();
        }
        return value;
    }
}
