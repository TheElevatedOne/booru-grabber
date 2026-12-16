package io.github.theelevatedone.boorugrabber.ui.screens

import android.app.Activity
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.navigation.NavHostController
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import io.github.theelevatedone.boorugrabber.App
import io.github.theelevatedone.boorugrabber.core.Image
import io.github.theelevatedone.boorugrabber.core.SizeType
import io.github.theelevatedone.boorugrabber.core.Tag
import io.github.theelevatedone.boorugrabber.download.DownloadService
import io.github.theelevatedone.boorugrabber.enc
import io.github.theelevatedone.boorugrabber.net.Net
import io.github.theelevatedone.boorugrabber.ui.components.copyText
import io.github.theelevatedone.boorugrabber.ui.components.imageRequest
import io.github.theelevatedone.boorugrabber.ui.components.openExternal
import io.github.theelevatedone.boorugrabber.ui.components.shareText
import io.github.theelevatedone.boorugrabber.ui.components.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(nav: NavHostController, search: SearchViewModel, start: Int) {
    val context = LocalContext.current
    var items by remember { mutableStateOf(ViewerList.items) }
    if (items.isEmpty()) {
        LaunchedEffect(Unit) { nav.popBackStack() }
        return
    }
    val pager = rememberPagerState(initialPage = start.coerceIn(0, items.size - 1)) { items.size }
    var ui by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var slideshow by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val saved by App.queue.saved.collectAsState()

    // Immersive mode while the controls are hidden
    val window = (context as? Activity)?.window
    DisposableEffect(ui) {
        if (window != null) {
            val c = WindowCompat.getInsetsController(window, window.decorView)
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (ui) c.show(WindowInsetsCompat.Type.systemBars()) else c.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { }
    }
    DisposableEffect(Unit) {
        onDispose { window?.let { WindowCompat.getInsetsController(it, it.decorView).show(WindowInsetsCompat.Type.systemBars()) } }
    }
    // More results when reaching the end
    LaunchedEffect(pager.currentPage) {
        if (pager.currentPage >= items.size - 3) {
            ViewerList.loadMore?.invoke()
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            val fresh = ViewerList.source?.invoke() ?: break
            if (fresh.size != items.size) items = fresh
        }
    }
    LaunchedEffect(slideshow) {
        while (slideshow) {
            delay(App.profile.settings.getInt("Viewer/slideshow", 5).coerceAtLeast(1) * 1000)
            if (pager.currentPage + 1 < items.size) pager.animateScrollToPage(pager.currentPage + 1) else slideshow = false
        }
    }
    val img = items.getOrNull(pager.currentPage)?.image
    // Details (full tags, real file URL) like the desktop viewer
    LaunchedEffect(img) {
        if (img != null && !img.detailsLoaded && App.profile.settings.getBool("Viewer/loadDetails", true)) {
            withContext(Dispatchers.Default) { img.loadDetails() }
            refresh++
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, beyondViewportPageCount = 1, key = { items[it].image.key }) { page ->
            val item = items[page].image
            val active = page == pager.currentPage
            if (item.isVideo) VideoPage(item, active) { ui = !ui }
            else ZoomableImagePage(item, refresh, onTap = { ui = !ui }, onZoom = { if (active) zoomed = it })
        }
        AnimatedVisibility(ui, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).statusBarsPadding().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text("${pager.currentPage + 1} / ${items.size}", color = Color.White, style = MaterialTheme.typography.titleMedium)
                    if (img != null) Text(
                        listOfNotNull(img.site?.name, img.id.takeIf { it > 0 }?.let { "#$it" }, img.extension.uppercase().ifEmpty { null },
                            if (img.width > 0) "${img.width}×${img.height}" else null).joinToString(" · "),
                        color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton({ slideshow = !slideshow }) { Icon(if (slideshow) Icons.Default.Pause else Icons.Default.PlayArrow, "Slideshow", tint = Color.White) }
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "More", tint = Color.White) }
                    DropdownMenu(menu, { menu = false }) {
                        if (img != null) {
                            DropdownMenuItem({ Text("Open page in app") }, {
                                menu = false
                                if (img.pageUrl.isNotEmpty()) nav.navigate("browser?url=${enc(img.pageUrl)}&site=${enc(img.site?.url ?: "")}&oauth=0")
                            })
                            DropdownMenuItem({ Text("Open page in browser") }, { menu = false; openExternal(context, img.pageUrl) })
                            DropdownMenuItem({ Text("Copy page URL") }, { menu = false; copyText(context, img.pageUrl) })
                            DropdownMenuItem({ Text("Copy file URL") }, { menu = false; copyText(context, img.url()) })
                            DropdownMenuItem({ Text("Download again") }, {
                                menu = false
                                App.queue.addImages(listOf(img))
                                DownloadService.start(context)
                            })
                            if (img.sources.isNotEmpty()) DropdownMenuItem({ Text("Open source") }, { menu = false; openExternal(context, img.sources.first()) })
                        }
                    }
                }
            }
        }
        AnimatedVisibility(ui, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).navigationBarsPadding().padding(8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                if (img != null) {
                    val done = img.key in saved || (img.md5.isNotEmpty() && App.profile.md5.paths(img.md5).isNotEmpty())
                    IconButton({
                        App.queue.addImages(listOf(img))
                        DownloadService.start(context)
                        toast(context, "Downloading")
                    }) { Icon(if (done) Icons.Default.CheckCircle else Icons.Default.Download, "Download", tint = Color.White) }
                    IconButton({ shareText(context, img.pageUrl.ifEmpty { img.url() }) }) { Icon(Icons.Default.Share, "Share", tint = Color.White) }
                    IconButton({ info = true }) { Icon(Icons.Default.Info, "Details", tint = Color.White) }
                }
            }
        }
    }
    if (info && img != null) {
        ModalBottomSheet(onDismissRequest = { info = false }) {
            InfoSheet(img, refresh) { action, tag ->
                info = false
                when (action) {
                    "search" -> { search.newTab(tag.text, img.site?.let { listOf(it.url) }); nav.popBackStack("main", false) }
                    "newtab" -> search.newTab(tag.text, img.site?.let { listOf(it.url) }, select = false)
                }
            }
        }
    }
}

