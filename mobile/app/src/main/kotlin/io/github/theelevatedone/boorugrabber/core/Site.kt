package io.github.theelevatedone.boorugrabber.core

import io.github.theelevatedone.boorugrabber.BuildConfig
import io.github.theelevatedone.boorugrabber.net.CloudflareSolver
import io.github.theelevatedone.boorugrabber.net.HttpRequest
import io.github.theelevatedone.boorugrabber.net.HttpResponse
import io.github.theelevatedone.boorugrabber.net.Net
import io.github.theelevatedone.boorugrabber.net.Scheduler
import io.github.theelevatedone.boorugrabber.net.WebViewCookieJar
import io.github.theelevatedone.boorugrabber.net.WebFormLogin
import io.github.theelevatedone.boorugrabber.net.Hitomi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime

enum class QueryType { Unknown, List, Img, Thumbnail, Details, Retry }

enum class LoginResult { Success, Error, Impossible, Already }

class RequestOptions(
    val pageUrl: String = "",
    val ref: String = "",
    val imagePageUrl: String = "",
    val headers: Map<String, String> = emptyMap(),
    val saveTo: File? = null,
    val progress: ((Long, Long) -> Unit)? = null,
    val autoLogin: Boolean = true,
)

private interface Login {
    val isTestable: Boolean
    suspend fun login(): Boolean
    fun complementHeaders(h: MutableMap<String, String>) {}
    fun complementUrl(url: String): String = url
}

class Site(val url: String, val source: Source, val profile: Profile) {
    /** Kemono-style archives search post text, not tags */
    val tagless: Boolean get() = source.diskName in TAGLESS_SOURCES

    /** How many tags a search may have in all (0: don't add blacklist exclusions); the lowest anonymous limits */
    val searchTagLimit: Int get() = settings.getInt("search/tagLimit", (SEARCH_TAG_LIMITS[source.diskName] ?: 0).toLong()).toInt()

    enum class LoginStatus { Unknown, Pending, LoggedOut, LoggedIn }

    private val disk = url.replace(":", "_")
    val dataDir = File(profile.dataDir, "sites/${source.diskName}/$disk")
    lateinit var settings: Settings
        private set
    var name: String = url
        private set
    var userAgent: String = ""
        private set
    var apis: List<Api> = emptyList()
        private set
    var auth: Auth? = null
        private set
    private var loginImpl: Login? = null
    private val _loginStatus = MutableStateFlow(LoginStatus.Unknown)
    val loginStatus: StateFlow<LoginStatus> = _loginStatus
    private val loginMutex = Mutex()
    var autoLogin = true
    val scheduler = Scheduler()
    lateinit var tagDatabase: TagDatabase
        private set

    init {
        loadConfig()
    }

    val type get() = source.name

    fun loadConfig() {
        if (::settings.isInitialized) settings.sync()
        val defaults = profile.assetText("sites/${source.diskName}/$disk/defaults.ini")?.let { Settings.parseIni(it) } ?: emptyMap()
        settings = Settings(File(dataDir, "settings.json"), defaults)
        name = settings.get("name", url)

        val global = profile.settings
        var defaultsOrder = (1..4).map { global.get("source_$it") }.filter { it.isNotEmpty() }
        if (defaultsOrder.isEmpty()) defaultsOrder = listOf("Xml", "Json", "Regex", "Rss")
        var order = defaultsOrder
        if (!settings.getBool("sources/usedefault", true)) {
            order = (0 until 4).mapNotNull { i -> settings.get("sources/source_${i + 1}", defaultsOrder.getOrElse(i) { "" }).ifEmpty { null } }
            if (order.isEmpty()) order = defaultsOrder
        }
        val list = ArrayList<Api>()
        for (n in order) {
            val a = source.api(if (n.equals("regex", true)) "Html" else n)
            if (a != null && a !in list) list.add(a)
        }
        apis = list

        auth = null
        loginImpl = null
        _loginStatus.value = LoginStatus.Unknown
        // Sign-in through the site's own page in the in-app browser (OAuth) needs nothing typed and gives tokens that renew
        // themselves, so it is the default wherever the source has it
        val type = if (settings.containsOwn("login/type")) settings.get("login/type") else browserAuthKey() ?: settings.get("login/type", "url")
        if (type != "disabled") {
            auth = source.auths[type] ?: source.auths.values.firstOrNull()
            loginImpl = auth?.let { buildLogin(it) }
        }

        for (c in settings.getList("cookies")) WebViewCookieJar.add(host, c)
        refreshCookieLogin()

        tagDatabase = TagDatabase(profile.assetText("sites/${source.diskName}/$disk/tag-types.txt"), File(dataDir, "tag-types.txt"), profile.tagDb, url)

        applyThrottling()

        userAgent = settings.get("Headers/User-Agent")
        if (userAgent.isEmpty()) {
            userAgent = global.get("userAgent", "").ifEmpty { androidUserAgent() }
        } else {
            // The desktop sources announce a desktop Firefox; Cloudflare refuses it from Android's TLS stack
            if (DESKTOP_UA in userAgent) userAgent = userAgent.replace(DESKTOP_UA, androidUserAgent())
            userAgent = userAgent.replace("%version%", BuildConfig.VERSION_NAME)
            if ("%userAgentID%" in userAgent) {
                if (!settings.containsOwn("userAgentID")) settings.set("userAgentID", uuid())
                userAgent = userAgent.replace("%userAgentID%", settings.get("userAgentID"))
            }
        }
    }

