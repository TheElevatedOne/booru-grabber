package io.github.theelevatedone.boorugrabber.core

import android.content.Context
import io.github.theelevatedone.boorugrabber.download.Storage
import io.github.theelevatedone.boorugrabber.js.JsEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.time.ZoneOffset
import java.time.ZonedDateTime

data class Monitor(
    val id: String = uuid(),
    val sites: List<String> = emptyList(),
    val query: SearchQuery = SearchQuery(),
    val interval: Int = 86400,
    val delay: Int = 0,
    val lastCheck: ZonedDateTime? = null,
    val lastSuccess: ZonedDateTime? = null,
    val cumulated: Int = 0,
    val preciseCumulated: Boolean = true,
    val download: Boolean = false,
    val pathOverride: String = "",
    val filenameOverride: String = "",
    val postFilters: List<String> = emptyList(),
    val notify: Boolean = true,
    val getBlacklisted: Boolean = false,
    val lastState: String = "",
) {
    fun nextCheck(): ZonedDateTime = lastCheck?.plusSeconds(interval.toLong()) ?: ZonedDateTime.now(ZoneOffset.UTC)

    fun toJson(): JsonObject = jsonOf(
        "id" to id, "sites" to sites, "interval" to interval, "delay" to delay,
        "lastSuccess" to (lastSuccess?.let { Dates.toIso(it) } ?: ""), "lastCheck" to (lastCheck?.let { Dates.toIso(it) } ?: ""),
        "cumulated" to cumulated, "preciseCumulated" to preciseCumulated, "download" to download, "pathOverride" to pathOverride,
        "filenameOverride" to filenameOverride, "postFilters" to postFilters, "notify" to notify, "getBlacklisted" to getBlacklisted,
        "lastState" to lastState, "query" to query.toJson(),
    )

    companion object {
        fun fromJson(j: JsonElement?, profile: Profile): Monitor {
            val o = j.obj ?: return Monitor()
            val lastCheck = o["lastCheck"].str?.let { Dates.fromIso(it) }
            return Monitor(
                o["id"].str ?: uuid(),
                o["sites"].stringList() + listOfNotNull(o["site"].str),
                SearchQuery.fromJson(o["query"], profile),
                o["interval"].int ?: 86400,
                o["delay"].int ?: 0,
                lastCheck,
                if (o.containsKey("lastSuccess")) o["lastSuccess"].str?.let { Dates.fromIso(it) } else lastCheck,
                o["cumulated"].int ?: 0,
                o["preciseCumulated"]?.bool ?: true,
                o["download"].bool,
                o["pathOverride"].str ?: "",
                o["filenameOverride"].str ?: "",
                o["postFilters"].stringList(),
                o["notify"]?.bool ?: true,
                o["getBlacklisted"].bool,
                o["lastState"].str ?: "",
            )
        }
    }
}

data class Favorite(
    val name: String,
    val note: Int = 50,
    val lastViewed: ZonedDateTime? = null,
    val postFiltering: List<String> = emptyList(),
    val sites: List<String> = emptyList(),
    /** Thumbnail URL of the newest image seen */
    val thumbnail: String = "",
    val thumbnailSite: String = "",
) {
    fun toJson(): JsonObject = jsonOf(
        "tag" to name, "note" to note, "lastViewed" to (lastViewed?.let { Dates.toIso(it) } ?: ""), "postFiltering" to postFiltering,
        "sites" to sites, "thumbnail" to thumbnail, "thumbnailSite" to thumbnailSite,
    )

    companion object {
        fun fromJson(j: JsonElement?): Favorite? {
            val o = j.obj ?: return null
            return Favorite(
                o["tag"].str ?: return null, o["note"].int ?: 50, o["lastViewed"].str?.let { Dates.fromIso(it, false) },
                o["postFiltering"].stringList(), o["sites"].stringList(), o["thumbnail"].str ?: "", o["thumbnailSite"].str ?: "",
            )
        }
    }
}

data class HistoryEntry(val query: String, val sites: List<String>, val date: ZonedDateTime)

