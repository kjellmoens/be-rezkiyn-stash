package be.rezkiyn.stash.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    @Test
    fun readsAPageOfLinks() {
        val page = parsePage(JSONObject("""
            {"total": 41, "items": [
              {"id": 7, "url": "https://example.org/bees", "title": "How bees find their way", "excerpt": "About bees",
               "site": "example.org", "author": "", "image": "", "wordCount": 700, "status": "archived", "favorite": true,
               "addedAt": 1600000000, "fetchState": "ok", "fetchError": "", "tags": ["geek", "traveller"]},
              {"id": 8, "url": "https://example.org/x.pdf", "title": "", "status": "unread", "tags": []}]}"""))
        assertEquals(41, page.total)
        val bees = page.items[0]
        assertEquals(7, bees.id)
        assertTrue(bees.archived)
        assertTrue(bees.favorite)
        assertEquals(listOf("geek", "traveller"), bees.tags)
        assertEquals(3, bees.minutes)
        assertEquals("https://example.org/x.pdf", page.items[1].heading)
        assertFalse(page.items[1].archived)
        assertEquals(0, page.items[1].minutes)
    }

    @Test
    fun findsTheLinkInASharedText() {
        assertEquals("https://example.org/a?b=1", firstUrl("Read this: https://example.org/a?b=1."))
        assertEquals("http://example.org/", firstUrl("http://example.org/"))
        assertNull(firstUrl("no link here"))
        assertNull(firstUrl(null))
    }

    @Test
    fun findsTheAddressInWhatTheUserTyped() {
        assertEquals("https://example.org/a", addressIn("  Look: https://example.org/a "))
        assertEquals("example.org/a", addressIn(" example.org/a "))
        assertNull(addressIn("two words"))
        assertNull(addressIn("   "))
    }

    @Test
    fun readsTheSessionOfTheLogin() {
        assertEquals("abc-123", sessionIn(listOf("other=1; Path=/", "stash_session=abc-123; Path=/; Max-Age=31536000; HttpOnly")))
        assertNull(sessionIn(listOf("other=1")))
        assertNull(sessionIn(null))
    }

    @Test
    fun buildsTheReaderPage() {
        val item = Item(1, "https://example.org/a", "Bees <3 & more", "", "example.org", 460, false, false, 0, "ok",
            emptyList(), "<p>The article</p>")
        val html = readerHtml(item, dark = true, fontSize = 20)
        assertTrue(html.contains("<h1>Bees &lt;3 &amp; more</h1>"))
        assertTrue(html.contains("example.org · 2 min"))
        assertTrue(html.contains("<p>The article</p>"))
        assertTrue(html.contains("20px"))
    }

    @Test
    fun keepsALinkForTheCopyOnThePhone() {
        val item = Item(7, "https://example.org/bees", "How bees find their way", "About bees", "example.org", 700,
            archived = false, favorite = true, addedAt = 1600000000, fetchState = "ok", tags = listOf("geek", "nature"), content = "<p>x</p>")
        assertEquals(item.copy(content = ""), parseItem(itemJson(item)))
    }

    @Test
    fun choosesTheLinksOfAListFromTheCopy() {
        val bees = Item(1, "https://example.org/bees", "How bees find their way", "", "example.org", 0, false, true, 0, "ok", listOf("nature"))
        val old = bees.copy(id = 2, title = "Old news", archived = true, favorite = false, tags = emptyList())
        val gone = bees.copy(id = 3, title = "Gone", fetchState = "dead", favorite = false)
        assertTrue(belongs(bees, ListView.UNREAD, null, ""))
        assertFalse(belongs(old, ListView.UNREAD, null, ""))
        assertFalse(belongs(gone, ListView.UNREAD, null, ""))
        assertTrue(belongs(old, ListView.ARCHIVE, null, ""))
        assertTrue(belongs(gone, ListView.DEAD, null, ""))
        assertTrue(belongs(bees, ListView.FAVORITES, null, ""))
        assertTrue(belongs(bees, ListView.ALL, "nature", "BEES way"))
        assertFalse(belongs(bees, ListView.ALL, "nature", "bees wasps"))
        assertFalse(belongs(old, ListView.ALL, "nature", ""))
    }

    @Test
    fun appliesAChangeThatWaitsForTheServer() {
        val bees = Item(1, "https://example.org/bees", "Bees", "", "example.org", 0, false, false, 0, "ok", listOf("nature"))
        assertTrue(applyChange(bees, JSONObject().put("favorite", true)).favorite)
        assertTrue(applyChange(bees, JSONObject().put("status", "archived")).archived)
        assertEquals(listOf("geek", "nature"), applyChange(bees, JSONObject("""{"tags": [" Nature", "geek", "geek", ""]}""")).tags)
        assertEquals(bees, applyChange(bees, JSONObject()))
    }
}