    val ssl get() = settings.getBool("ssl", false)
    val baseUrl get() = (if (ssl) "https" else "http") + "://" + url
    val host: String get() = url.substringBefore('/').substringBefore(':')

    fun fixUrl(u: String, old: String = ""): String {
        if (u.isEmpty()) return ""
        val protocol = if (ssl) "https" else "http"
        if (u.startsWith("//")) return "$protocol:$u"
        if (u.startsWith("/")) {
            val slash = url.indexOf('/')
            val basePath = if (slash < 0) "" else url.substring(slash)
            val right = if (basePath.isNotEmpty() && u.startsWith(basePath)) u.substring(basePath.length) else u
            return "$protocol://$url$right"
        }
        // App-internal addresses (hitomi-api://…) stay as they are
        if (u.startsWith(Hitomi.SCHEME)) return u
        if (!u.startsWith("http")) {
            if (old.isNotEmpty()) return urlResolve(old, u)
            return "$protocol://$url/$u"
        }
        if (u.startsWith("http://") && ssl && url in u) return "$protocol://" + u.substring(7)
        return u
    }

    fun fixLoginUrl(u: String) = loginImpl?.complementUrl(u) ?: u

    fun info(): SiteInfo = SiteInfo(
        baseUrl, isLoggedIn(unknown = false, pending = true),
        { fixUrl(fixLoginUrl(it)) }, { fixUrl(it) }, tagDatabase.tagTypes(), { tagDatabase.getTagIds(it) },
    )

    fun requestHeaders(): Map<String, String> {
        val h = LinkedHashMap<String, String>()
        for (k in settings.childKeys("headers")) h[k] = settings.get("headers/$k")
        for (k in settings.childKeys("Headers")) h[k] = settings.get("Headers/$k")
        h["User-Agent"] = userAgent
        return h
    }

    private suspend fun makeRequest(u: String, opts: RequestOptions, method: String = "GET", body: String = "", contentType: String = ""): HttpRequest {
        if (autoLogin && opts.autoLogin && _loginStatus.value == LoginStatus.Unknown) login()
        if (autoLogin && opts.autoLogin && _loginStatus.value == LoginStatus.LoggedOut && loginForm() != null && hasFormCredentials())
            renewFormLogin(interactive = CloudflareSolver.inForeground)
        var target = u
        if (ssl && urlScheme(target) == "http" && url in target) target = "https" + target.substring(4)
        val headers = LinkedHashMap<String, String>()
        val def = if (opts.ref == "preview") "page" else if (opts.ref == "image") "details" else ""
        var referer = settings.get("referer" + (if (opts.ref.isEmpty()) "" else "_" + opts.ref), def)
        if (referer.isEmpty() && opts.ref.isNotEmpty()) referer = settings.get("referer", "none")
        if (referer.isNotEmpty() && referer != "none" && (referer != "page" || opts.pageUrl.isNotEmpty())) {
            val ref = when (referer) {
                "host" -> urlScheme(target) + "://" + urlHost(target)
                "image" -> fixUrl(target)
                "page" -> fixUrl(opts.pageUrl)
                "details" -> fixUrl(opts.imagePageUrl)
                else -> ""
            }
            if (ref.isNotEmpty()) headers["Referer"] = ref
        }
        loginImpl?.complementHeaders(headers)
        headers.putAll(requestHeaders())
        if (opts.ref.isNotEmpty()) {
            val ua = settings.get("userAgent_" + opts.ref)
            if (ua.isNotEmpty()) headers["User-Agent"] = ua.replace("%version%", BuildConfig.VERSION_NAME)
        }
        for ((k, v) in opts.headers) headers[k] = when {
            v.startsWith("md5:") -> md5Hex(v.substring(4))
            v.startsWith("meta:") -> pageMeta(v.substring(5).substringBefore('@'), v.substringAfter('@', "/"))
            v.startsWith("token:") -> postedToken(v.substring(6).substringBefore('@'), v.substringAfter('@', "/"))
            else -> v
        }
        return HttpRequest(target, method, body, contentType, headers, opts.saveTo, opts.progress)
    }

    /** A request through this site's throttling, with one automatic pass of a Cloudflare check. */
    private val metaCache = HashMap<String, Pair<Long, String>>()

    /** A <meta name="…" content="…"> value of one of the site's pages (CSRF tokens for POST APIs), kept 15 minutes */
    private suspend fun pageMeta(name: String, path: String): String {
        val key = "$name@" + path.substringBefore('?')
        synchronized(metaCache) { metaCache[key]?.let { (at, v) -> if (System.currentTimeMillis() - at < 15 * 60_000) return v } }
        val r = send(fixUrl(path), QueryType.Details, RequestOptions(autoLogin = false))
        val q = Regex.escape(name)
        val v = (Regex("""<meta[^>]*name=["']$q["'][^>]*content=["']([^"']*)""", RegexOption.IGNORE_CASE).find(r.body)
            ?: Regex("""<meta[^>]*content=["']([^"']*)["'][^>]*name=["']$q["']""", RegexOption.IGNORE_CASE).find(r.body))?.groupValues?.get(1).orEmpty()
        if (v.isEmpty()) AppLog.log("[$url] No '$name' on $path (HTTP ${r.status}: ${Regex("<title>([^<]*)").find(r.body)?.groupValues?.get(1).orEmpty().take(60)})", AppLog.Level.Warning)
        else synchronized(metaCache) { metaCache[key] = System.currentTimeMillis() to v }
        return v
    }

