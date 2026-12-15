package io.github.theelevatedone.boorugrabber.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.regex.Pattern

object AppLog {
    enum class Level { Debug, Info, Warning, Error }
    data class Entry(val time: LocalDateTime, val level: Level, val message: String)

    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

    fun log(message: String, level: Level = Level.Info) {
        android.util.Log.println(
            when (level) {
                Level.Debug -> android.util.Log.DEBUG
                Level.Info -> android.util.Log.INFO
                Level.Warning -> android.util.Log.WARN
                Level.Error -> android.util.Log.ERROR
            }, "BooruGrabber", message
        )
        synchronized(this) {
            val list = _entries.value
            _entries.value = (if (list.size >= 2000) list.drop(500) else list) + Entry(LocalDateTime.now(), level, message)
        }
    }

    fun clear() {
        _entries.value = emptyList()
    }

    fun format(e: Entry): String = "[${e.time.format(DateTimeFormatter.ofPattern("HH:mm:ss"))}][${e.level}] ${e.message}"
}

fun String.toIntOrZero(): Int = trim().toIntOrNull() ?: trim().toDoubleOrNull()?.toInt() ?: 0
fun String.toLongOrZero(): Long = trim().toLongOrNull() ?: trim().toDoubleOrNull()?.toLong() ?: 0

fun splitSkipEmpty(s: String, sep: Char = ' '): List<String> = s.split(sep).filter { it.isNotEmpty() }
fun splitSkipEmpty(s: String, sep: String): List<String> = s.split(sep).filter { it.isNotEmpty() }

fun md5Hex(s: String): String = hashHex("MD5", s.toByteArray())
fun sha1Hex(s: String): String = hashHex("SHA-1", s.toByteArray())
fun hashHex(algo: String, data: ByteArray): String = MessageDigest.getInstance(algo).digest(data).joinToString("") { "%02x".format(it) }
fun base64(s: String): String = Base64.getEncoder().encodeToString(s.toByteArray())
fun base64Url(data: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(data)

fun urlEncode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
fun urlDecode(s: String): String = try {
    URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
} catch (e: Exception) {
    s
}

fun encodeForm(fields: List<Pair<String, String>>): String =
    fields.joinToString("&") { URLEncoder.encode(it.first, "UTF-8") + "=" + URLEncoder.encode(it.second, "UTF-8") }

private val urlRx = Pattern.compile("^https?://[^\\s/$.?#].[^\\s]*$", Pattern.CASE_INSENSITIVE)
fun isUrl(s: String) = urlRx.matcher(s).matches()

fun urlPath(url: String): String {
    var u = url
    val q = u.indexOfAny(charArrayOf('?', '#'))
    if (q >= 0) u = u.substring(0, q)
    val scheme = u.indexOf("://")
    if (scheme >= 0) {
        val slash = u.indexOf('/', scheme + 3)
        return if (slash < 0) "" else u.substring(slash)
    }
    return u
}

fun urlHost(url: String): String = try {
    URI(url).host ?: ""
} catch (e: Exception) {
    val s = url.substringAfter("://")
    s.substringBefore('/').substringBefore(':')
}

fun urlScheme(url: String): String = url.substringBefore("://", "").lowercase()

fun urlResolve(base: String, rel: String): String = try {
    URI(base).resolve(rel.replace(" ", "%20")).toString()
} catch (e: Exception) {
    rel
}

fun urlQueryValue(url: String, key: String): String {
    val q = url.substringAfter('?', "").substringBefore('#')
    for (part in q.split('&')) {
        val k = part.substringBefore('=')
        if (k == key) return urlDecode(part.substringAfter('=', ""))
    }
    return ""
}

fun urlFileName(url: String): String = urlPath(url).substringAfterLast('/')

private fun extensionOf(name: String): String {
    val dot = name.lastIndexOf('.')
    if (dot < 0) return ""
    val ext = name.substring(dot + 1).substringBefore(':')
    return if (ext.length in 1..5 && ext.all { it.isLetterOrDigit() }) ext.lowercase() else ""
}

fun getExtension(url: String): String {
    val ext = extensionOf(urlFileName(url))
    if (ext.isEmpty() || ext == "php" || ext == "html") {
        return extensionOf(url.substringAfterLast('/'))
    }
    return ext
}

fun urlSetExtension(url: String, ext: String): String {
    val q = url.indexOfAny(charArrayOf('?', '#'))
    val base = if (q < 0) url else url.substring(0, q)
    val rest = if (q < 0) "" else url.substring(q)
    val start = base.lastIndexOf('/') + 1
    val dot = base.lastIndexOf('.')
    if (dot < 0 || dot < start) return url
    val after = base.substring(dot + 1)
    val colon = after.indexOf(':')
    val suffix = if (colon < 0) "" else after.substring(colon)
    return base.substring(0, dot) + "." + ext + suffix + rest
}

fun removeCacheBuster(url: String): String {
    val q = url.indexOf('?')
    if (q < 0) return url
    return if (url.substring(q + 1).toLongOrNull() != null) url.substring(0, q) else url
}

private val knownExtensions = setOf(
    "jpg", "jpeg", "png", "gif", "webp", "avif", "bmp", "tif", "tiff", "apng", "jxl", "heic", "mp4", "webm", "mkv", "mov", "avi",
    "swf", "zip", "rar", "7z", "psd", "mp3", "ogg", "wav", "flac", "txt", "pdf"
)

fun stripFileExtensions(name: String): String {
    var n = name
    while (true) {
        val dot = n.lastIndexOf('.')
        if (dot <= 0 || n.substring(dot + 1).lowercase() !in knownExtensions) break
        n = n.substring(0, dot)
    }
    return n
}

fun wildcardRegex(w: String, ci: Boolean = true): Regex {
    val rx = StringBuilder("^")
    var i = 0
    while (i < w.length) {
        val c = w[i]
        when (c) {
            '*' -> rx.append(".*")
            '?' -> rx.append('.')
            '[' -> {
                val end = w.indexOf(']', i + 1)
                if (end < 0) rx.append("\\[") else {
                    var cls = w.substring(i + 1, end)
                    if (cls.startsWith("!")) cls = "^" + cls.substring(1)
                    rx.append("[").append(cls).append("]")
                    i = end
                }
            }
            else -> rx.append(Regex.escape(c.toString()))
        }
        i++
    }
    rx.append("$")
    return Regex(rx.toString(), if (ci) setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL) else setOf(RegexOption.DOT_MATCHES_ALL))
}

