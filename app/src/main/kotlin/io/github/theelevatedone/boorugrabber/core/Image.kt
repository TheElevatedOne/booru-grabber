package io.github.theelevatedone.boorugrabber.core

import io.github.theelevatedone.boorugrabber.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.ZonedDateTime

class ImageSize(var type: SizeType = SizeType.Unknown) {
    var url = ""
    var width = 0
    var height = 0
    var fileSize = 0L
    var bitRate = 0L
    var rect = Rect()
    /** Where this size was saved (relative path) and its MD5 once known */
    var savePath = ""
    var md5 = ""

    val hasSize get() = width > 0 && height > 0

    fun toJson(): JsonObject {
        val m = LinkedHashMap<String, JsonElement>()
        if (url.isNotEmpty()) m["url"] = JsonPrimitive(url)
        if (fileSize > 0) m["fileSize"] = JsonPrimitive(fileSize)
        if (hasSize) m["size"] = jsonOf("width" to width, "height" to height)
        if (!rect.empty) m["rect"] = jsonOf("left" to rect.x, "top" to rect.y, "width" to rect.w, "height" to rect.h)
        return JsonObject(m)
    }

    fun fromJson(j: JsonElement?) {
        val o = j.obj ?: return
        o["url"].str?.let { url = it }
        o["fileSize"].long?.let { fileSize = it }
        o["size"].obj?.let { width = it["width"].int ?: 0; height = it["height"].int ?: 0 }
        o["rect"].obj?.let { rect = Rect(it["left"].int ?: 0, it["top"].int ?: 0, it["width"].int ?: 0, it["height"].int ?: 0) }
    }
}

class Image private constructor(val profile: Profile) {
    enum class LoadResult { Ok, Error, CloudflareError, NetworkError }

    var site: Site? = null
        private set
    var id: Long = 0
        private set
    private var md5_ = ""
    var name = ""
        private set
    var pageUrl = ""
        private set
    private var detailsUrl = ""
    var parentUrl = ""
        private set
    private var extensionOverride = ""
    var search: List<String> = emptyList()
        private set
    var sources: List<String> = emptyList()
        private set
    var identityJson: JsonObject = JsonObject(emptyMap())
        private set
    val data = LinkedHashMap<String, Var>()
    var tags: List<Tag> = emptyList()
        private set
    var pools: List<Pool> = emptyList()
        private set
    var isGallery = false
        private set
    var galleryImages: JsonElement? = null
        private set
    var alternativeUrls: List<String> = emptyList()
        private set
    var galleryCount = -1
        private set
    var position = 0
        private set
    private val sizes = HashMap<SizeType, ImageSize>()
    private val allSizes = ArrayList<ImageSize>()
    var parentGallery: Image? = null
        private set
    private var tokenCache: TokenMap? = null
    var detailsLoaded = false
        private set
    private val detailsMutex = Mutex()
    private var detailsRetries = 0
    var extensions: List<String> = emptyList()
        private set
    private var extensionIndex = 0

    init {
        for (t in listOf(SizeType.Full, SizeType.Sample, SizeType.Thumbnail)) {
            val s = ImageSize(t)
            sizes[t] = s
            allSizes.add(s)
        }
    }

    /** A unique key for lists and selection */
    val key: String get() = "${site?.url}|$id|${md5_}|${url()}"

    val md5: String get() = md5_.ifEmpty { size(SizeType.Full).md5 }

    fun size(s: SizeType): ImageSize = sizes[if (s == SizeType.Unknown) SizeType.Full else s]!!
    fun url(s: SizeType = SizeType.Full) = size(s).url
    val fileUrl get() = url(SizeType.Full)
    val width get() = size(SizeType.Full).width
    val height get() = size(SizeType.Full).height
    val fileSize get() = size(SizeType.Full).fileSize
    val createdAt: ZonedDateTime? get() = (data["date"] as? Var.Date)?.v
    val dateRaw: String get() = data["date_raw"]?.toString() ?: ""
    val extension: String get() = getExtension(url()).lowercase().ifEmpty { extensionOverride }
    val isVideo: Boolean get() = extension in setOf("mp4", "webm", "mkv", "mov")
    val isAnimated: String
        get() {
            val e = extension
            if (e == "gif" || e == "apng") return e
            if (e == "png" && (hasTag("animated") || hasTag("animated_png"))) return "apng"
            return ""
        }
    val rating: String get() = data["rating"]?.toString() ?: ""
    val score: String get() = data["score"]?.toString() ?: ""
    val author: String get() = data["author"]?.toString() ?: ""