    /** A token that a POST to [path] answers with in JSON key [key] (ArtStation's CSRF token), kept 15 minutes */
    private suspend fun postedToken(key: String, path: String): String {
        val cacheKey = "post:$key@$path"
        synchronized(metaCache) { metaCache[cacheKey]?.let { (at, v) -> if (System.currentTimeMillis() - at < 15 * 60_000) return v } }
        val r = post(fixUrl(path), "{}", "application/json", QueryType.Details, RequestOptions(autoLogin = false, headers = mapOf("Accept" to "application/json")))
        val v = try {
            (JsonEngine.json.parseToJsonElement(r.body) as? JsonObject)?.get(key).str.orEmpty()
        } catch (e: Exception) {
            ""
        }
        if (v.isEmpty()) AppLog.log("[$url] No '$key' from $path (HTTP ${r.status})", AppLog.Level.Warning)
        else synchronized(metaCache) { metaCache[cacheKey] = System.currentTimeMillis() to v }
        return v
    }

    suspend fun get(u: String, type: QueryType, opts: RequestOptions = RequestOptions()): HttpResponse = send(u, type, opts)

    suspend fun post(u: String, body: String, contentType: String, type: QueryType, opts: RequestOptions = RequestOptions()) =
        send(u, type, opts, "POST", body, contentType)

    private suspend fun send(u: String, type: QueryType, opts: RequestOptions, method: String = "GET", body: String = "", contentType: String = ""): HttpResponse {
        val req = makeRequest(u, opts, method, body, contentType)
        val r = scheduler.run(type.ordinal) { Net.send(req) }
        if (r.isCloudflare && profile.settings.getBool("Network/solveChallenges", true)) {
            CloudflareSolver.backgroundSeconds = profile.settings.getInt("Network/challengeBackgroundSeconds", 15).toInt().coerceIn(0, 120)
            val ua = CloudflareSolver.solve(fixUrl(baseUrl + "/"))
            if (ua != null) {
                if (ua != userAgent) setUserAgent(ua)
                val again = makeRequest(u, opts, method, body, contentType)
                return scheduler.run(type.ordinal) { Net.send(again) }
            }
        }
        return r
    }

    fun setUserAgent(ua: String) {
        settings.set("Headers/User-Agent", ua)
        userAgent = ua
    }

    fun pauseDownloads(ms: Long) {
        scheduler.pause(QueryType.Img.ordinal, ms)
        scheduler.pause(QueryType.Retry.ordinal, ms)
    }

    /** Cookies (name=value lines) and User-Agent of a browser session for this site */
    fun importSession(cookies: List<String>, ua: String): String {
        val merged = LinkedHashMap<String, String>()
        fun nameOf(c: String) = c.substringBefore('=').trim()
        for (c in settings.getList("cookies")) merged[nameOf(c)] = c
        for (c in cookies) merged[nameOf(c)] = c
        settings.setList("cookies", merged.values.toList())
        if (ua.isNotEmpty()) setUserAgent(ua)
        for (c in cookies) WebViewCookieJar.add(host, c)
        AppLog.log("[$url] ${cookies.size} cookies imported", AppLog.Level.Info)
        _loginStatus.value = LoginStatus.Unknown
        refreshCookieLogin()
        return ""
    }

    fun clearCookies() {
        WebViewCookieJar.clear(host)
        for (c in settings.getList("cookies")) WebViewCookieJar.add(host, c)
    }

    // ---- APIs ------------------------------------------------------------------------------

    fun loggedInApis(): List<Api> {
        val loggedIn = isLoggedIn(unknown = true)
        return apis.filter { !it.needAuth || loggedIn }
    }

    fun firstValidApi() = loggedInApis().firstOrNull()

    /**
     * A download limit of this site: its own setting, else the site's defaults.ini, else what this app recommends for the
     * source (sites that block fast clients), else the global default from Settings > Downloads.
     */
    fun downloadSetting(key: String): Double {
        settings.get("download/$key").trim().toDoubleOrNull()?.let { return it }
        (RECOMMENDED[source.diskName] ?: RECOMMENDED[source.name])?.get(key)?.let { return it }
        return profile.settings.getDouble("Download/$key", GLOBAL_DEFAULTS[key] ?: 0.0)
    }

    fun applyThrottling() {
        scheduler.maxConcurrency = downloadSetting("simultaneous").toInt().coerceAtLeast(1)
        scheduler.setInterval(QueryType.List.ordinal, (downloadSetting("throttle_page") * 1000).toLong())
        scheduler.setInterval(QueryType.Img.ordinal, (downloadSetting("throttle_image") * 1000).toLong())
        scheduler.setInterval(QueryType.Thumbnail.ordinal, (downloadSetting("throttle_thumbnail") * 1000).toLong())
        scheduler.setInterval(QueryType.Details.ordinal, (downloadSetting("throttle_details") * 1000).toLong())
        scheduler.setInterval(QueryType.Retry.ordinal, (downloadSetting("throttle_retry") * 1000).toLong())
    }

