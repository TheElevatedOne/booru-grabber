package io.github.theelevatedone.boorugrabber.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cookie
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavHostController
import io.github.theelevatedone.boorugrabber.App
import io.github.theelevatedone.boorugrabber.core.LoginResult
import io.github.theelevatedone.boorugrabber.core.OAuthBrowser
import io.github.theelevatedone.boorugrabber.core.Site
import io.github.theelevatedone.boorugrabber.core.urlHost
import io.github.theelevatedone.boorugrabber.enc
import io.github.theelevatedone.boorugrabber.net.WebViewCookieJar
import io.github.theelevatedone.boorugrabber.ui.components.ConfirmDialog
import io.github.theelevatedone.boorugrabber.ui.components.ListPref
import io.github.theelevatedone.boorugrabber.ui.components.PrefHeader
import io.github.theelevatedone.boorugrabber.ui.components.PrefItem
import io.github.theelevatedone.boorugrabber.ui.components.SourceIcon
import io.github.theelevatedone.boorugrabber.ui.components.SwitchPref
import io.github.theelevatedone.boorugrabber.ui.components.TextPref
import io.github.theelevatedone.boorugrabber.ui.components.copyText
import io.github.theelevatedone.boorugrabber.ui.components.openExternal
import io.github.theelevatedone.boorugrabber.ui.components.settingsVersion
import io.github.theelevatedone.boorugrabber.ui.components.toast
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SitesScreen(nav: NavHostController) {
    val sites by App.profile.sites.collectAsState()
    settingsVersion()
    val selected = App.profile.selectedSites()
    var favorites by remember { mutableStateOf(App.profile.favoriteSites()) }
    val toggleFavorite = { url: String -> App.profile.toggleFavoriteSite(url); favorites = App.profile.favoriteSites() }
    var filter by remember { mutableStateOf("") }
    var loginSite by remember { mutableStateOf<Site?>(null) }
    loginSite?.let { s ->
        LoginDialog(s, onDismiss = { loginSite = null }, onBrowser = {
            loginSite = null
            nav.navigate("browser?url=${enc(s.loginPageUrl())}&site=${enc(s.url)}&oauth=0")
        }) { loginSite = null }
    }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Sites") },
            navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = { IconButton({ nav.navigate("addsite") }) { Icon(Icons.Default.Add, "Add site") } },
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), placeholder = { Text("Filter") }, singleLine = true)
            LazyColumn(Modifier.fillMaxSize()) {
                val shown = sites.values.filter { filter.isEmpty() || it.url.contains(filter, true) || it.name.contains(filter, true) || it.type.contains(filter, true) }
                // Starred sites first, then every source with its sites
                val favs = shown.filter { it.url in favorites }.sortedBy { it.name.lowercase() }
                if (favs.isNotEmpty()) {
                    item(key = "h-favorites") { PrefHeader("Favorites") }
                    items(favs, key = { "fav:" + it.url }) { s -> SiteListRow(s, s.url in selected, true, nav, toggleFavorite) { loginSite = it } }
                }
                val groups = shown.groupBy { it.source }.toSortedMap(compareBy { it.name.lowercase() })
                for ((source, list) in groups) {
                    item(key = "h" + source.diskName) { PrefHeader(source.name) }
                    items(list.sortedBy { it.name.lowercase() }, key = { it.url }) { s -> SiteListRow(s, s.url in selected, s.url in favorites, nav, toggleFavorite) { loginSite = it } }
                }
            }
        }
    }
}

