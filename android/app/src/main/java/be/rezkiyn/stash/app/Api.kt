package be.rezkiyn.stash.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class ApiException(val status: Int, message: String) : Exception(message)

/** Locks a text with a key that stays in the key store of the phone, so the saved password is not readable in the app's files. */
private object Vault {
    private const val ALIAS = "stash-password"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val maker = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        maker.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
        )
        return maker.generateKey()
    }

    fun lock(text: String): String? = try {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        Base64.encodeToString(c.iv + c.doFinal(text.toByteArray()), Base64.NO_WRAP)
    } catch (e: Exception) {
        null
    }

    fun open(locked: String): String? = try {
        val bytes = Base64.decode(locked, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        String(c.doFinal(bytes, 12, bytes.size - 12))
    } catch (e: Exception) {
        null
    }
}

/** What the app remembers: the address of the server, the session and the text size. It is in the app's private storage. */
class Prefs(context: Context) {
    private val p = context.getSharedPreferences("stash", Context.MODE_PRIVATE)
    var server: String
        get() = p.getString("server", BuildConfig.DEFAULT_SERVER)!!.trimEnd('/')
        set(v) = p.edit().putString("server", v.trim().trimEnd('/')).apply()

    /** null: not logged in. Empty: the server has no password, so there is nothing to send. */
    var session: String?
        get() = p.getString("session", null)
        set(v) = p.edit().putString("session", v).apply()
    /** The name the user logged in with; empty for a Stash that asks for the password alone. */
    var user: String
        get() = p.getString("user", "")!!
        set(v) = p.edit().putString("user", v.trim()).apply()

    /** The password of the settings screen, kept locked; null: none is kept. The app uses it to log in again by itself. */
    var password: String?
        get() = p.getString("password", null)?.let { Vault.open(it) }
        set(v) {
            val locked = v?.let { Vault.lock(it) }
            if (locked == null) p.edit().remove("password").apply() else p.edit().putString("password", locked).apply()
        }

    /** The API token (API key) of the user, kept locked; null: the app logs in with the name and the password. */
    var token: String?
        get() = p.getString("token", null)?.let { Vault.open(it) }
        set(v) {
            val locked = v?.trim()?.ifEmpty { null }?.let { Vault.lock(it) }
            if (locked == null) p.edit().remove("token").apply() else p.edit().putString("token", locked).apply()
        }

    /** True: the app does not contact the server, and works with the copy on the phone. */
    var offlineMode: Boolean
        get() = p.getBoolean("offlineMode", false)
        set(v) = p.edit().putBoolean("offlineMode", v).apply()

    /** How many links of "To read" the phone keeps for reading without a connection; 0 keeps none. */
    var offlineCount: Int
        get() = p.getInt("offlineCount", 200)
        set(v) = p.edit().putInt("offlineCount", v).apply()

    /** When the copy on the phone was last made complete, in milliseconds; 0: never. */
    var lastSync: Long
        get() = p.getLong("lastSync", 0)
        set(v) = p.edit().putLong("lastSync", v).apply()
    var fontSize: Int
        get() = p.getInt("fontSize", 18)
        set(v) = p.edit().putInt("fontSize", v.coerceIn(14, 28)).apply()
}

/** The JSON API of Stash under /api (see the README of the server). */
class Api(private val prefs: Prefs) {

    private class Answer(val text: String, val setCookie: List<String>?)

    private suspend fun call(method: String, path: String, body: JSONObject? = null): Answer = withContext(Dispatchers.IO) {
        val c = URL(prefs.server + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15_000
            c.readTimeout = 60_000
            c.setRequestProperty("Accept", "application/json")
            val token = prefs.token
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            else prefs.session?.takeIf { it.isNotEmpty() }?.let { c.setRequestProperty("Cookie", "stash_session=$it") }
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val status = c.responseCode
            val text = (if (status in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (status !in 200..299) {
                val msg = try { JSONObject(text).optString("title", text) } catch (e: Exception) { text }
                throw ApiException(status, msg.take(200).ifBlank { "HTTP $status" })
            }
            Answer(text, c.headerFields["Set-Cookie"] ?: c.headerFields["set-cookie"])
        } finally {
            c.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** True when the server asks for a password. */
    suspend fun loginNeeded(): Boolean = JSONObject(call("GET", "/api/session").text).optBoolean("loginNeeded", true)

    /** Logs in and gives the session, which the server keeps for a year. */
    suspend fun login(user: String, password: String): String =
        sessionIn(call("POST", "/api/login", JSONObject().put("user", user).put("password", password)).setCookie)
            ?: throw ApiException(0, "The server gave no session")

    suspend fun logout() {
        call("POST", "/api/logout", JSONObject())
    }

    suspend fun items(view: ListView, tag: String?, query: String, offset: Int, limit: Int = PAGE): Page {
        val path = StringBuilder("/api/items?view=${view.key}&limit=$limit&offset=$offset")
        if (tag != null) path.append("&tag=").append(enc(tag))
        if (query.isNotBlank()) path.append("&q=").append(enc(query.trim()))
        return parsePage(JSONObject(call("GET", path.toString()).text))
    }

    suspend fun item(id: Long): Item = parseItem(JSONObject(call("GET", "/api/items/$id").text))
    suspend fun tags(): List<TagCount> = parseTags(JSONArray(call("GET", "/api/tags").text))
    suspend fun counts(): Counts = parseCounts(JSONObject(call("GET", "/api/counts").text))

    /** Changes a link: {@code status} (unread or archived), {@code favorite} or {@code tags}. */
    suspend fun change(id: Long, change: JSONObject): Item = parseItem(JSONObject(call("PATCH", "/api/items/$id", change).text))

    suspend fun delete(id: Long) {
        call("DELETE", "/api/items/$id")
    }

    /** Saves a link; one that is saved already moves back to "To read". */
    suspend fun save(url: String): Item = parseItem(JSONObject(call("POST", "/api/items", JSONObject().put("url", url)).text))

    companion object {
        const val PAGE = 30
    }
}