    /** Every API of the site needs a signed-in account (Pixiv, Nijie…) */
    fun requiresLogin() = apis.isNotEmpty() && apis.all { it.needAuth }

    /** The site only works with an account, and none was given yet: ask for it as soon as the site is picked */
    fun needsLoginSetup(): Boolean {
        if (!requiresLogin() || isLoggedIn()) return false
        val user = listOf("auth/pseudo", "auth/password", "auth/accessToken", "auth/refreshToken", "auth/apiKey", "auth/userId")
        return user.all { settings.get(it).isEmpty() } && settings.getList("cookies").isEmpty()
    }

    /** The source's sign-in method that happens on the site's own page in the in-app browser (OAuth authorization code / PKCE) */
    fun browserAuthKey(): String? = source.auths.entries.firstOrNull { (_, a) -> a.type == "oauth2" && (a.authType == "pkce" || a.authType == "authorization_code") }?.key

    /** The site supports signing in with an account */
    fun supportsLogin() = source.auths.isNotEmpty() || cookieLogin() != null

    /** Sites whose only sign-in is the website's own form (with a captcha): the names of their session cookies */
    fun cookieLogin(): List<String>? = COOKIE_LOGINS[source.diskName]

    /** Where the in-app browser starts to sign in */
    fun loginPageUrl() = if (cookieLogin() != null) "$baseUrl/login" else "$baseUrl/"

    /** For cookie sign-ins: signed in while the website's session cookies are there */
    fun refreshCookieLogin() {
        val names = cookieLogin() ?: return
        val have = WebViewCookieJar.cookies("$baseUrl/")
        _loginStatus.value = if (names.all { have[it].orEmpty().isNotEmpty() }) LoginStatus.LoggedIn else LoginStatus.LoggedOut
    }
    fun detailsApi() = apis.firstOrNull { it.canLoadDetails }
    fun fullDetailsApi() = apis.firstOrNull { it.canLoadFullDetails }
    fun tagsApi() = apis.firstOrNull { it.canLoadTags }
    fun tagTypesApi() = apis.firstOrNull { it.canLoadTagTypes }
    fun endpoint(name: String) = apis.firstNotNullOfOrNull { it.endpoint(name) }

    // ---- login -------------------------------------------------------------------------------

    fun canTestLogin() = auth != null && loginImpl?.isTestable == true

    fun hasCredentials(): Boolean {
        val a = auth ?: return false
        val get = { k: String -> settings.get(k) }
        if (a.fields.any { (it.type == AuthField.Type.Text || it.type == AuthField.Type.Password) && it.value(get).isNotEmpty() }) return true
        if (a.settingFields().any { settings.get("auth/${it.id}", it.def).isNotEmpty() }) return true
        return listOf("auth/pseudo", "auth/password", "auth/accessToken", "auth/refreshToken").any { settings.get(it).isNotEmpty() }
    }

    fun isLoggedIn(unknown: Boolean = false, pending: Boolean = false): Boolean {
        val s = _loginStatus.value
        if (unknown) return s != LoginStatus.LoggedOut
        if (pending && s == LoginStatus.Pending) return true
        return s == LoginStatus.LoggedIn
    }

    private var loginJob: CompletableDeferred<LoginResult>? = null

    /** Why the last sign-in failed, for the toast */
    @Volatile var lastLoginError = ""

    /** The website's login form, for sites signed in to with their session cookies (FurAffinity) */
    fun loginForm() = if (cookieLogin() != null) WebFormLogin.FORMS[source.diskName] else null

    fun hasFormCredentials() = settings.get("auth/pseudo").isNotEmpty() && settings.get("auth/password").isNotEmpty()

    /** Website sign-in with the saved user name and password; again by itself when the site ended the session */
    private suspend fun formLogin(force: Boolean, interactive: Boolean): LoginResult {
        val form = loginForm() ?: return LoginResult.Impossible
        val names = cookieLogin().orEmpty()
        val pending = loginMutex.withLock {
            if (_loginStatus.value == LoginStatus.Pending) return@withLock loginJob
            refreshCookieLogin()
            if (!force && _loginStatus.value == LoginStatus.LoggedIn) return LoginResult.Already
            if (!hasFormCredentials()) return LoginResult.Impossible
            _loginStatus.value = LoginStatus.Pending
            CompletableDeferred<LoginResult>().also { loginJob = it }
            null
        }
        if (pending != null) return pending.await()
        settings.setList("cookies", settings.getList("cookies").filter { it.substringBefore('=').trim() !in names })
        CloudflareSolver.backgroundSeconds = profile.settings.getInt("Network/challengeBackgroundSeconds", 15).toInt().coerceIn(0, 120)
        val r = try {
            WebFormLogin.login(name, baseUrl, form, settings.get("auth/pseudo"), settings.get("auth/password"), names, interactive)
        } catch (e: Exception) {
            WebFormLogin.Result.Failed(e.message ?: e.toString())
        }
        val result = when (r) {
            is WebFormLogin.Result.Success -> {
                formLoginFailedAt = 0L
                settings.remove("login/formFailedAt")
                settings.remove("login/formRefused")
                val jar = WebViewCookieJar.cookies("$baseUrl/")
                importSession(names.mapNotNull { n -> jar[n]?.takeIf { it.isNotEmpty() }?.let { "$n=$it" } }, r.userAgent)
                lastLoginError = ""
                if (_loginStatus.value == LoginStatus.LoggedIn) LoginResult.Success else LoginResult.Error
            }
            is WebFormLogin.Result.Failed -> {
                lastLoginError = r.message
                formLoginFailedAt = System.currentTimeMillis()
                settings.set("login/formFailedAt", formLoginFailedAt.toString())
                // Wrong user name or password: no more tries by itself until they are entered again
                if (r.refused) settings.set("login/formRefused", "1")
                _loginStatus.value = LoginStatus.LoggedOut
                LoginResult.Error
            }
        }
        loginJob?.complete(result)
        return result
    }

