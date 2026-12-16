package io.github.theelevatedone.boorugrabber.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.theelevatedone.boorugrabber.App
import io.github.theelevatedone.boorugrabber.core.AppLog
import io.github.theelevatedone.boorugrabber.core.Image
import io.github.theelevatedone.boorugrabber.core.JsonEngine
import io.github.theelevatedone.boorugrabber.core.Page
import io.github.theelevatedone.boorugrabber.core.PageInformation
import io.github.theelevatedone.boorugrabber.core.SearchQuery
import io.github.theelevatedone.boorugrabber.core.Site
import io.github.theelevatedone.boorugrabber.core.SizeType
import io.github.theelevatedone.boorugrabber.core.Tag
import io.github.theelevatedone.boorugrabber.core.jsonOf
import io.github.theelevatedone.boorugrabber.core.obj
import io.github.theelevatedone.boorugrabber.core.splitSkipEmpty
import io.github.theelevatedone.boorugrabber.core.str
import io.github.theelevatedone.boorugrabber.core.stringList
import io.github.theelevatedone.boorugrabber.core.uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import java.io.File

class ResultItem(val image: Image, val blacklisted: List<String>)

/** One site's results on the current page, shown under its own collapsible header like the desktop tabs */
class SiteSection(val site: Site) {
    val items = mutableStateListOf<ResultItem>()
    var loading by mutableStateOf(true)
    var error by mutableStateOf("")
    var total by mutableIntStateOf(-1)
    var pageCount by mutableIntStateOf(-1)
    var hasNext by mutableStateOf(false)
    var expanded by mutableStateOf(true)
    var filtered by mutableIntStateOf(0)
    var hiddenBlacklisted by mutableIntStateOf(0)
    /** The site can only be searched when signed in */
    var needsLogin by mutableStateOf(false)
}

/** One search tab: query, sites, post-filters and the page shown. */
class SearchTab(
    val id: String = uuid(),
    query: String = "",
    sites: List<String> = App.profile.selectedSites(),
    postFilter: String = "",
    val gallery: Image? = null,
) {
    var query by mutableStateOf(query)
    var sites by mutableStateOf(sites)
    var postFilter by mutableStateOf(postFilter)
    val sections = mutableStateListOf<SiteSection>()
    var tags by mutableStateOf<List<Tag>>(emptyList())
    var wiki by mutableStateOf("")
    var page by mutableIntStateOf(1)
    val selection = mutableStateListOf<String>()
    var job: Job? = null
    /** Page information of the page shown, per site, for sources that page with cursors */
    val lastInfo = HashMap<String, PageInformation>()
    var lastInfoPage = 0
    /** Bumped on every load so the grid scrolls back to the top */
    var generation by mutableIntStateOf(0)

    val loading get() = sections.any { it.loading }
    val results: List<ResultItem> get() = sections.flatMap { it.items }
    val visibleResults: List<ResultItem> get() = sections.filter { it.expanded }.flatMap { it.items }
    val total get() = sections.map { it.total }.filter { it >= 0 }.let { if (it.isEmpty()) -1 else it.sum() }
    val pageCount get() = sections.map { it.pageCount }.filter { it > 0 }.maxOrNull() ?: -1
    val hasNext get() = sections.any { it.hasNext } || (pageCount > 0 && page < pageCount)

    val title: String
        get() = gallery?.let { "Gallery: " + it.name.ifEmpty { it.id.toString() } } ?: query.ifBlank { "Latest" }

    fun toJson() = jsonOf("query" to query, "sites" to sites, "postFilter" to postFilter, "id" to id, "page" to page)
}

class SearchViewModel : ViewModel() {
    val tabs = mutableStateListOf<SearchTab>()
    var current by mutableIntStateOf(0)
    private val profile get() = App.profile
    private val tabsFile get() = File(profile.dataDir, "tabs.json")

    val tab: SearchTab? get() = tabs.getOrNull(current)

    init {
        viewModelScope.launch {
            withContext(Dispatchers.Default) { profile.load() }
            restore()
        }
    }

    private fun restore() {
        if (tabs.isNotEmpty()) return
        val restored = runCatching {
            (JsonEngine.json.parseToJsonElement(tabsFile.readText()) as JsonArray).mapNotNull { j ->
                val o = j.obj ?: return@mapNotNull null
                val sites = o["sites"].stringList().filter { profile.site(it) != null }
                SearchTab(query = o["query"].str ?: "", sites = sites.ifEmpty { profile.selectedSites() }, postFilter = o["postFilter"].str ?: "")
            }
        }.getOrNull().orEmpty()
        if (restored.isNotEmpty() && profile.settings.get("start", "restore") == "restore") tabs.addAll(restored) else tabs.add(SearchTab())
        current = 0
        tabs.forEach { load(it) }
    }

    fun saveTabs() {
        runCatching { tabsFile.writeText(JsonArray(tabs.filter { it.gallery == null }.map { it.toJson() }).toString()) }
    }

    fun newTab(query: String = "", sites: List<String>? = null, gallery: Image? = null, select: Boolean = true): SearchTab {
        val t = SearchTab(query = query, sites = sites ?: tab?.sites ?: profile.selectedSites(), gallery = gallery)
        tabs.add(t)
        if (select) current = tabs.size - 1
        load(t)
        saveTabs()
        return t
    }