/** A site in More → Sites: sign-in, star and pick on the right, the rest of the row opens its settings */
@Composable
private fun SiteListRow(s: Site, picked: Boolean, favorite: Boolean, nav: NavHostController, onFavorite: (String) -> Unit, onLogin: (Site) -> Unit) {
    val status by s.loginStatus.collectAsState()
    val signedIn = status == Site.LoginStatus.LoggedIn
    ListItem(
        headlineContent = { Text(s.name) },
        supportingContent = { Text(s.url + (if (signedIn) " · signed in" else "") + if (s.requiresLogin() && !signedIn) " · needs an account" else "") },
        leadingContent = { SourceIcon(s, Modifier.size(32.dp)) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (s.supportsLogin() || s.requiresLogin()) IconButton({ onLogin(s) }) {
                    Icon(
                        if (signedIn) Icons.Default.CheckCircle else Icons.Default.Lock, "Sign in",
                        tint = if (s.requiresLogin() && !signedIn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FavoriteSiteButton(favorite) { onFavorite(s.url) }
                Checkbox(picked, { c ->
                    val now = App.profile.selectedSites().toMutableList()
                    if (c) now.add(s.url) else now.remove(s.url)
                    App.profile.settings.setList("sites", now.distinct())
                })
            }
        },
        modifier = Modifier.clickable { nav.navigate("site/${enc(s.url)}") },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSiteScreen(nav: NavHostController) {
    val context = LocalContext.current
    val sources = App.profile.sources.values.sortedBy { it.name.lowercase() }
    var source by remember { mutableStateOf(sources.firstOrNull()) }
    var url by remember { mutableStateOf("") }
    var pick by remember { mutableStateOf(false) }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Add site") }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Add another instance of a supported engine (for example a Danbooru, Gelbooru, Moebooru, Shimmie, Philomena or Szurubooru site).")
            ListItem(
                headlineContent = { Text(source?.name ?: "Engine") },
                supportingContent = { Text(source?.supported?.take(4)?.joinToString(", ") ?: "") },
                leadingContent = { SourceIcon(source, Modifier.size(32.dp)) },
                modifier = Modifier.clickable { pick = true },
            )
            OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("Address (https://example.com)") }, singleLine = true)
            Button({
                val s = source ?: return@Button
                val site = App.profile.addSite(s, if (url.startsWith("http")) url else "https://$url")
                if (site == null) toast(context, "This site exists already or the address is empty") else {
                    toast(context, "${site.url} added")
                    nav.popBackStack()
                }
            }, enabled = url.isNotBlank() && source != null) { Text("Add") }
        }
    }
    if (pick) io.github.theelevatedone.boorugrabber.ui.components.ChoiceDialog("Engine", sources.map { it.diskName to it.name }, source?.diskName ?: "", { pick = false }) { d ->
        source = App.profile.sources[d]
        pick = false
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteSettingsScreen(nav: NavHostController, url: String) {
    val site = App.profile.site(url) ?: run { nav.popBackStack(); return }
    val s = site.settings
    settingsVersion(s)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var testing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val status by site.loginStatus.collectAsState()
    val cookieFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText() }.getOrNull() ?: ""
            val cookies = parseCookiesTxt(text, site.host)
            if (cookies.isEmpty()) toast(context, "No cookies for ${site.host} in this file") else {
                site.importSession(cookies, "")
                toast(context, "${cookies.size} cookies imported")
            }
        }
    }
    fun reload() = site.loadConfig()
    Scaffold(topBar = {
        TopAppBar(
            title = { Column { Text(site.name); Text(site.type, style = MaterialTheme.typography.bodySmall) } },
            navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = {
                IconButton({ nav.navigate("browser?url=${enc(site.baseUrl + "/")}&site=${enc(site.url)}&oauth=0") }) { Icon(Icons.Default.OpenInBrowser, "Open") }
                Box2 {
                    IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Remove site") }, { menu = false; confirmRemove = true }, leadingIcon = { Icon(Icons.Default.Delete, null) })
                    }
                }
            },
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            PrefHeader("General")
            TextPref("Name", "name", site.url, settings = s, onChange = { reload() })
            SwitchPref("Use HTTPS", "ssl", false, settings = s, onChange = { reload() })
            if (site.tagless) SwitchPref("Search words, not tags", "search/underscoresToSpaces", true,
                "Underscores in the search become spaces here (loona_helluva_boss → loona helluva boss), since this site searches post text, not tags",
                settings = s)

            PrefHeader("Sign in")
            val auths = site.source.auths
            if (auths.isEmpty()) PrefItem("This source has no sign-in", "Use the in-app browser below if the site needs cookies")
            else {
                ListPref("Method", "login/type", auths.keys.first(), auths.keys.map { it to it } + ("disabled" to "Disabled"), settings = s, onChange = { reload() })
                site.auth?.settingFields()?.forEach { f ->
                    val title = when (f.id) {
                        "pseudo" -> "User name"; "password" -> "Password"; "apiKey" -> "API key"; "userId" -> "User ID"
                        "consumerKey" -> "Client ID"; "consumerSecret" -> "Client secret"; "accessToken" -> "Access token"; "refreshToken" -> "Refresh token"
                        else -> f.id
                    }
                    TextPref(title, "auth/${f.id}", f.def, summary = if (f.isPassword) (if (s.get("auth/${f.id}").isEmpty()) "—" else "••••••") else null, settings = s, onChange = { reload() })
                }
                PrefItem(
                    "Test sign-in",
                    when (status) {
                        Site.LoginStatus.LoggedIn -> "Signed in"; Site.LoginStatus.LoggedOut -> "Not signed in"
                        Site.LoginStatus.Pending -> "Signing in…"; else -> if (site.canTestLogin()) "Not tested" else "This method can't be tested"
                    },
                    Icons.Default.Login,
                    onClick = {
                        testing = true
                        scope.launch {
                            val r = site.login(force = true)
                            testing = false
                            toast(context, when (r) { LoginResult.Success -> "Signed in"; LoginResult.Impossible -> "Can't test this sign-in"; else -> "Sign-in failed" })
                        }
                    },
                    trailing = { if (testing) LinearProgressIndicator(Modifier.size(48.dp, 4.dp)) },
                )
            }

            PrefHeader("Browser session")
            PrefItem("Sign in in the app", "Sign in or pass a Cloudflare/DDoS-Guard check in the in-app browser, then tap \"Use this session\"", Icons.Default.Login) {
                nav.navigate("browser?url=${enc(site.loginPageUrl())}&site=${enc(site.url)}&oauth=0")
            }
            PrefItem("Import cookies.txt", "A Netscape cookies.txt exported from a browser", Icons.Default.Cookie) { cookieFile.launch(arrayOf("text/*", "*/*")) }
            PrefItem("Clear cookies", "${s.getList("cookies").size} saved cookies, ${WebViewCookieJar.cookies(site.baseUrl + "/").size} in the browser", Icons.Default.Delete) {
                s.setList("cookies", emptyList())
                WebViewCookieJar.clear(site.host)
                reload()
                toast(context, "Cookies cleared")
            }
            TextPref("User-Agent", "Headers/User-Agent", "", summary = site.userAgent, settings = s, onChange = { reload() })

            PrefHeader("Sources")
            SwitchPref("Use the default source order", "sources/usedefault", true, settings = s, onChange = { reload() })
            if (!s.getBool("sources/usedefault", true)) {
                val names = site.source.apis.map { it.name.let { n -> if (n == "Html") "Regex" else n } }
                for (i in 1..4) ListPref("Source $i", "sources/source_$i", "", listOf("" to "None") + names.map { it to it }, settings = s, onChange = { reload() })
            }
            PrefItem("APIs in use", site.apis.joinToString(" → ") { it.name })

            PrefHeader("Downloads")
            Text(
                "Empty fields use the recommended value for this site, or the defaults in Settings > Downloads.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp)
            )
            for ((key, label) in listOf(
                "simultaneous" to "Connections at once", "throttle_page" to "Seconds between result pages", "throttle_image" to "Seconds between images",
                "throttle_details" to "Seconds between image pages", "throttle_retry" to "Seconds before retrying after a block",
            )) {
                val own = s.get("download/$key")
                TextPref(label, "download/$key", "", summary = if (own.isBlank()) "${fmtNum(site.downloadSetting(key))} (default)" else own, settings = s, numeric = true,
                    onChange = { site.applyThrottling() })
            }
            TextPref("Rate limit retries", "download/retry_rate_limit", "8", settings = s, numeric = true)
            TextPref("Retries when a file is not found", "download/retry_not_found", "0", settings = s, numeric = true)
            SwitchPref("Fall back to the thumbnail", "download/thumbnail_fallback", false, settings = s)
            ListPref("Referer for images", "referer_image", "details", refererOptions, settings = s)
            ListPref("Referer for thumbnails", "referer_preview", "page", refererOptions, settings = s)
            TextPref("Skip first images (HTML)", "ignore/always", "0", settings = s, numeric = true)
        }
    }
    if (confirmRemove) ConfirmDialog("Remove site", "Remove ${site.url}? You can add it again later.", "Remove", { confirmRemove = false }) {
        App.profile.removeSite(site.url)
        nav.popBackStack()
    }
}

