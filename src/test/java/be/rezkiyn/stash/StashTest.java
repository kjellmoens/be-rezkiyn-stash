package be.rezkiyn.stash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StashTest {

    private static final String PAGE = """
            <html><head><title>Fallback title</title>
            <meta property="og:title" content="How bees find their way">
            <meta property="og:image" content="/img/bee.jpg">
            <meta name="description" content="A short piece about bees."></head>
            <body>
            <nav><a href="/">Home</a><a href="/news">News</a></nav>
            <div class="sidebar"><p>Subscribe to our newsletter today, it is free and it is great, really.</p></div>
            <div id="story">
              <h1>How bees find their way</h1>
              <p>Bees use the sun as a compass, and they correct for the time of day, which is a remarkable skill.</p>
              <p>When a bee finds food, it returns to the hive, and it shows the others where to go with a dance.</p>
              <p onclick="steal()">The dance tells the direction and the distance. <a href="/more" onclick="x()">Read more</a></p>
              <script>alert(1)</script>
              <img data-src="/img/dance.png">
            </div>
            <footer><p>Copyright, all rights reserved, contact us, privacy policy, terms of use.</p></footer>
            </body></html>""";

    @Test
    void extractsTheArticleAndDropsTheRest() {
        Extractor.Article a = Extractor.extract(Jsoup.parse(PAGE, "https://example.org/bees"), "https://example.org/bees");
        assertEquals("How bees find their way", a.title());
        assertEquals("https://example.org/img/bee.jpg", a.image());
        assertEquals("A short piece about bees.", a.excerpt());
        assertEquals("example.org", a.site());
        assertTrue(a.text().contains("sun as a compass"));
        assertTrue(a.text().contains("direction and the distance"));
        assertFalse(a.text().contains("newsletter"));
        assertFalse(a.text().contains("Copyright"));
        assertFalse(a.html().contains("<script"));
        assertFalse(a.html().contains("onclick"));
        assertFalse(a.html().contains("<h1"), "the heading that repeats the title is dropped");
        assertTrue(a.html().contains("https://example.org/img/dance.png"), "lazy image gets an absolute address");
        assertTrue(a.html().contains("https://example.org/more"));
        assertTrue(a.wordCount() > 40);
    }

    @Test
    void normalizesAddresses() {
        assertEquals("https://example.org/a?id=3", WebApp.normalizeUrl(" example.org/a?utm_source=x&id=3&fbclid=9#top "));
        assertEquals("http://example.org/", WebApp.normalizeUrl("HTTP://Example.org"));
        assertThrows(IllegalArgumentException.class, () -> WebApp.normalizeUrl("javascript:alert(1)"));
        assertThrows(IllegalArgumentException.class, () -> WebApp.normalizeUrl("file:///etc/passwd"));
        assertThrows(IllegalArgumentException.class, () -> WebApp.normalizeUrl(""));
    }

    @Test
    void readsACsvExport() {
        String csv = "title,url,time_added,tags,status\r\n"
                + "\"Bees, and \"\"more\"\"\",https://example.org/bees,1600000000,nature|science,unread\r\n"
                + "Old one,https://example.org/old,1500000000,,archive\r\n";
        List<Importer.Entry> entries = Importer.parse(csv);
        assertEquals(2, entries.size());
        assertEquals("Bees, and \"more\"", entries.get(0).title());
        assertEquals(List.of("nature", "science"), entries.get(0).tags());
        assertEquals(1600000000L, entries.get(0).addedAt());
        assertEquals("unread", entries.get(0).status());
        assertEquals("archived", entries.get(1).status());
    }

    @Test
    void readsAnHtmlExport() {
        String html = "<html><body><h1>Unread</h1><ul>"
                + "<li><a href=\"https://example.org/a\" time_added=\"1600000000\" tags=\"x,y\">A</a></li></ul>"
                + "<h1>Read Archive</h1><ul><li><a href=\"https://example.org/b\" time_added=\"1500000000\" tags=\"\">B</a></li></ul>"
                + "</body></html>";
        List<Importer.Entry> entries = Importer.parse(html);
        assertEquals(2, entries.size());
        assertEquals("unread", entries.get(0).status());
        assertEquals(List.of("x", "y"), entries.get(0).tags());
        assertEquals("archived", entries.get(1).status());
    }

    @Test
    @SuppressWarnings("unchecked")
    void storesListsSearchesAndTags(@TempDir Path dir) throws Exception {
        try (Database db = new Database(dir.resolve("t.db").toString())) {
            long me = db.createUser("anna", "secret-one", true).id();
            Database.Added bees = db.add(me, "https://example.org/bees", "", List.of("Nature", " science "), "unread", 100, true);
            Database.Added old = db.add(me, "https://example.org/old", "Old one", List.of(), "archived", 50, true);
            assertTrue(bees.created());
            db.saveArticle(bees.id(), new Extractor.Article("How bees find their way", "About bees", "example.org", "",
                    "", "<p>compass</p>", "Bees use the sun as a compass", 7));

            List<Map<String, Object>> unread = (List<Map<String, Object>>) db.list(me, "unread", null, null, 30, 0).get("items");
            assertEquals(1, unread.size());
            assertEquals("How bees find their way", unread.get(0).get("title"));
            assertEquals(List.of("nature", "science"), unread.get(0).get("tags"));

            assertEquals(1L, db.list(me, "all", null, "compas", 30, 0).get("total"), "search matches a word prefix in the text");
            assertEquals(1L, db.list(me, "all", null, "science bees", 30, 0).get("total"), "search also looks at tags");
            assertEquals(0L, db.list(me, "all", null, "wasps", 30, 0).get("total"));
            assertEquals(1L, db.list(me, "all", "nature", null, 30, 0).get("total"));
            assertEquals(1L, db.list(me, "archive", null, null, 30, 0).get("total"));

            db.saveArticle(old.id(), new Extractor.Article("Fetched title", "", "", "", "", "", "", 0));
            assertEquals("Old one", db.get(me, old.id()).get("title"), "a title that was given stays");

            Database.Added again = db.add(me, "https://example.org/old", "", List.of("later"), "unread", 200, true);
            assertFalse(again.created());
            assertEquals("unread", db.get(me, old.id()).get("status"), "saving again moves the link back to the list");

            db.markFailed(old.id(), "The site answered with status 403", false);
            assertEquals(2L, db.list(me, "unread", null, null, 30, 0).get("total"), "a blocked link stays in the list");
            db.markFailed(old.id(), "The site answered with status 404", true);
            assertEquals(1L, db.list(me, "unread", null, null, 30, 0).get("total"), "a dead link leaves the list");
            assertEquals(1L, db.list(me, "dead", null, null, 30, 0).get("total"));
            assertEquals(1L, db.counts(me).get("dead"));
            assertEquals(1L, db.counts(me).get("unread"));
            assertTrue(Fetcher.isDead(new java.io.IOException(new java.net.ConnectException())));
            assertFalse(Fetcher.isDead(new java.net.http.HttpTimeoutException("request timed out")));

            assertTrue(db.update(me, bees.id(), "archived", true, null, List.of("insects")));
            assertEquals(List.of("insects"), db.get(me, bees.id()).get("tags"));
            assertEquals(1L, db.counts(me).get("favorites"));
            assertTrue(db.delete(me, bees.id()));
            assertEquals(0L, db.list(me, "all", null, "compass", 30, 0).get("total"));
            assertEquals(1, db.tagCounts(me).size());
        }
    }

    @Test
    void keepsASettingOfTheWholeStash(@TempDir Path dir) throws Exception {
        try (Database db = new Database(dir.resolve("t.db").toString())) {
            assertEquals(null, db.setting("models"), "never set");
            db.setSetting("models", "one");
            db.setSetting("models", "two");
            assertEquals("two", db.setting("models"), "the newest value stays");
        }
    }

    @Test
    void keepsTheLinksOfEveryUserApart(@TempDir Path dir) throws Exception {
        try (Database db = new Database(dir.resolve("t.db").toString())) {
            assertEquals(0, db.users().size());
            db.firstUser("Anna", "", "");
            Database.User anna = db.openUser();
            assertEquals("anna", anna.name());
            assertTrue(anna.admin(), "the first user is the administrator");
            assertEquals(anna.id(), db.login("", "whatever") == null ? anna.id() : -1, "no password: nothing logs in, Stash is open");

            db.setPassword(anna.id(), "secret-one");
            assertEquals(null, db.openUser(), "with a password Stash asks for a login");
            assertEquals(anna.id(), db.login("", "secret-one").id(), "one user: the password alone is enough");
            assertEquals(anna.id(), db.login("ANNA", "secret-one").id());
            assertEquals(null, db.login("anna", "wrong"));
            db.firstUser("other", "other-password", "tok");
            assertEquals("anna", db.user(anna.id()).name(), "the settings do not change a user who has a password");

            Database.User ben = db.createUser("ben", "secret-two", false);
            assertThrows(IllegalArgumentException.class, () -> db.createUser("Ben", "secret-two", false), "the name is taken");
            assertThrows(IllegalArgumentException.class, () -> db.createUser("x", "secret-two", false));
            assertThrows(IllegalArgumentException.class, () -> db.createUser("carl", "short", false));
            assertEquals(null, db.login("", "secret-one"), "two users: the name is needed");
            assertEquals(ben.id(), db.userByToken(ben.token()).id());
            assertEquals(null, db.userByToken(""));
            db.addSession("s-ben", ben.id());
            assertEquals(ben.id(), db.userBySession("s-ben").id());

            long a = db.add(anna.id(), "https://example.org/same", "Anna's", List.of("shared"), "unread", 100, true).id();
            Database.Added b = db.add(ben.id(), "https://example.org/same", "Ben's", List.of("shared", "mine"), "unread", 100, true);
            assertTrue(b.created(), "two users can save the same address");
            assertEquals(1L, db.list(anna.id(), "all", null, null, 30, 0).get("total"));
            assertEquals(1L, db.list(ben.id(), "all", null, "ben", 30, 0).get("total"));
            assertEquals(0L, db.list(anna.id(), "all", null, "ben", 30, 0).get("total"), "the search stays with the user");
            assertEquals(null, db.get(anna.id(), b.id()), "a link of another user is not there");
            assertFalse(db.update(anna.id(), b.id(), "archived", null, null, null));
            assertFalse(db.delete(anna.id(), b.id()));
            assertEquals(1, db.tagCounts(anna.id()).size());
            assertEquals(2, db.tagCounts(ben.id()).size());
            assertTrue(db.renameTag(anna.id(), "shared", "ours"));
            assertEquals(List.of("mine", "shared"), db.get(ben.id(), b.id()).get("tags"), "a rename stays with the user");
            assertEquals(1, db.exportAll(ben.id()).size());
            assertEquals(Map.of(anna.id(), 1L, ben.id(), 1L), db.linkCounts());

            String old = ben.token();
            String fresh = db.newToken(ben.id());
            assertEquals(null, db.userByToken(old));
            assertEquals(ben.id(), db.userByToken(fresh).id());
            db.setPassword(ben.id(), "secret-three");
            assertEquals(null, db.userBySession("s-ben"), "a new password ends the sessions");

            assertTrue(db.deleteUser(ben.id()));
            assertEquals(null, db.user(ben.id()));
            assertEquals(0L, db.list(ben.id(), "all", null, null, 30, 0).get("total"));
            assertEquals(1L, db.list(anna.id(), "all", null, "anna", 30, 0).get("total"));
            assertEquals("Anna's", db.get(anna.id(), a).get("title"));
        }
    }

    @Test
    void givesAFileFromBeforeTheUsersToTheFirstUser(@TempDir Path dir) throws Exception {
        String path = dir.resolve("old.db").toString();
        try (java.sql.Connection c = java.sql.DriverManager.getConnection("jdbc:sqlite:" + path);
             java.sql.Statement s = c.createStatement()) {
            s.execute("CREATE TABLE items (id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT NOT NULL UNIQUE,"
                    + " title TEXT NOT NULL DEFAULT '', excerpt TEXT NOT NULL DEFAULT '', site TEXT NOT NULL DEFAULT '',"
                    + " author TEXT NOT NULL DEFAULT '', image TEXT NOT NULL DEFAULT '', content TEXT NOT NULL DEFAULT '',"
                    + " body TEXT NOT NULL DEFAULT '', word_count INTEGER NOT NULL DEFAULT 0, status TEXT NOT NULL DEFAULT 'unread',"
                    + " favorite INTEGER NOT NULL DEFAULT 0, added_at INTEGER NOT NULL, fetch_state TEXT NOT NULL DEFAULT 'pending',"
                    + " fetch_error TEXT NOT NULL DEFAULT '', auto_tag TEXT)");
            s.execute("CREATE TABLE tags (item_id INTEGER NOT NULL REFERENCES items(id) ON DELETE CASCADE, tag TEXT NOT NULL,"
                    + " PRIMARY KEY (item_id, tag))");
            s.execute("CREATE TABLE sessions (token TEXT PRIMARY KEY, created_at INTEGER NOT NULL)");
            s.execute("CREATE VIRTUAL TABLE items_fts USING fts5(title, url, tags, body, tokenize='unicode61 remove_diacritics 2')");
            s.execute("INSERT INTO items(id, url, title, body, added_at, fetch_state, auto_tag, favorite)"
                    + " VALUES (7, 'https://example.org/bees', 'Bees', 'the sun as a compass', 100, 'ok', 'geek', 1)");
            s.execute("INSERT INTO tags VALUES (7, 'geek')");
            s.execute("INSERT INTO items_fts(rowid, title, url, tags, body) VALUES (7, 'Bees', 'https://example.org/bees', 'geek', 'the sun as a compass')");
            s.execute("INSERT INTO sessions VALUES ('old-session', 1)");
        }
        try (Database db = new Database(path)) {
            db.firstUser("kjell", "the-password", "the-token");
            Database.User me = db.login("kjell", "the-password");
            assertTrue(me.admin());
            assertEquals(me.id(), db.userByToken("the-token").id(), "the addon keeps working with the token it has");
            assertEquals(me.id(), db.userBySession("old-session").id(), "a browser that was logged in stays logged in");
            Map<String, Object> bees = db.get(me.id(), 7);
            assertEquals("Bees", bees.get("title"));
            assertEquals(true, bees.get("favorite"));
            assertEquals(List.of("geek"), bees.get("tags"));
            assertEquals(1L, db.list(me.id(), "all", null, "compass", 30, 0).get("total"));
            long next = db.add(me.id(), "https://example.org/new", "", List.of(), "unread", 200, true).id();
            assertTrue(next > 7, "new links get new numbers");
            assertTrue(db.delete(me.id(), 7));
            assertEquals(0, db.tagCounts(me.id()).size(), "the tags still go away with their link");
        }
        try (java.util.stream.Stream<Path> files = java.nio.file.Files.list(dir)) {
            assertEquals(1, files.filter(p -> p.getFileName().toString().startsWith("old.db.before-users-")).count(),
                    "a copy of the file as it was is kept");
        }
        try (Database again = new Database(path)) {
            assertEquals(1, again.users().size(), "the second start changes nothing");
        }
    }

    @Test
    void blocksAddressesInsideAPrivateNetwork() {
        assertTrue(Fetcher.isPrivate("localhost"));
        assertTrue(Fetcher.isPrivate("127.0.0.1"));
        assertTrue(Fetcher.isPrivate("192.168.2.19"));
        assertTrue(Fetcher.isPrivate("10.233.48.60"));
        assertTrue(Fetcher.isPrivate("169.254.169.254"));
        assertTrue(Fetcher.isPrivate("100.64.1.1"));
        assertTrue(Fetcher.isPrivate("[::1]"));
        assertTrue(Fetcher.isPrivate("[fd12:3456::1]"));
        assertFalse(Fetcher.isPrivate("93.184.216.34"));
        assertFalse(Fetcher.isPrivate("[2606:2800:220:1:248:1893:25c8:1946]"));
    }

    @Test
    void givesALinkATagOfItsUsersList(@TempDir Path dir) throws Exception {
        Map<String, String> facets = Tagger.parseFacets("""
                # my list
                Music fan: music
                Traveller : trips and holidays

                traveller: a second line for the same tag
                Geek
                """);
        assertEquals(List.of("music fan", "traveller", "geek"), List.copyOf(facets.keySet()));
        assertEquals("trips and holidays", facets.get("traveller"));
        assertEquals("", facets.get("geek"));
        assertEquals("music fan", Tagger.facetIn("```json\n{\"tag\": \"Music Fan\"}\n```", facets.keySet()));
        assertEquals("music fan", Tagger.facetIn("{\"facet\":\"music-fan\"}", facets.keySet()));
        assertEquals("", Tagger.facetIn("{\"tag\": \"none\"}", facets.keySet()));
        assertEquals(null, Tagger.facetIn("{\"tag\": \"gardener\"}", facets.keySet()));
        assertEquals(null, Tagger.facetIn("I cannot say", facets.keySet()));

        try (Database db = new Database(dir.resolve("t.db").toString())) {
            long me = db.createUser("anna", "secret-one", true).id();
            long other = db.createUser("ben", "secret-two", false).id();
            db.setFacets(me, "Music fan: music\nTraveller: trips and holidays");
            long trip = db.add(me, "https://example.org/japan", "", List.of("later"), "unread", 100, true).id();
            long song = db.add(me, "https://example.org/song", "A song", List.of(), "unread", 90, true).id();
            long bare = db.add(me, "https://example.org/x.pdf", "", List.of(), "unread", 80, true).id();
            long bens = db.add(other, "https://example.org/japan", "Japan", List.of(), "unread", 80, true).id();
            List<String> asked = new java.util.ArrayList<>();
            String[] answer = {"{\"tag\": \"traveller\"}"};
            try (Tagger tagger = new Tagger(db, (system, user) -> {
                assertTrue(system.contains("- music fan: music"));
                asked.add(user);
                if (answer[0] == null) {
                    throw new java.io.IOException("model-api 502");
                }
                return answer[0];
            }, 10, false)) {
                tagger.tag(trip);
                assertTrue(asked.isEmpty(), "a link that is still downloading is not asked about");
                db.saveArticle(trip, new Extractor.Article("Two weeks in Japan", "", "example.org", "", "", "",
                        "x".repeat(Tagger.TEXT_CHARS + 500), 900));
                db.markFailed(song, "The site answered with status 403", false);
                db.markFailed(bare, "The site answered with status 403", false);
                db.markFailed(bens, "The site answered with status 403", false);
                assertEquals(List.of(trip, song), db.untaggedIds(true),
                        "not a link without text or title, and not a link of a user without a list");
                tagger.tag(bens);
                assertTrue(asked.isEmpty(), "a user without a list gets no tags");

                tagger.tag(trip);
                assertEquals(1, asked.size());
                assertTrue(asked.get(0).contains("Two weeks in Japan"));
                assertTrue(asked.get(0).length() < Tagger.TEXT_CHARS + 400, "the text is cut");
                assertEquals(List.of("later", "traveller"), db.get(me, trip).get("tags"));
                assertEquals(1L, db.list(me, "all", null, "traveller", 30, 0).get("total"), "the tag is searchable");

                db.update(me, trip, null, null, null, List.of("later"));
                tagger.tag(trip);
                assertEquals(1, asked.size(), "a link is asked about once");
                assertEquals(List.of("later"), db.get(me, trip).get("tags"), "a tag the user removed stays away");

                answer[0] = null;
                tagger.tag(song);
                assertEquals(List.of(song), db.untaggedIds(true), "a failed question is asked again later");
                answer[0] = "{\"tag\": \"none\"}";
                tagger.tag(song);
                assertEquals(List.of(), db.get(me, song).get("tags"));
                assertEquals(List.of(), db.untaggedIds(true));

                long had = db.add(me, "https://example.org/band", "A band", List.of("Music Fan"), "unread", 70, true).id();
                long gone = db.add(me, "https://example.org/gone", "Gone", List.of(), "unread", 60, true).id();
                db.markFailed(had, "The site answered with status 403", false);
                db.markFailed(gone, "The site answered with status 404", true);
                assertEquals(List.of(had), db.untaggedIds(true), "a dead link is left alone");
                int before = asked.size();
                tagger.tag(had);
                tagger.tag(gone);
                assertEquals(before, asked.size(), "a link that has a tag of the list already is not asked about");
                assertEquals(List.of("music fan"), db.get(me, had).get("tags"));
                assertEquals(List.of(), db.untaggedIds(true));

                db.setFacets(other, "japan");
                assertEquals(List.of(bens), db.untaggedIds(true), "a user who makes a list gets tags for the links that were there");
                assertEquals(List.of(), db.untaggedIds(false), "without a model of the server, a user needs a model of their own");
                db.setModel(other, new Database.ModelSettings("openai", "https://api.example.org/v1", "sk-ben", "small"));
                assertEquals(List.of(bens), db.untaggedIds(false));
                assertTrue(tagger.modelFor(db.modelOf(other)) instanceof Tagger.OpenAi, "the user's own model answers for the user");
                assertFalse(tagger.modelFor(db.modelOf(me)) instanceof Tagger.OpenAi, "the others get the model of the server");
                db.setModel(other, new Database.ModelSettings("anthropic", "http://192.168.2.19:11434/v1", "", "local"));
                assertThrows(java.io.IOException.class, () -> tagger.modelFor(db.modelOf(other)),
                        "a model inside the private network is not called");
            }
        }
    }

    /** schema.sql is for people to read; it must describe the tables that Database makes. */
    @Test
    void schemaFileIsTheSchemaOfTheDatabase(@TempDir Path dir) throws Exception {
        String fromCode = dir.resolve("code.db").toString();
        String fromFile = dir.resolve("file.db").toString();
        new Database(fromCode).close();
        StringBuilder sql = new StringBuilder();
        for (String line : java.nio.file.Files.readAllLines(Path.of("schema.sql"))) {
            if (!line.startsWith("--")) {
                sql.append(line).append('\n');
            }
        }
        try (java.sql.Connection c = java.sql.DriverManager.getConnection("jdbc:sqlite:" + fromFile);
             java.sql.Statement s = c.createStatement()) {
            for (String statement : sql.toString().split(";")) {
                if (!statement.isBlank()) {
                    s.execute(statement);
                }
            }
        }
        assertEquals(schemaOf(fromCode), schemaOf(fromFile));
        assertTrue(schemaOf(fromCode).containsKey("items_fts"));
    }

    /** The statement behind every table and index of a file, without the differences in spaces and line ends. */
    private static Map<String, String> schemaOf(String path) throws Exception {
        Map<String, String> schema = new java.util.TreeMap<>();
        try (java.sql.Connection c = java.sql.DriverManager.getConnection("jdbc:sqlite:" + path);
             java.sql.Statement s = c.createStatement();
             java.sql.ResultSet r = s.executeQuery("SELECT name, sql FROM sqlite_master WHERE sql IS NOT NULL")) {
            while (r.next()) {
                schema.put(r.getString(1), r.getString(2).replaceAll("\\s+", " ")
                        .replace("( ", "(").replace(" )", ")").replace(" (", "("));
            }
        }
        return schema;
    }
}
