package be.rezkiyn.stash;

import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Safelist;
import org.jsoup.select.Elements;

/** Finds the article in a web page: the title, a picture, and the main text as clean HTML. */
public final class Extractor {

    /** What the reader view needs. {@code html} is sanitised and safe to show. */
    public record Article(String title, String excerpt, String site, String author, String image,
                          String html, String text, int wordCount) {}

    private static final Pattern NOISE = Pattern.compile(
            "(^|[\\s_-])(comments?|sidebar|share|sharing|social|promo|related|newsletter|cookies?|consent|banner"
            + "|advert\\w*|ads?|popup|modal|subscribe|paywall|breadcrumbs?|footer|nav|navbar|menu|toolbar|widget)($|[\\s_-])");

    private static final Safelist SAFE = Safelist.relaxed()
            .addTags("figure", "figcaption", "hr", "time")
            .removeAttributes("img", "width", "height", "align")
            .addEnforcedAttribute("a", "rel", "noopener noreferrer nofollow")
            .addEnforcedAttribute("img", "loading", "lazy")
            .addEnforcedAttribute("img", "referrerpolicy", "no-referrer");

    private Extractor() {}

    public static Article extract(Document doc, String url) {
        String title = first(meta(doc, "meta[property=og:title]"), doc.title(), textOf(doc.selectFirst("h1")), url);
        String excerpt = first(meta(doc, "meta[property=og:description]"), meta(doc, "meta[name=description]"));
        String site = first(meta(doc, "meta[property=og:site_name]"), host(url));
        String author = first(meta(doc, "meta[name=author]"), textOf(doc.selectFirst("[rel=author], [itemprop=author]")));
        String image = absolute(url, first(meta(doc, "meta[property=og:image]"), meta(doc, "meta[name=twitter:image]")));

        Document work = doc.clone();
        work.setBaseUri(url);
        Element body = work.body();
        String html = "";
        if (body != null) {
            strip(body);
            fixLazyImages(body);
            Element best = pick(body);
            html = Jsoup.clean(best.html(), url, SAFE);
            Document cleaned = Jsoup.parseBodyFragment(html, url);
            Element h1 = cleaned.body().selectFirst("h1");
            if (h1 != null && h1.text().trim().equalsIgnoreCase(title.trim())) {
                h1.remove();
            }
            for (Element e : cleaned.body().select("p, div, span, li, a")) {
                if (!e.hasText() && e.select("img").isEmpty()) {
                    e.remove();
                }
            }
            cleaned.outputSettings().prettyPrint(false);
            html = cleaned.body().html();
        }
        String text = Jsoup.parseBodyFragment(html).text();
        int words = text.isBlank() ? 0 : text.trim().split("\\s+").length;
        if (excerpt.isBlank()) {
            excerpt = text.length() > 240 ? text.substring(0, 240).trim() + "…" : text;
        }
        if (image.isBlank()) {
            Element img = Jsoup.parseBodyFragment(html, url).selectFirst("img[src]");
            image = img == null ? "" : img.absUrl("src");
        }
        return new Article(title.trim(), excerpt.trim(), site, author, image, html, text, words);
    }

    /** Removes what is clearly not article text: scripts, menus, forms, and boxes named like "sidebar" or "share". */
    private static void strip(Element body) {
        body.select("script, style, noscript, nav, footer, aside, form, iframe, svg, button, input, select, textarea,"
                + " template, dialog, [hidden], [aria-hidden=true], [role=banner], [role=navigation],"
                + " [role=complementary], [role=contentinfo]").remove();
        int total = Math.max(1, body.text().length());
        for (Element e : body.select("*")) {
            String tag = e.normalName();
            if (tag.equals("article") || tag.equals("main") || tag.equals("body")) {
                continue;
            }
            String name = (e.className() + " " + e.id()).toLowerCase();
            // A box that holds most of the page text is the content, whatever its name says.
            if (!name.isBlank() && NOISE.matcher(name).find() && e.text().length() < total / 2) {
                e.remove();
            }
        }
    }

    private static void fixLazyImages(Element body) {
        for (Element img : body.select("img")) {
            String src = img.attr("src");
            if (src.isBlank() || src.startsWith("data:")) {
                String lazy = first(img.attr("data-src"), img.attr("data-lazy-src"), img.attr("data-original"));
                if (lazy.isBlank()) {
                    img.remove();
                } else {
                    img.attr("src", lazy);
                }
            }
        }
    }

    /** Scores the boxes that hold paragraphs and returns the one that looks most like the article. */
    private static Element pick(Element body) {
        Map<Element, Double> scores = new HashMap<>();
        for (Element p : body.select("p, pre, blockquote")) {
            String t = p.text();
            if (t.length() < 25 || p.parent() == null) {
                continue;
            }
            double s = 1 + t.chars().filter(ch -> ch == ',').count() + Math.min(t.length() / 100.0, 3);
            scores.merge(p.parent(), s, Double::sum);
            if (p.parent().parent() != null) {
                scores.merge(p.parent().parent(), s / 2, Double::sum);
            }
        }
        Element best = null;
        double bestScore = 0;
        for (Map.Entry<Element, Double> e : scores.entrySet()) {
            double s = e.getValue() * (1 - linkDensity(e.getKey()));
            if (s > bestScore) {
                bestScore = s;
                best = e.getKey();
            }
        }
        if (best == null) {
            Elements marked = body.select("article, main, [role=main]");
            return marked.isEmpty() ? body : marked.first();
        }
        // Climb while the parent holds clearly more paragraph text: the article is then split over several boxes.
        while (best.parent() != null && best != body && best.parent() != body.parent()) {
            Element parent = best.parent();
            if (paragraphLength(parent) > paragraphLength(best) * 1.3 && linkDensity(parent) < 0.35) {
                best = parent;
            } else {
                break;
            }
        }
        return best;
    }

    private static int paragraphLength(Element e) {
        int n = 0;
        for (Element p : e.select("p")) {
            n += p.text().length();
        }
        return n;
    }

    private static double linkDensity(Element e) {
        int total = e.text().length();
        if (total == 0) {
            return 0;
        }
        int links = 0;
        for (Element a : e.select("a")) {
            links += a.text().length();
        }
        return Math.min(1.0, (double) links / total);
    }

    private static String meta(Document doc, String selector) {
        Element e = doc.selectFirst(selector);
        return e == null ? "" : e.attr("content").trim();
    }

    private static String textOf(Element e) {
        return e == null ? "" : e.text().trim();
    }

    private static String first(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return "";
    }

    private static String absolute(String base, String link) {
        if (link.isBlank()) {
            return "";
        }
        try {
            String abs = URI.create(base).resolve(link.trim()).toString();
            return abs.startsWith("http://") || abs.startsWith("https://") ? abs : "";
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    static String host(String url) {
        try {
            String h = URI.create(url).getHost();
            return h == null ? "" : h.replaceFirst("^www\\.", "");
        } catch (IllegalArgumentException e) {
            return "";
        }
    }
}
