package io.github.theelevatedone.boorugrabber.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.ceil

/** A search: tags, or a gallery to open, or a source endpoint with its inputs. */
data class SearchQuery(
    val tags: List<String> = emptyList(),
    val gallery: Image? = null,
    val endpoint: String = "",
    val input: JsonObject = JsonObject(emptyMap()),
    val urls: Map<String, String> = emptyMap(),
    val download: Boolean = false,
) {
    override fun toString(): String = when {
        gallery != null -> "Gallery ${gallery.name.ifEmpty { gallery.id.toString() }}"
        endpoint.isNotEmpty() -> endpoint + " " + input.toString()
        else -> tags.joinToString(" ")
    }

    fun toJson(): JsonObject {
        val m = LinkedHashMap<String, JsonElement>()
        m["tags"] = JsonArray(tags.map { JsonPrimitive(it) })
        gallery?.let { m["gallery"] = it.write() }
        if (endpoint.isNotEmpty()) {
            m["endpoint"] = JsonPrimitive(endpoint)
            m["input"] = input
        }
        if (urls.isNotEmpty()) m["urls"] = JsonObject(urls.mapValues { JsonPrimitive(it.value) })
        return JsonObject(m)
    }

    companion object {
        fun fromJson(j: JsonElement?, profile: Profile): SearchQuery {
            val o = j.obj ?: return SearchQuery(splitSkipEmpty(j.str ?: ""))
            return SearchQuery(
                o["tags"].stringList(),
                o["gallery"].obj?.let { Image.read(it, profile) },
                o["endpoint"].str ?: "",
                o["input"].obj ?: JsonObject(emptyMap()),
                o["urls"].obj?.mapValues { it.value.str ?: "" } ?: emptyMap(),
            )
        }
    }
}