    /** Signs in again by itself when the website session ended and a user name and password are saved */
    suspend fun renewFormLogin(interactive: Boolean = true): Boolean {
        if (loginForm() == null || !hasFormCredentials()) return false
        val s = _loginStatus.value
        if (s == LoginStatus.LoggedIn) return true
        // A sign-in that failed isn't retried on every request
        if (s != LoginStatus.Pending) {
            if (settings.get("login/formRefused") == "1") return false
            val failed = maxOf(formLoginFailedAt, settings.get("login/formFailedAt").toLongOrNull() ?: 0L)
            if (System.currentTimeMillis() - failed < 30 * 60_000) return false
        }
        val r = formLogin(force = false, interactive = interactive)
        return r == LoginResult.Success || r == LoginResult.Already
    }
    @Volatile private var formLoginFailedAt = 0L

    suspend fun login(force: Boolean = false): LoginResult {
        if (loginForm() != null) return formLogin(force, interactive = true)
        val pending = loginMutex.withLock {
            if (!force && _loginStatus.value == LoginStatus.Pending) return@withLock loginJob
            if (!force && _loginStatus.value != LoginStatus.Unknown) return LoginResult.Already
            if (!canTestLogin() || (!force && !hasCredentials())) return LoginResult.Impossible
            if (force) clearCookies()
            _loginStatus.value = LoginStatus.Pending
            val d = CompletableDeferred<LoginResult>()
            loginJob = d
            null
        }
        if (pending != null) return pending.await()
        AppLog.log("[$url] Logging in…", AppLog.Level.Info)
        val ok = try {
            loginImpl?.login() ?: false
        } catch (e: Exception) {
            AppLog.log("[$url] Login error: ${e.message}", AppLog.Level.Error)
            false
        }
        _loginStatus.value = if (ok) LoginStatus.LoggedIn else LoginStatus.LoggedOut
        AppLog.log("[$url] ${if (ok) "Logged in" else "Login failed"}", if (ok) AppLog.Level.Info else AppLog.Level.Warning)
        val r = if (ok) LoginResult.Success else LoginResult.Error
        loginJob?.complete(r)
        return r
    }

    suspend fun loadTagTypes(): Boolean {
        val api = tagTypesApi() ?: return false
        val u = api.tagTypesUrl(info())
        if (u.error.isNotEmpty() || u.url.isEmpty()) return false
        val r = get(u.url, QueryType.Details)
        if (!r.ok) return false
        val (err, types) = api.parseTagTypes(r.body, r.status)
        if (err.isNotEmpty()) return false
        tagDatabase.setTagTypes(types)
        return true
    }

    private fun buildLogin(a: Auth): Login? = when (a.type) {
        "oauth2" -> OAuth2Login(a)
        "http_basic" -> object : PageTestLogin(a) {
            override fun complementHeaders(h: MutableMap<String, String>) {
                val user = settings.get("auth/pseudo")
                val pass = settings.get("auth/" + a.passwordType)
                if (user.isEmpty() && pass.isEmpty()) return
                h["Authorization"] = a.tokenType + " " + base64("$user:$pass")
            }
        }
        "get", "post" -> HttpLogin(a)
        "url" -> object : PageTestLogin(a) {
            override fun complementUrl(url: String): String {
                var out = url
                var hasQuery = '?' in url
                val getter = { k: String -> settings.get(k) }
                for (f in a.fields) {
                    if (f.key.isEmpty()) continue
                    val v = f.value(getter)
                    if (v.isEmpty()) continue
                    if ("?${f.key}=" in out || "&${f.key}=" in out) continue
                    out += (if (hasQuery) "&" else "?") + f.key + "=" + urlEncode(v)
                    hasQuery = true
                }
                return out
            }
        }
        else -> null
    }

    private open inner class PageTestLogin(val a: Auth) : Login {
        override val isTestable get() = a.maxPage > 0
        override suspend fun login(): Boolean {
            val page = Page(profile, this@Site, listOf(this@Site), SearchQuery(), a.maxPage, 20)
            page.load()
            return page.images.isNotEmpty()
        }
    }

