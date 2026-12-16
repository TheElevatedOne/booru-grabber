package io.github.theelevatedone.boorugrabber.net

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import io.github.theelevatedone.boorugrabber.core.AppLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * Passes Cloudflare / DDoS-Guard browser checks the way NClient and Mihon do: a WebView loads the site in the background
 * and most checks pass by themselves. When one wants a click (Turnstile), a small pop-up shows that same WebView and closes
 * by itself as soon as the check passes. The clearance cookie lands in the shared CookieManager, which OkHttp uses too;
 * it only works with the WebView's own User-Agent, which is returned.
 */
object CloudflareSolver {
    lateinit var appContext: Context

    /** A check that needs the user, shown by MainActivity */
    class Challenge(
        val host: String,
        val webView: WebView,
        val title: String = "Checking $host",
        val message: String = "The site wants to make sure you are not a bot. Tap the checkbox if there is one; this closes by itself.",
    ) {
        val cancelled = CompletableDeferred<Unit>()
        fun cancel() { cancelled.complete(Unit) }
    }

    internal val _visible = MutableStateFlow<Challenge?>(null)
    val visible: StateFlow<Challenge?> = _visible

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val inFlight = HashMap<String, Deferred<String?>>()
    private val solvedAt = ConcurrentHashMap<String, Long>()
    private val failedAt = ConcurrentHashMap<String, Long>()
    @Volatile private var startedActivities = 0

    /** The pop-up can only be shown while the app is on screen */
    val inForeground get() = startedActivities > 0