fun parseFileSize(str: String): Long {
    val m = Regex("^(\\d+(?:\\.\\d+)?)\\s*([a-zA-Z]+)$").find(str.trim())
    if (m != null) {
        val v = m.groupValues[1].toDouble()
        return when (m.groupValues[2].lowercase()) {
            "gb", "gib", "g" -> Math.round(v * 1024 * 1024 * 1024)
            "mb", "mib", "m" -> Math.round(v * 1024 * 1024)
            "kb", "kib", "k" -> Math.round(v * 1024)
            else -> Math.round(v)
        }
    }
    return str.trim().toDoubleOrNull()?.let { Math.round(it) } ?: 0
}

fun formatFileSize(size: Long): String {
    if (size <= 0) return ""
    val units = listOf("B", "KiB", "MiB", "GiB")
    var s = size.toDouble()
    var u = 0
    while (s >= 1024 && u < units.size - 1) {
        s /= 1024
        u++
    }
    return if (u == 0) "$size B" else "%.2f %s".format(s, units[u])
}

/** File type from the first bytes of a file */
fun headerExtension(data: ByteArray): String {
    fun at(off: Int, vararg b: Int) = data.size >= off + b.size && b.indices.all { (data[off + it].toInt() and 0xFF) == b[it] }
    fun str(off: Int, s: String) = data.size >= off + s.length && s.indices.all { data[off + it].toInt().toChar() == s[it] }
    return when {
        at(0, 0xFF, 0xD8, 0xFF) -> "jpg"
        at(0, 0x89, 0x50, 0x4E, 0x47) -> "png"
        str(0, "GIF8") -> "gif"
        str(0, "RIFF") && str(8, "WEBP") -> "webp"
        str(4, "ftypavif") -> "avif"
        str(4, "ftyp") -> "mp4"
        at(0, 0x1A, 0x45, 0xDF, 0xA3) -> "webm"
        str(0, "BM") -> "bmp"
        str(0, "PK") -> "zip"
        str(0, "FWS") || str(0, "CWS") || str(0, "ZWS") -> "swf"
        str(0, "8BPS") -> "psd"
        else -> ""
    }
}

// ---- JSON helpers -------------------------------------------------------------------------------

val JsonElement?.str: String?
    get() = when (this) {
        null, is JsonNull -> null
        is JsonPrimitive -> contentOrNull
        else -> toString()
    }

val JsonElement?.int: Int?
    get() = (this as? JsonPrimitive)?.let { p -> p.longOrNull?.toInt() ?: p.doubleOrNull?.toInt() ?: p.contentOrNull?.trim()?.toIntOrNull() }

val JsonElement?.long: Long?
    get() = (this as? JsonPrimitive)?.let { p -> p.longOrNull ?: p.doubleOrNull?.toLong() ?: p.contentOrNull?.trim()?.toLongOrNull() }

val JsonElement?.bool: Boolean
    get() = (this as? JsonPrimitive)?.let { p -> p.booleanOrNull ?: (p.contentOrNull?.let { it.isNotEmpty() && it != "0" && it != "false" }) } ?: false

val JsonElement?.obj: JsonObject? get() = this as? JsonObject
val JsonElement?.arr: JsonArray? get() = this as? JsonArray

fun JsonElement?.stringList(): List<String> = when (this) {
    is JsonArray -> mapNotNull { it.str }
    is JsonPrimitive -> if (isString) listOf(content) else emptyList()
    else -> emptyList()
}

fun jsonOf(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { it.first to toJson(it.second) })

fun toJson(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is JsonElement -> v
    is String -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    is Boolean -> JsonPrimitive(v)
    is Map<*, *> -> JsonObject(v.entries.associate { it.key.toString() to toJson(it.value) })
    is Iterable<*> -> JsonArray(v.map { toJson(it) })
    else -> JsonPrimitive(v.toString())
}

fun uuid(): String = java.util.UUID.randomUUID().toString()
