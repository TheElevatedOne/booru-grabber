package io.github.theelevatedone.boorugrabber.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FirstPage
import androidx.compose.material.icons.filled.LastPage
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.InputChip
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import coil3.compose.AsyncImage
import io.github.theelevatedone.boorugrabber.App
import io.github.theelevatedone.boorugrabber.core.getExtension
import io.github.theelevatedone.boorugrabber.core.Favorite
import io.github.theelevatedone.boorugrabber.core.Monitor
import io.github.theelevatedone.boorugrabber.core.SearchQuery
import io.github.theelevatedone.boorugrabber.core.SizeType
import io.github.theelevatedone.boorugrabber.core.Tag
import io.github.theelevatedone.boorugrabber.core.splitSkipEmpty
import io.github.theelevatedone.boorugrabber.download.DownloadService
import io.github.theelevatedone.boorugrabber.download.GroupItem
import io.github.theelevatedone.boorugrabber.download.ItemStatus
import io.github.theelevatedone.boorugrabber.enc
import io.github.theelevatedone.boorugrabber.ui.components.Badge
import io.github.theelevatedone.boorugrabber.ui.components.EmptyState
import io.github.theelevatedone.boorugrabber.ui.components.SourceIcon
import io.github.theelevatedone.boorugrabber.ui.components.copyText
import io.github.theelevatedone.boorugrabber.ui.components.imageRequest
import io.github.theelevatedone.boorugrabber.ui.components.toast
import io.github.theelevatedone.boorugrabber.ui.theme.tagColor
import kotlinx.coroutines.flow.distinctUntilChanged

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(nav: NavHostController, vm: SearchViewModel, modifier: Modifier) {
    val tab = vm.tab ?: return
    val context = LocalContext.current
    var searching by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var loginSite by remember { mutableStateOf<io.github.theelevatedone.boorugrabber.core.Site?>(null) }
    val selecting = tab.selection.isNotEmpty()
    val scroll = TopAppBarDefaults.enterAlwaysScrollBehavior()

    Scaffold(
        modifier = modifier.nestedScroll(scroll.nestedScrollConnection),
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets.statusBars,
        bottomBar = {
            if (tab.page > 1 || tab.hasNext) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { PagerControls(tab, vm) }
            }
        },
        topBar = {
            Column {
                if (selecting) {
                    TopAppBar(
                        title = { Text("${tab.selection.size} selected") },
                        navigationIcon = { IconButton({ tab.selection.clear() }) { Icon(Icons.Default.Close, "Clear") } },
                        actions = {
                            IconButton({ tab.selection.clear(); tab.selection.addAll(tab.results.map { it.image.key }) }) { Icon(Icons.Default.SelectAll, "Select all") }
                            IconButton({
                                val imgs = tab.results.filter { it.image.key in tab.selection }.map { it.image }
                                App.queue.addImages(imgs)
                                DownloadService.start(context)
                                toast(context, "${imgs.size} images added to the downloads")
                                tab.selection.clear()
                            }) { Icon(Icons.Default.Download, "Download") }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    )
                } else {
                    TopAppBar(
                        title = {
                            Column(Modifier.clickable { searching = true }) {
                                Text(tab.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val sub = tab.sites.mapNotNull { App.profile.site(it)?.name }.joinToString(", ")
                                Text(
                                    sub + (if (tab.total > 0) " · ${tab.total} images" else ""), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                        },
                        actions = {
                            IconButton({ searching = true }) { Icon(Icons.Default.Search, "Search") }
                            IconButton({ sheet = "sites" }) { Icon(Icons.Default.Language, "Sites") }
                            IconButton({ sheet = "tags" }) { Icon(Icons.Default.Sell, "Tags") }
                            Box {
                                IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                                BrowseMenu(menu, { menu = false }, vm, tab, nav) { sheet = it }
                            }
                        },
                        scrollBehavior = scroll,
                    )
                }
                if (vm.tabs.size > 1) {
                    PrimaryScrollableTabRow(selectedTabIndex = vm.current.coerceIn(0, vm.tabs.size - 1), edgePadding = 8.dp) {
                        vm.tabs.forEachIndexed { i, t ->
                            Tab(
                                selected = i == vm.current, onClick = { vm.current = i },
                                text = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 4.dp))
                                        Icon(Icons.Default.Close, "Close tab", Modifier.size(16.dp).clip(RoundedCornerShape(8.dp)).clickable { vm.closeTab(t) })
                                    }
                                },
                            )
                        }
                    }
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            ResultsGrid(nav, vm, tab, onDownload = { site, pageOnly -> sheet = (if (pageOnly) "batchpage:" else "batch:") + site }) { loginSite = it }
        }
    }

    if (searching) SearchOverlay(tab, nav, { searching = false }) { q, sites -> vm.search(tab, q, sites); searching = false }
    loginSite?.let { s ->
        LoginDialog(s, onDismiss = { loginSite = null }, onBrowser = {
            loginSite = null
            nav.navigate("browser?url=${enc(s.loginPageUrl())}&site=${enc(s.url)}&oauth=0")
        }) { loginSite = null; vm.load(tab) }
    }
    when (sheet) {
        "sites" -> SitesSheet(tab.sites, { sheet = "" }, onManage = { sheet = ""; nav.navigate("sites") }, onLogin = { loginSite = it },
            onOpen = { sheet = ""; nav.navigate("site/${enc(it.url)}") }) {
            vm.search(tab, tab.query, it)
            it.mapNotNull { u -> App.profile.site(u) }.firstOrNull { s -> s.needsLoginSetup() }?.let { s -> loginSite = s }
        }
        "tags" -> TagsSheet(tab.tags, tab.wiki, { sheet = "" }, vm, tab)
        "filter" -> PostFilterDialog(tab.postFilter, { sheet = "" }) { tab.postFilter = it; vm.load(tab); vm.saveTabs(); sheet = "" }
        else -> if (sheet.startsWith("batch")) {
            // "batch" / "batchpage", optionally ":<site>" for one site of the search
            val only = sheet.substringAfter(':', "").ifEmpty { null }
            BatchDialog(tab, { sheet = "" }, onlySite = only, pageOnly = sheet.startsWith("batchpage"))
        }
    }
}

@Composable
private fun BrowseMenu(open: Boolean, onDismiss: () -> Unit, vm: SearchViewModel, tab: SearchTab, nav: NavHostController, openSheet: (String) -> Unit) {
    val context = LocalContext.current
    DropdownMenu(open, onDismiss) {
        DropdownMenuItem({ Text("New tab") }, { onDismiss(); vm.newTab("") }, leadingIcon = { Icon(Icons.Default.Add, null) })
        DropdownMenuItem({ Text("Refresh") }, { onDismiss(); vm.load(tab) })
        DropdownMenuItem({ Text("Post-filters") }, { onDismiss(); openSheet("filter") }, leadingIcon = { Icon(Icons.Default.FilterList, null) })
        DropdownMenuItem({ Text("Download this page…") }, { onDismiss(); openSheet("batchpage") }, leadingIcon = { Icon(Icons.Default.Download, null) })
        DropdownMenuItem({ Text("Download all…") }, { onDismiss(); openSheet("batch") }, leadingIcon = { Icon(Icons.Default.Download, null) })
        if (tab.query.isNotBlank()) {
            val fav = App.profile.favorite(tab.query) != null
            DropdownMenuItem({ Text(if (fav) "Remove from favorites" else "Add to favorites") }, {
                onDismiss()
                if (fav) App.profile.removeFavorite(tab.query)
                else App.profile.addFavorite(Favorite(tab.query, sites = tab.sites, postFiltering = splitSkipEmpty(tab.postFilter),
                    thumbnail = tab.results.firstOrNull()?.image?.url(SizeType.Thumbnail) ?: "", thumbnailSite = tab.results.firstOrNull()?.image?.site?.url ?: ""))
                toast(context, if (fav) "Removed from favorites" else "Added to favorites")
            })
            DropdownMenuItem({ Text("Monitor this search") }, {
                onDismiss()
                App.profile.addMonitor(Monitor(sites = tab.sites, query = SearchQuery(splitSkipEmpty(tab.query)), postFilters = splitSkipEmpty(tab.postFilter),
                    interval = App.profile.settings.getInt("Monitoring/defaultInterval", 86400).toInt(),
                    notify = App.profile.settings.getBool("Monitoring/defaultNotificationEnabled", true),
                    download = App.profile.settings.getBool("Monitoring/defaultDownloadEnabled", false)))
                toast(context, "Monitor added")
            })
        }
        val site = tab.sites.firstOrNull()?.let { App.profile.site(it) }
        if (site != null) {
            DropdownMenuItem({ Text("Open site in browser") }, {
                onDismiss()
                nav.navigate("browser?url=${enc(site.baseUrl + "/")}&site=${enc(site.url)}&oauth=0")
            })
        }
        DropdownMenuItem({ Text("Copy search") }, { onDismiss(); copyText(context, tab.query) })
        if (vm.tabs.size > 1) DropdownMenuItem({ Text("Close tab") }, { onDismiss(); vm.closeTab(tab) })
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun ResultsGrid(
    nav: NavHostController, vm: SearchViewModel, tab: SearchTab, onDownload: (String, Boolean) -> Unit,
    onLogin: (io.github.theelevatedone.boorugrabber.core.Site) -> Unit,
) {
    val state = rememberLazyStaggeredGridState()
    val settingsV by App.profile.settings.version.collectAsState()
    val thumbSize = remember(settingsV) { App.profile.settings.getInt("Interface/thumbnailSize", 120).toInt().coerceIn(60, 400) }
    val saved by App.queue.saved.collectAsState()
    LaunchedEffect(tab.generation) { state.scrollToItem(0) }
    PullToRefreshBox(isRefreshing = false, onRefresh = { vm.load(tab) }, modifier = Modifier.fillMaxSize()) {
        if (tab.sections.isEmpty()) {
            EmptyState(Icons.Outlined.ImageSearch, "No site selected") {
                OutlinedButton({ vm.load(tab) }) { Text("Retry") }
            }
            return@PullToRefreshBox
        }
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Adaptive(thumbSize.dp),
            state = state,
            contentPadding = PaddingValues(4.dp),
            verticalItemSpacing = 4.dp,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            for (sec in tab.sections) {
                item(key = "h:" + sec.site.url, span = StaggeredGridItemSpan.FullLine) { SectionHeader(tab, sec, vm, onDownload, onLogin) }
                if (!sec.expanded) continue
                items(sec.items, key = { sec.site.url + "|" + it.image.key }) { item ->
                    val img = item.image
                    Thumbnail(
                        item, selected = img.key in tab.selection, downloaded = img.key in saved || (img.md5.isNotEmpty() && App.profile.md5.paths(img.md5).isNotEmpty()),
                        onClick = {
                            when {
                                tab.selection.isNotEmpty() -> if (img.key in tab.selection) tab.selection.remove(img.key) else tab.selection.add(img.key)
                                img.isGallery -> vm.newTab(gallery = img)
                                else -> {
                                    val list = tab.visibleResults
                                    ViewerList.items = list
                                    ViewerList.source = { tab.visibleResults }
                                    ViewerList.loadMore = null
                                    nav.navigate("viewer/${list.indexOf(item).coerceAtLeast(0)}")
                                }
                            }
                        },
                        onLongClick = { if (img.key in tab.selection) tab.selection.remove(img.key) else tab.selection.add(img.key) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(
    tab: SearchTab, sec: SiteSection, vm: SearchViewModel, onDownload: (String, Boolean) -> Unit,
    onLogin: (io.github.theelevatedone.boorugrabber.core.Site) -> Unit,
) {
    val single = tab.sections.size == 1
    var downloadMenu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(enabled = !single) { sec.expanded = !sec.expanded }
                .background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SourceIcon(sec.site, Modifier.size(24.dp))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(sec.site.name, style = MaterialTheme.typography.titleSmall)
                val info = buildList {
                    if (sec.loading) add("Loading page ${tab.page}…")
                    else {
                        add("${sec.items.size} images")
                        add("page ${tab.page}" + if (sec.pageCount > 0) " of ${formatCount(sec.pageCount)}" else "")
                        if (sec.total > 0) add("${formatCount(sec.total)} total")
                        if (sec.hiddenBlacklisted > 0) add("${sec.hiddenBlacklisted} blacklisted")
                        if (sec.filtered > 0) add("${sec.filtered} filtered")
                    }
                }
                Text(info.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // Download from this site only: its current page, or all of it
            if (!sec.loading && sec.items.isNotEmpty() && tab.gallery == null) Box {
                IconButton({ downloadMenu = true }, Modifier.size(36.dp)) { Icon(Icons.Default.Download, "Download from ${sec.site.name}") }
                DropdownMenu(downloadMenu, { downloadMenu = false }) {
                    DropdownMenuItem({ Text("This page from ${sec.site.name}") }, { downloadMenu = false; onDownload(sec.site.url, true) })
                    DropdownMenuItem({ Text("All from ${sec.site.name}") }, { downloadMenu = false; onDownload(sec.site.url, false) })
                }
            }
            if (sec.loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else if (!single) Icon(if (sec.expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (sec.expanded) "Hide" else "Show")
        }
        if (sec.error.isNotEmpty() && sec.expanded) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(sec.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            if (sec.needsLogin) TextButton({ onLogin(sec.site) }) { Text("Sign in") }
            TextButton({ vm.load(tab) }) { Text("Retry") }
        } else if (!sec.loading && sec.items.isEmpty() && sec.expanded) Text(
            "No results on this page", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
        )
    }
}

/** First / previous / page number / next / last, like the desktop's page buttons */
@Composable
fun PagerControls(tab: SearchTab, vm: SearchViewModel) {
    var asking by remember { mutableStateOf(false) }
    val count = tab.pageCount
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton({ vm.load(tab, 1) }, enabled = tab.page > 1 && !tab.loading) { Icon(Icons.Default.FirstPage, "First page") }
        IconButton({ vm.load(tab, tab.page - 1) }, enabled = tab.page > 1 && !tab.loading) { Icon(Icons.AutoMirrored.Filled.NavigateBefore, "Previous page") }
        TextButton({ asking = true }) { Text("Page ${tab.page}" + if (count > 0) " / ${formatCount(count)}" else "") }
        IconButton({ vm.load(tab, tab.page + 1) }, enabled = tab.hasNext && !tab.loading) { Icon(Icons.AutoMirrored.Filled.NavigateNext, "Next page") }
        IconButton({ vm.load(tab, count) }, enabled = count > tab.page && !tab.loading) { Icon(Icons.Default.LastPage, "Last page") }
    }
    if (asking) io.github.theelevatedone.boorugrabber.ui.components.TextInputDialog("Go to page", tab.page.toString(), onDismiss = { asking = false }) {
        it.trim().toIntOrNull()?.let { p -> vm.load(tab, if (count > 0) p.coerceIn(1, count) else p.coerceAtLeast(1)) }
        asking = false
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Thumbnail(item: ResultItem, selected: Boolean, downloaded: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val img = item.image
    val context = LocalContext.current
    val thumb = img.size(SizeType.Thumbnail)
    val ratio = when {
        thumb.width > 0 && thumb.height > 0 -> thumb.width.toFloat() / thumb.height
        img.width > 0 && img.height > 0 -> img.width.toFloat() / img.height
        else -> 1f
    }.coerceIn(0.5f, 2f)
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier.fillMaxWidth().aspectRatio(ratio).clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        val url = img.url(SizeType.Thumbnail).let { t ->
            // Android 10 and 11 can't decode AVIF (Sankaku previews): the sample is JPEG/WebP
            val sample = img.url(SizeType.Sample)
            if (t.isEmpty() || (android.os.Build.VERSION.SDK_INT < 31 && getExtension(t) == "avif" && sample.isNotEmpty() && getExtension(sample) != "avif")) sample else t
        }
        AsyncImage(
            model = remember(url) { imageRequest(context, url, img.site, img.parentUrl) },
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().then(if (item.blacklisted.isNotEmpty()) Modifier.blur(16.dp) else Modifier),
        )
        Row(Modifier.align(Alignment.TopStart).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (img.isGallery) Badge(if (img.galleryCount > 0) "${img.galleryCount}" else "Gallery")
            if (img.isVideo) Badge("Video") else if (img.isAnimated.isNotEmpty()) Badge(img.isAnimated.uppercase())
        }
        if (img.isGallery) Icon(Icons.Default.Collections, null, Modifier.align(Alignment.BottomEnd).padding(4.dp).size(18.dp), tint = Color.White)
        if (img.isVideo) Icon(Icons.Default.PlayCircle, null, Modifier.align(Alignment.Center).size(36.dp), tint = Color.White.copy(alpha = 0.85f))
        if (item.blacklisted.isNotEmpty()) Icon(Icons.Default.VisibilityOff, "Blacklisted", Modifier.align(Alignment.Center).size(28.dp), tint = Color.White)
        if (downloaded) Icon(
            Icons.Default.CheckCircle, "Downloaded",
            Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp)),
            tint = MaterialTheme.colorScheme.primary
        )
        if (selected) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)))
    }
}

// ---- search field with completion --------------------------------------------------------------------

@Composable
private fun SearchOverlay(tab: SearchTab, nav: NavHostController, onDismiss: () -> Unit, onSearch: (String, List<String>) -> Unit) {
    var sites by remember { mutableStateOf(tab.sites) }
    var pickSites by remember { mutableStateOf(false) }
    var loginSite by remember { mutableStateOf<io.github.theelevatedone.boorugrabber.core.Site?>(null) }
    val allSites by App.profile.sites.collectAsState()
    var value by remember { mutableStateOf(TextFieldValue(tab.query + if (tab.query.isNotEmpty()) " " else "", TextRange((tab.query + " ").length))) }
    val focus = remember { FocusRequester() }
    val history by App.profile.history.collectAsState()
    LaunchedEffect(Unit) { focus.requestFocus() }
    val lastWord = value.text.substring(0, value.selection.start.coerceIn(0, value.text.length)).substringAfterLast(' ')
    var suggestions by remember { mutableStateOf<List<Tag>>(emptyList()) }
    LaunchedEffect(lastWord) {
        suggestions = if (lastWord.length < 1) emptyList() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            App.profile.complete(lastWord, tab.sites)
        }
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(top = 32.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    TextField(
                        value, { value = it }, Modifier.weight(1f).focusRequester(focus),
                        placeholder = { Text("Tags, or a creator/gallery link") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                        keyboardActions = KeyboardActions(onSearch = { onSearch(value.text, sites) }),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        ),
                    )
                    if (value.text.isNotEmpty()) IconButton({ value = TextFieldValue("") }) { Icon(Icons.Default.Clear, "Clear") }
                    IconButton({ onSearch(value.text, sites) }) { Icon(Icons.Default.Search, "Search") }
                }
                // The sites to search, right under the search field
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    AssistChip({ pickSites = true }, { Text("Sites") }, leadingIcon = { Icon(Icons.Default.Language, null, Modifier.size(18.dp)) })
                    for (url in sites) {
                        val site = allSites[url] ?: continue
                        val status by site.loginStatus.collectAsState()
                        InputChip(
                            selected = true,
                            onClick = { if (site.supportsLogin() || site.requiresLogin()) loginSite = site else sites = (sites - url).ifEmpty { sites } },
                            label = { Text(site.name) },
                            leadingIcon = { SourceIcon(site, Modifier.size(18.dp)) },
                            trailingIcon = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (site.requiresLogin() && status != io.github.theelevatedone.boorugrabber.core.Site.LoginStatus.LoggedIn)
                                        Icon(Icons.Default.Lock, "Needs sign-in", Modifier.size(16.dp).padding(end = 2.dp), tint = MaterialTheme.colorScheme.error)
                                    if (sites.size > 1) Icon(Icons.Default.Close, "Remove", Modifier.size(18.dp).clip(RoundedCornerShape(9.dp)).clickable { sites = sites - url })
                                }
                            },
                        )
                    }
                }
                HorizontalDivider()
                LazyColumn(Modifier.fillMaxSize()) {
                    if (lastWord.isNotEmpty()) {
                        items(suggestions) { t ->
                            ListItem(
                                headlineContent = { Text(t.text, color = tagColor(t.type.name)) },
                                trailingContent = if (t.count > 0) ({ Text(formatCount(t.count), style = MaterialTheme.typography.bodySmall) }) else null,
                                modifier = Modifier.clickable {
                                    val before = value.text.substring(0, value.selection.start.coerceIn(0, value.text.length))
                                    val after = value.text.substring(value.selection.start.coerceIn(0, value.text.length))
                                    val newBefore = before.substring(0, before.length - lastWord.length) + t.text + " "
                                    value = TextFieldValue(newBefore + after.trimStart(), TextRange(newBefore.length))
                                },
                            )
                        }
                    } else {
                        val kept = App.profile.keptForLater.value
                        if (kept.isNotEmpty()) {
                            item { Text("Kept for later", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(16.dp, 12.dp)) }
                            items(kept) { k ->
                                ListItem({ Text(k) }, modifier = Modifier.clickable { onSearch(k, sites) }, trailingContent = {
                                    IconButton({ App.profile.removeKeptForLater(k) }) { Icon(Icons.Default.Close, "Remove") }
                                })
                            }
                        }
                        if (history.isNotEmpty()) item { Text("History", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(16.dp, 12.dp)) }
                        items(history.take(50)) { h ->
                            ListItem(
                                headlineContent = { Text(h.query) },
                                supportingContent = { Text(h.sites.joinToString(", "), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingContent = { Icon(Icons.Default.History, null) },
                                modifier = Modifier.clickable { onSearch(h.query, h.sites.filter { App.profile.site(it) != null }.ifEmpty { sites }) },
                            )
                        }
                    }
                }
            }
        }
        if (pickSites) SitesSheet(sites, { pickSites = false }, onManage = { pickSites = false; onDismiss(); nav.navigate("sites") }, onLogin = { loginSite = it }, applyLabel = "Done",
            onOpen = { pickSites = false; onDismiss(); nav.navigate("site/${enc(it.url)}") }) {
            sites = it
            // A site that only works with an account asks for it right away
            it.mapNotNull { u -> App.profile.site(u) }.firstOrNull { s -> s.needsLoginSetup() }?.let { s -> loginSite = s }
        }
        loginSite?.let { s ->
            LoginDialog(s, onDismiss = { loginSite = null }, onBrowser = {
                loginSite = null
                onDismiss()
                nav.navigate("browser?url=${enc(s.loginPageUrl())}&site=${enc(s.url)}&oauth=0")
            }) { loginSite = null }
        }
    }
}

fun formatCount(n: Int): String = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000.0)
    n >= 10_000 -> "${n / 1000}k"
    n >= 1000 -> "%.1fk".format(n / 1000.0)
    else -> n.toString()
}