    fun identity(withId: Boolean = false): JsonObject =
        if (identityJson.isEmpty() && withId) jsonOf("id" to id.toString()) else identityJson

    fun hasTag(tag: String): Boolean {
        val t = tag.trim()
        return tags.any { it.text.equals(t, true) }
    }

    fun tagNames(namespaces: Boolean = false) = tags.map { (if (namespaces && !it.type.isUnknown) it.type.name + ":" else "") + it.text }

    val hasUnknownTag get() = tags.isEmpty() || tags.any { it.type.isUnknown }

    fun preferredDisplaySize(): SizeType {
        val originals = profile.settings.getBool("Save/downloadoriginals", true)
        val viewSample = profile.settings.getBool("Viewer/viewSamples", false)
        val isZip = getExtension(url(SizeType.Full)) == "zip"
        return if (url(SizeType.Sample).isNotEmpty() && (!originals || viewSample || isZip || isUnviewable(url(SizeType.Full)))) SizeType.Sample else SizeType.Full
    }

    private fun isUnviewable(u: String) = getExtension(u) in setOf("swf", "psd", "zip", "rar", "7z")

    /** Best thumbnail: medias with the thumbnail's type, up to w x h */
    fun mediaForSize(w: Int, h: Int, thumbnail: Boolean = false): ImageSize {
        var best: ImageSize? = null
        val thumbExt = getExtension(url(SizeType.Thumbnail))
        for (m in allSizes) {
            if (!m.hasSize || m.width > w || m.height > h || m.url.isEmpty()) continue
            if (best != null && !bigger(m.width, m.height, best.width, best.height)) continue
            if (thumbnail && getExtension(m.url) != thumbExt) continue
            best = m
        }
        return best ?: size(SizeType.Thumbnail)
    }

    fun nextExtension(): String {
        val current = getExtension(url())
        while (extensionIndex < extensions.size) {
            val next = extensions[extensionIndex++].trim()
            if (next.isNotEmpty() && next != current) return next
        }
        return ""
    }

    fun setUrl(u: String) {
        size(SizeType.Full).fileSize = 0
        size(SizeType.Full).url = u
        refreshTokens()
    }

    fun setSize(w: Int, h: Int, s: SizeType) {
        size(s).width = w
        size(s).height = h
        refreshTokens()
    }

    fun setFileSize(fs: Long, s: SizeType) {
        size(s).fileSize = fs
        refreshTokens()
    }

    fun setFileExtension(ext: String) {
        size(SizeType.Full).url = urlSetExtension(size(SizeType.Full).url, ext)
        refreshTokens()
    }

    fun setMd5(m: String) {
        if (md5_.isEmpty()) md5_ = m
        size(SizeType.Full).md5 = m
        refreshTokens()
    }

    fun setParentGallery(g: Image) {
        parentGallery = g
        if (search.isEmpty()) search = g.search
        refreshTokens()
    }

    fun refreshTokens() {
        tokenCache = null
    }

    private fun init() {
        val s = site
        if (s != null) {
            val info = s.info()
            val api = s.detailsApi()
            if (api != null) {
                val u = kotlinx.coroutines.runBlocking { api.detailsUrl(id, md5_, identityJson, info) }
                if (u.error.isEmpty() && u.url.isNotEmpty()) detailsUrl = s.fixUrl(u.url)
            }
            if (pageUrl.isEmpty()) {
                val html = s.source.api("Html")
                if (html != null && html != api && html.canLoadDetails) {
                    val u = kotlinx.coroutines.runBlocking { html.detailsUrl(id, md5_, identityJson, info) }
                    if (u.error.isEmpty()) pageUrl = u.url
                }
                if (pageUrl.isEmpty()) pageUrl = detailsUrl
            }
            pageUrl = s.fixUrl(pageUrl)
            if (detailsUrl.isEmpty()) detailsUrl = pageUrl
        }
        val defStatic = listOf("jpg", "png", "gif", "jpeg", "webm", "swf", "mp4")
        val defAnimated = listOf("mp4", "webm", "gif", "jpg", "png", "jpeg", "swf")
        val animated = listOf("gif", "animated_gif", "mp4", "animated_png", "webm", "animated", "video").any { hasTag(it) }
        extensions = if (animated) profile.settings.getList("extensionRotationAnimated", defAnimated) else profile.settings.getList("extensionRotationStatic", defStatic)
        extensionIndex = 0
    }

