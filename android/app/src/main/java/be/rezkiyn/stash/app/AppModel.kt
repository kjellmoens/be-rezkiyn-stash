package be.rezkiyn.stash.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * The state of the app: which list is open, its links, and the link that is being read.
 *
 * With a connection the lists come from the server. Without one they come from the copy on the phone
 * ({@link Store}): the links of "To read" and the favourites, with their article text. A change made without
 * a connection is kept and goes to the server at the next sync.
 */
class AppModel(app: Application) : AndroidViewModel(app) {
    val prefs = Prefs(app)
    private val api = Api(prefs)
    private val store = Store(app)

    var needsLogin by mutableStateOf(prefs.session == null)
        private set
    var view by mutableStateOf(ListView.UNREAD)
        private set
    var tag by mutableStateOf<String?>(null)
        private set
    var query by mutableStateOf("")
        private set
    var items by mutableStateOf(listOf<Item>())
        private set
    var total by mutableStateOf(0L)
        private set
    var loading by mutableStateOf(false)
        private set
    var counts by mutableStateOf(Counts())
        private set
    var tags by mutableStateOf(listOf<TagCount>())
        private set

    /** True when the last call found no connection: the lists then show the copy on the phone. */
    var offline by mutableStateOf(false)
        private set

    /** What the sync is doing ("Saving articles 12 of 200"); null when it rests. */
    var syncing by mutableStateOf<String?>(null)
        private set
    var offlineCount by mutableIntStateOf(prefs.offlineCount)
        private set

    /** Offline mode, a choice in the settings: the app does not contact the server until it is turned off. */
    var offlineMode by mutableStateOf(prefs.offlineMode)
        private set
    var settingsOpen by mutableStateOf(false)
    var lastSync by mutableStateOf(prefs.lastSync)
        private set

    /** The number of articles on the phone, and of changes that wait for the server. */
    var savedArticles by mutableIntStateOf(0)
        private set
    var waitingChanges by mutableIntStateOf(0)
        private set

    /** The link in the reader; null when the list shows. Its article text comes a moment after it opens. */
    var reading by mutableStateOf<Item?>(null)
        private set
    var readingLoaded by mutableStateOf(false)
        private set
    var fontSize by mutableIntStateOf(prefs.fontSize)
        private set

    /** A short line for the bar at the bottom ("Saved", an error); the screen clears it when shown. */
    var message by mutableStateOf<String?>(null)

    /** A link that was shared to the app before the login: saved right after it. */
    private var pendingUrl: String? = null
    private var generation = 0
    private var syncJob: Job? = null

    init {
        if (!needsLogin) reload()
    }

