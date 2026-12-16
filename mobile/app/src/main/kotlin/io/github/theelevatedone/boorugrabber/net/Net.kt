package io.github.theelevatedone.boorugrabber.net

import android.webkit.CookieManager
import io.github.theelevatedone.boorugrabber.core.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** OkHttp cookies stored in the WebView's CookieManager, so sign-ins in the in-app browser work for requests. */
object WebViewCookieJar : CookieJar {
    private val manager: CookieManager? by lazy {
        try {
            CookieManager.getInstance().also { it.setAcceptCookie(true) }
        } catch (e: Throwable) {
            null
        }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val m = manager ?: return
        val u = url.toString()
        cookies.forEach { m.setCookie(u, it.toString()) }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val raw = manager?.getCookie(url.toString()) ?: return emptyList()
        return raw.split(";").mapNotNull { Cookie.parse(url, it.trim()) }
    }

    fun cookies(url: String): Map<String, String> {
        val raw = manager?.getCookie(url) ?: return emptyMap()
        return raw.split(";").map { it.trim() }.filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
    }

    /** "name=value; ..." cookie line for a host */
    fun add(host: String, cookie: String) {
        val m = manager ?: return
        var c = cookie.trim()
        if (!c.contains("domain=", true)) c += "; domain=$host"
        if (!c.contains("path=", true)) c += "; path=/"
        m.setCookie("https://$host/", c)
    }

    fun clear(host: String) {
        val m = manager ?: return
        for (scheme in listOf("https", "http")) {
            val raw = m.getCookie("$scheme://$host/") ?: continue
            for (part in raw.split(";")) {
                val name = part.trim().substringBefore('=')
                if (name.isEmpty()) continue
                for (domain in listOf(host, ".$host", ".${host.substringAfter('.')}")) {
                    m.setCookie("$scheme://$host/", "$name=; Max-Age=0; path=/; domain=$domain")
                }
                m.setCookie("$scheme://$host/", "$name=; Max-Age=0; path=/")
            }
        }
        m.flush()
    }

    /** Drops the cookies called [names] of [host] and its parent domain */
    fun remove(host: String, names: List<String>) {
        val m = manager ?: return
        val parent = host.substringAfter('.')
        for (scheme in listOf("https", "http")) for (name in names) {
            for (domain in listOf(host, ".$host", ".$parent", parent)) m.setCookie("$scheme://$host/", "$name=; Max-Age=0; path=/; domain=$domain")
            m.setCookie("$scheme://$host/", "$name=; Max-Age=0; path=/")
        }
        m.flush()
    }

    fun flush() = manager?.flush()
}

class HttpRequest(
    val url: String,
    val method: String = "GET",
    val body: String = "",
    val contentType: String = "",
    val headers: Map<String, String> = emptyMap(),
    /** Save the body to this file instead of reading it into memory */
    val saveTo: File? = null,
    val progress: ((Long, Long) -> Unit)? = null,
)

class HttpResponse(
    val status: Int,
    val url: String,
    val body: String,
    val headers: Map<String, String>,
    val error: String = "",
    val canceled: Boolean = false,
    val bytes: Long = 0,
) {
    val ok get() = error.isEmpty() && status in 200..399
    val isCloudflare: Boolean
        get() = (status == 403 || status == 503 || status == 429) &&
            (headers["server"]?.contains("cloudflare", true) == true || headers["cf-mitigated"] != null ||
                body.contains("cf-browser-verification") || body.contains("challenge-platform") ||
                body.contains("<title>Just a moment") || body.contains("ddos-guard", true))
}

object Net {
    @Volatile var timeoutSeconds = 60L

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(WebViewCookieJar)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    /** Client for thumbnails and the viewer (Coil, ExoPlayer) */
    val mediaClient: OkHttpClient by lazy { client.newBuilder().addInterceptor(CloudflareSolver.Interceptor).build() }

