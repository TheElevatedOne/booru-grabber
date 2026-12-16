package io.github.theelevatedone.boorugrabber

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.github.theelevatedone.boorugrabber.core.OAuthBrowser
import io.github.theelevatedone.boorugrabber.core.isUrl
import io.github.theelevatedone.boorugrabber.ui.screens.AboutScreen
import io.github.theelevatedone.boorugrabber.ui.screens.AddSiteScreen
import io.github.theelevatedone.boorugrabber.ui.screens.BrowserScreen
import io.github.theelevatedone.boorugrabber.ui.screens.LogScreen
import io.github.theelevatedone.boorugrabber.ui.screens.MainScreen
import io.github.theelevatedone.boorugrabber.ui.screens.SearchViewModel
import io.github.theelevatedone.boorugrabber.ui.screens.SettingsScreen
import io.github.theelevatedone.boorugrabber.ui.screens.SiteSettingsScreen
import io.github.theelevatedone.boorugrabber.ui.screens.SitesScreen
import io.github.theelevatedone.boorugrabber.ui.screens.ViewerScreen
import io.github.theelevatedone.boorugrabber.ui.theme.BooruTheme
import java.net.URLDecoder
import java.net.URLEncoder

class MainActivity : ComponentActivity() {
    private val pendingIntent = mutableStateOf<Intent?>(null)

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        pendingIntent.value = intent
        setContent {
            BooruTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    val ready by App.profile.ready.collectAsState()
                    if (!ready) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    } else AppRoot(pendingIntent)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pendingIntent.value = intent
    }
}

fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
fun dec(s: String?): String = s?.let { URLDecoder.decode(it, "UTF-8") } ?: ""

@Composable
private fun AppRoot(pendingIntent: androidx.compose.runtime.MutableState<Intent?>) {
    val nav = rememberNavController()
    val search: SearchViewModel = viewModel()
    val mainTab = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("browse") }

    // Shared links, monitor notifications, download notifications
    val intent = pendingIntent.value
    LaunchedEffect(intent) {
        val i = intent ?: return@LaunchedEffect
        pendingIntent.value = null
        handleIntent(i, search, mainTab, nav)
    }
    // OAuth2 sign-in needs the in-app browser
    val oauth by OAuthBrowser.pending.collectAsState()
    LaunchedEffect(oauth) {
        oauth?.let { nav.navigate("browser?url=${enc(it.url)}&site=&oauth=1") }
    }

    NavHost(
        nav, startDestination = "main",
        enterTransition = { slideInHorizontally { it / 4 } + fadeIn() },
        exitTransition = { fadeOut() },
        popEnterTransition = { fadeIn() },
        popExitTransition = { slideOutHorizontally { it / 4 } + fadeOut() },
    ) {
        composable("main") { MainScreen(nav, search, mainTab) }
        composable("viewer/{index}") { e -> ViewerScreen(nav, search, e.arguments?.getString("index")?.toIntOrNull() ?: 0) }
        composable("sites") { SitesScreen(nav) }
        composable("site/{url}") { e -> SiteSettingsScreen(nav, dec(e.arguments?.getString("url"))) }
        composable("addsite") { AddSiteScreen(nav) }
        composable("settings/{section}") { e -> SettingsScreen(nav, e.arguments?.getString("section") ?: "") }
        composable("browser?url={url}&site={site}&oauth={oauth}") { e ->
            BrowserScreen(nav, dec(e.arguments?.getString("url")), dec(e.arguments?.getString("site")), e.arguments?.getString("oauth") == "1")
        }
        composable("log") { LogScreen(nav) }
        composable("about") { AboutScreen(nav) }
    }
    val battery by io.github.theelevatedone.boorugrabber.ui.components.BatteryPrompt.visible.collectAsState()
    if (battery) io.github.theelevatedone.boorugrabber.ui.components.BatteryDialog { io.github.theelevatedone.boorugrabber.ui.components.BatteryPrompt.visible.value = false }
    val challenge by io.github.theelevatedone.boorugrabber.net.CloudflareSolver.visible.collectAsState()
    challenge?.let { CloudflareDialog(it) }
}

private fun handleIntent(i: Intent, search: SearchViewModel, mainTab: androidx.compose.runtime.MutableState<String>, nav: NavHostController) {
    when {
        i.getStringExtra("tab") != null -> mainTab.value = i.getStringExtra("tab")!!
        i.getStringExtra("search") != null -> {
            val sites = i.getStringArrayExtra("sites")?.toList()?.ifEmpty { null }
            search.newTab(i.getStringExtra("search")!!, sites)
            mainTab.value = "browse"
            nav.popBackStack("main", false)
        }
        i.action == Intent.ACTION_SEND || i.action == Intent.ACTION_VIEW -> {
            val text = (i.getStringExtra(Intent.EXTRA_TEXT) ?: i.dataString ?: "").trim()
            val url = Regex("https?://\\S+").find(text)?.value ?: text
            if (url.isEmpty()) return
            val site = if (isUrl(url)) App.profile.siteForLink(url) else null
            search.newTab(url, site?.let { listOf(it.url) })
            mainTab.value = "browse"
            nav.popBackStack("main", false)
        }
    }
}


/** A browser check that wants a click: the check's own page in a small pop-up, which closes by itself once passed */
@Composable
private fun CloudflareDialog(c: io.github.theelevatedone.boorugrabber.net.CloudflareSolver.Challenge) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { c.cancel() },
        title = { androidx.compose.material3.Text(c.title) },
        text = {
            androidx.compose.foundation.layout.Column {
                androidx.compose.material3.Text(
                    c.message,
                    style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                )
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { _ -> c.webView.also { (it.parent as? android.view.ViewGroup)?.removeView(it) } },
                    modifier = androidx.compose.ui.Modifier.padding(top = 12.dp).fillMaxWidth().height(380.dp),
                    onRelease = { (it.parent as? android.view.ViewGroup)?.removeView(it) },
                )
            }
        },
        confirmButton = {},
        dismissButton = { androidx.compose.material3.TextButton({ c.cancel() }) { androidx.compose.material3.Text("Cancel") } },
    )
}