private val refererOptions = listOf("none" to "None", "host" to "Site address", "page" to "Results page", "details" to "Image page", "image" to "Image itself")

@Composable
private fun Box2(content: @Composable () -> Unit) = androidx.compose.foundation.layout.Box { content() }

/** Netscape cookies.txt lines for a host -> "name=value" */
fun parseCookiesTxt(text: String, host: String): List<String> = text.lines().mapNotNull { raw ->
    var line = raw
    if (line.startsWith("#HttpOnly_")) line = line.removePrefix("#HttpOnly_")
    if (line.isBlank() || line.startsWith("#")) return@mapNotNull null
    val p = line.split('\t')
    if (p.size < 7) return@mapNotNull null
    val domain = p[0].trimStart('.')
    if (!(host == domain || host.endsWith(".$domain") || domain.endsWith(".$host"))) return@mapNotNull null
    "${p[5]}=${p[6]}"
}

// ---- in-app browser -------------------------------------------------------------------------------------

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(nav: NavHostController, startUrl: String, siteUrl: String, oauth: Boolean) {
    val context = LocalContext.current
    val site = App.profile.site(siteUrl)
    var title by remember { mutableStateOf("") }
    var current by remember { mutableStateOf(startUrl) }
    var progress by remember { mutableIntStateOf(0) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var menu by remember { mutableStateOf(false) }
    val pending = OAuthBrowser.pending.collectAsState().value
    fun finishOAuth(url: String?) {
        if (oauth) pending?.result?.complete(url)
        nav.popBackStack()
    }
    BackHandler {
        val w = webView
        if (w != null && w.canGoBack()) w.goBack() else finishOAuth(null)
    }
    DisposableEffect(Unit) {
        onDispose {
            if (oauth) pending?.result?.complete(null)
            webView?.destroy()
        }
    }
    Scaffold(topBar = {
        Column {
            TopAppBar(
                title = {
                    Column {
                        Text(title.ifEmpty { "Browser" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(current, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = { IconButton({ finishOAuth(null) }) { Icon(Icons.Default.Close, "Close") } },
                actions = {
                    if (site != null) TextButton({
                        val url = site.baseUrl + "/"
                        val cookies = (CookieManager.getInstance().getCookie(url) ?: "").split(';').map { it.trim() }.filter { '=' in it }
                        val ua = webView?.settings?.userAgentString ?: ""
                        site.importSession(cookies, ua)
                        site.loadConfig()
                        toast(context, "Session saved for ${site.name}: ${cookies.size} cookies")
                        nav.popBackStack()
                    }) { Text("Use this session") }
                    IconButton({ webView?.reload() }) { Icon(Icons.Default.Refresh, "Reload") }
                    Box2 {
                        IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Open in browser") }, { menu = false; openExternal(context, current) })
                            DropdownMenuItem({ Text("Copy link") }, { menu = false; copyText(context, current) })
                        }
                    }
                },
            )
            if (progress in 1..99) LinearProgressIndicator({ progress / 100f }, Modifier.fillMaxWidth())
        }
    }) { pad ->
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress }
                        override fun onReceivedTitle(view: WebView, t: String?) { title = t ?: "" }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val u = request.url.toString()
                            if (oauth && pending != null && u.startsWith(pending.redirectPrefix)) {
                                finishOAuth(u)
                                return true
                            }
                            if (!u.startsWith("http")) return true
                            return false
                        }

                        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                            current = url
                            if (oauth && pending != null && url.startsWith(pending.redirectPrefix)) finishOAuth(url)
                        }

                        override fun onPageFinished(view: WebView, url: String) {
                            current = url
                            CookieManager.getInstance().flush()
                            // Website sign-ins (FurAffinity): keep the session as soon as its cookies are there
                            val names = site?.cookieLogin()
                            if (names != null && !oauth && site.loginStatus.value != Site.LoginStatus.LoggedIn) {
                                val jar = (CookieManager.getInstance().getCookie(site.baseUrl + "/") ?: "").split(';').map { it.trim() }.filter { '=' in it }
                                if (names.all { n -> jar.any { it.startsWith("$n=") && it.length > n.length + 1 } }) {
                                    site.importSession(jar, view.settings.userAgentString ?: "")
                                    site.loadConfig()
                                    toast(context, "Signed in to ${site.name}")
                                    nav.popBackStack()
                                }
                            }
                        }
                    }
                    webView = this
                    loadUrl(startUrl)
                }
            },
            modifier = Modifier.fillMaxSize().padding(pad),
        )
    }
    @Suppress("UNUSED_EXPRESSION") urlHost(startUrl)
}

