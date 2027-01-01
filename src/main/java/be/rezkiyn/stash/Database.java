package be.rezkiyn.stash;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** All storage: one SQLite file, one connection, every method synchronized. */
public final class Database implements AutoCloseable {

    private static final String LIST_COLUMNS =
            "i.id, i.url, i.title, i.excerpt, i.site, i.author, i.image, i.word_count, i.status, i.favorite,"
            + " i.added_at, i.fetch_state, i.fetch_error,"
            + " (SELECT group_concat(tag, char(31)) FROM (SELECT tag FROM tags t WHERE t.item_id = i.id ORDER BY tag)) AS tags";

    private final Connection c;

    private static final String ITEM_COLUMNS = """
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            user_id INTEGER NOT NULL,
            url TEXT NOT NULL,
            title TEXT NOT NULL DEFAULT '',
            excerpt TEXT NOT NULL DEFAULT '',
            site TEXT NOT NULL DEFAULT '',
            author TEXT NOT NULL DEFAULT '',
            image TEXT NOT NULL DEFAULT '',
            content TEXT NOT NULL DEFAULT '',
            body TEXT NOT NULL DEFAULT '',
            word_count INTEGER NOT NULL DEFAULT 0,
            status TEXT NOT NULL DEFAULT 'unread',
            favorite INTEGER NOT NULL DEFAULT 0,
            added_at INTEGER NOT NULL,
            fetch_state TEXT NOT NULL DEFAULT 'pending',
            fetch_error TEXT NOT NULL DEFAULT '',
            auto_tag TEXT,
            UNIQUE (user_id, url)""";

    public Database(String path) throws SQLException {
        c = DriverManager.getConnection("jdbc:sqlite:" + path);
        try (Statement s = c.createStatement()) {
            s.execute("PRAGMA journal_mode=WAL");
            s.execute("PRAGMA foreign_keys=ON");
            // Settings of the whole Stash, one text per name; "models" is the list of services and models under Tools.
            s.execute("CREATE TABLE IF NOT EXISTS settings (name TEXT PRIMARY KEY, value TEXT NOT NULL)");
            // facets: the user's list for the tagger, one "tag: what belongs to it" per line; empty: no tags by itself.
            s.execute("""
                    CREATE TABLE IF NOT EXISTS users (
                      id INTEGER PRIMARY KEY AUTOINCREMENT,
                      name TEXT NOT NULL UNIQUE,
                      password TEXT NOT NULL DEFAULT '',
                      token TEXT NOT NULL UNIQUE,
                      admin INTEGER NOT NULL DEFAULT 0,
                      facets TEXT NOT NULL DEFAULT '',
                      llm_provider TEXT NOT NULL DEFAULT '',
                      llm_url TEXT NOT NULL DEFAULT '',
                      llm_key TEXT NOT NULL DEFAULT '',
                      llm_model TEXT NOT NULL DEFAULT '',
                      created_at INTEGER NOT NULL
                    )""");
            // auto_tag: the tag the tagger gave the link. NULL: not asked yet. '': asked, nothing fits.
            s.execute("CREATE TABLE IF NOT EXISTS items (" + ITEM_COLUMNS + ")");
            s.execute("""
                    CREATE TABLE IF NOT EXISTS tags (
                      item_id INTEGER NOT NULL REFERENCES items(id) ON DELETE CASCADE,
                      tag TEXT NOT NULL,
                      PRIMARY KEY (item_id, tag)
                    )""");
            s.execute("CREATE TABLE IF NOT EXISTS sessions (token TEXT PRIMARY KEY, created_at INTEGER NOT NULL,"
                    + " user_id INTEGER NOT NULL DEFAULT 1)");
            s.execute("CREATE VIRTUAL TABLE IF NOT EXISTS items_fts USING fts5("
                    + "title, url, tags, body, tokenize='unicode61 remove_diacritics 2')");
            if (!hasColumn(s, "items", "user_id")) {
                giveEverythingToTheFirstUser(s, path);
            }
            s.execute("CREATE INDEX IF NOT EXISTS tags_tag ON tags(tag)");
            s.execute("CREATE INDEX IF NOT EXISTS items_user_added ON items(user_id, added_at)");
        }
    }