    suspend fun send(req: HttpRequest): HttpResponse = withContext(Dispatchers.IO) {
        if (req.url.startsWith(Hitomi.SCHEME)) return@withContext Hitomi.handle(req)
        val builder = try {
            Request.Builder().url(req.url)
        } catch (e: IllegalArgumentException) {
            return@withContext HttpResponse(0, req.url, "", emptyMap(), "Invalid URL: ${req.url}")
        }
        for ((k, v) in req.headers) if (v.isNotEmpty()) builder.header(k, v)
        if (req.method == "POST") {
            val ct = req.contentType.ifEmpty { req.headers["Content-Type"] ?: "application/x-www-form-urlencoded" }
            builder.post(req.body.toRequestBody(ct.toMediaTypeOrNull()))
        }
        val call = client.newCall(builder.build())
        try {
            call.await().use { resp -> read(resp, req) }
        } catch (e: CancellationException) {
            call.cancel()
            throw e
        } catch (e: IOException) {
            HttpResponse(0, req.url, "", emptyMap(), e.message ?: "Network error", canceled = call.isCanceled())
        }
    }

    private fun read(resp: Response, req: HttpRequest): HttpResponse {
        val headers = resp.headers.toMultimap().mapValues { it.value.joinToString(", ") }.mapKeys { it.key.lowercase() }
        val finalUrl = resp.request.url.toString()
        val err = if (resp.isSuccessful) "" else "HTTP ${resp.code}${if (resp.message.isNotEmpty()) " " + resp.message else ""}"
        val body = resp.body
        if (req.saveTo != null && resp.isSuccessful) {
            val total = body.contentLength()
            var done = 0L
            req.saveTo.parentFile?.mkdirs()
            body.byteStream().use { input ->
                req.saveTo.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - lastReport > 150) {
                            lastReport = now
                            req.progress?.invoke(done, total)
                        }
                    }
                }
            }
            req.progress?.invoke(done, if (total > 0) total else done)
            return HttpResponse(resp.code, finalUrl, "", headers, err, bytes = done)
        }
        val text = try {
            body.string()
        } catch (e: IOException) {
            return HttpResponse(resp.code, finalUrl, "", headers, e.message ?: "Read error")
        }
        return HttpResponse(resp.code, finalUrl, text, headers, err)
    }
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) = cont.resume(response)
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }
    })
    cont.invokeOnCancellation { cancel() }
}

/** Per-site throttling: a concurrency cap, and a minimum interval between requests of each kind. */
class Scheduler {
    @Volatile var maxConcurrency = 10
        set(value) {
            field = value.coerceAtLeast(1)
            semaphore = Semaphore(field)
        }
    @Volatile private var semaphore = Semaphore(10)
    private val intervals = HashMap<Int, Long>()
    private val last = HashMap<Int, Long>()
    private val pausedUntil = HashMap<Int, Long>()
    private val locks = HashMap<Int, Mutex>()

    fun setInterval(type: Int, ms: Long) = synchronized(this) { intervals[type] = ms }

    fun pause(type: Int, ms: Long) = synchronized(this) { pausedUntil[type] = System.currentTimeMillis() + ms }

    private fun lock(type: Int) = synchronized(this) { locks.getOrPut(type) { Mutex() } }

    suspend fun <T> run(type: Int, block: suspend () -> T): T {
        lock(type).withLock {
            while (true) {
                val wait = synchronized(this) {
                    val now = System.currentTimeMillis()
                    maxOf((last[type] ?: 0L) + (intervals[type] ?: 0L) - now, (pausedUntil[type] ?: 0L) - now)
                }
                if (wait <= 0) break
                delay(wait)
            }
            synchronized(this) { last[type] = System.currentTimeMillis() }
        }
        return semaphore.withPermit { block() }
    }
}

fun logNet(msg: String) = AppLog.log(msg, AppLog.Level.Debug)