@Composable
private fun InfoSheet(img: Image, refresh: Int, onTag: (String, Tag) -> Unit) {
    refresh.hashCode()
    val context = LocalContext.current
    LazyColumn(Modifier.fillMaxWidth()) {
        items(img.detailsPairs()) { (k, v) ->
            ListItem(
                headlineContent = { Text(v, maxLines = 3, overflow = TextOverflow.Ellipsis) },
                overlineContent = { Text(k) },
                modifier = Modifier.clickable { if (v.startsWith("http")) openExternal(context, v) else copyText(context, v) },
            )
        }
        item { HorizontalDivider() }
        item { Text("Tags", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp, 12.dp)) }
        items(Tag.sort(img.tags, App.profile.settings.get("Viewer/tagOrder", "type"))) { t ->
            TagRow(t, onSearch = { onTag("search", t) }, onNewTab = { onTag("newtab", t) }, onAdd = { onTag("search", t) }, onExclude = { onTag("search", Tag("-" + t.text)) })
        }
    }
}

@Composable
private fun ZoomableImagePage(img: Image, refresh: Int, onTap: () -> Unit, onZoom: (Boolean) -> Unit) {
    val context = LocalContext.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val url = remember(img, refresh) { img.url(img.preferredDisplaySize()) }
    val thumb = img.url(SizeType.Thumbnail)
    fun clamp(o: Offset, s: Float): Offset {
        val maxX = (size.width * (s - 1)) / 2
        val maxY = (size.height * (s - 1)) / 2
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }
    Box(
        Modifier.fillMaxSize().onSizeChanged { size = it }
            .pointerInput(img) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { p ->
                        if (scale > 1f) {
                            scale = 1f; offset = Offset.Zero
                        } else {
                            scale = 2.5f
                            offset = clamp(Offset((size.width / 2f - p.x) * 1.5f, (size.height / 2f - p.y) * 1.5f), 2.5f)
                        }
                        onZoom(scale > 1f)
                    },
                )
            }
            .pointerInput(img) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val zoom = event.calculateZoom()
                        val pan = event.calculatePan()
                        if (event.changes.size > 1 || scale > 1f) {
                            val centroid = event.calculateCentroid(useCurrent = false)
                            val newScale = (scale * zoom).coerceIn(1f, 8f)
                            val c = centroid - Offset(size.width / 2f, size.height / 2f)
                            offset = clamp((offset - c) * (newScale / scale) + c + pan, newScale)
                            scale = newScale
                            if (scale <= 1.01f) {
                                scale = 1f; offset = Offset.Zero
                            }
                            onZoom(scale > 1f)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        val painter = rememberAsyncImagePainter(imageRequest(context, url, img.site, img.pageUrl, "image"))
        val state by painter.state.collectAsState()
        if (state !is AsyncImagePainter.State.Success) {
            AsyncImage(imageRequest(context, thumb, img.site, img.parentUrl), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        androidx.compose.foundation.Image(
            painter, null, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
        )
        when (state) {
            is AsyncImagePainter.State.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(40.dp), color = Color.White)
            is AsyncImagePainter.State.Error -> Text(
                "Could not load the image\n${(state as AsyncImagePainter.State.Error).result.throwable.message ?: ""}",
                color = Color.White, modifier = Modifier.align(Alignment.Center).padding(24.dp)
            )
            else -> {}
        }
    }
}

@Composable
private fun VideoPage(img: Image, active: Boolean, onTap: () -> Unit) {
    val context = LocalContext.current
    if (!active) {
        Box(Modifier.fillMaxSize().clickable { onTap() }) {
            AsyncImage(imageRequest(context, img.url(SizeType.Thumbnail), img.site, img.parentUrl), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            Icon(Icons.Default.PlayArrow, null, Modifier.align(Alignment.Center).size(64.dp), tint = Color.White)
        }
        return
    }
    val player = remember(img) {
        val headers = HashMap(img.site?.requestHeaders() ?: emptyMap())
        if (img.pageUrl.isNotEmpty()) headers["Referer"] = img.pageUrl
        val ds = OkHttpDataSource.Factory(Net.mediaClient).setDefaultRequestProperties(headers)
        ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(ds)).build().apply {
            setMediaItem(MediaItem.fromUri(img.url()))
            repeatMode = Player.REPEAT_MODE_ONE
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                this.player = player
                setShowNextButton(false)
                setShowPreviousButton(false)
                setOnClickListener { onTap() }
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}