    fun init(app: Application) {
        appContext = app
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { startedActivities++ }
            override fun onActivityStopped(a: Activity) { startedActivities = (startedActivities - 1).coerceAtLeast(0) }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    fun defaultUserAgent(): String = try {
        WebSettings.getDefaultUserAgent(appContext)
    } catch (e: Throwable) {
        ""
    }

    /**
     * Passes the check of [url]'s site; the WebView User-Agent on success, null otherwise. Requests that hit the check at
     * the same time share one solve; a check that just passed isn't solved again, one that just failed isn't retried.
     */
    /** Seconds a check may take in the background before the pop-up is shown (Settings > Network) */
    @Volatile var backgroundSeconds = 15

    suspend fun solve(url: String, interactive: Boolean = true): String? {
        val host = hostOf(url)
        val now = System.currentTimeMillis()
        solvedAt[host]?.let { if (now - it < 10_000) return defaultUserAgent() }
        failedAt[host]?.let { if (now - it < 60_000) return null }
        val job = synchronized(inFlight) {
            inFlight[host]?.takeIf { it.isActive } ?: scope.async { doSolve(url, host, interactive) }.also { inFlight[host] = it }
        }
        return job.await()
    }

    private suspend fun doSolve(url: String, host: String, interactive: Boolean): String? {
        val before = clearanceOf(url)
        AppLog.log("[$host] Passing the browser check in the background…", AppLog.Level.Info)
        val webView = newWebView(url)
        val ua = withContext(Dispatchers.Main) { webView.settings.userAgentString }
        try {
            var solved = waitSolved(webView, url, before, backgroundSeconds * 1000L) == true
            if (!solved && interactive && inForeground) {
                // Wants a click: show the same page in a small pop-up that closes when the check passes
                AppLog.log("[$host] The browser check needs you; showing it", AppLog.Level.Info)
                val challenge = Challenge(host, webView)
                _visible.value = challenge
                solved = waitSolved(webView, url, before, 180_000, challenge.cancelled) == true
                _visible.value = null
            }
            WebViewCookieJar.flush()
            if (solved) solvedAt[host] = System.currentTimeMillis() else failedAt[host] = System.currentTimeMillis()
            AppLog.log(
                "[$host] Browser check ${if (solved) "passed" else "not passed; try again, or open the site in the in-app browser"}",
                if (solved) AppLog.Level.Info else AppLog.Level.Warning
            )
            return if (solved) ua else null
        } finally {
            _visible.compareAndSet(_visible.value?.takeIf { it.webView === webView }, null)
            destroy(webView)
        }
    }

    /** An off-screen WebView with a real viewport, so a site's scripts run like in a visible browser */
    @SuppressLint("SetJavaScriptEnabled")
    internal suspend fun newWebView(url: String): WebView = withContext(Dispatchers.Main) {
        WebView(appContext).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = false
            }
            android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            val dm = appContext.resources.displayMetrics
            measure(View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.EXACTLY))
            layout(0, 0, dm.widthPixels, dm.heightPixels)
            loadUrl(url)
        }
    }

    internal suspend fun destroy(webView: WebView) = withContext(Dispatchers.Main) {
        (webView.parent as? android.view.ViewGroup)?.removeView(webView)
        webView.stopLoading()
        webView.destroy()
    }

    /** Runs [js] in the page; its result without JSON quotes ("" when the page is still loading) */
    internal suspend fun eval(webView: WebView, js: String): String = withContext(Dispatchers.Main) {
        if (webView.progress < 100) return@withContext ""
        suspendCancellableCoroutine { cont ->
            webView.evaluateJavascript(js) { r ->
                val v = try { if (r == null || r == "null") "" else org.json.JSONTokener(r).nextValue().toString() } catch (e: Exception) { r ?: "" }
                if (cont.isActive) cont.resume(v)
            }
        }
    }

    /** true once passed within [timeoutMs], null when still pending */
    private suspend fun waitSolved(webView: WebView, url: String, before: String?, timeoutMs: Long, cancelled: CompletableDeferred<Unit>? = null): Boolean? = withTimeoutOrNull(timeoutMs) {
        while (true) {
            delay(700)
            if (cancelled?.isCompleted == true) return@withTimeoutOrNull false
            val clearance = clearanceOf(url)
            if (clearance != null && clearance != before) {
                delay(500)
                return@withTimeoutOrNull true
            }
            // Some checks set no new cookie: the page simply stops being a check page
            if (pageState(webView) == "ok") return@withTimeoutOrNull true
        }
        @Suppress("UNREACHABLE_CODE") null
    }

    private fun clearanceOf(url: String): String? {
        val c = WebViewCookieJar.cookies(url)
        return c["cf_clearance"] ?: c["__ddg2_"] ?: c["__ddg1_"] ?: c["__ddgid_"]
    }

    private const val CHECK_JS = """(function(){
        if (document.readyState !== 'complete') return 'loading';
        var t = (document.title || '').toLowerCase();
        if (t.indexOf('just a moment') >= 0 || t.indexOf('attention required') >= 0 || t.indexOf('ddos-guard') >= 0 || t.indexOf('checking') >= 0 || t === '') return 'check';
        if (window._cf_chl_opt || /cf_chl_opt|challenge-error-text|cf-turnstile-response|security verification|verifying you are human/i.test(document.documentElement.innerHTML)) return 'check';
        if (document.querySelector('#challenge-form, #challenge-running, #challenge-stage, #cf-challenge-running, .cf-turnstile, #turnstile-wrapper, .ddg-captcha, #ddg-captcha')) return 'check';
        return 'ok';
    })()"""

    private suspend fun pageState(webView: WebView): String = withContext(Dispatchers.Main) {
        if (webView.progress < 100) return@withContext "loading"
        suspendCancellableCoroutine { cont ->
            webView.evaluateJavascript(CHECK_JS) { r -> if (cont.isActive) cont.resume(r?.trim('"') ?: "") }
        }
    }

    private fun hostOf(url: String) = url.substringAfter("://").substringBefore('/').substringBefore(':')

    /** Responses that are a browser check rather than the page or file asked for */
    fun isChallenge(code: Int, server: String?, mitigated: String?, contentType: String?): Boolean =
        (code == 403 || code == 503 || code == 429) && contentType?.contains("html", true) == true &&
            (server?.contains("cloudflare", true) == true || server?.contains("ddos-guard", true) == true || mitigated != null)

    /**
     * For thumbnails, the viewer and videos (Coil, ExoPlayer), which don't go through Site: on a check, pass it and
     * retry once with the WebView's User-Agent that the clearance belongs to.
     */
    object Interceptor : okhttp3.Interceptor {
        override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
            val req = chain.request()
            val resp = chain.proceed(req)
            if (!isChallenge(resp.code, resp.header("server"), resp.header("cf-mitigated"), resp.header("content-type"))) return resp
            resp.close()
            val url = req.url
            val ua = kotlinx.coroutines.runBlocking { solve("${url.scheme}://${url.host}/") } ?: return chain.proceed(req)
            return chain.proceed(req.newBuilder().header("User-Agent", ua).build())
        }
    }
}
