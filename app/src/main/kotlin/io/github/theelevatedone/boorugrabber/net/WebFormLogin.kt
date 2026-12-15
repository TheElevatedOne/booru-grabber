package io.github.theelevatedone.boorugrabber.net

import io.github.theelevatedone.boorugrabber.core.AppLog
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * Signs in through a website's own login form, for sites with no app sign-in whose form carries a captcha
 * (FurAffinity: POST /login with name, pass and a Cloudflare Turnstile token). An off-screen WebView opens the form,
 * fills in the user name and password, waits for the captcha to pass by itself and submits; the session cookies then
 * land in the shared cookie store. If the captcha wants a click, the same page shows up in a small pop-up that closes
 * itself once signed in.
 */
object WebFormLogin {
    class Form(
        val path: String,
        val form: String,
        val userField: String,
        val passField: String,
        val captchaField: String?,
        /** Cookie that only exists once signed in */
        val sessionCookie: String,
    )

    /** Taken from a recorded sign-in (www.furaffinity.net HAR, 2026-12-15) */
    val FORMS = mapOf(
        "FurAffinity" to Form("/login", "#login-form", "name", "pass", "cf-turnstile-response", "a"),
    )

    sealed class Result {
        data class Success(val userAgent: String) : Result()
        /** [refused]: the site turned the user name or password down */
        data class Failed(val message: String, val refused: Boolean = false) : Result()
    }

    private fun step(f: Form, user: String, pass: String, submit: Boolean) = """(function(){
        if (document.readyState !== 'complete') return 'loading';
        var form = document.querySelector(${JSONObject.quote(f.form)});
        var text = document.body ? document.body.innerText : '';
        var err = '';
        var box = document.querySelector('.notice-message, .redirect-message, .error, .errorbox, .alert, #login-error');
        if (box && box.innerText.trim()) err = box.innerText.trim();
        if (!err) { var m = text.match(/[^.\n]*(erroneous|incorrect|invalid|wrong|failed|not found)[^.\n]*/i); if (m) err = m[0].trim(); }
        if (!form) {
            if (window._cf_chl_opt || /just a moment|verifying you are human|security verification/i.test(document.title + ' ' + text.slice(0, 2000))) return 'check';
            return err ? 'error:' + err.slice(0, 300) : 'other';
        }
        function put(n, v) {
            var e = form.querySelector('[name="' + n + '"]');
            if (!e || e.value === v) return;
            e.value = v;
            e.dispatchEvent(new Event('input', {bubbles: true}));
            e.dispatchEvent(new Event('change', {bubbles: true}));
        }
        put(${JSONObject.quote(f.userField)}, ${JSONObject.quote(user)});
        put(${JSONObject.quote(f.passField)}, ${JSONObject.quote(pass)});
        ${if (f.captchaField != null) "var c = form.querySelector('[name=\"${f.captchaField}\"]'); if (!c || !c.value) return err ? 'error:' + err.slice(0, 300) : 'captcha';" else ""}
        if (!$submit) return err ? 'error:' + err.slice(0, 300) : 'ready';
        if (window.__bgSubmitted) return 'submitted';
        window.__bgSubmitted = true;
        if (form.requestSubmit) form.requestSubmit(); else form.submit();
        return 'submitted';
    })()"""

    /**
     * Signs in to [baseUrl] with [user] and [pass]. [interactive]: the pop-up may show if the captcha wants the user
     * (only while the app is on screen). The old session cookies are dropped first.
     */
    suspend fun login(siteName: String, baseUrl: String, f: Form, user: String, pass: String, oldCookies: List<String>, interactive: Boolean = true): Result {
        val host = baseUrl.substringAfter("://").substringBefore('/')
        WebViewCookieJar.remove(host, oldCookies)
        AppLog.log("[$host] Signing in through the website…", AppLog.Level.Info)
        val webView = CloudflareSolver.newWebView(baseUrl.trimEnd('/') + f.path)
        val ua = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { webView.settings.userAgentString }
        var challenge: CloudflareSolver.Challenge? = null
        try {
            val start = System.currentTimeMillis()
            val hiddenMs = CloudflareSolver.backgroundSeconds * 1000L + 15_000
            var submits = 0
            var lastSubmitAt = 0L
            var lastError = ""
            while (true) {
                delay(700)
                val now = System.currentTimeMillis()
                if (challenge?.cancelled?.isCompleted == true) return Result.Failed("Cancelled")
                if (WebViewCookieJar.cookies(baseUrl.trimEnd('/') + "/")[f.sessionCookie].orEmpty().isNotEmpty()) {
                    delay(500)
                    WebViewCookieJar.flush()
                    AppLog.log("[$host] Signed in", AppLog.Level.Info)
                    return Result.Success(ua)
                }
                // The page reloads after each submit: allow a new one only after it came back without signing in
                val canSubmit = submits < 3 && now - lastSubmitAt > 4_000
                val state = CloudflareSolver.eval(webView, step(f, user, pass, canSubmit))
                when {
                    state == "submitted" && canSubmit && now - lastSubmitAt > 4_000 -> { submits++; lastSubmitAt = now }
                    state.startsWith("error:") && submits > 0 && now - lastSubmitAt > 2_000 -> {
                        lastError = state.removePrefix("error:")
                        AppLog.log("[$host] Sign-in refused: $lastError", AppLog.Level.Warning)
                        return Result.Failed(lastError, refused = true)
                    }
                }
                if (submits >= 3 && now - lastSubmitAt > 8_000) return Result.Failed(lastError.ifEmpty { "The site did not accept the sign-in" })
                if (challenge == null && now - start > hiddenMs) {
                    if (!interactive || !CloudflareSolver.inForeground) return Result.Failed("The captcha did not pass by itself; sign in while the app is open")
                    AppLog.log("[$host] The sign-in captcha needs you; showing it", AppLog.Level.Info)
                    challenge = CloudflareSolver.Challenge(
                        host, webView, "Signing in to $siteName",
                        "Tap the checkbox if there is one. Your user name and password are already filled in; this closes by itself.",
                    )
                    CloudflareSolver._visible.value = challenge
                }
                if (challenge != null && now - start > hiddenMs + 180_000) return Result.Failed("Timed out")
            }
            @Suppress("UNREACHABLE_CODE") return Result.Failed("")
        } finally {
            if (challenge != null) CloudflareSolver._visible.compareAndSet(challenge, null)
            CloudflareSolver.destroy(webView)
        }
    }
}
