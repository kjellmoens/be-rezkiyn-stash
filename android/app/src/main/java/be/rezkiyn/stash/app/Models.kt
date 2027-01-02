package be.rezkiyn.stash.app

import org.json.JSONArray
import org.json.JSONObject

/** One saved link, as the server gives it. {@code content} is the article as HTML; only a single link has it. */
data class Item(
    val id: Long,
    val url: String,
    val title: String,
    val excerpt: String,
    val site: String,
    val wordCount: Int,
    val archived: Boolean,
    val favorite: Boolean,
    val addedAt: Long,
    val fetchState: String,
    val tags: List<String>,
    val content: String = "",
) {
    /** The title, or the address when the link has none. */
    val heading: String get() = title.ifBlank { url }

    /** Minutes to read at 230 words a minute; 0 when the length is not known. */
    val minutes: Int get() = if (wordCount <= 0) 0 else maxOf(1, Math.round(wordCount / 230f))
}

data class Page(val items: List<Item>, val total: Long)

data class TagCount(val tag: String, val count: Long)

data class Counts(val unread: Long = 0, val archive: Long = 0, val favorites: Long = 0, val dead: Long = 0)

/** The lists of the app: the name the server knows and the name on the screen. */
enum class ListView(val key: String, val label: String) {
    UNREAD("unread", "To read"),
    FAVORITES("favorites", "Favourites"),
    ARCHIVE("archive", "Archive"),
    ALL("all", "Everything"),
    DEAD("dead", "Dead links"),
}

fun parseItem(o: JSONObject): Item = Item(
    id = o.getLong("id"),
    url = o.optString("url"),
    title = o.optString("title"),
    excerpt = o.optString("excerpt"),
    site = o.optString("site"),
    wordCount = o.optInt("wordCount"),
    archived = o.optString("status") == "archived",
    favorite = o.optBoolean("favorite"),
    addedAt = o.optLong("addedAt"),
    fetchState = o.optString("fetchState"),
    tags = o.optJSONArray("tags").strings(),
    content = o.optString("content"),
)

/** The link in the layout of the server, without the article text: what the copy on the phone keeps. */
fun itemJson(i: Item): JSONObject = JSONObject()
    .put("id", i.id).put("url", i.url).put("title", i.title).put("excerpt", i.excerpt).put("site", i.site)
    .put("wordCount", i.wordCount).put("status", if (i.archived) "archived" else "unread").put("favorite", i.favorite)
    .put("addedAt", i.addedAt).put("fetchState", i.fetchState).put("tags", JSONArray(i.tags))

/** The link after a change in the layout of a PATCH ({"favorite": true}, {"status": "archived"}, {"tags": [...]}). */
fun applyChange(i: Item, change: JSONObject): Item = i.copy(
    favorite = if (change.has("favorite")) change.getBoolean("favorite") else i.favorite,
    archived = if (change.has("status")) change.getString("status") == "archived" else i.archived,
    tags = if (change.has("tags")) change.getJSONArray("tags").strings().map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct().sorted() else i.tags,
)

/**
 * True when a link of the copy on the phone belongs in a list: the list, the tag and the search words, as the
 * server decides it. The search looks at the title, the address, the site, the summary and the tags; every word
 * must be there.
 */
fun belongs(i: Item, view: ListView, tag: String?, query: String): Boolean {
    val dead = i.fetchState == "dead"
    val inView = when (view) {
        ListView.UNREAD -> !i.archived && !dead
        ListView.ARCHIVE -> i.archived && !dead
        ListView.FAVORITES -> i.favorite
        ListView.ALL -> true
        ListView.DEAD -> dead
    }
    if (!inView || (tag != null && tag !in i.tags)) return false
    val text = listOf(i.title, i.url, i.site, i.excerpt, i.tags.joinToString(" ")).joinToString(" ").lowercase()
    return query.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.all { it in text }
}

fun parsePage(o: JSONObject): Page {
    val a = o.optJSONArray("items") ?: JSONArray()
    return Page((0 until a.length()).map { parseItem(a.getJSONObject(it)) }, o.optLong("total"))
}

fun parseTags(a: JSONArray): List<TagCount> =
    (0 until a.length()).map { a.getJSONObject(it) }.map { TagCount(it.getString("tag"), it.optLong("count")) }

fun parseCounts(o: JSONObject) = Counts(o.optLong("unread"), o.optLong("archive"), o.optLong("favorites"), o.optLong("dead"))

private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { getString(it) }

/** The first web address in a text that another app shared ("Title https://example.org/a"), or null. */
fun firstUrl(text: String?): String? =
    Regex("https?://[^\\s<>\"]+", RegexOption.IGNORE_CASE).find(text ?: "")?.value?.trimEnd('.', ',', ')', ']', '>')

/** The address in what the user typed or pasted: the link in it, else the text itself when it is one word. Null: nothing to save. */
fun addressIn(text: String): String? =
    firstUrl(text) ?: text.trim().takeIf { it.isNotEmpty() && it.none(Char::isWhitespace) }

/** The session in the Set-Cookie headers of the login answer, or null. */
fun sessionIn(setCookie: List<String>?): String? =
    setCookie?.firstNotNullOfOrNull { Regex("(?:^|;\\s*)stash_session=([^;]+)").find(it)?.groupValues?.get(1) }

fun escapeHtml(s: String): String =
    s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

/** The page the reader shows: the title, a line about the source, and the article that the server kept. */
fun readerHtml(item: Item, dark: Boolean, fontSize: Int): String {
    val text = if (dark) "#e6e3dc" else "#22201c"
    val quiet = if (dark) "#a09c92" else "#6b675f"
    val link = if (dark) "#6fc7b2" else "#1f6f5c"
    val meta = listOf(item.site, if (item.minutes > 0) "${item.minutes} min" else "").filter { it.isNotBlank() }.joinToString(" · ")
    return """
        <!DOCTYPE html><html><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <style>
          body { margin: 0; padding: 4px 18px 48px; background: transparent; color: $text;
                 font: ${fontSize}px/1.6 Georgia, 'Noto Serif', serif; overflow-wrap: break-word; }
          h1 { font-size: 1.45em; line-height: 1.25; margin: 0.6em 0 0.2em; }
          h2, h3, h4 { line-height: 1.3; }
          .meta { color: $quiet; font: 0.8em sans-serif; margin: 0 0 1.4em; }
          a { color: $link; }
          img, video, iframe { max-width: 100%; height: auto; }
          figure { margin: 1em 0; } figcaption { color: $quiet; font-size: 0.85em; }
          pre { overflow-x: auto; font-size: 0.8em; } table { display: block; overflow-x: auto; }
          blockquote { margin: 1em 0; padding-left: 1em; border-left: 3px solid $quiet; color: $quiet; }
        </style></head><body>
        <h1>${escapeHtml(item.heading)}</h1>
        <p class="meta">${escapeHtml(meta)}</p>
        ${item.content}
        </body></html>""".trimIndent()
}
