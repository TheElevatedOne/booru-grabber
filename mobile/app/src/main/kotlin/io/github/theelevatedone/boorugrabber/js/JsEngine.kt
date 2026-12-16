package io.github.theelevatedone.boorugrabber.js

import android.content.Context
import io.github.theelevatedone.boorugrabber.core.AppLog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.concurrent.Executors

/**
 * The shared JavaScript context: bootstrap.js, helper.js and every source's model.js. All work runs on one
 * thread with a big stack, like the desktop app's main-thread engine.
 */
object JsEngine {
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(null, r, "booru-js", 32L * 1024 * 1024) }
    val dispatcher: CoroutineDispatcher = executor.asCoroutineDispatcher()
    private val bridge = HostBridge()
    private var js: QuickJs? = null
    private var appContext: Context? = null

    val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun engine(): QuickJs {
        js?.let { return it }
        val ctx = appContext ?: error("JsEngine.init() not called")
        val q = QuickJs(bridge)
        q.eval(ctx.assets.open("bootstrap.js").bufferedReader().readText(), "bootstrap.js")
        try {
            q.eval(ctx.assets.open("sites/helper.js").bufferedReader().readText(), "helper.js")
        } catch (e: Exception) {
            AppLog.log("JavaScript helper file could not be loaded: ${e.message}", AppLog.Level.Error)
        }
        js = q
        return q
    }

    suspend fun <T> run(block: (QuickJs) -> T): T = withContext(dispatcher) {
        try {
            block(engine())
        } finally {
            bridge.reset()
        }
    }

    fun <T> runBlockingJs(block: (QuickJs) -> T): T = runBlocking { run(block) }

    /** Loads a model.js; returns its JSON description or null. */
    suspend fun loadSource(disk: String, code: String): JsonObject? = run { q ->
        try {
            q.call("__bgLoad", disk, code, timeoutMs = 10000)?.let { json.parseToJsonElement(it) as? JsonObject }
        } catch (e: JsException) {
            AppLog.log("Error loading source '$disk': ${e.message}", AppLog.Level.Error)
            null
        }
    }

    /** Calls apis[apiKey].<what>(...args); JS errors come back as JsResult.error. */
    suspend fun call(disk: String, apiKey: String, what: String, args: List<JsonElement>): JsResult = run { q ->
        try {
            val r = q.call("__bgCall", disk, apiKey, what, JsonArray(args).toString(), timeoutMs = 30000)
            val el = if (r == null) JsonNull else json.parseToJsonElement(r)
            val err = (el as? JsonObject)?.get("__error")
            if (err is JsonPrimitive) JsResult(null, err.content) else JsResult(el, null)
        } catch (e: Exception) {
            JsResult(null, e.message ?: "JavaScript error")
        }
    }

    /** Evaluates a filename/condition script with the tokens as variables. */
    fun evalWith(vars: JsonObject, script: String): JsResult = runBlockingJs { q ->
        try {
            val r = q.call("__bgEvalWith", vars.toString(), script, timeoutMs = 5000)
            val el = r?.let { json.parseToJsonElement(it) } as? JsonObject
            val err = el?.get("__error")
            if (err is JsonPrimitive) JsResult(null, err.content) else JsResult(el?.get("ok") ?: JsonNull, null)
        } catch (e: Exception) {
            JsResult(null, e.message)
        }
    }
}

data class JsResult(val value: JsonElement?, val error: String?) {
    val ok get() = error == null
}
