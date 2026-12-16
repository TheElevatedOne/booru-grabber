package io.github.theelevatedone.boorugrabber.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Subject
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import coil3.compose.AsyncImage
import io.github.theelevatedone.boorugrabber.App
import io.github.theelevatedone.boorugrabber.core.Dates
import io.github.theelevatedone.boorugrabber.core.Favorite
import io.github.theelevatedone.boorugrabber.core.Monitor
import io.github.theelevatedone.boorugrabber.core.formatFileSize
import io.github.theelevatedone.boorugrabber.core.splitSkipEmpty
import io.github.theelevatedone.boorugrabber.download.DownloadService
import io.github.theelevatedone.boorugrabber.download.GroupItem
import io.github.theelevatedone.boorugrabber.ui.components.SourceIcon
import io.github.theelevatedone.boorugrabber.download.ItemStatus
import io.github.theelevatedone.boorugrabber.download.SingleItem
import io.github.theelevatedone.boorugrabber.monitor.MonitorChecker
import io.github.theelevatedone.boorugrabber.ui.components.EmptyState
import io.github.theelevatedone.boorugrabber.ui.components.PrefItem
import io.github.theelevatedone.boorugrabber.ui.components.imageRequest
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.ZonedDateTime

private fun ago(d: ZonedDateTime?): String {
    if (d == null) return "never"
    val s = java.time.Duration.between(d, ZonedDateTime.now()).seconds
    return when {
        s < 0 -> "in " + ago(ZonedDateTime.now().minusSeconds(-s)).removeSuffix(" ago")
        s < 60 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 86400 -> "${s / 3600} h ago"
        s < 86400 * 30 -> "${s / 86400} d ago"
        else -> Dates.format(d.withZoneSameInstant(ZoneId.systemDefault()), "yyyy-MM-dd")
    }
}

