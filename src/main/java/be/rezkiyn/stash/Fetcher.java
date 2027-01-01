package be.rezkiyn.stash;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongConsumer;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Downloads saved pages in the background and stores the article that {@link Extractor} finds. */
public final class Fetcher implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(Fetcher.class);
    private static final int MAX_BYTES = 8 * 1024 * 1024;

    private static final int MAX_REDIRECTS = 6;

    private final Database db;
    /** False: an address inside a private network is not downloaded (see {@link #isPrivate}). */
    private final boolean allowPrivate;
    // Redirects are followed by hand, so every address on the way is checked.
    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final ExecutorService pool = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "fetcher");
        t.setDaemon(true);
        return t;
    });

    /** Called with the id of a link when its download is over, whatever the outcome. */
    private volatile LongConsumer afterFetch = id -> { };

    public Fetcher(Database db, boolean allowPrivate) {
        this.db = db;
        this.allowPrivate = allowPrivate;
    }

    public void afterFetch(LongConsumer hook) {
        this.afterFetch = hook;
    }

    public void queue(long id) {
        pool.submit(() -> {
            fetch(id);
            afterFetch.accept(id);
        });
    }

    /** Queues what was still waiting when the app stopped. */
    public void queuePending() throws Exception {
        for (long id : db.pendingIds()) {
            queue(id);
        }
    }

    void fetch(long id) {
        String url = null;
        try {
            url = db.urlOf(id);
            if (url == null) {
                return;
            }
            HttpResponse<InputStream> response = null;
            URI address = URI.create(url);
            for (int hop = 0; ; hop++) {
                if (!allowPrivate && isPrivate(address.getHost())) {
                    db.markFailed(id, "This address is inside a private network, and this Stash does not download those", false);
                    return;
                }
                HttpRequest request = HttpRequest.newBuilder(address)
                        .timeout(Duration.ofSeconds(25))
                        .header("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko)"
                                + " Chrome/131.0 Safari/537.36")
                        .header("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.5")
                        .header("Accept-Language", "en,nl;q=0.8")
                        .GET().build();
                response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
                String location = response.headers().firstValue("Location").orElse("");
                if (response.statusCode() / 100 != 3 || location.isEmpty()) {
                    break;
                }
                response.body().close();
                address = address.resolve(location.replace(" ", "%20"));
                String scheme = address.getScheme() == null ? "" : address.getScheme().toLowerCase();
                if (hop >= MAX_REDIRECTS || !(scheme.equals("http") || scheme.equals("https"))) {
                    db.markFailed(id, "The site sends the download on too often, or to an address that is no web page", false);
                    return;
                }
            }
            byte[] bytes;
            try (InputStream in = response.body()) {
                bytes = in.readNBytes(MAX_BYTES);
            }
            if (response.statusCode() >= 400) {
                int status = response.statusCode();
                db.markFailed(id, "The site answered with status " + status, status == 404 || status == 410);
                return;
            }
            String type = response.headers().firstValue("Content-Type").orElse("text/html").toLowerCase();
            if (!type.contains("html") && !type.contains("xml") && !type.startsWith("text/")) {
                // A PDF, a picture, ...: there is no article text, the link itself is what we keep.
                db.saveArticle(id, new Extractor.Article(fileName(url), "", Extractor.host(url), "",
                        type.startsWith("image/") ? url : "", "", "", 0));
                return;
            }
            String finalUrl = response.uri().toString();
            Document doc = Jsoup.parse(new ByteArrayInputStream(bytes), null, finalUrl);
            db.saveArticle(id, Extractor.extract(doc, finalUrl));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            LOG.warn("fetch failed for {}: {}", url, e.toString());
            try {
                db.markFailed(id, e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()),
                        isDead(e));
            } catch (Exception ignored) {
                // the database is gone; nothing more to do
            }
        }
    }

    /**
     * True when the name stands for an address that is not on the public internet: this computer, the local
     * network, or a name that does not resolve here. A Stash with several users must not fetch such pages for
     * them: a user could read pages of the network that the server is in.
     */
    static boolean isPrivate(String host) {
        if (host == null || host.isBlank()) {
            return true;
        }
        try {
            for (InetAddress a : InetAddress.getAllByName(host)) {
                byte[] b = a.getAddress();
                boolean carrierNat = b.length == 4 && (b[0] & 0xff) == 100 && (b[1] & 0xc0) == 64;     // 100.64.0.0/10
                boolean uniqueLocal = b.length == 16 && (b[0] & 0xfe) == 0xfc;                         // fc00::/7
                if (a.isLoopbackAddress() || a.isAnyLocalAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()
                        || a.isMulticastAddress() || carrierNat || uniqueLocal) {
                    return true;
                }
            }
            return false;
        } catch (java.net.UnknownHostException e) {
            return false;   // no such name: the download itself reports it, as a dead link
        }
    }

    /** True when the site cannot be reached at all: the name does not exist, or nothing answers. */
    static boolean isDead(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof java.net.ConnectException || t instanceof java.net.UnknownHostException
                    || t instanceof java.nio.channels.UnresolvedAddressException
                    || t instanceof java.net.http.HttpConnectTimeoutException) {
                return true;
            }
        }
        return false;
    }

    private static String fileName(String url) {
        String path = URI.create(url).getPath();
        if (path == null || path.isBlank() || path.endsWith("/")) {
            return url;
        }
        return path.substring(path.lastIndexOf('/') + 1);
    }

    @Override
    public void close() {
        pool.shutdownNow();
    }
}