    private static boolean hasColumn(Statement s, String table, String column) throws SQLException {
        try (ResultSet r = s.executeQuery("SELECT 1 FROM pragma_table_info('" + table + "') WHERE name='" + column + "'")) {
            return r.next();
        }
    }

    /**
     * A file from before Stash had users: all links and sessions go to one user, "admin", who has no password
     * until {@link #firstUser} gives one. The table items is made again, because an address was unique in the
     * whole file and must now be unique per user. A copy of the file as it was is kept next to it first.
     */
    private void giveEverythingToTheFirstUser(Statement s, String path) throws SQLException {
        if (!path.startsWith(":") && !path.isEmpty()) {
            s.execute("VACUUM INTO '" + (path + ".before-users-" + Instant.now().getEpochSecond()).replace("'", "''") + "'");
        }
        String autoTag = hasColumn(s, "items", "auto_tag") ? "auto_tag" : "NULL";
        boolean sessionsHaveUser = hasColumn(s, "sessions", "user_id");
        s.execute("PRAGMA foreign_keys=OFF");
        c.setAutoCommit(false);
        try {
            s.execute("CREATE TABLE items_new (" + ITEM_COLUMNS + ")");
            s.execute("INSERT INTO items_new (id, user_id, url, title, excerpt, site, author, image, content, body,"
                    + " word_count, status, favorite, added_at, fetch_state, fetch_error, auto_tag)"
                    + " SELECT id, 1, url, title, excerpt, site, author, image, content, body, word_count, status,"
                    + " favorite, added_at, fetch_state, fetch_error, " + autoTag + " FROM items");
            s.execute("DROP TABLE items");
            s.execute("ALTER TABLE items_new RENAME TO items");
            if (!sessionsHaveUser) {
                s.execute("ALTER TABLE sessions ADD COLUMN user_id INTEGER NOT NULL DEFAULT 1");
            }
            try (ResultSet r = s.executeQuery("SELECT 1 FROM users")) {
                if (!r.next()) {
                    exec("INSERT INTO users(id, name, token, admin, created_at) VALUES (1, 'admin', ?, 1, ?)",
                            Passwords.randomToken(), Instant.now().getEpochSecond());
                }
            }
            c.commit();
        } catch (SQLException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
            s.execute("PRAGMA foreign_keys=ON");
        }
    }

    // --- users ---------------------------------------------------------------------------------

    /** A user. {@code facets}: the list for the tagger, see {@link Tagger#parseFacets}. */
    public record User(long id, String name, boolean admin, String token, boolean hasPassword, String facets) {}

    private static final String USER_COLUMNS = "id, name, admin, token, password<>'', facets";

    private static User user(ResultSet r) throws SQLException {
        return new User(r.getLong(1), r.getString(2), r.getInt(3) == 1, r.getString(4), r.getInt(5) == 1, r.getString(6));
    }