// ---- sheets ------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SitesSheet(
    selected: List<String>, onDismiss: () -> Unit, onManage: () -> Unit, onLogin: ((io.github.theelevatedone.boorugrabber.core.Site) -> Unit)? = null,
    applyLabel: String = "Search", onOpen: ((io.github.theelevatedone.boorugrabber.core.Site) -> Unit)? = null, onApply: (List<String>) -> Unit,
) {
    val sites by App.profile.sites.collectAsState()
    var sel by remember { mutableStateOf(selected.toSet()) }
    var favorites by remember { mutableStateOf(App.profile.favoriteSites()) }
    var filter by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = { if (sel.isNotEmpty() && sel != selected.toSet()) onApply(sel.toList()); onDismiss() }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Sites", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onManage) { Text("Manage") }
            TextButton({ if (sel.isNotEmpty()) onApply(sel.toList()); onDismiss() }, enabled = sel.isNotEmpty()) { Text(applyLabel) }
        }
        OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), placeholder = { Text("Filter") }, singleLine = true)
        LazyColumn(Modifier.fillMaxWidth()) {
            val list = sites.values.filter { filter.isEmpty() || it.url.contains(filter, true) || it.name.contains(filter, true) || it.type.contains(filter, true) }
                .sortedWith(compareByDescending<io.github.theelevatedone.boorugrabber.core.Site> { it.url in favorites }.thenByDescending { it.url in selected }.thenBy { it.name.lowercase() })
            items(list, key = { it.url }) { s ->
                ListItem(
                    headlineContent = { Text(s.name) },
                    supportingContent = { Text("${s.type} · ${s.url}" + if (s.requiresLogin()) " · needs an account" else "") },
                    leadingContent = { SourceIcon(s, Modifier.size(32.dp)) },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (onLogin != null && (s.supportsLogin() || s.requiresLogin())) {
                                val status by s.loginStatus.collectAsState()
                                val signedIn = status == io.github.theelevatedone.boorugrabber.core.Site.LoginStatus.LoggedIn
                                IconButton({ onLogin(s) }) {
                                    Icon(
                                        if (signedIn) Icons.Default.CheckCircle else Icons.Default.Lock, "Sign in",
                                        tint = if (s.requiresLogin() && !signedIn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            FavoriteSiteButton(s.url in favorites) { App.profile.toggleFavoriteSite(s.url); favorites = App.profile.favoriteSites() }
                            Checkbox(s.url in sel, { c -> sel = if (c) sel + s.url else sel - s.url })
                        }
                    },
                    // The checkbox picks the site; the rest of the row opens its settings (back returns here)
                    modifier = Modifier.clickable {
                        if (onOpen != null) {
                            if (sel.isNotEmpty() && sel != selected.toSet()) onApply(sel.toList())
                            onOpen(s)
                        } else sel = if (s.url in sel) sel - s.url else sel + s.url
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TagsSheet(tags: List<Tag>, wiki: String, onDismiss: () -> Unit, vm: SearchViewModel, tab: SearchTab) {
    var order by remember { mutableStateOf(App.profile.settings.get("Viewer/tagOrder", "type")) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Tags", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            for ((k, l) in listOf("type" to "Type", "count" to "Count", "name" to "Name")) {
                TextButton({ order = k; App.profile.settings.set("Viewer/tagOrder", k) }) {
                    Text(l, fontWeight = if (order == k) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
        if (tags.isEmpty()) Text("No tags", Modifier.padding(16.dp))
        LazyColumn {
            if (wiki.isNotEmpty()) item {
                Text(
                    org.jsoup.Jsoup.parse(wiki).text(), style = MaterialTheme.typography.bodySmall, maxLines = 6, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(16.dp, 4.dp)
                )
            }
            items(Tag.sort(tags, order)) { t ->
                TagRow(t, onSearch = { vm.search(tab, t.text); onDismiss() }, onNewTab = { vm.newTab(t.text); onDismiss() },
                    onAdd = { vm.search(tab, (tab.query + " " + t.text).trim()); onDismiss() },
                    onExclude = { vm.search(tab, (tab.query + " -" + t.text).trim()); onDismiss() })
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TagRow(t: Tag, onSearch: () -> Unit, onNewTab: () -> Unit, onAdd: () -> Unit, onExclude: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Box {
        ListItem(
            headlineContent = { Text(t.text, color = tagColor(t.type.name)) },
            supportingContent = if (!t.type.isUnknown) ({ Text(t.type.name, style = MaterialTheme.typography.bodySmall) }) else null,
            trailingContent = if (t.count > 0) ({ Text(formatCount(t.count), style = MaterialTheme.typography.bodySmall) }) else null,
            modifier = Modifier.combinedClickable(onClick = onSearch, onLongClick = { menu = true }),
        )
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text("Search") }, { menu = false; onSearch() })
            DropdownMenuItem({ Text("Open in new tab") }, { menu = false; onNewTab() })
            DropdownMenuItem({ Text("Add to search") }, { menu = false; onAdd() })
            DropdownMenuItem({ Text("Exclude from search") }, { menu = false; onExclude() })
            val fav = App.profile.favorite(t.text) != null
            DropdownMenuItem({ Text(if (fav) "Remove from favorites" else "Add to favorites") }, {
                menu = false
                if (fav) App.profile.removeFavorite(t.text) else App.profile.addFavorite(Favorite(t.text))
            })
            DropdownMenuItem({ Text("Keep for later") }, { menu = false; App.profile.addKeptForLater(t.text) })
            val bl = App.profile.blacklist.value.contains(t.text)
            DropdownMenuItem({ Text(if (bl) "Remove from blacklist" else "Blacklist") }, {
                menu = false
                if (bl) App.profile.removeBlacklistedTag(t.text) else App.profile.addBlacklistedTag(t.text)
            })
            val ig = t.text in App.profile.ignored
            DropdownMenuItem({ Text(if (ig) "Don't ignore in filenames" else "Ignore in filenames") }, {
                menu = false
                App.profile.setIgnored(if (ig) App.profile.ignored - t.text else App.profile.ignored + t.text)
            })
            DropdownMenuItem({ Text("Copy") }, { menu = false; copyText(context, t.text) })
        }
    }
}

@Composable
private fun PostFilterDialog(initial: String, onDismiss: () -> Unit, onApply: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Post-filters") },
        text = {
            Column {
                Text(
                    "Filters applied to the results, separated by spaces. Examples: width:>=1920  -rating:explicit  score:>10  %artist%  (tag1 | tag2)",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(top = 8.dp), minLines = 2)
            }
        },
        confirmButton = { TextButton({ onApply(text.trim()) }) { Text("Apply") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun BatchDialog(tab: SearchTab, onDismiss: () -> Unit, onlySite: String? = null, pageOnly: Boolean = false) {
    val context = LocalContext.current
    val settings = App.profile.settings
    val sites = when {
        tab.gallery != null -> listOfNotNull(tab.gallery.site?.url)
        onlySite != null -> listOf(onlySite)
        else -> tab.sites
    }
    val section = onlySite?.let { s -> tab.sections.firstOrNull { it.site.url == s } }
    val perPageDefault = settings.getInt("limit", 20).toString()
    // This page: as many images as a page holds, starting at the page shown
    val countDefault = when {
        pageOnly -> perPageDefault
        section != null -> section.total.takeIf { it > 0 }?.toString() ?: "100"
        else -> maxOf(tab.total, tab.results.size).takeIf { it > 0 }?.toString() ?: "100"
    }
    var count by remember { mutableStateOf(countDefault) }
    var perPage by remember { mutableStateOf(perPageDefault) }
    var startPage by remember { mutableStateOf(if (pageOnly) tab.page.toString() else "1") }
    var startNow by remember { mutableStateOf(false) }
    var filename by remember { mutableStateOf(App.queue.defaultFilename()) }
    var folder by remember { mutableStateOf(App.queue.searchFolder(splitSkipEmpty(tab.query))) }
    var getBlacklisted by remember { mutableStateOf(settings.getBool("downloadblacklist", false)) }
    val valid = io.github.theelevatedone.boorugrabber.core.Filename(filename).isValid(settings)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (pageOnly) "Download this page" else "Download all") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tab.title + " on " + sites.joinToString(", ") { App.profile.site(it)?.name ?: it }, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(count, { count = it.filter(Char::isDigit) }, Modifier.weight(1f), label = { Text("Images") }, singleLine = true)
                    OutlinedTextField(perPage, { perPage = it.filter(Char::isDigit) }, Modifier.weight(1f), label = { Text("Per page") }, singleLine = true)
                    OutlinedTextField(startPage, { startPage = it.filter(Char::isDigit) }, Modifier.weight(1f), label = { Text("From page") }, singleLine = true)
                }
                OutlinedTextField(filename, { filename = it }, Modifier.fillMaxWidth(), label = { Text("Filename") }, singleLine = true,
                    supportingText = { Text(valid.second) }, isError = !valid.first)
                OutlinedTextField(folder, { folder = it }, Modifier.fillMaxWidth(), label = { Text("Folder (inside the download folder)") }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { getBlacklisted = !getBlacklisted }) {
                    Checkbox(getBlacklisted, { getBlacklisted = it })
                    Text("Download blacklisted images too")
                }
                // Off: only added to the Downloads list, started there (like the desktop's "Get" buttons)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { startNow = !startNow }) {
                    Checkbox(startNow, { startNow = it })
                    Text("Start downloads")
                }
            }
        },
        confirmButton = {
            TextButton({
                val total = count.toIntOrNull() ?: 100
                for (s in sites) {
                    val query = if (tab.gallery != null) SearchQuery(gallery = tab.gallery) else SearchQuery(splitSkipEmpty(tab.query))
                    // Each site gets its own count: what was asked for, but no more than that site found
                    val found = tab.sections.firstOrNull { it.site.url == s }?.total ?: -1
                    val siteTotal = if (tab.gallery == null && found >= 0 && !pageOnly) minOf(total, found) else total
                    if (siteTotal <= 0) continue
                    App.queue.addGroup(GroupItem(
                        site = s, query = query.toJson(), title = tab.title, page = startPage.toIntOrNull() ?: 1,
                        perPage = perPage.toIntOrNull() ?: 20, total = siteTotal, postFiltering = splitSkipEmpty(tab.postFilter), getBlacklisted = getBlacklisted,
                        filename = filename, path = folder.trim('/'),
                        status = if (startNow) ItemStatus.Pending else ItemStatus.Paused,
                    ))
                }
                if (startNow) {
                    DownloadService.start(context)
                    toast(context, "Downloading")
                } else toast(context, "Added to the downloads; start them in Downloads")
                onDismiss()
            }, enabled = valid.first) { Text("Download") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/** Star that pins a site at the top of the site lists */
@Composable
fun FavoriteSiteButton(favorite: Boolean, onToggle: () -> Unit) {
    IconButton(onToggle) {
        Icon(
            if (favorite) Icons.Default.Star else Icons.Default.StarBorder, if (favorite) "Remove from favorite sites" else "Add to favorite sites",
            tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