    fun closeTab(t: SearchTab) {
        val i = tabs.indexOf(t)
        if (i < 0) return
        t.job?.cancel()
        tabs.removeAt(i)
        if (tabs.isEmpty()) tabs.add(SearchTab())
        current = current.coerceIn(0, tabs.size - 1)
        saveTabs()
    }

    fun search(t: SearchTab, query: String, sites: List<String> = t.sites) {
        t.query = query.trim()
        t.sites = sites
        profile.settings.setList("sites", sites)
        profile.addHistory(t.query, sites)
        load(t, 1)
        saveTabs()
    }

    /** Loads [page] (default: the page shown) of every site of the tab */
    fun load(t: SearchTab, page: Int = t.page) {
        t.job?.cancel()
        val pageNum = page.coerceAtLeast(1)
        // Cursor-based sources can only go one page forward or back from the page they know
        val last = if (pageNum == t.lastInfoPage + 1 || pageNum == t.lastInfoPage - 1) HashMap(t.lastInfo) else HashMap()
        if (pageNum == 1) last.clear()
        val wasCollapsed = t.sections.filter { !it.expanded }.map { it.site.url }.toSet()
        t.page = pageNum
        t.selection.clear()
        t.generation++
        val sites = if (t.gallery != null) listOfNotNull(t.gallery.site) else t.sites.mapNotNull { profile.site(it) }
        t.sections.clear()
        t.sections.addAll(sites.map { SiteSection(it).also { s -> s.expanded = it.url !in wasCollapsed } })
        if (pageNum == 1) { t.tags = emptyList(); t.wiki = "" }
        t.job = viewModelScope.launch {
            profile.load()
            val seen = HashSet<String>()
            val allTags = LinkedHashMap<String, Tag>()
            val loaded = t.sections.map { sec ->
                async {
                    try {
                        loadSection(t, sec, pageNum, sites, last[sec.site.url])
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppLog.log("[${sec.site.url}] Search error: ${e.message}", AppLog.Level.Error)
                        sec.error = e.message ?: "Error"
                        null
                    } finally {
                        sec.loading = false
                    }
                }
            }.awaitAll()
            // Sections fill in site order; with merging on, an image already shown above is left out
            val merge = profile.settings.getBool("mergeresults", true)
            t.lastInfo.clear()
            for ((sec, p) in t.sections.zip(loaded)) {
                if (p == null) continue
                t.lastInfo[sec.site.url] = p.pageInformation()
                if (merge) sec.items.removeAll { it.image.md5.isNotEmpty() && !seen.add(it.image.md5) }
                if (pageNum == 1) {
                    for (tag in p.tags) allTags.putIfAbsent(tag.text, tag)
                    if (p.wiki.isNotEmpty() && t.wiki.isEmpty()) t.wiki = p.wiki
                }
            }
            t.lastInfoPage = pageNum
            if (pageNum == 1) t.tags = allTags.values.toList()
            if (pageNum == 1 && t.query.isNotBlank()) t.results.firstOrNull()?.image?.let { first ->
                profile.favorite(t.query)?.let { f ->
                    profile.updateFavorite(f.name) { it.copy(thumbnail = first.url(SizeType.Thumbnail), thumbnailSite = first.site?.url ?: "") }
                }
            }
            saveTabs()
        }
    }

    private suspend fun loadSection(t: SearchTab, sec: SiteSection, pageNum: Int, sites: List<Site>, last: PageInformation?): Page? {
        val site = sec.site
        if (t.gallery == null && site.requiresLogin() && !site.isLoggedIn(unknown = true)) {
            sec.needsLogin = true
            sec.error = "Sign in to search ${site.name}"
            return null
        }
        val limit = profile.settings.getInt("limit", 20).toInt()
        val query = if (t.gallery != null) SearchQuery(gallery = t.gallery) else SearchQuery(splitSkipEmpty(t.query))
        val postFilters = splitSkipEmpty(t.postFilter)
        val p = withContext(Dispatchers.Default) {
            Page(profile, site, sites, query, pageNum, limit, postFilters, smart = true, last = last ?: PageInformation()).also { it.load() }
        }
        val hide = profile.settings.getBool("hideblacklisted", true)
        val items = withContext(Dispatchers.Default) {
            val local = HashSet<String>()
            p.images.mapNotNull { img ->
                if (!local.add(img.key)) return@mapNotNull null
                val bl = profile.blacklisted(img)
                if (bl.isNotEmpty() && hide) {
                    sec.hiddenBlacklisted++
                    null
                } else ResultItem(img, bl)
            }
        }
        sec.items.addAll(items)
        sec.filtered = p.filteredImageCount
        sec.total = p.imagesCount()
        sec.pageCount = p.pagesCount()
        sec.hasNext = p.hasNext && p.images.isNotEmpty()
        if (p.errors.isNotEmpty() && p.images.isEmpty()) {
            sec.error = p.errors.first()
            if (site.requiresLogin()) sec.needsLogin = true
        }
        return p
    }
}

/** The list the viewer pages through, with a way to load more */
object ViewerList {
    var items: List<ResultItem> = emptyList()
    var loadMore: (() -> Unit)? = null
    var source: (() -> List<ResultItem>)? = null
}