    // ---- serialization -----------------------------------------------------------------------

    fun write(): JsonObject {
        val m = LinkedHashMap<String, JsonElement>()
        site?.let { m["website"] = JsonPrimitive(it.url) }
        parentGallery?.let { m["gallery"] = it.write() }
        val sz = LinkedHashMap<String, JsonElement>()
        for ((t, n) in listOf(SizeType.Full to "full", SizeType.Sample to "sample", SizeType.Thumbnail to "thumbnail")) {
            val j = size(t).toJson()
            if (j.isNotEmpty()) sz[n] = j
        }
        if (sz.isNotEmpty()) m["sizes"] = JsonObject(sz)
        m["name"] = JsonPrimitive(name)
        m["id"] = JsonPrimitive(id.toString())
        m["md5"] = JsonPrimitive(md5_)
        m["tags"] = JsonArray(tags.map { it.toJson() })
        m["url"] = JsonPrimitive(url())
        m["search"] = JsonArray(search.map { JsonPrimitive(it) })
        if (pageUrl.isNotEmpty()) m["page_url"] = JsonPrimitive(pageUrl)
        if (sources.isNotEmpty()) m["sources"] = JsonArray(sources.map { JsonPrimitive(it) })
        val d = data.mapValues { it.value.toJson() }.filterValues { it !is JsonNull }
        if (d.isNotEmpty()) m["data"] = JsonObject(d)
        if (identityJson.isNotEmpty()) m["identity"] = identityJson
        if (isGallery) m["type"] = JsonPrimitive("gallery")
        galleryImages?.let { if (it is JsonArray) m["gallery_images"] = it }
        if (alternativeUrls.isNotEmpty()) m["file_url_alternatives"] = JsonArray(alternativeUrls.map { JsonPrimitive(it) })
        if (position > 0) m["position"] = JsonPrimitive(position)
        return JsonObject(m)
    }

    // ---- tokens ---------------------------------------------------------------------------------

    val tokens: TokenMap
        get() = tokenCache ?: generateTokens().also { tokenCache = it }