    private suspend fun <T> disk(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    /**
     * Runs a call to the server. A refused session leads back to the login, another refusal to a message. No
     * connection runs {@code noConnection}, which answers from the copy on the phone.
     */
    private fun run(
        block: suspend () -> Unit, noConnection: (suspend () -> Unit)? = null, after: () -> Unit = {}, always: Boolean = false,
    ) {
        viewModelScope.launch {
            try {
                if (offlineMode && !always) {
                    // Offline mode: the server is not asked; the copy on the phone answers.
                    offline = true
                    if (noConnection != null) noConnection() else message = "Offline mode is on"
                    return@launch
                }
                var tries = 0
                while (true) {
                    try {
                        block()
                        offline = false
                    } catch (e: ApiException) {
                        if (e.status == 401 && tries++ == 0 && !needsLogin && loginAgain()) continue
                        if (e.status == 401) {
                            if (needsLogin) message = "Stash refused the name or the password"
                            prefs.session = null
                            needsLogin = true
                        } else {
                            message = e.message
                        }
                    } catch (e: Exception) {
                        offline = true
                        if (noConnection != null) noConnection() else message = "No connection to your Stash"
                    }
                    break
                }
            } finally {
                after()
            }
        }
    }

    /** A session that the server no longer knows: logs in again with the saved password. False when that does not work. */
    private suspend fun loginAgain(): Boolean {
        if (prefs.token != null) return false
        val password = prefs.password ?: return false
        return try {
            prefs.session = api.login(prefs.user, password)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Checks the API token with a call that needs a login, and gives the empty session that goes with a token. */
    private suspend fun enter(user: String, password: String, token: String): String {
        prefs.token = token
        if (prefs.token != null) {
            api.counts()
            return ""
        }
        return if (password.isEmpty() && !api.loginNeeded()) "" else api.login(user.trim(), password)
    }

    fun login(server: String, user: String, password: String, token: String = "") {
        prefs.server = server
        loading = true
        run({
            prefs.session = enter(user, password, token)
            prefs.user = user
            prefs.password = password.ifEmpty { null }
            needsLogin = false
            reload()
            pendingUrl?.let { pendingUrl = null; save(it) }
        }, noConnection = { message = "No connection to ${prefs.server}" }, after = { if (needsLogin) loading = false }, always = true)
    }

    /**
     * The settings screen: tries the address, the name and the password, and keeps them when the server accepts them.
     * When it does not, the old ones stay. Another address or name empties the copy on the phone: it belongs to the old one.
     */
    fun saveConnection(server: String, user: String, password: String, token: String) {
        val oldToken = prefs.token
        val oldServer = prefs.server
        val oldUser = prefs.user
        val oldSession = prefs.session
        loading = true
        viewModelScope.launch {
            try {
                // The sync stops first: a call of it during the test would be refused and would show the login screen.
                syncJob?.cancelAndJoin()
                prefs.server = server
                prefs.session = enter(user, password, token)
                prefs.user = user
                prefs.password = password.ifEmpty { null }
                needsLogin = false
                if (prefs.server != oldServer || prefs.user != oldUser) {
                    disk { store.clear() }
                    prefs.lastSync = 0
                    lastSync = 0
                    show(ListView.UNREAD)
                } else {
                    reload(byHand = true)
                }
                message = "Saved. Logged in at ${prefs.server}"
            } catch (e: Exception) {
                prefs.server = oldServer
                prefs.user = oldUser
                prefs.session = oldSession
                prefs.token = oldToken
                loading = false
                message = when {
                    e is ApiException && e.status == 401 -> "Not saved: Stash refused the name, the password or the API key"
                    e is ApiException -> "Not saved: ${e.message}"
                    else -> "Not saved: no connection to ${server.trim()}"
                }
            }
        }
    }

    /** Turns offline mode on or off. Off: the changes that waited go to the server at once. */
    fun changeOfflineMode(on: Boolean) {
        prefs.offlineMode = on
        offlineMode = on
        if (on) syncJob?.cancel()
        message = if (on) "Offline mode: the app uses the links that are on the phone" else "Online again"
        reload(byHand = !on)
    }

    fun logout() {
        syncJob?.cancel()
        settingsOpen = false
        prefs.password = null
        run({ if (prefs.token == null) api.logout() }, noConnection = {}, after = {
            prefs.token = null
            prefs.session = null
            prefs.lastSync = 0
            lastSync = 0
            viewModelScope.launch { disk { store.clear() } }
            items = emptyList()
            reading = null
            offline = false
            needsLogin = true
        })
    }

    fun show(view: ListView, tag: String? = null) {
        this.view = view
        this.tag = tag
        reload()
    }

    fun search(query: String) {
        this.query = query
        reload()
    }

    /** Reads the open list from its start, and the numbers and tags of the menu. {@code byHand}: the user asked for it. */
    fun reload(byHand: Boolean = false) {
        val g = ++generation
        loading = true
        run({
            val page = api.items(view, tag, query, 0)
            if (g == generation) {
                items = page.items
                total = page.total
            }
            counts = api.counts()
            tags = api.tags()
            // The copy on the phone follows: at once after a pull, else when it is older than a quarter of an hour.
            if (byHand || System.currentTimeMillis() - prefs.lastSync > 15 * 60_000) sync()
        }, noConnection = { if (g == generation) showCopy() }, after = { if (g == generation) loading = false })
    }

    /** Fills the open list, the numbers and the tags from the copy on the phone. */
    private suspend fun showCopy() {
        val all = disk { store.items() }
        val shown = all.filter { belongs(it, view, tag, query) }
        items = shown
        total = shown.size.toLong()
        counts = Counts(
            unread = all.count { belongs(it, ListView.UNREAD, null, "") }.toLong(),
            archive = all.count { belongs(it, ListView.ARCHIVE, null, "") }.toLong(),
            favorites = all.count { it.favorite }.toLong(),
            dead = all.count { it.fetchState == "dead" }.toLong(),
        )
        tags = all.flatMap { it.tags }.groupingBy { it }.eachCount().map { TagCount(it.key, it.value.toLong()) }.sortedBy { it.tag }
        refreshNumbers()
    }

    private suspend fun refreshNumbers() {
        savedArticles = disk { store.idsWithContent().size }
        waitingChanges = disk { store.ops().size }
    }

    /** Reads the next page when the end of the list comes in sight. The copy on the phone has no pages. */
    fun loadMore() {
        if (loading || offline || items.size >= total) return
        val g = generation
        loading = true
        run({
            val page = api.items(view, tag, query, items.size)
            if (g == generation) {
                val have = items.map { it.id }.toSet()
                items = items + page.items.filter { it.id !in have }
                total = if (page.items.isEmpty()) items.size.toLong() else page.total
            }
        }, noConnection = {}, after = { if (g == generation) loading = false })
    }

    // --- the copy on the phone -------------------------------------------------------------------

    /**
     * Brings the server and the copy on the phone in line: first the changes that waited go to the server, then
     * the phone gets the newest links of "To read" and the favourites, and the article text of those it misses.
     */
    fun sync() {
        if (syncJob?.isActive == true || needsLogin || offlineMode) return
        syncJob = viewModelScope.launch {
            try {
                sendWaitingChanges()
                if (offlineCount > 0) {
                    syncing = "Getting the list"
                    val wanted = LinkedHashMap<Long, Item>()
                    // "All links" also takes the archive; dead links have no article text and stay out.
                    val views = if (offlineCount >= ALL_LINKS) listOf(ListView.UNREAD, ListView.FAVORITES, ListView.ARCHIVE)
                        else listOf(ListView.UNREAD, ListView.FAVORITES)
                    for (v in views) {
                        syncing = "Getting the list: ${wanted.size} links"
                        var offset = 0
                        while (offset < offlineCount) {
                            val page = api.items(v, null, "", offset, minOf(200, offlineCount - offset))
                            page.items.forEach { wanted.putIfAbsent(it.id, it) }
                            offset += page.items.size
                            if (page.items.isEmpty() || offset >= page.total) break
                        }
                    }
                    disk { store.replaceAll(wanted.values.toList()) }
                    val have = disk { store.idsWithContent() }
                    val missing = wanted.values.filter { it.id !in have && it.fetchState == "ok" }
                    missing.forEachIndexed { n, item ->
                        syncing = "Saving articles ${n + 1} of ${missing.size}"
                        try {
                            val full = api.item(item.id)
                            disk { store.update(full, full.content) }
                        } catch (e: ApiException) {
                            if (e.status == 401) throw e   // a link that is gone in the meantime is skipped
                        }
                    }
                } else {
                    disk { store.replaceAll(emptyList()) }
                }
                prefs.lastSync = System.currentTimeMillis()
                lastSync = prefs.lastSync
                offline = false
            } catch (e: ApiException) {
                // A refused session: log in again with the saved password; the next sync then goes on.
                if (e.status == 401 && !loginAgain()) {
                    prefs.session = null
                    needsLogin = true
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                offline = true   // the rest follows at the next sync
            } finally {
                syncing = null
                refreshNumbers()
            }
        }
    }

    /** Sends the changes that were made without a connection, the oldest first. A change the server refuses is dropped. */
    private suspend fun sendWaitingChanges() {
        val ops = disk { store.ops() }
        ops.forEachIndexed { n, op ->
            syncing = "Sending changes ${n + 1} of ${ops.size}"
            try {
                when (op.kind) {
                    "change" -> api.change(op.itemId, JSONObject(op.body))
                    "delete" -> api.delete(op.itemId)
                    "save" -> api.save(op.body)
                }
            } catch (e: ApiException) {
                if (e.status == 401) throw e   // 404 and 400: the link is gone or the address is refused; nothing to send
            }
            disk { store.removeOp(op.seq) }
        }
    }

    fun changeOfflineCount(count: Int) {
        prefs.offlineCount = count
        offlineCount = count
        message = when {
            count == 0 -> "The phone keeps no links for offline reading"
            count >= ALL_LINKS -> "The phone downloads all your articles. The first time takes a while."
            else -> "The phone keeps the $count newest links of To read, and your favourites"
        }
        sync()
    }

    // --- one link --------------------------------------------------------------------------------

    fun open(item: Item) {
        reading = item
        readingLoaded = false
        viewModelScope.launch {
            // The copy on the phone shows at once; the server's version replaces it when it comes.
            val copy = disk { store.item(item.id) }
            if (copy != null && copy.content.isNotBlank() && reading?.id == item.id) reading = copy
            run({
                val full = api.item(item.id)
                if (reading?.id == item.id) reading = full
                disk { store.update(full, full.content) }
            }, noConnection = {}, after = { if (reading?.id == item.id) readingLoaded = true })
        }
    }

    fun close() {
        reading = null
    }

    /** A favourite is a link to remember: it stays in Favourites after it is read and archived, and stays on the phone. */
    fun setFavorite(item: Item, on: Boolean) = change(item, JSONObject().put("favorite", on)) {
        message = if (on) "Added to your favourites" else "Removed from your favourites"
    }

    fun setArchived(item: Item, on: Boolean) = change(item, JSONObject().put("status", if (on) "archived" else "unread")) {
        message = if (on) "Moved to the archive" else "Moved to To read"
    }

    fun setTags(item: Item, tags: List<String>) = change(item, JSONObject().put("tags", JSONArray(tags)))

    private fun change(item: Item, change: JSONObject, done: () -> Unit = {}) {
        run({
            val changed = api.change(item.id, change)
            disk { store.update(changed) }
            showChanged(item, changed)
            done()
            counts = api.counts()
            tags = api.tags()
        }, noConnection = {
            // No connection: the change is made in the copy on the phone and waits for the server.
            val changed = applyChange(item, change)
            disk { store.update(changed); store.addOp("change", item.id, change.toString()) }
            showChanged(item, changed)
            done()
            refreshNumbers()
        })
    }

    /** Shows a changed link in the reader and the list; a link that no longer belongs in the open list leaves it. */
    private fun showChanged(item: Item, changed: Item) {
        if (reading?.id == item.id) reading = changed.copy(content = reading!!.content)
        val before = items.size
        items = if (belongs(changed, view, tag, "")) items.map { if (it.id == item.id) changed else it } else items.filter { it.id != item.id }
        total -= before - items.size
    }

    fun delete(item: Item) {
        val gone: suspend () -> Unit = {
            disk { store.remove(item.id) }
            if (reading?.id == item.id) reading = null
            val before = items.size
            items = items.filter { it.id != item.id }
            total -= before - items.size
            message = "Deleted"
        }
        run({
            api.delete(item.id)
            gone()
            counts = api.counts()
        }, noConnection = {
            disk { store.addOp("delete", item.id, "") }
            gone()
            refreshNumbers()
        })
    }

    /** Saves a link that another app shared, or that the user typed in after a tap on the plus button. */
    fun save(url: String) {
        if (needsLogin) {
            pendingUrl = url
            message = "Log in to save the link"
            return
        }
        run({
            val saved = api.save(url)
            message = "Saved: ${saved.heading}"
            if (view == ListView.UNREAD && tag == null && query.isBlank()) reload()
        }, noConnection = {
            disk { store.addOp("save", 0, url) }
            message = "No connection: Stash gets this link at the next sync"
            refreshNumbers()
        })
    }

    companion object {
        /** The choice "All links" of the settings: every link of To read, the favourites and the archive. */
        const val ALL_LINKS = 1_000_000
    }

    fun changeFontSize(step: Int) {
        prefs.fontSize = fontSize + step
        fontSize = prefs.fontSize
    }
}
