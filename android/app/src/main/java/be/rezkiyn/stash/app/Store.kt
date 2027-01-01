package be.rezkiyn.stash.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

/** A change that was made without a connection and still has to go to the server. */
data class PendingOp(val seq: Long, val kind: String, val itemId: Long, val body: String)

/**
 * The copy on the phone, for reading without a connection: the links of "To read" and the favourites with their
 * article text, and the changes that wait for the server. One SQLite file in the app's private storage.
 */
class Store(context: Context) : SQLiteOpenHelper(context, "offline.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        // json: the link as the server gives it in a list. content: the article, null until it is downloaded.
        db.execSQL("CREATE TABLE items (id INTEGER PRIMARY KEY, json TEXT NOT NULL, content TEXT)")
        // kind: change (body: the JSON of the PATCH), delete, or save (body: the address).
        db.execSQL("CREATE TABLE ops (seq INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, item_id INTEGER NOT NULL, body TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS items")
        db.execSQL("DROP TABLE IF EXISTS ops")
        onCreate(db)
    }

    /** All links of the copy, without their article text, the newest first. */
    fun items(): List<Item> {
        val out = ArrayList<Item>()
        readableDatabase.rawQuery("SELECT json FROM items", null).use { c ->
            while (c.moveToNext()) out.add(parseItem(JSONObject(c.getString(0))))
        }
        return out.sortedWith(compareByDescending<Item> { it.addedAt }.thenByDescending { it.id })
    }

    /** The ids of the links whose article text is on the phone. */
    fun idsWithContent(): Set<Long> {
        val out = HashSet<Long>()
        readableDatabase.rawQuery("SELECT id FROM items WHERE content IS NOT NULL", null).use { c ->
            while (c.moveToNext()) out.add(c.getLong(0))
        }
        return out
    }

    /** The link with its article text, or null when it is not in the copy. */
    fun item(id: Long): Item? =
        readableDatabase.rawQuery("SELECT json, content FROM items WHERE id=?", arrayOf(id.toString())).use { c ->
            if (c.moveToNext()) parseItem(JSONObject(c.getString(0))).copy(content = c.getString(1) ?: "") else null
        }

    /** Makes the copy hold exactly these links; the article text of a link that stays is kept. */
    fun replaceAll(items: List<Item>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val keep = items.map { it.id }.toSet()
            val have = HashSet<Long>()
            db.rawQuery("SELECT id FROM items", null).use { c -> while (c.moveToNext()) have.add(c.getLong(0)) }
            (have - keep).forEach { db.delete("items", "id=?", arrayOf(it.toString())) }
            items.forEach { put(db, it, null) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Stores a link that is in the copy again, with its article text when {@code content} is given. */
    fun update(item: Item, content: String? = null) {
        val db = writableDatabase
        val known = db.rawQuery("SELECT 1 FROM items WHERE id=?", arrayOf(item.id.toString())).use { it.moveToNext() }
        if (known) put(db, item, content)
    }

    private fun put(db: SQLiteDatabase, item: Item, content: String?) {
        val values = ContentValues().apply { put("json", itemJson(item).toString()) }
        if (content != null) values.put("content", content)
        if (db.update("items", values, "id=?", arrayOf(item.id.toString())) == 0) {
            values.put("id", item.id)
            db.insert("items", null, values)
        }
    }

    fun remove(id: Long) {
        writableDatabase.delete("items", "id=?", arrayOf(id.toString()))
    }

    fun addOp(kind: String, itemId: Long, body: String) {
        writableDatabase.insert("ops", null, ContentValues().apply { put("kind", kind); put("item_id", itemId); put("body", body) })
    }

    fun ops(): List<PendingOp> {
        val out = ArrayList<PendingOp>()
        readableDatabase.rawQuery("SELECT seq, kind, item_id, body FROM ops ORDER BY seq", null).use { c ->
            while (c.moveToNext()) out.add(PendingOp(c.getLong(0), c.getString(1), c.getLong(2), c.getString(3)))
        }
        return out
    }

    fun removeOp(seq: Long) {
        writableDatabase.delete("ops", "seq=?", arrayOf(seq.toString()))
    }

    /** Empties the copy: at logout, so the next user of the phone does not see these links. */
    fun clear() {
        writableDatabase.delete("items", null, null)
        writableDatabase.delete("ops", null, null)
    }
}