class Profile(val context: Context) {
    val dataDir: File = context.filesDir
    val settings = Settings(File(dataDir, "settings.json"), defaultSettings)
    val db = AppDatabase(context)
    val tagDb get() = db
    val storage = Storage(context, this)
    val md5 = Md5Database(db, settings) { storage.exists(it) }

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready

    val sources = LinkedHashMap<String, Source>()
    private val _sites = MutableStateFlow<Map<String, Site>>(emptyMap())
    val sites: StateFlow<Map<String, Site>> = _sites

    val favorites = MutableStateFlow<List<Favorite>>(emptyList())
    val monitors = MutableStateFlow<List<Monitor>>(emptyList())
    val keptForLater = MutableStateFlow<List<String>>(emptyList())
    val history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    private val _blacklist = MutableStateFlow(Blacklist())
    val blacklist: StateFlow<Blacklist> = _blacklist
    var ignored: List<String> = emptyList()
        private set
    val removedTags = TagFilterList()
    private val autoComplete = LinkedHashSet<String>()
    private var words: List<String> = emptyList()

    fun assetText(path: String): String? = try {
        context.assets.open(path).bufferedReader().readText()
    } catch (e: Exception) {
        null
    }

    private fun assetList(path: String): List<String> = try {
        context.assets.list(path)?.toList() ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    private fun readLines(text: String?) = text?.lines()?.map { it.trim().trimStart('﻿') }?.filter { it.isNotEmpty() } ?: emptyList()

    suspend fun load() {
        if (_ready.value) return
        JsEngine.init(context)
        val userSites = File(dataDir, "sites")
        migrateRenamedSites(userSites)
        for (disk in assetList("sites").sorted()) {
            if (disk.endsWith(".js")) continue
            val override = File(userSites, "$disk/model.js")
            val code = if (override.exists()) override.readText() else assetText("sites/$disk/model.js") ?: continue
            val desc = JsEngine.loadSource(disk, code) ?: continue
            val sitesFile = File(userSites, "$disk/sites.txt")
            val list = readLines(if (sitesFile.exists()) sitesFile.readText() else assetText("sites/$disk/sites.txt"))
                .map { RENAMED_SITES[it] ?: it }.distinct().toMutableList()
            sources[disk] = Source(disk, desc, list, readLines(assetText("sites/$disk/supported.txt")))
        }
        val map = LinkedHashMap<String, Site>()
        for (src in sources.values) for (u in src.sites) map[u] = Site(u, src, this)
        _sites.value = map
        AppLog.log("${sources.size} sources and ${map.size} sites loaded", AppLog.Level.Info)
        loadLists()
        _ready.value = true
    }

    fun site(url: String): Site? = _sites.value[url] ?: RENAMED_SITES[url]?.let { _sites.value[it] }

    /** Sites that moved to a new address keep their settings and sign-in, and stay picked */
    private fun migrateRenamedSites(userSites: File) {
        for ((old, new) in RENAMED_SITES) {
            userSites.listFiles()?.forEach { src ->
                val from = File(src, old)
                val to = File(src, new)
                if (from.isDirectory && !to.exists()) from.renameTo(to)
            }
        }
        val picked = settings.getList("sites")
        if (picked.any { it in RENAMED_SITES }) settings.setList("sites", picked.map { RENAMED_SITES[it] ?: it }.distinct())
    }

    fun siteForLink(link: String): Site? {
        val host = urlHost(link).removePrefix("www.")
        return _sites.value.values.firstOrNull { it.host.removePrefix("www.") == host }
    }

    fun iconPath(source: Source) = "sites/${source.diskName}/icon.png"

    fun addSite(source: Source, url: String): Site? {
        val u = url.trim().removePrefix("https://").removePrefix("http://").trimEnd('/')
        if (u.isEmpty() || _sites.value.containsKey(u)) return null
        if (u !in source.sites) source.sites.add(u)
        source.sites.sort()
        File(dataDir, "sites/${source.diskName}/sites.txt").apply { parentFile?.mkdirs() }.writeText(source.sites.joinToString("\n") + "\n")
        val site = Site(u, source, this)
        if (url.startsWith("https://")) site.settings.set("ssl", true)
        _sites.value = _sites.value + (u to site)
        return site
    }

    fun removeSite(url: String) {
        val site = _sites.value[url] ?: return
        site.source.sites.remove(url)
        File(dataDir, "sites/${site.source.diskName}/sites.txt").apply { parentFile?.mkdirs() }.writeText(site.source.sites.joinToString("\n") + "\n")
        _sites.value = _sites.value - url
    }

    /** The sites the user picked for new searches */
    /** Sites starred by the user: always at the top of the site lists */
    fun favoriteSites(): Set<String> = settings.getList("Sites/favorites", emptyList()).toSet()

    fun toggleFavoriteSite(url: String) {
        val now = favoriteSites()
        settings.setList("Sites/favorites", (if (url in now) now - url else now + url).toList())
    }

    fun selectedSites(): List<String> = settings.getList("sites", listOf("safebooru.org")).filter { _sites.value.containsKey(it) }
        .ifEmpty { _sites.value.keys.take(1) }

    // ---- lists -------------------------------------------------------------------------------

    private fun listFile(name: String) = File(dataDir, name)

    private fun loadLists() {
        val favFile = listFile("favorites.json")
        if (favFile.exists()) runCatching {
            favorites.value = (JsonEngine.json.parseToJsonElement(favFile.readText()) as JsonArray).mapNotNull { Favorite.fromJson(it) }
        }
        val monFile = listFile("monitors.json")
        if (monFile.exists()) runCatching {
            monitors.value = (JsonEngine.json.parseToJsonElement(monFile.readText()) as JsonArray).map { Monitor.fromJson(it, this) }
        }
        keptForLater.value = readLines(listFile("viewitlater.txt").takeIf { it.exists() }?.readText())
        val histFile = listFile("history.json")
        if (histFile.exists()) runCatching {
            history.value = (JsonEngine.json.parseToJsonElement(histFile.readText()) as JsonArray).mapNotNull { e ->
                val o = e.obj ?: return@mapNotNull null
                HistoryEntry(o["query"].str ?: "", o["sites"].stringList(), o["date"].str?.let { Dates.fromIso(it) } ?: ZonedDateTime.now())
            }
        }
        _blacklist.value = Blacklist(settings.get("blacklistedtags").lines())
        ignored = splitSkipEmpty(settings.get("ignoredtags"))
        reloadRemovedTags()
        autoComplete.addAll(readLines(listFile("tags.txt").takeIf { it.exists() }?.readText()))
        words = splitSkipEmpty(assetText("words.txt")?.replace("\n", " ") ?: "")
    }

    fun syncFavorites() = writeJson("favorites.json", JsonArray(favorites.value.map { it.toJson() }))
    fun syncMonitors() = writeJson("monitors.json", JsonArray(monitors.value.map { it.toJson() }))

    private fun writeJson(name: String, j: JsonElement) {
        try {
            val f = listFile(name)
            val tmp = File(f.path + ".tmp")
            tmp.writeText(j.toString())
            tmp.renameTo(f)
        } catch (e: Exception) {
            AppLog.log("Could not save $name: ${e.message}", AppLog.Level.Error)
        }
    }

    fun favorite(name: String) = favorites.value.firstOrNull { it.name.equals(name, true) }

    fun addFavorite(f: Favorite) {
        favorites.value = favorites.value.filterNot { it.name.equals(f.name, true) } + f
        syncFavorites()
    }

    fun updateFavorite(name: String, f: (Favorite) -> Favorite) {
        favorites.value = favorites.value.map { if (it.name.equals(name, true)) f(it) else it }
        syncFavorites()
    }

    fun removeFavorite(name: String) {
        favorites.value = favorites.value.filterNot { it.name.equals(name, true) }
        syncFavorites()
    }

    fun addMonitor(m: Monitor) {
        monitors.value = monitors.value + m
        syncMonitors()
    }

    fun updateMonitor(id: String, f: (Monitor) -> Monitor) {
        monitors.value = monitors.value.map { if (it.id == id) f(it) else it }
        syncMonitors()
    }

    fun removeMonitor(id: String) {
        monitors.value = monitors.value.filterNot { it.id == id }
        syncMonitors()
    }

    fun addKeptForLater(tag: String) {
        if (tag !in keptForLater.value) keptForLater.value = keptForLater.value + tag
        listFile("viewitlater.txt").writeText(keptForLater.value.joinToString("\n"))
    }

    fun removeKeptForLater(tag: String) {
        keptForLater.value = keptForLater.value - tag
        listFile("viewitlater.txt").writeText(keptForLater.value.joinToString("\n"))
    }

    fun setBlacklist(text: String) {
        settings.set("blacklistedtags", text)
        _blacklist.value = Blacklist(text.lines())
    }

    fun addBlacklistedTag(tag: String) {
        val b = Blacklist(_blacklist.value.lines())
        b.add(tag)
        setBlacklist(b.lines().joinToString("\n"))
    }

    fun removeBlacklistedTag(tag: String) {
        val b = Blacklist(_blacklist.value.lines())
        b.remove(tag)
        setBlacklist(b.lines().joinToString("\n"))
    }

    fun setIgnored(tags: List<String>) {
        ignored = tags
        settings.set("ignoredtags", tags.joinToString(" "))
    }

    fun reloadRemovedTags() {
        removedTags.clear()
        splitSkipEmpty(settings.get("removed_tags").replace('\n', ' ')).forEach { removedTags.add(it) }
    }

    fun addHistory(query: String, sites: List<String>) {
        if (query.isBlank()) return
        val list = history.value.filterNot { it.query == query && it.sites == sites }
        history.value = (listOf(HistoryEntry(query, sites, ZonedDateTime.now())) + list).take(200)
        writeJson("history.json", JsonArray(history.value.map { jsonOf("query" to it.query, "sites" to it.sites, "date" to Dates.toIso(it.date)) }))
    }

    fun clearHistory() {
        history.value = emptyList()
        listFile("history.json").delete()
    }

    fun addAutoComplete(tags: List<Tag>) {
        var changed = false
        synchronized(autoComplete) { for (t in tags) if (autoComplete.add(t.text)) changed = true }
        if (changed && autoComplete.size % 50 == 0) saveAutoComplete()
    }

    fun saveAutoComplete() = synchronized(autoComplete) { listFile("tags.txt").writeText(autoComplete.joinToString("\n")) }

    /** Completion candidates: the tag database of the sites, then known tags and the built-in word list */
    fun complete(prefix: String, siteUrls: List<String>, limit: Int = 20): List<Tag> {
        if (prefix.isEmpty()) return emptyList()
        val neg = prefix.startsWith("-")
        val p = prefix.removePrefix("-").lowercase()
        if (p.isEmpty()) return emptyList()
        val out = LinkedHashMap<String, Tag>()
        for (u in siteUrls) site(u)?.tagDatabase?.complete(p, limit)?.forEach { out.putIfAbsent(it.text, it) }
        if (out.size < limit) {
            val known = synchronized(autoComplete) { autoComplete.filter { it.startsWith(p, true) }.take(limit) }
            for (k in known) out.putIfAbsent(k, Tag(k))
        }
        if (out.size < limit) for (w in words) {
            if (out.size >= limit) break
            if (w.startsWith(p, true)) out.putIfAbsent(w, Tag(w))
        }
        return out.values.take(limit).map { if (neg) Tag("-" + it.text, it.type, it.count) else it }
    }

    fun md5Exists(m: String): List<String> = if (m.isEmpty()) emptyList() else md5.exists(m)

    /** Blacklist hits of an image (empty: not blacklisted) */
    fun blacklisted(img: Image): List<String> = _blacklist.value.match(img.tokens)

    companion object {
        val defaultSettings = mapOf(
            "Save/filename" to "%md5%.%ext%",
            "Save/filename_favorites" to "",
            "Save/separator" to " ",
            "sites" to "safebooru.org",
            "limit" to "20",
        )
    }
}

fun nowUtc(): ZonedDateTime = ZonedDateTime.now(ZoneOffset.UTC)

/** Old site address → new one (2026-12: Sankaku Channel became Sankaku Complex, Danbooru mirrors moved to shima) */
val RENAMED_SITES = mapOf(
    "chan.sankakucomplex.com" to "www.sankakucomplex.com",
    "hijiribe.donmai.us" to "shima.donmai.us",
    "sonohara.donmai.us" to "shima.donmai.us",
    "api.rule34.xxx" to "rule34.xxx",
)