    private User userWhere(String where, Object arg) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT " + USER_COLUMNS + " FROM users WHERE " + where)) {
            p.setObject(1, arg);
            try (ResultSet r = p.executeQuery()) {
                return r.next() ? user(r) : null;
            }
        }
    }

    public synchronized User user(long id) throws SQLException {
        return userWhere("id=?", id);
    }

    public synchronized User userByToken(String token) throws SQLException {
        return token == null || token.isBlank() ? null : userWhere("token=?", token.trim());
    }

    public synchronized User userBySession(String session) throws SQLException {
        return session == null ? null : userWhere("id=(SELECT user_id FROM sessions WHERE token=?)", session);
    }

    /**
     * The only user, when that user has no password: Stash then asks for no login at all and everyone who can
     * reach it is this user. Null in every other case.
     */
    public synchronized User openUser() throws SQLException {
        List<User> all = users();
        return all.size() == 1 && !all.get(0).hasPassword() ? all.get(0) : null;
    }

    public synchronized List<User> users() throws SQLException {
        List<User> out = new ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT " + USER_COLUMNS + " FROM users ORDER BY id")) {
            while (r.next()) {
                out.add(user(r));
            }
        }
        return out;
    }

    /** The number of links of every user, for the page with the users. */
    public synchronized Map<Long, Long> linkCounts() throws SQLException {
        Map<Long, Long> out = new LinkedHashMap<>();
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT user_id, count(*) FROM items GROUP BY user_id")) {
            while (r.next()) {
                out.put(r.getLong(1), r.getLong(2));
            }
        }
        return out;
    }

    /**
     * The user with this name and password, or null. Without a name the password is tried on the only user,
     * so a Stash with one user asks for the password alone, as it did before it had users.
     */
    public synchronized User login(String name, String password) throws SQLException {
        String n = cleanName(name);
        String where = n.isEmpty() ? "(SELECT count(*) FROM users)=1" : "name=?";
        try (PreparedStatement p = c.prepareStatement("SELECT id, password FROM users WHERE " + where)) {
            if (!n.isEmpty()) {
                p.setString(1, n);
            }
            try (ResultSet r = p.executeQuery()) {
                if (r.next() && Passwords.matches(password, r.getString(2))) {
                    return user(r.getLong(1));
                }
            }
        }
        Passwords.matches(password, Passwords.DUMMY);   // an unknown name takes as long as a wrong password
        return null;
    }

    /**
     * Makes the first user from the settings of the server (APP_USER, APP_PASSWORD, API_TOKEN). When there are
     * users already, the settings are not used, with one exception: a first user who has no password yet (the
     * links of a file from before Stash had users) gets the name, the password and the token of the settings.
     */
    public synchronized void firstUser(String name, String password, String token) throws SQLException {
        String n = cleanName(name).isEmpty() ? "admin" : cleanName(name);
        List<User> all = users();
        if (all.isEmpty()) {
            exec("INSERT INTO users(name, password, token, admin, created_at) VALUES (?,?,?,1,?)", n,
                    password.isEmpty() ? "" : Passwords.hash(password), token.isEmpty() ? Passwords.randomToken() : token,
                    Instant.now().getEpochSecond());
        } else if (all.size() == 1 && !all.get(0).hasPassword() && !password.isEmpty()) {
            exec("UPDATE users SET name=?, password=?, token=? WHERE id=?", n, Passwords.hash(password),
                    token.isEmpty() ? all.get(0).token() : token, all.get(0).id());
        }
    }

    /** Makes a user. Throws IllegalArgumentException when the name or the password is not accepted. */
    public synchronized User createUser(String name, String password, boolean admin) throws SQLException {
        String n = cleanName(name);
        if (!n.matches("[a-z0-9][a-z0-9._-]{1,31}")) {
            throw new IllegalArgumentException("A name has 2 to 32 characters: letters, digits, dot, dash or underscore");
        }
        checkPassword(password);
        if (userWhere("name=?", n) != null) {
            throw new IllegalArgumentException("This name is taken");
        }
        exec("INSERT INTO users(name, password, token, admin, created_at) VALUES (?,?,?,?,?)", n, Passwords.hash(password),
                Passwords.randomToken(), admin ? 1 : 0, Instant.now().getEpochSecond());
        return userWhere("name=?", n);
    }

    /** Sets a new password and ends every session of the user, so a lost phone or browser is logged out. */
    public synchronized void setPassword(long userId, String password) throws SQLException {
        checkPassword(password);
        exec("UPDATE users SET password=? WHERE id=?", Passwords.hash(password), userId);
        exec("DELETE FROM sessions WHERE user_id=?", userId);
    }

    private static void checkPassword(String password) {
        if (password == null || password.length() < 8) {
            throw new IllegalArgumentException("A password has at least 8 characters");
        }
    }

    /** Gives the user a new API token; the old one stops working. */
    public synchronized String newToken(long userId) throws SQLException {
        String token = Passwords.randomToken();
        exec("UPDATE users SET token=? WHERE id=?", token, userId);
        return token;
    }

    /** Stores the user's list for the tagger. Links that had their answer keep it; the others are asked with the new list. */
    public synchronized void setFacets(long userId, String facets) throws SQLException {
        exec("UPDATE users SET facets=? WHERE id=?", facets == null ? "" : facets.strip(), userId);
    }

    /**
     * The language model a user brings for the tagger: {@code provider} is "openai" (any API in that shape) or
     * "anthropic"; {@code url} is the base address; {@code key} the user's own API key. All empty: the user has
     * none, and the model of the server answers, when it has one.
     */
    public record ModelSettings(String provider, String url, String key, String model) {
        public boolean isSet() {
            return !url.isEmpty() && !model.isEmpty();
        }
    }

    /** A setting of the whole Stash; null when it was never set. */
    public synchronized String setting(String name) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT value FROM settings WHERE name=?")) {
            p.setString(1, name);
            try (ResultSet r = p.executeQuery()) {
                return r.next() ? r.getString(1) : null;
            }
        }
    }

    public synchronized void setSetting(String name, String value) throws SQLException {
        exec("INSERT INTO settings (name, value) VALUES (?, ?) ON CONFLICT(name) DO UPDATE SET value=excluded.value", name, value);
    }

    public synchronized ModelSettings modelOf(long userId) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT llm_provider, llm_url, llm_key, llm_model FROM users WHERE id=?")) {
            p.setLong(1, userId);
            try (ResultSet r = p.executeQuery()) {
                return r.next() ? new ModelSettings(r.getString(1), r.getString(2), r.getString(3), r.getString(4))
                        : new ModelSettings("", "", "", "");
            }
        }
    }

    public synchronized void setModel(long userId, ModelSettings m) throws SQLException {
        exec("UPDATE users SET llm_provider=?, llm_url=?, llm_key=?, llm_model=? WHERE id=?", m.provider(), m.url(),
                m.key(), m.model(), userId);
    }

    /** Removes a user with all links, tags and sessions. */
    public synchronized boolean deleteUser(long userId) throws SQLException {
        exec("DELETE FROM items_fts WHERE rowid IN (SELECT id FROM items WHERE user_id=?)", userId);
        exec("DELETE FROM items WHERE user_id=?", userId);
        exec("DELETE FROM sessions WHERE user_id=?", userId);
        return exec("DELETE FROM users WHERE id=?", userId) > 0;
    }

    private static String cleanName(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }

    // --- links ---------------------------------------------------------------------------------

    /** Result of {@link #add}: the id, and whether the row is new. */
    public record Added(long id, boolean created) {}

    /** Adds a link. When the URL is already saved, it returns the existing item and moves it back to the list. */
    public synchronized Added add(long userId, String url, String title, Collection<String> tags, String status,
                                  long addedAt, boolean reviveExisting) throws SQLException {
        Long existing = idOf(userId, url);
        if (existing != null) {
            if (reviveExisting) {
                try (PreparedStatement p = c.prepareStatement("UPDATE items SET status='unread', added_at=? WHERE id=?")) {
                    p.setLong(1, addedAt);
                    p.setLong(2, existing);
                    p.executeUpdate();
                }
                if (tags != null && !tags.isEmpty()) {
                    Set<String> merged = new LinkedHashSet<>(tagsOf(existing));
                    merged.addAll(cleanTags(tags));
                    writeTags(existing, merged);
                    reindex(existing);
                }
            }
            return new Added(existing, false);
        }
        long id;
        try (PreparedStatement p = c.prepareStatement(
                "INSERT INTO items(user_id, url, title, status, added_at) VALUES (?,?,?,?,?)",
                Statement.RETURN_GENERATED_KEYS)) {
            p.setLong(1, userId);
            p.setString(2, url);
            p.setString(3, title == null ? "" : title.trim());
            p.setString(4, "archived".equals(status) ? "archived" : "unread");
            p.setLong(5, addedAt);
            p.executeUpdate();
            try (ResultSet r = p.getGeneratedKeys()) {
                r.next();
                id = r.getLong(1);
            }
        }
        writeTags(id, cleanTags(tags));
        reindex(id);
        return new Added(id, true);
    }

    private Long idOf(long userId, String url) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT id FROM items WHERE user_id=? AND url=?")) {
            p.setLong(1, userId);
            p.setString(2, url);
            try (ResultSet r = p.executeQuery()) {
                return r.next() ? r.getLong(1) : null;
            }
        }
    }

    /** One page of items plus the total number that match. */
    public synchronized Map<String, Object> list(long userId, String view, String tag, String query, int limit,
                                                 int offset) throws SQLException {
        StringBuilder where = new StringBuilder(" WHERE i.user_id=? AND ");
        List<Object> args = new ArrayList<>(List.of(userId));
        switch (view == null ? "unread" : view) {
            case "archive" -> where.append("i.status='archived' AND i.fetch_state<>'dead'");
            case "favorites" -> where.append("i.favorite=1");
            case "dead" -> where.append("i.fetch_state='dead'");
            case "all" -> where.append("1=1");
            default -> where.append("i.status='unread' AND i.fetch_state<>'dead'");
        }
        if (tag != null && !tag.isBlank()) {
            where.append(" AND EXISTS (SELECT 1 FROM tags t WHERE t.item_id=i.id AND t.tag=?)");
            args.add(tag.trim().toLowerCase(Locale.ROOT));
        }
        String match = ftsQuery(query);
        if (match != null) {
            where.append(" AND i.id IN (SELECT rowid FROM items_fts WHERE items_fts MATCH ?)");
            args.add(match);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        try (PreparedStatement p = c.prepareStatement("SELECT count(*) FROM items i" + where)) {
            bind(p, args);
            try (ResultSet r = p.executeQuery()) {
                r.next();
                out.put("total", r.getLong(1));
            }
        }
        List<Map<String, Object>> items = new ArrayList<>();
        try (PreparedStatement p = c.prepareStatement("SELECT " + LIST_COLUMNS + " FROM items i" + where
                + " ORDER BY i.added_at DESC, i.id DESC LIMIT ? OFFSET ?")) {
            int n = bind(p, args);
            p.setInt(n + 1, Math.max(1, Math.min(limit, 200)));
            p.setInt(n + 2, Math.max(0, offset));
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) {
                    items.add(row(r, false));
                }
            }
        }
        out.put("items", items);
        return out;
    }

    /**
     * The search behind the /v3/get call. state: unread, archive or all. tag: a tag, or _untagged_.
     * sort: newest, oldest, title or site. limit 0 means no limit.
     */
    public synchronized List<Map<String, Object>> find(long userId, String state, Boolean favorite, String tag,
                                                       String query, String domain, long since, String sort, int limit,
                                                       int offset) throws SQLException {
        StringBuilder where = new StringBuilder(" WHERE i.user_id=? AND ");
        List<Object> args = new ArrayList<>(List.of(userId));
        switch (state == null ? "" : state) {
            case "archive" -> where.append("i.status='archived' AND i.fetch_state<>'dead'");
            case "all" -> where.append("1=1");
            default -> where.append("i.status='unread' AND i.fetch_state<>'dead'");
        }
        if (favorite != null) {
            where.append(" AND i.favorite=").append(favorite ? 1 : 0);
        }
        if ("_untagged_".equals(tag)) {
            where.append(" AND NOT EXISTS (SELECT 1 FROM tags t WHERE t.item_id=i.id)");
        } else if (tag != null && !tag.isBlank()) {
            where.append(" AND EXISTS (SELECT 1 FROM tags t WHERE t.item_id=i.id AND t.tag=?)");
            args.add(tag.trim().toLowerCase(Locale.ROOT));
        }
        String match = ftsQuery(query);
        if (match != null) {
            where.append(" AND i.id IN (SELECT rowid FROM items_fts WHERE items_fts MATCH ?)");
            args.add(match);
        }
        if (domain != null && !domain.isBlank()) {
            where.append(" AND (i.url LIKE ? OR i.url LIKE ?)");
            args.add("%://" + domain.trim().toLowerCase(Locale.ROOT) + "/%");
            args.add("%." + domain.trim().toLowerCase(Locale.ROOT) + "/%");
        }
        if (since > 0) {
            where.append(" AND i.added_at >= ?");
            args.add(since);
        }
        String order = switch (sort == null ? "" : sort) {
            case "oldest" -> "i.added_at ASC, i.id ASC";
            case "title" -> "i.title COLLATE NOCASE ASC, i.id ASC";
            case "site" -> "i.site COLLATE NOCASE ASC, i.added_at DESC";
            default -> "i.added_at DESC, i.id DESC";
        };
        List<Map<String, Object>> items = new ArrayList<>();
        try (PreparedStatement p = c.prepareStatement("SELECT " + LIST_COLUMNS + " FROM items i" + where
                + " ORDER BY " + order + " LIMIT ? OFFSET ?")) {
            int n = bind(p, args);
            p.setInt(n + 1, limit <= 0 ? -1 : limit);
            p.setInt(n + 2, Math.max(0, offset));
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) {
                    items.add(row(r, false));
                }
            }
        }
        return items;
    }

    /** Gives a tag another name on every link. An empty new name removes the tag. */
    public synchronized boolean renameTag(long userId, String oldTag, String newTag) throws SQLException {
        Set<String> from = cleanTags(List.of(oldTag == null ? "" : oldTag));
        if (from.isEmpty()) {
            return false;
        }
        String old = from.iterator().next();
        Set<String> to = cleanTags(List.of(newTag == null ? "" : newTag));
        List<Long> ids = new ArrayList<>();
        try (PreparedStatement p = c.prepareStatement(
                "SELECT item_id FROM tags WHERE tag=? AND item_id IN (SELECT id FROM items WHERE user_id=?)")) {
            p.setString(1, old);
            p.setLong(2, userId);
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) {
                    ids.add(r.getLong(1));
                }
            }
        }
        for (long id : ids) {
            Set<String> tags = new LinkedHashSet<>(tagsOf(id));
            tags.remove(old);
            tags.addAll(to);
            writeTags(id, tags);
            reindex(id);
        }
        return !ids.isEmpty();
    }

    /** One item of this user with its article content, or null. */
    public synchronized Map<String, Object> get(long userId, long id) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(
                "SELECT " + LIST_COLUMNS + ", i.content FROM items i WHERE i.id=? AND i.user_id=?")) {
            p.setLong(1, id);
            p.setLong(2, userId);
            try (ResultSet r = p.executeQuery()) {
                return r.next() ? row(r, true) : null;
            }
        }
    }

    public synchronized boolean update(long userId, long id, String status, Boolean favorite, String title,
                                       Collection<String> tags) throws SQLException {
        if (get(userId, id) == null) {
            return false;
        }
        if (status != null) {
            exec("UPDATE items SET status=? WHERE id=?", "archived".equals(status) ? "archived" : "unread", id);
        }
        if (favorite != null) {
            exec("UPDATE items SET favorite=? WHERE id=?", favorite ? 1 : 0, id);
        }
        if (title != null && !title.isBlank()) {
            exec("UPDATE items SET title=? WHERE id=?", title.trim(), id);
        }
        if (tags != null) {
            writeTags(id, cleanTags(tags));
        }
        reindex(id);
        return true;
    }

    public synchronized boolean delete(long userId, long id) throws SQLException {
        if (get(userId, id) == null) {
            return false;
        }
        exec("DELETE FROM items_fts WHERE rowid=?", id);
        return exec("DELETE FROM items WHERE id=?", id) > 0;
    }

    /** Stores what the fetcher found. A title that the item already has stays, unless it is only the URL. */
    public synchronized void saveArticle(long id, Extractor.Article a) throws SQLException {
        exec("""
                UPDATE items SET
                  title = CASE WHEN title = '' OR title = url THEN ? ELSE title END,
                  excerpt=?, site=?, author=?, image=?, content=?, body=?, word_count=?,
                  fetch_state='ok', fetch_error=''
                WHERE id=?""",
                a.title(), a.excerpt(), a.site(), a.author(), a.image(), a.html(), a.text(), a.wordCount(), id);
        reindex(id);
    }

    /**
     * Stores why the download failed. A link is "dead" when the page is gone (status 404 or 410) or the site
     * cannot be reached at all; it then leaves the lists and shows under Dead links. Any other failure
     * (the site blocks programs, a temporary error) is "failed" and the link stays where it is.
     */
    public synchronized void markFailed(long id, String error, boolean dead) throws SQLException {
        exec("UPDATE items SET fetch_state=?, fetch_error=? WHERE id=?", dead ? "dead" : "failed",
                error == null ? "" : error, id);
    }

    public synchronized void markPending(long id) throws SQLException {
        exec("UPDATE items SET fetch_state='pending', fetch_error='' WHERE id=?", id);
    }

    public synchronized String urlOf(long id) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT url FROM items WHERE id=?")) {
            p.setLong(1, id);
            try (ResultSet r = p.executeQuery()) {
                return r.next() ? r.getString(1) : null;
            }
        }
    }

    public synchronized List<Long> pendingIds() throws SQLException {
        List<Long> ids = new ArrayList<>();
        try (Statement s = c.createStatement();
             ResultSet r = s.executeQuery("SELECT id FROM items WHERE fetch_state='pending' ORDER BY added_at DESC")) {
            while (r.next()) {
                ids.add(r.getLong(1));
            }
        }
        return ids;
    }

    /** What the tagger reads of a link. */
    public record Subject(long userId, String url, String title, String site, String excerpt, String text,
                          List<String> tags, String facets) {}

    /** The links the tagger has not asked about yet, the newest first; not the dead ones or those still downloading. */
    public synchronized List<Long> untaggedIds(boolean serverHasModel) throws SQLException {
        List<Long> ids = new ArrayList<>();
        String users = "SELECT id FROM users WHERE facets<>''" + (serverHasModel ? "" : " AND llm_url<>'' AND llm_model<>''");
        try (Statement s = c.createStatement();
             ResultSet r = s.executeQuery("SELECT id FROM items WHERE auto_tag IS NULL AND fetch_state NOT IN ('pending','dead')"
                     + " AND (body<>'' OR (title<>'' AND title<>url))"
                     + " AND user_id IN (" + users + ") ORDER BY added_at DESC, id DESC")) {
            while (r.next()) {
                ids.add(r.getLong(1));
            }
        }
        return ids;
    }

    /**
     * The link for the tagger, or null when there is nothing to ask: the link is gone, it has its answer, it is
     * still downloading or dead, it has no text and no title of its own, or its user has no list for the tagger.
     */
    public synchronized Subject subjectOf(long id) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT i.url, i.title, i.site, i.excerpt, i.body, u.facets, i.user_id"
                + " FROM items i JOIN users u ON u.id=i.user_id WHERE i.id=? AND u.facets<>''"
                + " AND i.auto_tag IS NULL AND i.fetch_state NOT IN ('pending','dead')"
                + " AND (i.body<>'' OR (i.title<>'' AND i.title<>i.url))")) {
            p.setLong(1, id);
            try (ResultSet r = p.executeQuery()) {
                return r.next() ? new Subject(r.getLong(7), r.getString(1), r.getString(2), r.getString(3), r.getString(4),
                        r.getString(5), tagsOf(id), r.getString(6)) : null;
            }
        }
    }

    /** Stores the tagger's answer and adds the facet to the tags of the link. An empty facet: none fits. */
    public synchronized void setAutoTag(long id, String facet) throws SQLException {
        Set<String> add = cleanTags(List.of(facet == null ? "" : facet));
        if (exec("UPDATE items SET auto_tag=? WHERE id=?", add.isEmpty() ? "" : add.iterator().next(), id) == 0
                || add.isEmpty()) {
            return;
        }
        Set<String> tags = new LinkedHashSet<>(tagsOf(id));
        if (tags.addAll(add)) {
            writeTags(id, tags);
            reindex(id);
        }
    }

    /** Every tag with the number of items that carry it. */
    public synchronized List<Map<String, Object>> tagCounts(long userId) throws SQLException {
        List<Map<String, Object>> out = new ArrayList<>();
        try (PreparedStatement p = c.prepareStatement("SELECT tag, count(*) FROM tags"
                + " WHERE item_id IN (SELECT id FROM items WHERE user_id=?) GROUP BY tag ORDER BY tag")) {
            p.setLong(1, userId);
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("tag", r.getString(1));
                    m.put("count", r.getLong(2));
                    out.add(m);
                }
            }
        }
        return out;
    }

    public synchronized Map<String, Object> counts(long userId) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        try (PreparedStatement p = c.prepareStatement("SELECT coalesce(sum(status='unread' AND fetch_state<>'dead'),0),"
                + " coalesce(sum(status='archived' AND fetch_state<>'dead'),0),"
                + " coalesce(sum(favorite),0), coalesce(sum(fetch_state='pending'),0),"
                + " coalesce(sum(fetch_state='dead'),0) FROM items WHERE user_id=?")) {
            p.setLong(1, userId);
            try (ResultSet r = p.executeQuery()) {
                r.next();
                m.put("unread", r.getLong(1));
                m.put("archive", r.getLong(2));
                m.put("favorites", r.getLong(3));
                m.put("pending", r.getLong(4));
                m.put("dead", r.getLong(5));
            }
        }
        return m;
    }

    /** Reads one row, to see that the file answers: the check behind /healthz. */
    public synchronized void ping() throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT count(*) FROM users")) {
            r.next();
        }
    }

    /** Everything, without the article text, for the export. */
    public synchronized List<Map<String, Object>> exportAll(long userId) throws SQLException {
        List<Map<String, Object>> items = new ArrayList<>();
        try (PreparedStatement p = c.prepareStatement(
                "SELECT " + LIST_COLUMNS + " FROM items i WHERE i.user_id=? ORDER BY i.added_at, i.id")) {
            p.setLong(1, userId);
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) {
                    items.add(row(r, false));
                }
            }
        }
        return items;
    }

    public synchronized void addSession(String token, long userId) throws SQLException {
        exec("INSERT INTO sessions(token, created_at, user_id) VALUES (?,?,?)", token, Instant.now().getEpochSecond(), userId);
    }

    public synchronized void removeSession(String token) throws SQLException {
        exec("DELETE FROM sessions WHERE token=?", token);
    }

    @Override
    public synchronized void close() throws SQLException {
        c.close();
    }

    // --- helpers -------------------------------------------------------------------------------

    /** Turns what the user typed into an FTS5 query: every word must match, as a prefix. */
    static String ftsQuery(String q) {
        if (q == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (String word : q.split("[^\\p{L}\\p{N}]+")) {
            if (!word.isEmpty()) {
                sb.append(sb.isEmpty() ? "" : " ").append('"').append(word).append("\"*");
            }
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    static Set<String> cleanTags(Collection<String> tags) {
        Set<String> out = new LinkedHashSet<>();
        if (tags != null) {
            for (String t : tags) {
                if (t == null) {
                    continue;
                }
                String s = t.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
                if (!s.isEmpty()) {
                    out.add(s.length() > 50 ? s.substring(0, 50) : s);
                }
            }
        }
        return out;
    }

    private List<String> tagsOf(long id) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement p = c.prepareStatement("SELECT tag FROM tags WHERE item_id=? ORDER BY tag")) {
            p.setLong(1, id);
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) {
                    out.add(r.getString(1));
                }
            }
        }
        return out;
    }

    private void writeTags(long id, Set<String> tags) throws SQLException {
        exec("DELETE FROM tags WHERE item_id=?", id);
        for (String t : tags) {
            exec("INSERT INTO tags(item_id, tag) VALUES (?,?)", id, t);
        }
    }

    private void reindex(long id) throws SQLException {
        exec("DELETE FROM items_fts WHERE rowid=?", id);
        exec("INSERT INTO items_fts(rowid, title, url, tags, body)"
                + " SELECT id, title, url, coalesce((SELECT group_concat(tag, ' ') FROM tags WHERE item_id=items.id), ''),"
                + " excerpt || ' ' || body FROM items WHERE id=?", id);
    }

    private int exec(String sql, Object... args) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(sql)) {
            bind(p, Arrays.asList(args));
            return p.executeUpdate();
        }
    }

    private static int bind(PreparedStatement p, List<Object> args) throws SQLException {
        for (int i = 0; i < args.size(); i++) {
            p.setObject(i + 1, args.get(i));
        }
        return args.size();
    }

    private static Map<String, Object> row(ResultSet r, boolean withContent) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getLong("id"));
        m.put("url", r.getString("url"));
        m.put("title", r.getString("title"));
        m.put("excerpt", r.getString("excerpt"));
        m.put("site", r.getString("site"));
        m.put("author", r.getString("author"));
        m.put("image", r.getString("image"));
        m.put("wordCount", r.getInt("word_count"));
        m.put("status", r.getString("status"));
        m.put("favorite", r.getInt("favorite") == 1);
        m.put("addedAt", r.getLong("added_at"));
        m.put("fetchState", r.getString("fetch_state"));
        m.put("fetchError", r.getString("fetch_error"));
        String tags = r.getString("tags");
        m.put("tags", tags == null || tags.isEmpty() ? List.of() : Arrays.asList(tags.split("\u001f")));
        if (withContent) {
            m.put("content", r.getString("content"));
        }
        return m;
    }
}
