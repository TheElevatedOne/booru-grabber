package io.github.theelevatedone.boorugrabber.net

import io.github.theelevatedone.boorugrabber.core.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * Hitomi.la, ported from the site's own scripts (common.js, gg.js, search.js, results.js; 2026-12) with the Pupil
 * reader as a cross-check. Searching needs binary index files read with Range requests and one gallery file per
 * result, which a site model can't do, so the model asks for app-internal addresses that this answers with JSON:
 *
 *  - hitomi-api://search?q=<query>&page=<n>&per=<n> → {"total": n, "galleries": [gallery…]}
 *  - hitomi-api://gallery/<id> → {"gallery": gallery, "images": [{"url", "thumb", "width", "height", "name"}…]}
 */
object Hitomi {
    const val SCHEME = "hitomi-api://"
    private const val DOMAIN2 = "gold-usergeneratedcontent.net"
    private const val LTN = "https://ltn.$DOMAIN2"
    private const val MAX_NODE_SIZE = 464
    private const val B = 16

    private val headers = mapOf("Referer" to "https://hitomi.la/", "Origin" to "https://hitomi.la")

    suspend fun handle(req: HttpRequest): HttpResponse = withContext(Dispatchers.IO) {
        try {
            val path = req.url.removePrefix(SCHEME)
            val body = when {
                path.startsWith("search") -> {
                    val q = query(path)
                    search(q["q"].orEmpty(), q["page"]?.toIntOrNull() ?: 1, q["per"]?.toIntOrNull() ?: 25)
                }
                path.startsWith("gallery/") -> gallery(path.removePrefix("gallery/").substringBefore('?').toInt())
                else -> throw IllegalArgumentException("Unknown Hitomi request $path")
            }
            HttpResponse(200, req.url, body.toString(), mapOf("content-type" to "application/json"))
        } catch (e: Exception) {
            AppLog.log("[hitomi.la] ${e.message}", AppLog.Level.Error)
            HttpResponse(0, req.url, "", emptyMap(), e.message ?: e.toString())
        }
    }