    private fun generateTokens(): TokenMap {
        val settings = profile.settings
        val t = LinkedHashMap<String, Token>()
        val details = HashMap<String, MutableList<String>>()
        fun d(k: String) = details.getOrPut(k) { ArrayList() }
        val pool = Regex("pool:(\\d+)").find(search.joinToString(" "))
        t["pool"] = Token(Var.Str(pool?.groupValues?.get(1) ?: ""))
        val fileName = urlFileName(url())
        val dot = fileName.lastIndexOf('.')
        t["filename"] = Token(Var.Str(urlDecode(if (dot < 0) "" else stripFileExtensions(fileName.substring(0, dot)))))
        t["website"] = Token(Var.Str(site?.url ?: ""))
        t["websitename"] = Token(Var.Str(site?.name ?: ""))
        t["md5"] = Token(Var.Str(md5))
        t["md5_forced"] = Token.lazy { Var.Str(size(SizeType.Full).md5) }
        t["id"] = Token(Var.IntV(id))
        t["height"] = Token(Var.IntV(height.toLong()))
        t["width"] = Token(Var.IntV(width.toLong()))
        t["mpixels"] = Token(Var.IntV(width.toLong() * height))
        t["ratio"] = Token(Var.DoubleV(if (width == height) 1.0 else if (height > 0) width.toDouble() / height else 0.0))
        t["url_file"] = Token(Var.Str(url()))
        t["url_original"] = Token(Var.Str(url(SizeType.Full)))
        t["url_sample"] = Token(Var.Str(url(SizeType.Sample)))
        t["url_thumbnail"] = Token(Var.Str(url(SizeType.Thumbnail)))
        t["url_page"] = Token(Var.Str(pageUrl))
        t["source"] = Token(Var.Str(sources.firstOrNull() ?: ""))
        t["sources"] = Token(Var.ListV(sources))
        t["filesize"] = Token(Var.IntV(fileSize))
        t["name"] = Token(Var.Str(name))
        t["position"] = if (position > 0) Token(Var.IntV(position.toLong())) else Token(Var.Str(""))
        var i = 0
        while (i < 10 || i < search.size) {
            t["search_${i + 1}"] = Token(Var.Str(search.getOrElse(i) { "" }))
            i++
        }
        t["search"] = Token(Var.Str(search.joinToString(" ")))
        for (tag in tags) d("allos").add(tag.text.replace(" ", "_"))
        val filtered = profile.removedTags.filterTags(tags)
        val ignored = profile.ignored
        for (tag in filtered) {
            d(if (ignored.any { it.equals(tag.text, true) }) "general" else tag.type.name).add(tag.text)
            d("alls").add(tag.text)
            d("alls_namespaces").add(tag.type.name)
        }
        if (settings.getBool("Save/copyright_useshorter", true)) {
            val copyrights = ArrayList<String>()
            for (cop in d("copyright")) {
                var found = false
                for (ci in copyrights.indices) {
                    val c = copyrights[ci]
                    if (c.startsWith(cop.take(c.length)) || cop.startsWith(c.take(cop.length))) {
                        if (cop.length < c.length) copyrights[ci] = cop
                        found = true
                    }
                }
                if (!found) copyrights.add(cop)
            }
            details["copyright"] = copyrights
        }
        t["general"] = Token(Var.ListV(d("general")), "keepAll", "", "")
        t["artist"] = Token(Var.ListV(d("artist")), "keepAll", "anonymous", "multiple artists")
        t["contributor"] = Token(Var.ListV(d("contributor")), "keepAll", "none", "multiple")
        t["copyright"] = Token(Var.ListV(d("copyright")), "keepAll", "misc", "crossover")
        t["character"] = Token(Var.ListV(d("character")), "keepAll", "unknown", "group")
        t["model"] = Token(Var.ListV(d("model") + d("idol")), "keepAll", "unknown", "multiple")
        t["photo_set"] = Token(Var.ListV(d("photo_set")), "keepAll", "unknown", "multiple")
        t["species"] = Token(Var.ListV(d("species")), "keepAll", "unknown", "multiple")
        t["meta"] = Token(Var.ListV(d("meta")), "keepAll", "none", "multiple")
        t["lore"] = Token(Var.ListV(d("lore")), "keepAll", "none", "multiple")
        t["allos"] = Token(Var.ListV(d("allos")))
        t["allo"] = Token(Var.Str(d("allos").joinToString(" ")))
        t["tags"] = Token(Var.Tags(filtered))
        t["all"] = Token(Var.ListV(d("alls")))
        t["all_namespaces"] = Token(Var.ListV(d("alls_namespaces")))
        var ext = extension
        if (settings.getBool("Save/noJpeg", true) && ext == "jpeg") ext = "jpg"
        t["ext"] = Token(Var.Str(ext), Var.Str("jpg"))
        t["filetype"] = Token(Var.Str(ext), Var.Str("jpg"))
        parentGallery?.let { g -> t["gallery"] = Token.lazy { Var.MapV(g.tokens) } }
        for ((k, v) in data) t[k] = if (k == "rating") Token(v, Var.Str("unknown")) else Token(v)
        if ("rating" !in t) t["rating"] = Token(Var.Str("unknown"))
        for ((key, list) in getCustoms(settings)) {
            t[key] = Token(Var.ListV(filtered.map { it.text }.filter { tg -> list.any { it.equals(tg, true) } }))
        }
        val snapshot = HashMap(t)
        t["app"] = Token.lazy {
            val metas = ArrayList<String>()
            val inMd5 = profile.md5Exists(snapshot.value("md5").toString()).isNotEmpty()
            if (inMd5) metas.addAll(listOf("inMd5List", "downloaded"))
            val names = filtered.map { it.text }.toSet()
            if (profile.favorites.value.any { it.name in names }) metas.add("favorited")
            if (profile.monitors.value.any { it.query.toString() in names }) metas.add("monitored")
            Var.ListV(metas)
        }
        t["app_branch"] = Token(Var.Str("release"))
        t["app_version"] = Token(Var.Str(BuildConfig.VERSION_NAME))
        return t
    }