// ---- favorites --------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FavoritesScreen(nav: NavHostController, search: SearchViewModel, modifier: Modifier, openBrowse: () -> Unit) {
    val favorites by App.profile.favorites.collectAsState()
    val context = LocalContext.current
    var order by remember { mutableStateOf(App.profile.settings.get("Favorites/order", "name")) }
    var sortMenu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Favorite?>(null) }
    var adding by remember { mutableStateOf(false) }
    val sorted = when (order) {
        "note" -> favorites.sortedByDescending { it.note }
        "lastviewed" -> favorites.sortedByDescending { it.lastViewed?.toEpochSecond() ?: 0 }
        else -> favorites.sortedBy { it.name.lowercase() }
    }
    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            TopAppBar(
                title = { Text("Favorites") },
                actions = {
                    IconButton({ adding = true }) { Icon(Icons.Default.Add, "Add") }
                    Box {
                        IconButton({ sortMenu = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sort") }
                        DropdownMenu(sortMenu, { sortMenu = false }) {
                            for ((k, l) in listOf("name" to "Name", "note" to "Note", "lastviewed" to "Last viewed")) {
                                DropdownMenuItem({ Text(l) }, { order = k; App.profile.settings.set("Favorites/order", k); sortMenu = false })
                            }
                        }
                    }
                },
            )
        },
    ) { pad ->
        if (favorites.isEmpty()) {
            EmptyState(Icons.Outlined.FavoriteBorder, "No favorites yet.\nAdd a search or a tag from the Browse menu.", Modifier.fillMaxSize().padding(pad))
            return@Scaffold
        }
        LazyVerticalGrid(
            GridCells.Adaptive(150.dp), Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(sorted, key = { it.name }) { f ->
                Card(
                    Modifier.fillMaxWidth().combinedClickable(
                        onClick = {
                            App.profile.updateFavorite(f.name) { it.copy(lastViewed = ZonedDateTime.now()) }
                            search.newTab(f.name, f.sites.ifEmpty { null }).postFilter = f.postFiltering.joinToString(" ")
                            openBrowse()
                        },
                        onLongClick = { editing = f },
                    ),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Box(Modifier.fillMaxWidth().aspectRatio(0.75f)) {
                        if (f.thumbnail.isNotEmpty()) AsyncImage(
                            imageRequest(context, f.thumbnail, App.profile.site(f.thumbnailSite)), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop
                        )
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f)), startY = 200f)))
                        Column(Modifier.align(Alignment.BottomStart).padding(8.dp)) {
                            Text(f.name.replace('_', ' '), color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("${f.note}% · ${ago(f.lastViewed)}", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
    editing?.let { f -> FavoriteDialog(f, { editing = null }) }
    if (adding) FavoriteDialog(null, { adding = false })
}

@Composable
private fun FavoriteDialog(f: Favorite?, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(f?.name ?: "") }
    var note by remember { mutableStateOf((f?.note ?: 50).toFloat()) }
    var post by remember { mutableStateOf(f?.postFiltering?.joinToString(" ") ?: "") }
    var sites by remember { mutableStateOf(f?.sites?.joinToString(" ") ?: "") }
    var confirmDelete by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (f == null) "New favorite" else "Edit favorite") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Note: ${note.toInt()}%")
                Slider(note, { note = it }, valueRange = 0f..100f, steps = 9)
                OutlinedTextField(post, { post = it }, label = { Text("Post-filters") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(sites, { sites = it }, label = { Text("Sites (empty: current)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (f != null) TextButton({ confirmDelete = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton({
                if (name.isNotBlank()) {
                    if (f != null && f.name != name) App.profile.removeFavorite(f.name)
                    App.profile.addFavorite(
                        (f ?: Favorite(name.trim())).copy(name = name.trim(), note = note.toInt(), postFiltering = splitSkipEmpty(post), sites = splitSkipEmpty(sites))
                    )
                }
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
    if (confirmDelete && f != null) io.github.theelevatedone.boorugrabber.ui.components.ConfirmDialog("Delete favorite", "Delete \"${f.name}\"?", "Delete", { confirmDelete = false }) {
        App.profile.removeFavorite(f.name)
        onDismiss()
    }
}

// ---- monitors ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun MonitorsScreen(nav: NavHostController, search: SearchViewModel, modifier: Modifier, openBrowse: () -> Unit) {
    val monitors by App.profile.monitors.collectAsState()
    val checking by MonitorChecker.checking.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var editing by remember { mutableStateOf<Monitor?>(null) }
    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            TopAppBar(
                title = { Text("Monitors") },
                actions = {
                    IconButton({ scope.launch { MonitorChecker.checkAll(context.applicationContext) } }, enabled = checking == null) {
                        Icon(Icons.Default.Refresh, "Check all")
                    }
                },
            )
        },
    ) { pad ->
        if (monitors.isEmpty()) {
            EmptyState(Icons.Outlined.NewReleases, "No monitors.\nMonitor a search from the Browse menu to be told about new images.", Modifier.fillMaxSize().padding(pad))
            return@Scaffold
        }
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            items(monitors, key = { it.id }) { m ->
                var menu by remember { mutableStateOf(false) }
                Box {
                    ListItem(
                        headlineContent = { Text(m.query.toString().ifBlank { "(latest)" }) },
                        supportingContent = {
                            Column {
                                Text(m.sites.mapNotNull { App.profile.site(it)?.name }.joinToString(", ").ifEmpty { "Selected sites" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "Checked ${ago(m.lastCheck)} · every ${intervalLabel(m.interval)}" + (if (m.lastState.isNotEmpty()) " · ${m.lastState}" else ""),
                                    style = MaterialTheme.typography.bodySmall
                                )
                                if (checking == m.id) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                            }
                        },
                        trailingContent = {
                            if (m.cumulated > 0) Text(
                                (if (m.preciseCumulated) "" else "+") + "${m.cumulated} new", color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelLarge
                            )
                        },
                        leadingContent = {
                            Icon(if (m.download) Icons.Default.Download else Icons.Outlined.NewReleases, null)
                        },
                        modifier = Modifier.combinedClickable(
                            onClick = {
                                App.profile.updateMonitor(m.id) { it.copy(cumulated = 0, preciseCumulated = true) }
                                search.newTab(m.query.toString(), m.sites.ifEmpty { null }).postFilter = m.postFilters.joinToString(" ")
                                openBrowse()
                            },
                            onLongClick = { menu = true },
                        ),
                    )
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Check now") }, { menu = false; scope.launch { MonitorChecker.checkOne(context.applicationContext, m.id) } })
                        DropdownMenuItem({ Text("Edit") }, { menu = false; editing = m })
                        DropdownMenuItem({ Text("Mark as seen") }, { menu = false; App.profile.updateMonitor(m.id) { it.copy(cumulated = 0, preciseCumulated = true) } })
                        DropdownMenuItem({ Text("Delete") }, { menu = false; App.profile.removeMonitor(m.id) })
                    }
                }
            }
        }
    }
    editing?.let { m -> MonitorDialog(m) { editing = null } }
}

fun intervalLabel(s: Int) = when {
    s % 86400 == 0 -> "${s / 86400} d"
    s % 3600 == 0 -> "${s / 3600} h"
    else -> "${s / 60} min"
}

@Composable
private fun MonitorDialog(m: Monitor, onDismiss: () -> Unit) {
    var hours by remember { mutableStateOf((m.interval / 3600.0).let { if (it == Math.floor(it)) it.toInt().toString() else it.toString() }) }
    var notify by remember { mutableStateOf(m.notify) }
    var download by remember { mutableStateOf(m.download) }
    var post by remember { mutableStateOf(m.postFilters.joinToString(" ")) }
    var filename by remember { mutableStateOf(m.filenameOverride) }
    var folder by remember { mutableStateOf(m.pathOverride) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(m.query.toString()) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(hours, { hours = it }, label = { Text("Interval (hours)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { notify = !notify }) { Checkbox(notify, { notify = it }); Text("Notify") }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { download = !download }) { Checkbox(download, { download = it }); Text("Download new images") }
                OutlinedTextField(post, { post = it }, label = { Text("Post-filters") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(filename, { filename = it }, label = { Text("Filename (empty: default)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(folder, { folder = it }, label = { Text("Subfolder (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton({
                val secs = ((hours.toDoubleOrNull() ?: 24.0) * 3600).toInt().coerceAtLeast(900)
                App.profile.updateMonitor(m.id) {
                    it.copy(interval = secs, notify = notify, download = download, postFilters = splitSkipEmpty(post), filenameOverride = filename.trim(), pathOverride = folder.trim('/'))
                }
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

// ---- downloads --------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(nav: NavHostController, modifier: Modifier) {
    val q = App.queue
    val groups by q.groups.collectAsState()
    val singles by q.singles.collectAsState()
    val running by q.running.collectAsState()
    val active by q.active.collectAsState()
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            TopAppBar(
                title = { Text("Downloads") },
                actions = {
                    if (running) IconButton({ q.pause() }) { Icon(Icons.Default.Pause, "Pause") }
                    else IconButton({ DownloadService.start(context) }, enabled = groups.any { it.status != ItemStatus.Done } || singles.any { it.status == ItemStatus.Pending }) {
                        Icon(Icons.Default.PlayArrow, "Start")
                    }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Clear finished") }, { menu = false; q.clearFinished() }, leadingIcon = { Icon(Icons.Default.DeleteSweep, null) })
                            DropdownMenuItem({ Text("Retry failed") }, {
                                menu = false
                                (groups.filter { it.status == ItemStatus.Failed }.map { it.id } + singles.filter { it.status == ItemStatus.Failed }.map { it.id }).forEach { q.retry(it) }
                            })
                            DropdownMenuItem({ Text("Clear all") }, { menu = false; q.clearAll() }, leadingIcon = { Icon(Icons.Default.Delete, null) })
                            DropdownMenuItem({ Text("Save settings") }, { menu = false; nav.navigate("settings/save") }, leadingIcon = { Icon(Icons.Default.Settings, null) })
                        }
                    }
                },
            )
        },
    ) { pad ->
        if (groups.isEmpty() && singles.isEmpty()) {
            EmptyState(Icons.Outlined.DownloadDone, "No downloads.\nLong-press images to select them, or use \"Download all\" in Browse.", Modifier.fillMaxSize().padding(pad))
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(pad)) {
            // Files being saved sit in a panel of fixed height above the list, so the list doesn't jump while they
            // come and go
            if (running || active.isNotEmpty()) ActivePanel(active.values.toList())
            DownloadList(groups, singles)
        }
    }
}

@Composable
private fun ActivePanel(active: List<io.github.theelevatedone.boorugrabber.download.ActiveDownload>) {
    // One row per simultaneous download, so the panel keeps its height while files come and go; past 4 rows it
    // folds, and tapping the header shows them all
    val simultaneous = App.profile.settings.getInt("Save/simultaneous", 4).toInt().coerceIn(1, 16)
    var expanded by remember { mutableStateOf(false) }
    val foldable = simultaneous > 4
    val slots = if (foldable && !expanded) 4 else simultaneous
    androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
            Row(
                Modifier.fillMaxWidth().then(if (foldable) Modifier.clickable { expanded = !expanded } else Modifier),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) { Header("Now downloading (${active.size})") }
                if (foldable) Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (expanded) "Show fewer" else "Show all",
                    Modifier.padding(end = 16.dp))
            }
            for (i in 0 until slots) {
                val a = active.getOrNull(i)
                Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (a == null) return@Row
                    AsyncImage(a.thumbnail, null, Modifier.size(44.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(a.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        if (a.total > 0) LinearProgressIndicator({ a.done.toFloat() / a.total }, Modifier.fillMaxWidth().padding(vertical = 4.dp))
                        else LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
                        Text(formatFileSize(a.done) + if (a.total > 0) " / " + formatFileSize(a.total) else "", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadList(groups: List<GroupItem>, singles: List<SingleItem>) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (groups.isNotEmpty()) {
                item(key = "h-batch") { Header("Batch downloads") }
                items(groups, key = { it.id }) { g -> GroupRow(g) }
            }
            if (singles.isNotEmpty()) {
                item(key = "h-images") { Header("Images (${singles.count { it.status == ItemStatus.Done }}/${singles.size})") }
                items(singles.asReversed(), key = { it.id }) { s -> SingleRow(s) }
            }
        }
}

@Composable
private fun Header(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(16.dp, 12.dp, 16.dp, 4.dp))
}

@Composable
private fun GroupRow(g: GroupItem) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    Box {
        val site = App.profile.site(g.site)
        val siteName = site?.name ?: g.site
        ListItem(
            overlineContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (site != null) SourceIcon(site, Modifier.size(16.dp))
                    Text(" $siteName", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            headlineContent = { Text(g.title.removeSuffix(" ($siteName)"), maxLines = 2, overflow = TextOverflow.Ellipsis) },
            supportingContent = {
                Column {
                    val c = g.counters
                    if (g.status == ItemStatus.Running) LinearProgressIndicator({ g.processed.toFloat() / maxOf(1, g.total) }, Modifier.fillMaxWidth().padding(vertical = 4.dp))
                    Text(
                        "${g.status.name} · ${g.processed}/${g.total}" + (if (c.downloaded > 0) " · ${c.downloaded} saved" else "") +
                            (if (c.alreadyExists > 0) " · ${c.alreadyExists} already there" else "") + (if (c.ignored > 0) " · ${c.ignored} ignored" else "") +
                            (if (c.notFound > 0) " · ${c.notFound} not found" else "") + (if (c.errors > 0) " · ${c.errors} errors" else ""),
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (g.message.isNotEmpty()) Text(g.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    Text(g.filename, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            leadingContent = {
                // Pause or resume this batch alone
                val pausable = g.status == ItemStatus.Running || (g.status == ItemStatus.Pending && !g.held)
                val resumable = g.status == ItemStatus.Paused
                if (pausable || resumable) IconButton({
                    if (pausable) App.queue.pauseGroup(g.id) else { App.queue.resumeGroup(g.id); DownloadService.start(context) }
                }) { Icon(if (pausable) Icons.Default.Pause else Icons.Default.PlayArrow, if (pausable) "Pause this batch" else "Resume this batch") }
                else Icon(statusIcon(g.status), null)
            },
            trailingContent = {
                // The menu opens at its ⋮ button
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        if (g.status == ItemStatus.Running || (g.status == ItemStatus.Pending && !g.held))
                            DropdownMenuItem({ Text("Pause") }, { menu = false; App.queue.pauseGroup(g.id) }, leadingIcon = { Icon(Icons.Default.Pause, null) })
                        if (g.status == ItemStatus.Paused)
                            DropdownMenuItem({ Text("Resume") }, { menu = false; App.queue.resumeGroup(g.id); DownloadService.start(context) },
                                leadingIcon = { Icon(Icons.Default.PlayArrow, null) })
                        DropdownMenuItem({ Text("Restart") }, { menu = false; App.queue.retry(g.id) })
                        DropdownMenuItem({ Text("Remove") }, { menu = false; App.queue.removeGroup(g.id) })
                    }
                }
            },
        )
    }
}

@Composable
private fun SingleRow(s: SingleItem) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    Box {
        ListItem(
            headlineContent = { Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            supportingContent = {
                Text(
                    listOf(s.status.name, s.result.ifEmpty { null }, s.savedPath.substringAfter(':').ifEmpty { null }).filterNotNull().joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            },
            leadingContent = { AsyncImage(s.thumbnail, null, Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop) },
            trailingContent = { Icon(statusIcon(s.status), null) },
            modifier = Modifier.clickable { menu = true },
        )
        DropdownMenu(menu, { menu = false }) {
            if (s.savedPath.isNotEmpty()) DropdownMenuItem({ Text("Open") }, {
                menu = false
                App.profile.storage.uri(s.savedPath)?.let { uri ->
                    runCatching {
                        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, context.contentResolver.getType(uri))
                            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    }
                }
            })
            DropdownMenuItem({ Text("Retry") }, { menu = false; App.queue.retry(s.id); DownloadService.start(context) })
            DropdownMenuItem({ Text("Remove") }, { menu = false; App.queue.removeSingle(s.id) })
        }
    }
}

private fun statusIcon(s: ItemStatus) = when (s) {
    ItemStatus.Pending -> Icons.Default.Download
    ItemStatus.Running -> Icons.Default.PlayArrow
    ItemStatus.Paused -> Icons.Default.Pause
    ItemStatus.Done -> Icons.Outlined.DownloadDone
    ItemStatus.Failed -> Icons.Default.Error
}

// ---- more ---------------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoreScreen(nav: NavHostController, modifier: Modifier) {
    Scaffold(modifier = modifier, contentWindowInsets = WindowInsets.statusBars, topBar = { TopAppBar(title = { Text("More") }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            PrefItem("Sites", "Sources, sign-in, cookies and per-site options", Icons.Default.Language) { nav.navigate("sites") }
            PrefItem("Blacklist and tag rules", "Hide images by tag, and choose which tags go into filenames", Icons.Default.Block) { nav.navigate("settings/tags") }
            PrefItem("Settings", "Appearance, search, saving, network, monitors", Icons.Default.Settings) { nav.navigate("settings/") }
            PrefItem("Log", "What the app did, errors from sites", Icons.Default.Subject) { nav.navigate("log") }
            PrefItem("About", null, Icons.Default.Info) { nav.navigate("about") }
        }
    }
}