    private inner class HttpLogin(val a: Auth) : Login {
        override val isTestable get() = a.url.isNotEmpty()

        private fun hasCookie(u: String): Boolean {
            if (a.cookie.isEmpty()) return false
            val v = WebViewCookieJar.cookies(u)[a.cookie]
            return !v.isNullOrEmpty() && v != "0"
        }

        override suspend fun login(): Boolean {
            val u = fixUrl(a.url)
            if (hasCookie(u)) return true
            val fields = ArrayList<Pair<String, String>>()
            val getter = { k: String -> settings.get(k) }
            for (f in a.fields) if (f.key.isNotEmpty()) fields.add(f.key to f.value(getter))
            if (a.csrfUrl.isNotEmpty()) {
                val r = get(fixUrl(a.csrfUrl), QueryType.Unknown, RequestOptions(autoLogin = false))
                if (!r.ok) {
                    AppLog.log("Error loading CSRF information (${r.error})", AppLog.Level.Error)
                    return false
                }
                val doc = org.jsoup.Jsoup.parse(r.body)
                for (n in a.csrfFields) {
                    val v = doc.selectFirst("input[name=$n]")?.attr("value")
                    if (v == null) AppLog.log("Could not find HTML field '$n'", AppLog.Level.Warning) else fields.add(n to v)
                }
            }
            val opts = RequestOptions(headers = a.checkHeaders, autoLogin = false)
            val body = encodeForm(fields)
            val r = if (a.type == "post") post(u, body, "application/x-www-form-urlencoded", QueryType.Unknown, opts)
            else get(u + (if ('?' in u) "&" else "?") + body, QueryType.Unknown, opts)
            var ok = hasCookie(r.url) || hasCookie("$baseUrl/")
            if (a.redirectUrl.isNotEmpty()) ok = a.redirectUrl in r.url
            return ok
        }
    }