    // ---- details --------------------------------------------------------------------------------

    suspend fun loadDetails(rateLimit: Boolean = false): LoadResult = detailsMutex.withLock {
        val s = site
        if (detailsLoaded || detailsUrl.isEmpty() || s == null || s.detailsApi() == null) return LoadResult.Ok
        var tries = 0
        while (true) {
            val r = s.get(detailsUrl, if (rateLimit || tries > 0) QueryType.Retry else QueryType.Details)
            if ((r.status == 429 || r.status == 503 || r.status == 509) && !r.isCloudflare && tries < 3) {
                tries++
                continue
            }
            if (r.isCloudflare) {
                AppLog.log("Cloudflare check on '$pageUrl'", AppLog.Level.Error)
                return LoadResult.CloudflareError
            }
            val api = s.detailsApi() ?: return LoadResult.Error
            if (!r.ok && !(api.parseDetailsErrors && r.body.isNotEmpty())) {
                if (!r.canceled) AppLog.log("Loading details error for '$pageUrl': ${r.error}", AppLog.Level.Error)
                return LoadResult.NetworkError
            }
            val info = s.info()
            val ret = api.parseDetails(r.body, r.status, info)
            if (ret.error.isNotEmpty()) {
                AppLog.log("Error parsing details of '$pageUrl': ${ret.error}", AppLog.Level.Warning)
                return LoadResult.Error
            }
            ret.image?.let { raw ->
                val full = fromRaw(s, raw, profile)
                ret.tags = full.tags
                ret.imageUrl = full.url()
                ret.createdAt = full.createdAt
                if (full.sources.isNotEmpty()) ret.sources = full.sources
            }
            if (ret.pools.isNotEmpty()) pools = ret.pools
            if (ret.tags.isNotEmpty()) {
                tags = ret.tags
                s.tagDatabase.setTags(ret.tags)
                profile.addAutoComplete(ret.tags)
            }
            ret.createdAt?.let { data["date"] = Var.Date(it) }
            if (ret.sources.isNotEmpty()) sources = ret.sources
            if (ret.imageUrl.isNotEmpty()) {
                val before = url()
                val newUrl = s.fixUrl(ret.imageUrl, before)
                size(SizeType.Full).url = newUrl
                if (before != newUrl && getExtension(before) != getExtension(newUrl)) size(SizeType.Full).fileSize = 0
            }
            detailsLoaded = true
            refreshTokens()
            loadUgoiraDetails(s)
            return LoadResult.Ok
        }
        @Suppress("UNREACHABLE_CODE") LoadResult.Ok
    }

    /** Pixiv animations come as a zip of frames; their delays are needed to convert it to a video */
    suspend fun loadUgoiraDetails(siteIn: Site? = site) {
        val s = siteIn ?: return
        if (extension != "zip" || !profile.settings.getBool("Save/ConvertUgoira", true) || "ugoira_metadata" in data) return
        val ep = s.endpoint("ugoira_details") ?: return
        val u = ep.url(identity(true), 1, 1, PageInformation(), s.info())
        if (u.url.isEmpty()) return
        AppLog.log("Loading ugoira details from `${u.url}`", AppLog.Level.Info)
        val r = s.get(s.fixUrl(u.url), QueryType.Details, RequestOptions(headers = u.headers))
        if (!r.ok) {
            AppLog.log("Loading ugoira details error: ${r.error}", AppLog.Level.Error)
            return
        }
        ep.parseAny(r.body, r.status)?.let { data["ugoira_metadata"] = Var.Json(it) }
    }

    /** (frame file, delay in ms) of an ugoira */
    fun ugoiraFrames(): List<Pair<String, Int>> {
        val meta = (data["ugoira_metadata"] as? Var.Json)?.v as? JsonObject ?: return emptyList()
        val frames = meta["frames"] as? JsonArray ?: return emptyList()
        return frames.mapNotNull { f ->
            val o = f as? JsonObject ?: return@mapNotNull null
            (o["file"].str ?: "") to (o["delay"].int ?: 100)
        }
    }