// ---- sign-in pop-up -----------------------------------------------------------------------------------

private fun authFieldTitle(id: String) = when (id) {
    "pseudo" -> "User name"; "password" -> "Password"; "apiKey" -> "API key"; "userId" -> "User ID"
    "consumerKey" -> "Client ID"; "consumerSecret" -> "Client secret"; "accessToken" -> "Access token"; "refreshToken" -> "Refresh token"
    "salt" -> "Salt"
    else -> id
}

/**
 * Account sign-in for one site, opened from the search screen so nobody has to dig through the settings.
 * Where the site offers OAuth, signing in happens on its own page in the in-app browser and the app keeps a token that
 * renews itself; otherwise user name and password (or API key), or the website's cookies.
 */
@Composable
fun LoginDialog(site: Site, onDismiss: () -> Unit, onBrowser: () -> Unit, onSignedIn: () -> Unit) {
    val context = LocalContext.current
    val s = site.settings
    val auths = site.source.auths
    val browserKey = site.browserAuthKey()
    val others = auths.keys.filter { it != browserKey }
    var showOthers by remember { mutableStateOf(browserKey == null) }
    var method by remember {
        mutableStateOf(s.get("login/type").takeIf { it in others } ?: others.firstOrNull() ?: "")
    }
    var advanced by remember { mutableStateOf(false) }
    val fields = auths[method]?.settingFields().orEmpty()
    val values = remember(method) { androidx.compose.runtime.mutableStateMapOf<String, String>().apply { fields.forEach { put(it.id, s.get("auth/${it.id}", it.def)) } } }
    // Fields the source fills in itself (OAuth client IDs…) stay hidden unless asked for
    val (known, preset) = fields.partition { s.get("auth/${it.id}", it.def).isEmpty() || it.id in listOf("pseudo", "password", "apiKey", "userId") }
    val status by site.loginStatus.collectAsState()
    val form = site.loginForm()
    var formUser by remember { mutableStateOf(s.get("auth/pseudo")) }
    var formPass by remember { mutableStateOf(s.get("auth/password")) }

    // Website form sign-in (FurAffinity): runs in a hidden browser and takes a few seconds, so the result is a toast
    fun formSignIn() {
        s.set("auth/pseudo", formUser.trim())
        s.set("auth/password", formPass)
        onDismiss()
        toast(context, "Signing in to ${site.name}…")
        App.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            when (site.login(force = true)) {
                LoginResult.Success, LoginResult.Already -> { toast(context, "Signed in to ${site.name}"); onSignedIn() }
                else -> toast(context, "Signing in to ${site.name} failed" + site.lastLoginError.takeIf { it.isNotEmpty() }?.let { ": $it" }.orEmpty())
            }
        }
    }

    fun signIn(type: String, save: Map<String, String> = emptyMap()) {
        s.set("login/type", type)
        for ((k, v) in save) s.set("auth/$k", v.trim())
        site.loadConfig()
        onDismiss()
        // The OAuth page opens over the app; the dialog is gone by then, so the result comes as a toast
        App.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            val r = site.login(force = true)
            when (r) {
                LoginResult.Success, LoginResult.Already -> { toast(context, "Signed in to ${site.name}"); onSignedIn() }
                LoginResult.Impossible -> { toast(context, "Saved"); onSignedIn() }
                else -> toast(context, "Signing in to ${site.name} failed")
            }
        }
    }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        icon = { SourceIcon(site, Modifier.size(32.dp)) },
        title = { Text("Sign in to ${site.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when {
                        site.requiresLogin() -> "${site.name} can only be searched with an account."
                        form != null -> "An account is needed for mature and adult submissions. The app signs in through ${site.name}'s website " +
                            "in the background, and again by itself when the site ends the session (every 6 months)."
                        site.cookieLogin() != null -> "Sign in on ${site.name}'s website (needed for mature and adult submissions). " +
                            "The app keeps the website's login cookies, and signs out only when the site ends that session."
                        auths.isEmpty() -> "${site.name} has no account sign-in for apps. Sign in on the website to use your account's cookies (for example to see restricted images)."
                        else -> "Signing in is optional; some images only show up with an account."
                    } + if (status == Site.LoginStatus.LoggedIn) "\nYou are signed in." else "",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (browserKey != null) {
                    Button({ signIn(browserKey) }, Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Login, null, Modifier.size(18.dp))
                        Text("  Sign in with ${site.name}")
                    }
                    Text(
                        "Opens ${site.name}'s sign-in page. The app then keeps a token that renews itself, so you stay signed in.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (others.isNotEmpty()) TextButton({ showOthers = !showOthers }) { Text(if (showOthers) "Hide other ways" else "Other ways to sign in") }
                }
                if (showOthers && others.isNotEmpty()) {
                    if (others.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (k in others) androidx.compose.material3.FilterChip(method == k, { method = k }, { Text(k.replace('_', ' ')) })
                    }
                    for (f in known + if (advanced) preset else emptyList()) {
                        OutlinedTextField(
                            values[f.id] ?: "", { values[f.id] = it }, Modifier.fillMaxWidth(), label = { Text(authFieldTitle(f.id)) }, singleLine = true,
                            supportingText = authFieldHint(f.id, site)?.let { h -> { Text(h) } },
                            visualTransformation = if (f.isPassword) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                        )
                    }
                    if (preset.isNotEmpty()) TextButton({ advanced = !advanced }) { Text(if (advanced) "Hide advanced fields" else "Advanced fields") }
                    Button({ signIn(method, values.toMap()) }, Modifier.fillMaxWidth(), enabled = method.isNotEmpty()) { Text("Sign in") }
                }
                if (form != null) {
                    OutlinedTextField(formUser, { formUser = it }, Modifier.fillMaxWidth(), label = { Text("User name") }, singleLine = true)
                    OutlinedTextField(
                        formPass, { formPass = it }, Modifier.fillMaxWidth(), label = { Text("Password") }, singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    )
                    Button(::formSignIn, Modifier.fillMaxWidth(), enabled = formUser.isNotBlank() && formPass.isNotEmpty()) {
                        Icon(Icons.Default.Login, null, Modifier.size(18.dp))
                        Text("  Sign in")
                    }
                    TextButton(onBrowser) {
                        Icon(Icons.Default.OpenInBrowser, null, Modifier.size(18.dp))
                        Text("  Sign in on the website instead")
                    }
                } else if (site.cookieLogin() != null) Button(onBrowser, Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Login, null, Modifier.size(18.dp))
                    Text("  Sign in on the website")
                } else if (auths[browserKey ?: ""] == null) TextButton(onBrowser) {
                    Icon(Icons.Default.OpenInBrowser, null, Modifier.size(18.dp))
                    Text("  Sign in on the website instead")
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
    )
}

private fun authFieldHint(id: String, site: Site): String? = when (id) {
    "apiKey" -> "In your account settings on ${site.name} (API key)"
    "userId" -> "The number in your profile's address"
    "refreshToken", "accessToken" -> "Only if you have one from another app"
    else -> null
}

fun fmtNum(d: Double): String = if (d == Math.floor(d)) d.toLong().toString() else d.toString()
