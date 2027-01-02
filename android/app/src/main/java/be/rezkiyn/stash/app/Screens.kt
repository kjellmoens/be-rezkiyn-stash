package be.rezkiyn.stash.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val Green = Color(0xFF1F6F5C)
private val GreenOnDark = Color(0xFF6FC7B2)
private val Gold = Color(0xFFC9972B)

@Composable
fun StashApp(model: AppModel) {
    val dark = isSystemInDarkTheme()
    MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = GreenOnDark) else lightColorScheme(primary = Green)) {
        val snackbar = remember { SnackbarHostState() }
        val message = model.message
        LaunchedEffect(message) {
            if (message != null) {
                model.message = null
                snackbar.showSnackbar(message)
            }
        }
        Surface(Modifier.fillMaxSize()) {
            val reading = model.reading
            when {
                model.needsLogin -> LoginScreen(model, snackbar)
                model.settingsOpen -> SettingsScreen(model, snackbar)
                reading != null -> ReaderScreen(model, reading, dark, snackbar)
                else -> ListScreen(model, snackbar)
            }
        }
    }
}

// --- login ---------------------------------------------------------------------------------------

@Composable
private fun LoginScreen(model: AppModel, snackbar: SnackbarHostState) {
    var server by rememberSaveable { mutableStateOf(model.prefs.server) }
    var user by rememberSaveable { mutableStateOf(model.prefs.user) }
    var password by rememberSaveable { mutableStateOf("") }
    var token by rememberSaveable { mutableStateOf("") }
    val go = { model.login(server, user, password, token) }
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(32.dp),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Stash", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Text("Your links to read later", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(28.dp))
            OutlinedTextField(
                server, { server = it }, label = { Text("Address of your Stash") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                user, { user = it }, label = { Text("Name") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                password, { password = it }, label = { Text("Password") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { go() }),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                token, { token = it }, label = { Text("Or: API key") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { go() }),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(20.dp))
            Button(onClick = go, enabled = !model.loading, modifier = Modifier.fillMaxWidth()) {
                Text(if (model.loading) "Logging in…" else "Log in")
            }
        }
    }
}