    private inner class OAuth2Login(val a: Auth) : Login {
        private var accessToken = settings.get("auth/accessToken")
        private var refreshToken = settings.get("auth/refreshToken")
        private var accessExpiration = Dates.fromIso(settings.get("auth/accessTokenExpiration"))
        private var refreshExpiration = Dates.fromIso(settings.get("auth/refreshTokenExpiration"))

        override val isTestable
            get() = a.tokenUrl.isNotEmpty() && ((a.authType != "authorization_code" && a.authType != "pkce") || a.authorizationUrl.isNotEmpty())

        private fun now() = ZonedDateTime.now(ZoneOffset.UTC)

        override suspend fun login(): Boolean {
            val now = now()
            val accessValid = accessToken.isNotEmpty() && (accessExpiration == null || accessExpiration!! > now)
            val refreshValid = refreshToken.isNotEmpty() && (refreshExpiration == null || refreshExpiration!! > now)
            // With the password saved, signing in again is surer than a refresh the site may not offer (Sankaku)
            if (!accessValid && refreshValid && a.authType != "password_json") return refresh()
            if (accessValid && (accessExpiration != null || a.authType != "client_credentials")) return true
            return when (a.authType) {
                "client_credentials" -> postForm(arrayListOf("grant_type" to "client_credentials"))
                "password" -> {
                    val headers = HashMap<String, String>()
                    if ("pixiv.net" in a.tokenUrl) {
                        val time = Dates.format(now(), "yyyy-MM-ddTHH:mm:ss") + "+00:00"
                        headers["X-Client-Time"] = time
                        headers["X-Client-Hash"] = md5Hex(time + "28c1fdd170a5204386cb1313c7077b34f83e4aaf4aa829ce78c231e05b0bae2c")
                    }
                    postForm(arrayListOf("grant_type" to "password", "username" to settings.get("auth/pseudo"), "password" to settings.get("auth/password")), headers)
                }
                "password_json" -> {
                    val user = settings.get("auth/pseudo")
                    val exchange = settings.get("login/exchangeUrl")
                    val body = if (exchange.isNotEmpty()) jsonOf("login" to user, "password" to settings.get("auth/password"), "mfaParams" to jsonOf("login" to user))
                    else jsonOf("login" to user, "password" to settings.get("auth/password"))
                    val web = if (exchange.isNotEmpty()) mapOf("Platform" to "web-app", "Origin" to baseUrl, "Referer" to "$baseUrl/") else emptyMap()
                    postToken(body.toString(), "application/json", web) && (exchange.isEmpty() || exchangeToken(exchange))
                }
                "refresh_token" -> refresh()
                "authorization_code", "pkce" -> authorizationCode()
                else -> false
            }
        }

        override fun complementHeaders(h: MutableMap<String, String>) {
            if (accessToken.isNotEmpty()) h["Authorization"] = "Bearer $accessToken"
        }

        private fun clientCredentials(body: MutableList<Pair<String, String>>, headers: MutableMap<String, String>) {
            val key = settings.get("auth/consumerKey")
            val secret = settings.get("auth/consumerSecret")
            if (key.isEmpty() || secret.isEmpty()) return
            if (a.clientAuthentication == "header") headers["Authorization"] = "Basic " + base64(urlEncode(key) + ":" + urlEncode(secret))
            else {
                body.add("client_id" to key)
                body.add("client_secret" to secret)
            }
        }

        private suspend fun postForm(body: MutableList<Pair<String, String>>, headers: MutableMap<String, String> = HashMap()): Boolean {
            clientCredentials(body, headers)
            if (a.scopes.isNotEmpty()) body.add("scope" to a.scopes.joinToString(" "))
            return postToken(encodeForm(body), "application/x-www-form-urlencoded;charset=UTF-8", headers)
        }

        private suspend fun postToken(body: String, contentType: String, headers: Map<String, String>): Boolean {
            val h = LinkedHashMap(requestHeaders())
            h.putAll(headers)
            val r = Net.send(HttpRequest(fixUrl(settings.get("login/tokenUrl", a.tokenUrl)), "POST", body, contentType, h))
            return readResponse(r)
        }

        /** Sankaku: the sign-in token is traded for the API's own token (POST /sso/token-exchange) */
        private suspend fun exchangeToken(exchangeUrl: String): Boolean {
            val h = LinkedHashMap(requestHeaders())
            h["Accept"] = "application/vnd.sankaku.api+json;v=2"
            h["Api-Version"] = "2"
            h["Platform"] = "web-app"
            h["Client-Type"] = "non-premium"
            h["Origin"] = baseUrl
            h["Referer"] = "$baseUrl/"
            val body = jsonOf("access_token" to accessToken, "client_id" to settings.get("login/exchangeClientId"), "url" to baseUrl).toString()
            return readResponse(Net.send(HttpRequest(fixUrl(exchangeUrl), "POST", body, "application/json", h)))
        }

        private suspend fun refresh(): Boolean {
            if (refreshToken.isEmpty()) {
                AppLog.log("[$url] Cannot refresh OAuth2 token without a refresh token", AppLog.Level.Warning)
                return false
            }
            AppLog.log("[$url] Refreshing OAuth2 token...", AppLog.Level.Info)
            val body = arrayListOf("grant_type" to "refresh_token", "refresh_token" to refreshToken)
            val headers = HashMap<String, String>()
            clientCredentials(body, headers)
            return postToken(encodeForm(body), "application/x-www-form-urlencoded;charset=UTF-8", headers)
        }

        private fun jwtExpiration(token: String): ZonedDateTime? = try {
            val parts = token.split('.')
            if (parts.size != 3) null else {
                val payload = String(java.util.Base64.getUrlDecoder().decode(parts[1].padEnd((parts[1].length + 3) / 4 * 4, '=')))
                val exp = (JsonEngine.json.parseToJsonElement(payload) as? JsonObject)?.get("exp").long
                exp?.let { Instant.ofEpochSecond(it).atZone(ZoneOffset.UTC) }
            }
        } catch (e: Exception) {
            null
        }

        private fun readResponse(r: HttpResponse): Boolean {
            val j = try {
                JsonEngine.json.parseToJsonElement(r.body) as? JsonObject
            } catch (e: Exception) {
                null
            }
            if (j == null || !j.containsKey("access_token")) {
                AppLog.log("[$url] Login error: ${j?.get("error_description").str ?: j?.get("error").str ?: r.error.ifEmpty { "no access token" }}", AppLog.Level.Error)
                return false
            }
            accessToken = j["access_token"].str ?: ""
            settings.set("auth/accessToken", accessToken)
            j["refresh_token"].str?.let {
                refreshToken = it
                refreshExpiration = jwtExpiration(it)
                settings.set("auth/refreshToken", it)
            }
            val expiresIn = j["expires_in"].long ?: j["expires"].long ?: j["access_token_ttl"].long ?: 0
            accessExpiration = if (expiresIn > 0) now().plusSeconds(expiresIn) else jwtExpiration(accessToken)
            accessExpiration?.let { settings.set("auth/accessTokenExpiration", Dates.toIso(it)) } ?: settings.remove("auth/accessTokenExpiration")
            refreshExpiration?.let { settings.set("auth/refreshTokenExpiration", Dates.toIso(it)) } ?: settings.remove("auth/refreshTokenExpiration")
            return true
        }

        private suspend fun authorizationCode(): Boolean {
            val pkce = a.authType == "pkce"
            val redirectFor = if (a.urlProtocol.isNotEmpty()) fixUrl(a.oauthRedirectUrl) else "http://127.0.0.1:58923/"
            if (settings.get("auth/consumerKey").isEmpty() && !pkce && source.diskName == "Mastodon") registerMastodonApp(redirectFor)
            val key = settings.get("auth/consumerKey")
            if (key.isEmpty() && !pkce) return false
            val rnd = SecureRandom()
            val state = ByteArray(12).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }
            val verifier = base64Url(ByteArray(32).also { rnd.nextBytes(it) })
            val redirect = if (a.urlProtocol.isNotEmpty()) fixUrl(a.oauthRedirectUrl) else "http://127.0.0.1:58923/"
            val q = arrayListOf("response_type" to "code", "state" to state)
            if (key.isNotEmpty()) q.add("client_id" to key)
            if (a.urlProtocol.isEmpty()) q.add("redirect_uri" to redirect)
            if (a.scopes.isNotEmpty()) q.add("scope" to a.scopes.joinToString(" "))
            if (pkce) {
                q.add("code_challenge" to base64Url(java.security.MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())))
                q.add("code_challenge_method" to "S256")
                q.add("client" to "pixiv-android")
            }
            var authUrl = fixUrl(a.authorizationUrl)
            authUrl += (if ('?' in authUrl) "&" else "?") + encodeForm(q)
            // The in-app browser stops at the redirect (custom scheme or the local address) and hands back its URL
            val prefix = if (a.urlProtocol.isNotEmpty()) a.urlProtocol + "://" else redirect
            val back = OAuthBrowser.request(authUrl, prefix) ?: return false
            val code = urlQueryValue(back, "code")
            if (code.isEmpty()) return false
            val body = arrayListOf("grant_type" to "authorization_code", "code" to code)
            if (redirect.isNotEmpty()) body.add("redirect_uri" to redirect)
            if (pkce) {
                body.add("code_verifier" to verifier)
                body.add("include_policy" to "true")
            }
            val headers = HashMap<String, String>()
            val secret = settings.get("auth/consumerSecret")
            if (key.isNotEmpty()) {
                if (a.clientAuthentication == "header") headers["Authorization"] = "Basic " + base64(urlEncode(key) + ":" + urlEncode(secret))
                else {
                    body.add("client_id" to key)
                    if (secret.isNotEmpty()) body.add("client_secret" to secret)
                }
            }
            return postToken(encodeForm(body), "application/x-www-form-urlencoded;charset=UTF-8", headers)
        }

        /** Mastodon instances hand out OAuth client IDs to any app that asks, so nobody has to create one by hand */
        private suspend fun registerMastodonApp(redirect: String) {
            val body = encodeForm(listOf("client_name" to "Booru Grabber", "redirect_uris" to redirect, "scopes" to a.scopes.joinToString(" ").ifEmpty { "read" },
                "website" to "https://github.com/TheElevatedOne/booru-grabber"))
            val r = send(fixUrl("/api/v1/apps"), QueryType.Unknown, RequestOptions(autoLogin = false), "POST", body, "application/x-www-form-urlencoded")
            val o = runCatching { JsonEngine.json.parseToJsonElement(r.body) as? kotlinx.serialization.json.JsonObject }.getOrNull()
            val id = o?.get("client_id").str ?: ""
            if (id.isEmpty()) {
                AppLog.log("[$url] Could not register the app for sign-in: ${r.error}", AppLog.Level.Warning)
                return
            }
            settings.set("auth/consumerKey", id)
            settings.set("auth/consumerSecret", o?.get("client_secret").str ?: "")
        }
    }

    companion object {
        /** Defaults for Settings > Downloads: connections per site and seconds between requests of each kind */
        val GLOBAL_DEFAULTS = mapOf(
            "simultaneous" to 4.0, "throttle_page" to 1.0, "throttle_image" to 0.5, "throttle_thumbnail" to 0.0,
            "throttle_details" to 1.0, "throttle_retry" to 60.0,
        )

        /** Sign-in only through the website (captcha on the form, no API): session cookies taken from the in-app browser */
        val COOKIE_LOGINS: Map<String, List<String>> = mapOf("FurAffinity" to listOf("a", "b"))

        /** Sources that rate-limit or ban fast clients get slower defaults */
        val RECOMMENDED: Map<String, Map<String, Double>> = mapOf(
            "FurAffinity" to mapOf("simultaneous" to 1.0, "throttle_page" to 3.0, "throttle_details" to 2.0, "throttle_image" to 2.0, "throttle_retry" to 120.0),
            "Pixiv" to mapOf("simultaneous" to 2.0, "throttle_page" to 2.0, "throttle_details" to 2.0, "throttle_image" to 1.0, "throttle_retry" to 120.0),
            "Sankaku" to mapOf("simultaneous" to 2.0, "throttle_page" to 2.0, "throttle_details" to 2.0, "throttle_image" to 1.0),
            "E-Hentai" to mapOf("simultaneous" to 2.0, "throttle_page" to 2.0, "throttle_details" to 2.0, "throttle_image" to 1.0, "throttle_retry" to 120.0),
            "Nijie" to mapOf("simultaneous" to 1.0, "throttle_page" to 2.0, "throttle_details" to 2.0, "throttle_image" to 1.5),
            "Kemono" to mapOf("simultaneous" to 2.0, "throttle_page" to 1.5, "throttle_image" to 1.5),
            "DeviantArt" to mapOf("simultaneous" to 2.0, "throttle_page" to 2.0, "throttle_details" to 1.5),
            "Newgrounds Art" to mapOf("simultaneous" to 2.0, "throttle_page" to 2.0, "throttle_details" to 1.5),
        )

        const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"

        @Volatile private var webViewUa: String? = null

        /** The WebView's own User-Agent, so cookies from the in-app browser and Cloudflare clearances stay valid */
        fun androidUserAgent(): String = webViewUa ?: CloudflareSolver.defaultUserAgent().ifEmpty {
            "Mozilla/5.0 (Linux; Android ${android.os.Build.VERSION.RELEASE}) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
        }.also { webViewUa = it }
    }
}

/** Lets the login code open the in-app browser and wait for a redirect URL (OAuth2 authorization code flow). */
object OAuthBrowser {
    data class Pending(val url: String, val redirectPrefix: String, val result: CompletableDeferred<String?>)

    val pending = MutableStateFlow<Pending?>(null)

    suspend fun request(url: String, redirectPrefix: String): String? {
        val p = Pending(url, redirectPrefix, CompletableDeferred())
        pending.value = p
        return try {
            p.result.await()
        } finally {
            pending.value = null
        }
    }
}

private val TAGLESS_SOURCES = setOf("Kemono", "Cum.st")

/** Engines whose searches take "-tag" exclusions, with their tag limit for guests */
private val SEARCH_TAG_LIMITS = mapOf(
    "Danbooru (2.0)" to 2, "Danbooru" to 2, "Moebooru" to 6, "Gelbooru (0.2)" to 20, "Rule34.us Gelbooru" to 20,
    "E621" to 40, "Sankaku" to 4, "Shimmie" to 3, "Szurubooru" to 20,
)