    fun detailsPairs(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        if (id > 0) out.add("ID" to id.toString())
        if (md5.isNotEmpty()) out.add("MD5" to md5)
        site?.let { out.add("Site" to it.name) }
        if (rating.isNotEmpty()) out.add("Rating" to rating)
        if (score.isNotEmpty()) out.add("Score" to score)
        if (author.isNotEmpty()) out.add("Author" to author)
        createdAt?.let { out.add("Date" to Dates.format(it.withZoneSameInstant(java.time.ZoneId.systemDefault()), "yyyy-MM-dd HH:mm")) }
        if (width > 0) out.add("Size" to "$width × $height")
        if (fileSize > 0) out.add("File size" to formatFileSize(fileSize))
        if (extension.isNotEmpty()) out.add("Type" to extension.uppercase())
        if (isGallery) out.add("Gallery" to if (galleryCount > 0) "$galleryCount files" else "yes")
        sources.forEach { out.add("Source" to it) }
        pools.forEach { out.add("Pool" to it.name.ifEmpty { it.id.toString() }) }
        if (pageUrl.isNotEmpty()) out.add("Page" to pageUrl)
        if (url().isNotEmpty()) out.add("File" to url())
        return out
    }

    companion object {
        private fun inRange(w: Int, h: Int, lo: Int, hi: Int) = maxOf(w, h) in lo..hi

        private fun bigger(w1: Int, h1: Int, w2: Int, h2: Int): Boolean {
            if (w1 > 0 && h1 > 0 && w2 <= 0 && h2 <= 0) return true
            if (w1 > 0 && h1 > 0 && w2 > 0 && h2 > 0) return w1 > w2 && h1 > h2
            if (w1 > 0 && w2 > 0) return w1 > w2
            if (h1 > 0 && h2 > 0) return h1 > h2
            return false
        }

        private fun ratingName(v: String) = mapOf("g" to "general", "s" to "safe", "q" to "questionable", "e" to "explicit")[v] ?: v.lowercase()

        private fun applyTransforms(d: MutableMap<String, String>, data: MutableMap<String, Var>, tags: MutableList<Tag>) {
            fun take(key: String, fn: (String) -> Unit) {
                val v = d[key]
                if (v != null && key !in data && v.isNotEmpty()) {
                    d.remove(key)
                    fn(v)
                }
            }
            take("parent_id") { data["parentid"] = Var.IntV(it.toLongOrZero()) }
            take("creator_id") { data["authorid"] = Var.IntV(it.toLongOrZero()) }
            for (k in listOf("author", "status", "score")) take(k) { data[k] = Var.Str(it) }
            take("rating") { data["rating"] = Var.Str(ratingName(it)) }
            for (k in listOf("has_children", "has_note", "has_comments")) take(k) { data[k] = Var.Bool(it == "true") }
            for (type in listOf("general", "artist", "character", "copyright", "model", "species", "meta")) {
                take("tags_$type") { v -> splitSkipEmpty(v).forEach { tags.add(Tag(it.replace("&amp;", "&"), TagType(type))) } }
            }
            take("tags") { v ->
                if (tags.isNotEmpty()) return@take
                val raw = v.replace(Regex("[\r\n\t]+"), " ")
                val spaces = raw.count { it == ' ' }
                val commas = Regex(", ").findAll(raw).count()
                val byComma = commas >= 10 || (commas > 0 && (spaces - commas) / commas < 2)
                val list = if (byComma) splitSkipEmpty(raw, ", ") else splitSkipEmpty(raw)
                for (tg0 in list) {
                    val tg = tg0.replace("&amp;", "&")
                    val colon = tg.indexOf(':')
                    if (colon >= 0) {
                        when (tg.substring(0, colon).lowercase()) {
                            "user" -> { data["author"] = Var.Str(tg.substring(colon + 1)); continue }
                            "score" -> { data["score"] = Var.Str(tg.substring(colon + 1)); continue }
                            "size" -> continue
                            "rating" -> { data["rating"] = Var.Str(ratingName(tg.substring(colon + 1))); continue }
                        }
                    }
                    tags.add(Tag(tg))
                }
            }
            take("created_at") { v ->
                Dates.parse(v)?.let { data["date"] = Var.Date(it) }
                data["date_raw"] = Var.Str(v)
            }
            take("date") { v ->
                Dates.fromIso(v, false)?.let { data["date"] = Var.Date(it) }
                data["date_raw"] = Var.Str(v)
            }
        }

        fun fromRaw(site: Site, raw: RawImage, profile: Profile, search: List<String> = emptyList(), parentUrl: String = ""): Image {
            val img = Image(profile)
            img.site = site
            img.parentUrl = parentUrl
            val d = LinkedHashMap(raw.d)
            img.data.putAll(raw.data)
            img.identityJson = raw.identity
            img.galleryImages = raw.galleryImages
            img.alternativeUrls = raw.alternativeUrls.toList()
            val tags = raw.tags.toMutableList()
            applyTransforms(d, img.data, tags)
            fun get(k: String) = d[k] ?: ""
            img.isGallery = get("type") == "gallery"
            img.md5_ = get("md5")
            img.name = get("name")
            img.search = search.ifEmpty { splitSkipEmpty(get("search")) }
            img.id = get("id").trim().toLongOrNull() ?: get("id").trim().toDoubleOrNull()?.toLong() ?: 0
            img.sources = when {
                d.containsKey("sources") -> splitSkipEmpty(d["sources"]!!, '\n')
                get("source").isNotEmpty() -> listOf(get("source"))
                else -> emptyList()
            }
            img.galleryCount = if ("gallery_count" in d) get("gallery_count").trim().toIntOrNull() ?: -1 else -1
            img.position = get("position").toIntOrZero()
            for ((type, prefix) in listOf(SizeType.Full to "", SizeType.Sample to "sample_", SizeType.Thumbnail to "preview_")) {
                val s = img.sizes[type]!!
                val urlKey = (prefix.ifEmpty { "file_" }) + "url"
                if (get(urlKey).isNotEmpty()) s.url = removeCacheBuster(site.fixUrl(get(urlKey)))
                val w = get(prefix + "width").toIntOrZero()
                val h = get(prefix + "height").toIntOrZero()
                if (w > 0 && h > 0) {
                    s.width = w; s.height = h
                }
                s.fileSize = get(prefix + "file_size").toLongOrZero()
                val rect = get(prefix + "rect")
                if (rect.isNotEmpty()) {
                    val r = rect.split(';')
                    if (r.size == 4) s.rect = Rect(r[0].toIntOrZero(), r[1].toIntOrZero(), r[2].toIntOrZero(), r[3].toIntOrZero())
                }
            }
            val medias = ArrayList<ImageSize>()
            for (m in raw.medias) {
                val media = ImageSize(m.type).apply {
                    url = m.url; width = m.width; height = m.height; fileSize = m.fileSize; bitRate = m.bitRate; rect = m.rect
                }
                img.allSizes.add(media)
                medias.add(media)
                if (m.type != SizeType.Unknown) {
                    img.sizes[m.type] = media
                    continue
                }
                val thumb = img.sizes[SizeType.Thumbnail]!!
                if (!thumb.hasSize || (inRange(m.width, m.height, 150, 300) &&
                        (bigger(m.width, m.height, thumb.width, thumb.height) || !inRange(thumb.width, thumb.height, 150, 300)))
                ) img.sizes[SizeType.Thumbnail] = media
                val sample = img.sizes[SizeType.Sample]!!
                if (inRange(m.width, m.height, 500, 1500) && bigger(m.width, m.height, sample.width, sample.height)) img.sizes[SizeType.Sample] = media
                val full = img.sizes[SizeType.Full]!!
                if (bigger(m.width, m.height, full.width, full.height)) img.sizes[SizeType.Full] = media
            }
            if (img.sizes[SizeType.Full]!!.url.isEmpty() && medias.isNotEmpty()) {
                var best: ImageSize? = null
                for (m in medias) if (m.url.isNotEmpty() && (best == null || bigger(m.width, m.height, best.width, best.height))) best = m
                best?.let { img.sizes[SizeType.Full] = it }
            }
            if ("page_url" in d) img.pageUrl = site.fixUrl(site.fixLoginUrl(d["page_url"]!!))
            img.tags = tags
            val unknown = tags.filter { it.type.isUnknown }.map { it.text }
            if (unknown.isNotEmpty()) {
                val types = site.tagDatabase.getTagTypes(unknown)
                for (t in img.tags) types[t.text]?.let { t.type = it }
            }
            val full = img.sizes[SizeType.Full]!!
            val u = full.url
            val ext = getExtension(u)
            val dExt = get("ext")
            if (dExt.isNotEmpty()) {
                if (ext != dExt) {
                    full.url = urlSetExtension(u, dExt)
                    img.extensionOverride = dExt
                }
            } else if (ext == "jpg" && img.url(SizeType.Thumbnail).isNotEmpty()) {
                var fixed = false
                val previewExt = getExtension(img.url(SizeType.Thumbnail))
                if (img.url(SizeType.Sample).isNotEmpty()) {
                    val sampleExt = getExtension(img.url(SizeType.Sample))
                    if (sampleExt != "jpg" && sampleExt != "png" && sampleExt != ext && previewExt == ext) {
                        full.url = urlSetExtension(u, sampleExt)
                        fixed = true
                    }
                }
                if (!fixed) {
                    when {
                        (img.hasTag("swf") || img.hasTag("flash")) && ext != "swf" -> img.setFileExtension("swf")
                        (img.hasTag("gif") || img.hasTag("animated_gif")) && ext != "webm" && ext != "mp4" -> img.setFileExtension("gif")
                        img.hasTag("mp4") && ext != "gif" && ext != "webm" -> img.setFileExtension("mp4")
                        img.hasTag("animated_png") && ext != "webm" && ext != "mp4" -> img.setFileExtension("png")
                        (img.hasTag("webm") || img.hasTag("animated")) && ext != "gif" && ext != "mp4" -> img.setFileExtension("webm")
                    }
                }
            } else if ("MB // gif\" height=\"" in get("image") && ext != "gif") {
                full.url = urlSetExtension(u, "gif")
            } else if (ext == "webm" && img.hasTag("mp4")) {
                full.url = urlSetExtension(u, "mp4")
            }
            full.url = removeCacheBuster(full.url)
            img.init()
            return img
        }

        fun read(j: JsonElement?, profile: Profile): Image? {
            val o = j.obj ?: return null
            val site = profile.site(o["website"].str ?: "") ?: return null
            val img = Image(profile)
            img.site = site
            o["gallery"].obj?.let { g -> read(g, profile)?.let { img.parentGallery = it } }
            o["sizes"].obj?.let { s ->
                img.sizes[SizeType.Full]!!.fromJson(s["full"])
                img.sizes[SizeType.Sample]!!.fromJson(s["sample"])
                img.sizes[SizeType.Thumbnail]!!.fromJson(s["thumbnail"])
            }
            img.tags = (o["tags"] as? JsonArray)?.map { Tag.fromJson(it) } ?: emptyList()
            img.search = o["search"].stringList()
            img.sources = o["sources"].stringList()
            img.name = o["name"].str ?: ""
            img.id = o["id"].str?.toLongOrNull() ?: 0
            img.md5_ = o["md5"].str ?: ""
            img.pageUrl = o["page_url"].str ?: ""
            img.isGallery = o["type"].str == "gallery"
            img.position = o["position"].int ?: 0
            (o["gallery_images"] as? JsonArray)?.let { img.galleryImages = it }
            img.alternativeUrls = o["file_url_alternatives"].stringList()
            o["data"].obj?.forEach { (k, v) ->
                img.data[k] = if (k == "date" && v is JsonPrimitive && v.isString) Dates.fromIso(v.content)?.let { Var.Date(it) } ?: Var.Str(v.content) else Var.fromJson(v)
            }
            o["identity"].obj?.let { img.identityJson = it }
            val u = o["file_url"].str ?: o["url"].str ?: ""
            if (u.isNotEmpty()) img.sizes[SizeType.Full]!!.url = u
            img.init()
            return img
        }
    }
}