// --- the list ------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListScreen(model: AppModel, snackbar: SnackbarHostState) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var searching by rememberSaveable { mutableStateOf(model.query.isNotBlank()) }
    var menu by remember { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()

    // A new list starts at its top.
    LaunchedEffect(model.view, model.tag, model.query) { listState.scrollToItem(0) }
    BackHandler(enabled = drawer.isOpen || searching || model.tag != null || model.view != ListView.UNREAD) {
        when {
            drawer.isOpen -> scope.launch { drawer.close() }
            searching -> { searching = false; if (model.query.isNotBlank()) model.search("") }
            else -> model.show(ListView.UNREAD)
        }
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = { Menu(model) { scope.launch { drawer.close() } } },
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            floatingActionButton = {
                FloatingActionButton(onClick = { adding = true }, containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary) { Icon(Icons.Filled.Add, "Add a link") }
            },
            topBar = {
                Column {
                    TopAppBar(
                        title = {
                            Column {
                                Text(model.tag ?: model.view.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    (if (model.tag != null) "Tag · " else "") + "${model.total} links" + (if (model.offline || model.offlineMode) " · on the phone" else ""),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        navigationIcon = {
                            IconButton(onClick = { scope.launch { drawer.open() } }) { Icon(Icons.Filled.Menu, "Lists and tags") }
                        },
                        actions = {
                            IconButton(onClick = { searching = !searching; if (!searching && model.query.isNotBlank()) model.search("") }) {
                                Icon(if (searching) Icons.Filled.Close else Icons.Filled.Search, if (searching) "Close the search" else "Search")
                            }
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem({ Text("Refresh") }, { menu = false; model.reload(byHand = true) })
                                DropdownMenuItem({ Text(if (model.offlineMode) "Go online" else "Work offline") },
                                    { menu = false; model.changeOfflineMode(!model.offlineMode) })
                                DropdownMenuItem({ Text("Settings") }, { menu = false; model.settingsOpen = true })
                                DropdownMenuItem({ Text("Log out") }, { menu = false; model.logout() })
                            }
                        },
                    )
                    if (searching) SearchField(model)
                    if (model.loading) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.height(4.dp))
                    val status = model.syncing ?: when {
                        model.offlineMode -> "Offline mode: these are the links that are on the phone."
                        model.offline -> "No connection: these are the links that are on the phone."
                        else -> null
                    }
                    if (status != null) {
                        Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                            Text(status, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer)
                        }
                    }
                }
            },
        ) { pad ->
            PullToRefreshBox(isRefreshing = false, onRefresh = { model.reload(byHand = true) }, modifier = Modifier.fillMaxSize().padding(pad)) {
                if (model.items.isEmpty() && !model.loading) {
                    // In a list, so that pulling down to refresh also works on the empty screen.
                    LazyColumn(Modifier.fillMaxSize()) {
                        item {
                            Text(
                                if (model.offline && model.view in listOf(ListView.ARCHIVE, ListView.DEAD, ListView.ALL))
                                    "No connection. The phone keeps the links of To read and your favourites."
                                else if (model.query.isNotBlank()) "No link matches “${model.query}”." else "There are no links here.",
                                Modifier.fillMaxWidth().padding(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 88.dp)) {
                        itemsIndexed(model.items, key = { _, it -> it.id }) { index, item ->
                            if (index >= model.items.size - 5) LaunchedEffect(model.items.size) { model.loadMore() }
                            ItemRow(item, model)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        }
                    }
                }
            }
        }
    }
    if (adding) AddLinkDialog(onSave = { adding = false; model.save(it) }, onCancel = { adding = false })
}

/** Asks for the address of a page to save. The server checks the address and adds https:// when it is missing. */
@Composable
private fun AddLinkDialog(onSave: (String) -> Unit, onCancel: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val url = addressIn(text)
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Add a link") },
        text = {
            OutlinedTextField(
                text, { text = it }, label = { Text("Address of the page") }, placeholder = { Text("https://…") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (url != null) onSave(url) }),
            )
        },
        confirmButton = { TextButton(enabled = url != null, onClick = { url?.let(onSave) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** How many links the phone keeps, and what it holds now. */
/** The settings: where the Stash is and who logs in, offline mode, and what the phone keeps. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(model: AppModel, snackbar: SnackbarHostState) {
    var server by rememberSaveable { mutableStateOf(model.prefs.server) }
    var user by rememberSaveable { mutableStateOf(model.prefs.user) }
    var password by rememberSaveable { mutableStateOf(model.prefs.password ?: "") }
    var token by rememberSaveable { mutableStateOf(model.prefs.token ?: "") }
    BackHandler { model.settingsOpen = false }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = { model.settingsOpen = false }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp)) {
            SettingsTitle("Your Stash")
            OutlinedTextField(
                server, { server = it }, label = { Text("Address (URL)") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                user, { user = it }, label = { Text("Login name") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                password, { password = it }, label = { Text("Password") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                token, { token = it }, label = { Text("API key (instead of the password)") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Hint("Fill in the password or the API key; with an API key the app does not use the password. You find the API key in Stash on the web under Tools, Account. " +
                "The phone keeps both locked. Another address or name empties the links on the phone.")
            Spacer(Modifier.height(10.dp))
            Button(onClick = { model.saveConnection(server, user, password, token) }, enabled = !model.loading, modifier = Modifier.fillMaxWidth()) {
                Text(if (model.loading) "Testing…" else "Save and test")
            }

            SettingsTitle("Offline mode")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Work offline")
                    Hint("The app does not contact your Stash. You read the links that are on the phone, and your changes wait until you turn this off.")
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = model.offlineMode, onCheckedChange = { model.changeOfflineMode(it) })
            }

            SettingsTitle("Links on the phone")
            Hint("The phone keeps the newest links of To read and your favourites, with their article text. Pictures need a connection. " +
                "All articles downloads every link once; with many links the first time takes long and uses storage, and it goes on where it stopped.")
            listOf(0 to "Keep nothing", 50 to "50 links", 200 to "200 links", 500 to "500 links", 2000 to "2000 links",
                AppModel.ALL_LINKS to "All articles, also the archive").forEach { (count, label) ->
                Row(Modifier.fillMaxWidth().clickable { model.changeOfflineCount(count) }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = model.offlineCount == count, onClick = null)
                    Spacer(Modifier.width(12.dp))
                    Text(label)
                }
            }
            Hint(
                "On the phone now: ${model.savedArticles} articles. " +
                    (if (model.waitingChanges > 0) "${model.waitingChanges} changes wait for the server. " else "") +
                    (if (model.lastSync > 0) "Last sync: ${dateTime(model.lastSync)}." else "Not synced yet.")
            )
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = { model.sync() }, enabled = model.syncing == null && !model.offlineMode, modifier = Modifier.fillMaxWidth()) {
                Text(model.syncing ?: if (model.offlineMode) "Sync is off in offline mode" else "Sync now")
            }

            SettingsTitle("Account")
            OutlinedButton(onClick = { model.logout() }, modifier = Modifier.fillMaxWidth()) { Text("Log out and forget the password") }
            Spacer(Modifier.height(16.dp))
            Hint("Stash for Android ${BuildConfig.VERSION_NAME}")
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingsTitle(text: String) {
    Spacer(Modifier.height(22.dp))
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun dateTime(millis: Long): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

@Composable
private fun SearchField(model: AppModel) {
    var text by rememberSaveable { mutableStateOf(model.query) }
    OutlinedTextField(
        text, { text = it }, placeholder = { Text("Search in titles, tags and text") }, singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { model.search(text) }),
        trailingIcon = { TextButton(onClick = { model.search(text) }) { Text("Search") } },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

@Composable
private fun Menu(model: AppModel, close: () -> Unit) {
    ModalDrawerSheet {
        LazyColumn(contentPadding = PaddingValues(12.dp)) {
            item { Text("Stash", Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
            items(ListView.entries) { v ->
                val count = when (v) {
                    ListView.UNREAD -> model.counts.unread
                    ListView.FAVORITES -> model.counts.favorites
                    ListView.ARCHIVE -> model.counts.archive
                    ListView.DEAD -> model.counts.dead
                    ListView.ALL -> null
                }
                NavigationDrawerItem(
                    label = { Text(v.label) }, badge = { if (count != null) Text("$count") },
                    selected = model.tag == null && model.view == v,
                    onClick = { model.show(v); close() },
                )
            }
            item {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("Tags", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // The largest tags first: with seventy tags the ones that matter should not need scrolling.
            items(model.tags.sortedByDescending { it.count }, key = { it.tag }) { t ->
                NavigationDrawerItem(
                    label = { Text(t.tag, maxLines = 1, overflow = TextOverflow.Ellipsis) }, badge = { Text("${t.count}") },
                    selected = model.tag == t.tag,
                    onClick = { model.show(ListView.ALL, t.tag); close() },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemRow(item: Item, model: AppModel) {
    Column(Modifier.fillMaxWidth().clickable { model.open(item) }.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Text(item.heading, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            IconButton(onClick = { model.setFavorite(item, !item.favorite) }) {
                Icon(Icons.Filled.Star, if (item.favorite) "Remove from the favourites" else "Add to the favourites",
                    tint = if (item.favorite) Gold else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f))
            }
        }
        Text(
            listOf(item.site, if (item.minutes > 0) "${item.minutes} min" else "", date(item.addedAt),
                when (item.fetchState) { "dead" -> "dead link"; "failed" -> "no article text"; "pending" -> "downloading"; else -> "" })
                .filter { it.isNotBlank() }.joinToString(" · "),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
        if (item.excerpt.isNotBlank()) {
            Text(item.excerpt, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 2,
                overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (item.tags.isNotEmpty()) {
            FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item.tags.forEach { TagChip(it) { model.show(ListView.ALL, it) } }
            }
        }
    }
}

@Composable
private fun TagChip(tag: String, onClick: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small, modifier = Modifier.clickable(onClick = onClick)) {
        Text(tag, Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

private val DATE = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

private fun date(epochSeconds: Long): String =
    if (epochSeconds <= 0) "" else Instant.ofEpochSecond(epochSeconds).atZone(ZoneId.systemDefault()).toLocalDate().format(DATE)

// --- the reader ----------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ReaderScreen(model: AppModel, item: Item, dark: Boolean, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var editTags by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    BackHandler { model.close() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(item.site, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { model.close() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to the list") } },
                actions = {
                    IconButton(onClick = { model.setFavorite(item, !item.favorite) }) {
                        Icon(Icons.Filled.Star, if (item.favorite) "Remove from the favourites" else "Add to the favourites",
                            tint = if (item.favorite) Gold else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
                    }
                    TextButton(onClick = { model.setArchived(item, !item.archived) }) { Text(if (item.archived) "To read" else "Archive") }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Open the original page") }, { menu = false; openInBrowser(context, item.url) })
                        DropdownMenuItem({ Text("Share the link") }, { menu = false; share(context, item) })
                        DropdownMenuItem({ Text("Change the tags") }, { menu = false; editTags = true })
                        DropdownMenuItem({ Text("Larger text") }, { model.changeFontSize(2) })
                        DropdownMenuItem({ Text("Smaller text") }, { model.changeFontSize(-2) })
                        DropdownMenuItem({ Text("Delete the link") }, { menu = false; confirmDelete = true })
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (item.tags.isNotEmpty()) {
                FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item.tags.forEach { tag -> TagChip(tag) { model.close(); model.show(ListView.ALL, tag) } }
                }
            }
            when {
                item.content.isNotBlank() -> Article(item, dark, model.fontSize, model.offline)
                !model.readingLoaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else -> Column(Modifier.fillMaxSize().padding(24.dp)) {
                    Text(item.heading, style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        when {
                            model.offline -> "No connection, and the text of this link is not on the phone."
                            else -> when (item.fetchState) {
                            "pending" -> "Stash is still downloading this page."
                            "dead" -> "This page is gone, or its site cannot be reached."
                            else -> "Stash has no article text for this link."
                            }
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (item.excerpt.isNotBlank()) Text(item.excerpt, Modifier.padding(top = 12.dp))
                    Spacer(Modifier.height(20.dp))
                    OutlinedButton(onClick = { openInBrowser(context, item.url) }) { Text("Open the original page") }
                }
            }
        }
    }

    if (editTags) {
        var text by remember { mutableStateOf(item.tags.joinToString(", ")) }
        AlertDialog(
            onDismissRequest = { editTags = false },
            title = { Text("Tags") },
            text = { OutlinedTextField(text, { text = it }, label = { Text("Separated by commas") }) },
            confirmButton = {
                TextButton(onClick = { editTags = false; model.setTags(item, text.split(",").map { it.trim() }.filter { it.isNotEmpty() }) }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editTags = false }) { Text("Cancel") } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this link?") },
            text = { Text("Stash removes the link and its article text. This cannot be undone.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; model.delete(item) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

/** The article in a web view without JavaScript; a tap on a link opens the browser. */
@Composable
private fun Article(item: Item, dark: Boolean, fontSize: Int, offline: Boolean) {
    val html = remember(item.id, item.content, item.title, dark, fontSize) { readerHtml(item, dark, fontSize) }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = false
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        openInBrowser(context, request.url.toString())
                        return true
                    }
                }
            }
        },
        update = { web ->
            // Without a connection the pictures that the web view saw before still show.
            web.settings.cacheMode = if (offline) WebSettings.LOAD_CACHE_ELSE_NETWORK else WebSettings.LOAD_DEFAULT
            if (web.tag != html) {
                web.tag = html
                web.loadDataWithBaseURL(item.url, html, "text/html", "UTF-8", null)
            }
        },
    )
}

private fun openInBrowser(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
        // no app on the phone opens this address: nothing to do
    }
}

private fun share(context: Context, item: Item) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, item.url).putExtra(Intent.EXTRA_SUBJECT, item.heading)
    context.startActivity(Intent.createChooser(send, null))
}