/** One page of results of a site: tries the site's APIs in order until one works. */
class Page(
    val profile: Profile,
    val site: Site,
    sites: List<Site>,
    query: SearchQuery,
    val page: Int = 1,
    val limit: Int = 25,
    postFilters: List<String> = emptyList(),
    smart: Boolean = false,
    last: PageInformation = PageInformation(),
) {
    var query = query
        private set
    val errors = ArrayList<String>()
    /** "-tag" exclusions added to the site request only */
    private var searchExclusions: List<String> = emptyList()
    private val pageApis = ArrayList<PageApi>()
    private var current = 0
    private var htmlApi = -1

    init {
        if (query.gallery == null && query.endpoint.isEmpty()) {
            var tags = query.tags.toMutableList()
            // Modifiers of the other sites of the search that this one doesn't know
            val modifiers = ArrayList<String>()
            for (s in sites) s.apis.firstOrNull()?.let { modifiers.addAll(it.modifiers) }
            site.apis.firstOrNull()?.let { a -> modifiers.removeAll(a.modifiers.toSet()) }
            for (mod in modifiers) {
                if (tags.remove(mod)) AppLog.log("[${site.url}] Unsupported modifier removed from search: $mod", AppLog.Level.Warning)
            }
            val isLink = tags.size == 1 && isUrl(tags[0])
            if (!isLink && site.tagless && site.settings.getBool("search/underscoresToSpaces", true)) {
                // Sites without tags search their text: "loona_helluva_boss" only matches as "loona helluva boss"
                tags = tags.map { it.replace('_', ' ').trim() }.filter { it.isNotEmpty() }.toMutableList()
            } else if (!isLink && !query.download && profile.settings.getBool("Search/blacklistInSearch", true)) {
                // Blacklisted tags (one per line) are left out by the site itself, as many as its tag limit allows;
                // the rest are still hidden from the results here. Only the request gets them: the images' search
                // (%search% in filenames) stays what was typed
                val room = (site.searchTagLimit - tags.size).coerceAtLeast(0)
                searchExclusions = profile.blacklist.value.lines()
                    .filter { l -> ' ' !in l && '*' !in l && !l.startsWith("-") && l.isNotBlank() && "-$l" !in tags }
                    .take(room).map { "-$it" }
            }
            this.query = query.copy(tags = tags)
        }
        val pf = PostFilter(postFilters, profile.settings)
        var apis = site.loggedInApis()
        if (this.query.download) apis = apis.sortedByDescending { it.searchGivesFiles }
        for (api in apis) {
            if (this.query.endpoint.isNotEmpty() && api.endpoint(this.query.endpoint) == null) continue
            if (this.query.gallery != null && !api.canLoadGallery) continue
            pageApis.add(PageApi(this, api, pf, smart, last))
            if (api.name == "Html" && htmlApi < 0) htmlApi = pageApis.size - 1
        }
    }

    private val cur get() = pageApis.getOrNull(current.coerceIn(0, maxOf(0, pageApis.size - 1)))

    val isValid get() = pageApis.isNotEmpty()

    suspend fun load(rateLimit: Boolean = false): Boolean {
        current = 0
        errors.clear()
        if (pageApis.isEmpty()) {
            errors.add("No available API to perform the request.")
            return false
        }
        while (true) {
            val api = pageApis[current]
            val ok = api.load(rateLimit && current == 0)
            if (ok) return true
            errors.addAll(api.errors)
            if (current + 1 < pageApis.size) {
                AppLog.log("[${site.url}] Loading using ${api.api.name} failed. Retry using ${pageApis[current + 1].api.name}.", AppLog.Level.Warning)
                current++
                continue
            }
            errors.add("No valid source of the site returned result.")
            AppLog.log("[${site.url}] No valid source of the site returned result: ${errors.joinToString("; ")}", AppLog.Level.Warning)
            return false
        }
    }

    fun setLastPage(info: PageInformation) = pageApis.forEach { it.setLastPage(info) }
    fun pageInformation() = cur?.pageInformation() ?: PageInformation()
    val images: List<Image> get() = cur?.images ?: emptyList()
    val tags: List<Tag>
        get() = if (htmlApi >= 0 && pageApis[htmlApi].tags.isNotEmpty()) pageApis[htmlApi].tags else cur?.tags ?: emptyList()
    val wiki: String
        get() = if (htmlApi >= 0 && pageApis[htmlApi].wiki.isNotEmpty()) pageApis[htmlApi].wiki else cur?.wiki ?: ""
    val url get() = cur?.url ?: ""
    val urls: Map<String, String> get() = pageApis.filter { it.url.isNotEmpty() }.associate { it.api.name to it.url }

    fun imagesCount(guess: Boolean = true): Int {
        val c = cur ?: return -1
        if (htmlApi >= 0 && !c.imagesCountSafe) pageApis[htmlApi].imagesCount(guess).let { if (it >= 0) return it }
        return c.imagesCount(guess)
    }

    fun pagesCount(guess: Boolean = true): Int {
        val c = cur ?: return -1
        if (htmlApi >= 0 && !c.pagesCountSafe) pageApis[htmlApi].pagesCount(guess).let { if (it >= 0) return it }
        return c.pagesCount(guess)
    }

    fun maxPagesCount(): Int = cur?.maxPagesCount() ?: -1
    val hasNext get() = cur?.hasNext() ?: false
    val pageImageCount get() = cur?.pageImageCount ?: 0
    val filteredImageCount get() = cur?.filteredImageCount ?: 0
    val apiName get() = cur?.api?.name ?: ""
    val highLimit get() = cur?.api?.maxLimit ?: 0

    inner class PageApi(private val parent: Page, val api: Api, private val postFilter: PostFilter, private val smart: Boolean, private var last: PageInformation) {
        var url = ""
            private set
        private var headers: Map<String, String> = emptyMap()
        private var isPost = false
        private var payload = ""
        private var fixedUrl = ""
        val errors = ArrayList<String>()
        val images = ArrayList<Image>()
        var tags: List<Tag> = emptyList()
            private set
        var wiki = ""
            private set
        private var urlNextPage = ""
        private var urlPrevPage = ""
        private var imagesCount_ = -1
        private var maxImagesCount = -1
        private var pagesCount_ = -1
        var imagesCountSafe = false
            private set
        var pagesCountSafe = false
            private set
        var pageImageCount = 0
            private set
        var filteredImageCount = 0
            private set

        init {
            if (last.nextPage.isNotEmpty() && last.page == page - 1) fixedUrl = last.nextPage
            else if (last.previousPage.isNotEmpty() && last.page == page + 1) fixedUrl = last.previousPage
        }

        private val perPage get() = if (api.forcedLimit > 0) api.forcedLimit else limit

        private suspend fun updateUrls() {
            errors.clear()
            var u: String
            val fromQuery = query.urls[api.name]
            if (fromQuery != null) {
                u = fromQuery
            } else if (query.tags.size == 1 && isUrl(query.tags[0]) && !api.searchHandlesUrls) {
                u = query.tags[0]
            } else {
                val info = site.info()
                val ep = api.endpoint(query.endpoint)
                var ret = when {
                    ep != null -> ep.url(query.input, page, limit, last, info)
                    query.gallery != null -> {
                        val g = query.gallery!!
                        api.galleryUrl(g.id.toString(), g.md5, g.identity(), page, limit, info)
                    }
                    else -> api.pageUrl((query.tags + searchExclusions).joinToString(" "), page, limit, last, info)
                }
                if (fixedUrl.isNotEmpty()) ret = ret.copy(error = "", url = fixedUrl)
                if (ret.error.isNotEmpty()) errors.add(ret.error)
                u = ret.url
                headers = ret.headers
                isPost = ret.isPost
                payload = ret.payload
            }
            url = site.fixUrl(u)
        }

        fun setLastPage(info: PageInformation) {
            last = info
            fixedUrl = when {
                info.nextPage.isNotEmpty() && info.page == page - 1 -> info.nextPage
                info.previousPage.isNotEmpty() && info.page == page + 1 -> info.previousPage
                else -> ""
            }
        }

        fun pageInformation(): PageInformation {
            var minId = 0L
            var maxId = 0L
            var minDate = ""
            var maxDate = ""
            for (img in images) {
                if (img.id > maxId || maxId == 0L) maxId = img.id
                if (img.id < minId || minId == 0L) minId = img.id
                val d = img.dateRaw
                if (d > maxDate || maxDate.isEmpty()) maxDate = d
                if (d < minDate || minDate.isEmpty()) minDate = d
            }
            return PageInformation(page, minId, maxId, minDate, maxDate, urlPrevPage, urlNextPage)
        }

        suspend fun load(rateLimit: Boolean): Boolean {
            updateUrls()
            if (url.isEmpty()) {
                for (e in errors) AppLog.log("[${site.url}][${api.name}] $e", AppLog.Level.Warning)
                if (errors.isEmpty()) errors.add("No URL for this request")
                return false
            }
            images.clear()
            tags = emptyList()
            pageImageCount = 0
            filteredImageCount = 0
            imagesCount_ = -1; maxImagesCount = -1; pagesCount_ = -1
            imagesCountSafe = false; pagesCountSafe = false
            val g = query.gallery
            if (g != null && query.endpoint.isEmpty() && page == 1 && (g.galleryImages as? JsonArray)?.isNotEmpty() == true) {
                return applyParsed(api.parseEmbeddedGallery(g.galleryImages!!, site.info()), true)
            }
            AppLog.log("[${site.url}][${api.name}] Loading page $url", AppLog.Level.Info)
            var retries = 0
            var limitRate = rateLimit
            while (true) {
                val type = if (limitRate) QueryType.Retry else QueryType.List
                val opts = RequestOptions(headers = headers)
                val r = if (isPost) site.post(url, payload, headers["Content-Type"] ?: "", type, opts) else site.get(url, type, opts)
                val ep = api.endpoint(query.endpoint)
                val isGallery = g != null
                val parseErrors = ep?.parseErrors ?: if (isGallery) api.parseGalleryErrors else api.parsePageErrors
                if (r.isCloudflare) {
                    errors.add("Cloudflare check: open the site in the in-app browser (site settings → Sign in), then search again")
                    AppLog.log("[${site.url}][${api.name}] Cloudflare check", AppLog.Level.Error)
                    return false
                }
                if ((r.status == 429 || r.status == 503 || r.status == 509) && retries < 3) {
                    retries++
                    limitRate = true
                    continue
                }
                if (r.body.isEmpty() || (!r.ok && !parseErrors)) {
                    if (!r.canceled) errors.add(r.error.ifEmpty { "Empty response" })
                    return false
                }
                val offset = (page - 1) * limit
                val info = site.info()
                val parsed = when {
                    ep != null -> ep.parse(r.body, r.status, offset, info)
                    isGallery -> api.parseGallery(r.body, r.status, offset, info)
                    else -> api.parsePage(r.body, r.status, offset, info, r.url.ifEmpty { url })
                }
                return applyParsed(parsed, isGallery)
            }
        }

        private fun applyParsed(parsed: ParsedPage, isGallery: Boolean): Boolean {
            if (parsed.error.isNotEmpty()) {
                errors.add(parsed.error)
                return false
            }
            tags = parsed.tags
            if (parsed.tags.isNotEmpty()) site.tagDatabase.setTags(parsed.tags)
            for (raw in parsed.images) {
                val img = Image.fromRaw(site, raw, profile, query.tags, url)
                pageImageCount++
                if (postFilter.match(img.tokens).isNotEmpty()) {
                    filteredImageCount++
                    continue
                }
                if (isGallery) query.gallery?.let { img.setParentGallery(it) }
                images.add(img)
            }
            if (parsed.pageCount >= 0) setPageCount(parsed.pageCount, true)
            if (parsed.imageCount >= 0) setImageCount(parsed.imageCount, true)
            if (parsed.urlNextPage.isNotEmpty()) urlNextPage = parsed.urlNextPage
            if (parsed.urlPrevPage.isNotEmpty()) urlPrevPage = parsed.urlPrevPage
            if (parsed.wiki.isNotEmpty()) wiki = parsed.wiki

            if (imagesCount_ < 1 || !imagesCountSafe) {
                var found = 0
                var min = -1
                for (tag in tags) {
                    if (tag.text in query.tags) {
                        found++
                        if (min == -1 || min > tag.count) min = tag.count
                    }
                }
                var searchTagsCount = query.tags.size
                if (query.tags.size > found) {
                    val mods = listOf("-") + api.modifiers
                    for (s in query.tags) if (mods.any { it.isNotEmpty() && s.startsWith(it) }) searchTagsCount--
                }
                if (searchTagsCount == found && found > 0) {
                    if (query.tags.size == 1) {
                        val expected = ceil(min.toDouble() / perPage).toInt()
                        setImageCount(min, pagesCountSafe && expected == pagesCount_)
                    }
                    maxImagesCount = min
                }
            }
            if (tags.isEmpty()) {
                val index = LinkedHashMap<String, Tag>()
                for (img in images) for (tag in img.tags) {
                    val e = index[tag.text]
                    if (e != null) e.count++ else index[tag.text] = Tag(tag.text, tag.type, 1)
                }
                tags = index.values.toList()
            }
            var skip = site.settings.getInt("ignore/always", 0).toInt()
            if (page == 1) skip = maxOf(skip, site.settings.getInt("ignore/1", 0).toInt())
            if (api.name == "Html" && skip > 0 && images.size >= skip) {
                repeat(skip) { images.removeAt(0) }
                pageImageCount -= skip
            }
            if (smart && api.forcedLimit <= 0 && images.size > limit) while (images.size > limit) images.removeAt(images.size - 1)
            AppLog.log("[${site.url}][${api.name}] Receiving page: ${images.size} images, ${tags.size} tags, ${imagesCount(true)} total, ${pagesCount(true)} pages", AppLog.Level.Info)
            return true
        }

        fun hasNext(): Boolean {
            var pages = pagesCount()
            val maxPages = maxPagesCount()
            if (pages <= 0 && maxPages > 0) pages = maxPages
            return pages > page || (pages <= 0 && pageImageCount > 0) || urlNextPage.isNotEmpty()
        }

        fun imagesCount(guess: Boolean = true): Int {
            if (imagesCountSafe) return imagesCount_
            if (pagesCount_ == 1) return pageImageCount
            if (!guess) return -1
            if (imagesCount_ < 0 && pagesCount_ >= 0) return pagesCount_ * perPage
            return imagesCount_
        }

        fun pagesCount(guess: Boolean = true): Int {
            if (pagesCountSafe) return pagesCount_
            if (!guess) return -1
            if (pagesCount_ < 0 && imagesCount_ >= 0) return ceil(imagesCount_.toDouble() / perPage).toInt()
            return pagesCount_
        }

        fun maxPagesCount(): Int = if (maxImagesCount < 0) -1 else ceil(maxImagesCount.toDouble() / perPage).toInt()

        private fun setImageCount(count: Int, sure: Boolean) {
            if (imagesCount_ <= 0 || (!imagesCountSafe && sure)) {
                imagesCount_ = count
                imagesCountSafe = sure
                if (sure) setPageCount(ceil(count.toDouble() / perPage).toInt(), true)
            }
        }

        private fun setPageCount(count: Int, sure: Boolean) {
            if (pagesCount_ <= 0 || (!pagesCountSafe && sure)) {
                pagesCount_ = count
                pagesCountSafe = sure
                if (sure && imagesCount_ < 0) setImageCount(count * perPage, false)
            }
        }
    }
}