    private fun query(path: String): Map<String, String> = path.substringAfter('?', "").split('&').filter { '=' in it }
        .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }

    // ---- HTTP ---------------------------------------------------------------------------------

    private class Bytes(val data: ByteArray, val total: Long)

    private fun fetch(url: String, range: LongRange? = null): Bytes {
        val b = Request.Builder().url(url)
        headers.forEach { (k, v) -> b.header(k, v) }
        val ua = CloudflareSolver.defaultUserAgent()
        if (ua.isNotEmpty()) b.header("User-Agent", ua)
        if (range != null) b.header("Range", "bytes=${range.first}-${range.last}")
        Net.client.newCall(b.build()).execute().use { r ->
            if (r.code == 404) return Bytes(ByteArray(0), 0)
            if (r.code != 200 && r.code != 206) throw IllegalStateException("HTTP ${r.code} for $url")
            val data = r.body.bytes()
            val total = r.header("content-range")?.substringAfter('/')?.toLongOrNull() ?: data.size.toLong()
            return Bytes(data, total)
        }
    }

    private fun text(url: String) = String(fetch(url).data, Charsets.UTF_8)

    // ---- gg.js: image servers ------------------------------------------------------------------

    private class Gg(val default: Int, val cases: Map<Int, Int>, val b: String, val at: Long) {
        fun m(g: Int) = cases[g] ?: default
    }

    @Volatile private var gg: Gg? = null

    private fun gg(): Gg {
        gg?.let { if (System.currentTimeMillis() - it.at < 5 * 60_000) return it }
        val js = text("$LTN/gg.js?_=${System.currentTimeMillis()}")
        val default = Regex("""var o = (\d+)""").find(js)?.groupValues?.get(1)?.toInt() ?: 0
        val cases = HashMap<Int, Int>()
        val pending = ArrayList<Int>()
        for (line in js.lines()) {
            Regex("""case (\d+):""").findAll(line).forEach { pending.add(it.groupValues[1].toInt()) }
            Regex("""o = (\d+); break;""").find(line)?.let { m ->
                val v = m.groupValues[1].toInt()
                pending.forEach { cases[it] = v }
                pending.clear()
            }
        }
        val b = Regex("""b: '([^']*)'""").find(js)?.groupValues?.get(1) ?: throw IllegalStateException("gg.js without b")
        return Gg(default, cases, b, System.currentTimeMillis()).also { gg = it }
    }

    /** The number common.js derives from a file hash: its last character, then the two before it, in hex */
    private fun hashNumber(hash: String): Int? {
        if (hash.length < 3) return null
        return (hash.takeLast(1) + hash.dropLast(1).takeLast(2)).toIntOrNull(16)
    }

    /** Full image: url_from_url_from_hash(id, image, 'webp') */
    private fun imageUrl(hash: String, ext: String): String {
        val g = gg()
        val n = hashNumber(hash) ?: 0
        val sub = (if (ext == "avif") "a" else "w") + (1 + g.m(n))
        return "https://$sub.$DOMAIN2/${g.b}$n/$hash.$ext"
    }

    /** Thumbnail: url_from_url_from_hash(id, image, 'webpbigtn', 'webp', 'tn') */
    private fun thumbUrl(hash: String, dir: String = "webpbigtn"): String {
        val g = gg()
        val n = hashNumber(hash) ?: 0
        val real = hash.takeLast(1) + "/" + hash.dropLast(1).takeLast(2) + "/" + hash
        return "https://${'a' + g.m(n)}tn.$DOMAIN2/$dir/$real.webp"
    }

    // ---- galleries -------------------------------------------------------------------------------

    private val infoCache = object : LinkedHashMap<Int, JSONObject>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<Int, JSONObject>?) = size > 300
    }

    private fun info(id: Int): JSONObject? {
        synchronized(infoCache) { infoCache[id]?.let { return it } }
        val js = text("$LTN/galleries/$id.js")
        if (js.isEmpty()) return null
        val o = JSONObject(js.substring(js.indexOf('{')))
        synchronized(infoCache) { infoCache[id] = o }
        return o
    }

    private fun names(o: JSONObject, key: String, field: String): List<String> {
        val a = o.optJSONArray(key) ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString(field)?.takeIf { s -> s.isNotEmpty() } }
    }

    private fun summary(o: JSONObject): JSONObject {
        val files = o.optJSONArray("files") ?: JSONArray()
        val tags = JSONArray()
        fun tag(name: String, type: String) = tags.put(JSONObject().put("name", name.replace(' ', '_')).put("type", type))
        names(o, "artists", "artist").forEach { tag(it, "artist") }
        names(o, "groups", "group").forEach { tag(it, "artist") }
        names(o, "parodys", "parody").forEach { tag(it, "copyright") }
        names(o, "characters", "character").forEach { tag(it, "character") }
        o.optJSONArray("tags")?.let { a ->
            for (i in 0 until a.length()) {
                val t = a.optJSONObject(i) ?: continue
                val prefix = when {
                    t.optString("female") == "1" -> "female:"
                    t.optString("male") == "1" -> "male:"
                    else -> ""
                }
                tag(prefix + t.optString("tag"), "general")
            }
        }
        o.optString("language").takeIf { it.isNotEmpty() && it != "null" }?.let { tag("language:$it", "meta") }
        o.optString("type").takeIf { it.isNotEmpty() }?.let { tag("type:$it", "meta") }
        val first = files.optJSONObject(0)
        val path = o.optString("galleryurl").takeIf { it.isNotEmpty() } ?: "/galleries/${o.optInt("id")}.html"
        return JSONObject()
            .put("id", o.optInt("id"))
            .put("title", o.optString("title"))
            .put("japanese_title", o.optString("japanese_title").takeIf { it != "null" } ?: "")
            .put("type", o.optString("type"))
            .put("language", o.optString("language").takeIf { it != "null" } ?: "")
            .put("date", o.optString("date"))
            .put("pages", files.length())
            .put("artists", JSONArray(names(o, "artists", "artist")))
            .put("tags", tags)
            .put("url", "https://hitomi.la$path")
            .put("thumb", first?.optString("hash")?.let { thumbUrl(it) } ?: "")
            .put("thumb_width", first?.optInt("width") ?: 0)
            .put("thumb_height", first?.optInt("height") ?: 0)
    }

    private fun gallery(id: Int): JSONObject {
        val o = info(id) ?: throw IllegalStateException("Gallery $id not found")
        val files = o.optJSONArray("files") ?: JSONArray()
        val images = JSONArray()
        for (i in 0 until files.length()) {
            val f = files.getJSONObject(i)
            val hash = f.getString("hash")
            images.put(
                JSONObject()
                    .put("url", imageUrl(hash, "webp"))
                    .put("thumb", thumbUrl(hash, "webpsmalltn"))
                    .put("width", f.optInt("width"))
                    .put("height", f.optInt("height"))
                    .put("name", f.optString("name"))
            )
        }
        return JSONObject().put("gallery", summary(o)).put("images", images)
    }

    // ---- search (results.js do_search) ------------------------------------------------------------

    private data class State(
        var area: String = "all", var tag: String = "index", var language: String = "all",
        var orderBy: String = "date", var orderByKey: String? = null, var direction: String = "desc",
    )

    private val idCache = object : LinkedHashMap<String, IntArray>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, IntArray>?) = size > 12
    }

    private fun nozomiUrl(s: State): String {
        fun enc(t: String) = URLEncoder.encode(t, "UTF-8").replace("+", "%20").replace("%3A", ":")
        val tail = enc(s.tag) + "-" + s.language + ".nozomi"
        if (s.orderBy != "date" || s.orderByKey == "published") {
            return if (s.area == "all") "$LTN/n/${s.orderBy}/${s.orderByKey}-${s.language}.nozomi"
            else "$LTN/n/${s.area}/${s.orderBy}/${s.orderByKey}/$tail"
        }
        return if (s.area == "all") "$LTN/n/$tail" else "$LTN/n/${s.area}/$tail"
    }

    private fun ints(data: ByteArray): IntArray {
        val buf = ByteBuffer.wrap(data)
        return IntArray(data.size / 4) { buf.getInt(it * 4) }
    }

    /** All gallery IDs of one nozomi file (cached) */
    private fun nozomi(s: State): IntArray {
        val url = nozomiUrl(s)
        synchronized(idCache) { idCache[url]?.let { return it } }
        val ids = ints(fetch(url).data)
        synchronized(idCache) { idCache[url] = ids }
        return ids
    }

    /** The state a term like female:big_ass, artist:x or language:english stands for (get_galleryids_for_query) */
    private fun termState(term: String, base: State): State? {
        if (':' !in term) return null
        val s = base.copy()
        val left = term.substringBefore(':')
        val right = term.substringAfter(':')
        when (left) {
            "female", "male" -> { s.area = "tag"; s.tag = term }
            "language" -> s.language = right
            else -> { s.area = left; s.tag = right }
        }
        return s
    }

    private fun idsFor(term: String, base: State): IntArray {
        termState(term, base)?.let { return nozomi(it) }
        return galleriesIndexSearch(term)
    }

    @Volatile private var galleriesVersion: Pair<String, Long>? = null

    private fun galleriesVersion(): String {
        galleriesVersion?.let { if (System.currentTimeMillis() - it.second < 10 * 60_000) return it.first }
        val v = text("$LTN/galleriesindex/version?_=${System.currentTimeMillis()}").trim()
        galleriesVersion = v to System.currentTimeMillis()
        return v
    }

    private class Node(val keys: List<ByteArray>, val datas: List<Pair<Long, Int>>, val subnodes: LongArray)

    private fun node(address: Long, version: String): Node? {
        val data = fetch("$LTN/galleriesindex/galleries.$version.index", address until address + MAX_NODE_SIZE).data
        if (data.isEmpty()) return null
        val v = ByteBuffer.wrap(data)
        val keys = ArrayList<ByteArray>()
        repeat(v.getInt()) {
            val size = v.getInt()
            if (size <= 0 || size > 32) return null
            keys.add(ByteArray(size).also { v.get(it) })
        }
        val datas = ArrayList<Pair<Long, Int>>()
        repeat(v.getInt()) { datas.add(v.getLong() to v.getInt()) }
        val subs = LongArray(B + 1) { v.getLong() }
        return Node(keys, datas, subs)
    }

    private fun compare(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val x = a[i].toInt() and 0xff
            val y = b[i].toInt() and 0xff
            if (x != y) return if (x < y) -1 else 1
        }
        return 0
    }

    /** Free text: B-tree over the first 4 bytes of the term's SHA-256 (search.js B_search) */
    private fun galleriesIndexSearch(term: String): IntArray {
        val cacheKey = "text:$term"
        synchronized(idCache) { idCache[cacheKey]?.let { return it } }
        val version = galleriesVersion()
        val key = MessageDigest.getInstance("SHA-256").digest(term.toByteArray()).copyOf(4)
        var n = node(0, version) ?: return IntArray(0)
        var found: Pair<Long, Int>? = null
        while (true) {
            if (n.keys.isEmpty()) break
            var i = 0
            var cmp = -1
            while (i < n.keys.size) {
                cmp = compare(key, n.keys[i])
                if (cmp <= 0) break
                i++
            }
            if (cmp == 0) { found = n.datas[i]; break }
            if (n.subnodes.all { it == 0L } || n.subnodes[i] == 0L) break
            n = node(n.subnodes[i], version) ?: break
        }
        val (offset, length) = found ?: return IntArray(0)
        if (length <= 0 || length > 100_000_000) return IntArray(0)
        val data = fetch("$LTN/galleriesindex/galleries.$version.data", offset until offset + length).data
        val buf = ByteBuffer.wrap(data)
        val count = buf.getInt()
        if (data.size != count * 4 + 4) return IntArray(0)
        val ids = IntArray(count) { buf.getInt() }
        synchronized(idCache) { idCache[cacheKey] = ids }
        return ids
    }

    private suspend fun search(raw: String, page: Int, per: Int): JSONObject {
        val terms = raw.lowercase().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val state = State()
        val positive = ArrayList<String>()
        val negative = ArrayList<String>()
        for (t0 in terms) {
            val t = t0.replace('_', ' ')
            val m = Regex("^(?:sort|order)by(?:key|direction)?:(.*)$").find(t)
            if (m != null) {
                val left = t.substringBefore(':')
                val right = m.groupValues[1]
                when {
                    Regex("^(?:sort|order)(?:by)?key$").matches(left) -> state.orderByKey = right.replace(Regex("[^0-9a-z]"), "")
                    right == "popular" || right == "popularity" -> state.orderBy = "popular"
                    right == "date" -> state.orderBy = "date"
                    right == "datepublished" -> { state.orderBy = "date"; state.orderByKey = "published" }
                    right == "random" || right == "rand" -> state.direction = "random"
                    left.endsWith("direction") -> state.direction = right.replace(Regex("[^0-9a-z]"), "")
                }
                continue
            }
            if (t.startsWith("-")) negative.add(t.removePrefix("-")) else positive.add(t)
        }
        positive.sortBy { if (':' in it) 0 else 1 }
        if (state.orderByKey == null) state.orderByKey = if (state.orderBy == "popular") "year" else "added"

        // One list, newest first: read only the page asked for (Range), like the home page does
        val simple = negative.isEmpty() && state.direction == "desc" && positive.size <= 1 &&
            (positive.isEmpty() || ':' in positive[0])
        val pageIds: List<Int>
        val total: Long
        if (simple) {
            val s = if (positive.isEmpty()) state else termState(positive[0], state)!!
            val start = (page - 1L) * per * 4
            val r = fetch(nozomiUrl(s), start until start + per * 4)
            pageIds = ints(r.data).toList()
            total = r.total / 4
        } else {
            var results: List<Int> = if (positive.isEmpty() || (':' !in positive[0] && state.orderByKey != "added")) {
                nozomi(state).toList()
            } else idsFor(positive.removeAt(0), state).toList()
            for (t in positive) { val set = idsFor(t, state).toHashSet(); results = results.filter { it in set } }
            for (t in negative) { val set = idsFor(t, state).toHashSet(); results = results.filterNot { it in set } }
            when (state.direction) {
                "asc", "ascending" -> results = results.reversed()
                "random", "rand" -> results = results.shuffled()
            }
            total = results.size.toLong()
            pageIds = results.drop((page - 1) * per).take(per)
        }
        val limit = Semaphore(6)
        val galleries = coroutineScope {
            pageIds.map { id -> async(Dispatchers.IO) { limit.withPermit { runCatching { info(id)?.let { summary(it) } }.getOrNull() } } }.awaitAll()
        }.filterNotNull()
        return JSONObject().put("total", total).put("galleries", JSONArray(galleries))
    }
}
