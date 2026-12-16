package io.github.theelevatedone.boorugrabber.download

import io.github.theelevatedone.boorugrabber.core.AppLog
import io.github.theelevatedone.boorugrabber.core.Image
import io.github.theelevatedone.boorugrabber.core.JsonEngine
import io.github.theelevatedone.boorugrabber.core.Page
import io.github.theelevatedone.boorugrabber.core.PageInformation
import io.github.theelevatedone.boorugrabber.core.Profile
import io.github.theelevatedone.boorugrabber.core.SearchQuery
import io.github.theelevatedone.boorugrabber.core.bool
import io.github.theelevatedone.boorugrabber.core.int
import io.github.theelevatedone.boorugrabber.core.jsonOf
import io.github.theelevatedone.boorugrabber.core.obj
import io.github.theelevatedone.boorugrabber.core.str
import io.github.theelevatedone.boorugrabber.core.stringList
import io.github.theelevatedone.boorugrabber.core.uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File

enum class ItemStatus { Pending, Running, Paused, Done, Failed }

data class Counters(
    val downloaded: Int = 0, val alreadyExists: Int = 0, val ignored: Int = 0, val notFound: Int = 0, val errors: Int = 0,
) {
    fun add(r: SaveResult) = when {
        r == SaveResult.Saved -> copy(downloaded = downloaded + 1)
        r.isAlreadyThere -> copy(alreadyExists = alreadyExists + 1)
        r == SaveResult.Blacklisted -> copy(ignored = ignored + 1)
        r == SaveResult.NotFound -> copy(notFound = notFound + 1)
        else -> copy(errors = errors + 1)
    }

    fun toJson() = jsonOf("downloaded" to downloaded, "alreadyExists" to alreadyExists, "ignored" to ignored, "notFound" to notFound, "errors" to errors)

    companion object {
        fun fromJson(j: JsonElement?): Counters {
            val o = j.obj ?: return Counters()
            return Counters(o["downloaded"].int ?: 0, o["alreadyExists"].int ?: 0, o["ignored"].int ?: 0, o["notFound"].int ?: 0, o["errors"].int ?: 0)
        }
    }
}

/** A batch download: a search on one site, N images from page P */
data class GroupItem(
    val id: String = uuid(),
    val site: String,
    val query: JsonObject,
    val title: String,
    val page: Int = 1,
    val perPage: Int = 20,
    val total: Int = 20,
    val postFiltering: List<String> = emptyList(),
    val getBlacklisted: Boolean = false,
    val galleriesCountAsOne: Boolean = true,
    val filename: String,
    val path: String = "",
    val status: ItemStatus = ItemStatus.Pending,
    val counters: Counters = Counters(),
    val processed: Int = 0,
    val found: Int = 0,
    val message: String = "",
    /** Paused on its own (not by pausing the whole queue): stays paused until resumed */
    val held: Boolean = false,
) {
    fun toJson() = jsonOf(
        "id" to id, "site" to site, "query" to query, "title" to title, "page" to page, "perpage" to perPage, "total" to total,
        "postFiltering" to postFiltering, "getBlacklisted" to getBlacklisted, "galleriesCountAsOne" to galleriesCountAsOne,
        "filename" to filename, "path" to path, "status" to (if (status == ItemStatus.Running) ItemStatus.Pending else status).name,
        "processed" to processed, "held" to held, "counters" to counters.toJson(),
    )

    companion object {
        fun fromJson(j: JsonElement?): GroupItem? {
            val o = j.obj ?: return null
            return GroupItem(
                o["id"].str ?: uuid(), o["site"].str ?: return null, o["query"].obj ?: JsonObject(emptyMap()), o["title"].str ?: "",
                o["page"].int ?: 1, o["perpage"].int ?: 20, o["total"].int ?: 20, o["postFiltering"].stringList(), o["getBlacklisted"].bool,
                o["galleriesCountAsOne"]?.bool ?: true, o["filename"].str ?: "%md5%.%ext%", o["path"].str ?: "",
                runCatching { ItemStatus.valueOf(o["status"].str ?: "") }.getOrDefault(ItemStatus.Pending),
                counters = Counters.fromJson(o["counters"]), processed = o["processed"].int ?: 0, held = o["held"].bool,
            )
        }
    }
}

data class SingleItem(
    val id: String = uuid(),
    val image: JsonObject,
    val thumbnail: String,
    val title: String,
    val filename: String,
    val path: String = "",
    val status: ItemStatus = ItemStatus.Pending,
    val result: String = "",
    val savedPath: String = "",
) {
    fun toJson() = jsonOf(
        "id" to id, "image" to image, "thumbnail" to thumbnail, "title" to title, "filename" to filename, "path" to path,
        "status" to (if (status == ItemStatus.Running) ItemStatus.Pending else status).name, "result" to result, "savedPath" to savedPath,
    )

    companion object {
        fun fromJson(j: JsonElement?): SingleItem? {
            val o = j.obj ?: return null
            return SingleItem(
                o["id"].str ?: uuid(), o["image"].obj ?: return null, o["thumbnail"].str ?: "", o["title"].str ?: "", o["filename"].str ?: "",
                o["path"].str ?: "", runCatching { ItemStatus.valueOf(o["status"].str ?: "") }.getOrDefault(ItemStatus.Pending),
                o["result"].str ?: "", o["savedPath"].str ?: "",
            )
        }
    }
}

data class ActiveDownload(val key: String, val title: String, val thumbnail: String, val done: Long, val total: Long)

/** The download queue: single images and batch groups, saved across restarts, run by DownloadService. */
class DownloadQueue(private val profile: Profile) {
    private val file = File(profile.dataDir, "queue.json")
    val groups = MutableStateFlow<List<GroupItem>>(emptyList())
    val singles = MutableStateFlow<List<SingleItem>>(emptyList())
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running
    val active = MutableStateFlow<Map<String, ActiveDownload>>(emptyMap())
    /** Images saved this session: key -> stored path (for "downloaded" badges in the grids) */
    val saved = MutableStateFlow<Map<String, String>>(emptyMap())
    private var job: Job? = null
    @Volatile private var groupJob: Job? = null
    @Volatile private var runningGroupId: String? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    var onStateChanged: (() -> Unit)? = null

    init {
        load()
    }

    private fun load() {
        if (!file.exists()) return
        runCatching {
            val o = JsonEngine.json.parseToJsonElement(file.readText()) as JsonObject
            groups.value = (o["groups"] as? JsonArray)?.mapNotNull { GroupItem.fromJson(it) } ?: emptyList()
            singles.value = (o["uniques"] as? JsonArray)?.mapNotNull { SingleItem.fromJson(it) } ?: emptyList()
        }
    }

    fun save() {
        runCatching {
            val o = jsonOf("groups" to JsonArray(groups.value.map { it.toJson() }), "uniques" to JsonArray(singles.value.map { it.toJson() }))
            val tmp = File(file.path + ".tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(file)
        }
    }

    val pendingCount get() = groups.value.count { it.status == ItemStatus.Pending || it.status == ItemStatus.Running } +
        singles.value.count { it.status == ItemStatus.Pending || it.status == ItemStatus.Running }

    fun defaultFilename(favorite: Boolean = false): String {
        val s = profile.settings
        return (if (favorite) s.get("Save/filename_favorites") else "").ifEmpty { s.get("Save/filename", "%md5%.%ext%") }
    }

    /**
     * The folder (under the download folder) for images of a search: its first tags joined by dashes, without the characters
     * folders can't or shouldn't have. "hornet_(hollow_knight) rating:general" -> "hornet_(hollow_knight)-rating_general".
     */
    fun searchFolder(search: List<String>): String {
        val s = profile.settings
        if (!s.getBool("Save/autoFolder", true)) return ""
        val n = s.getInt("Save/autoFolderTags", 5).toInt().coerceIn(1, 50)
        val parts = search.asSequence()
            .filter { it.isNotBlank() && !it.startsWith("-") && !it.startsWith("~") }
            .map { t ->
                t.replace(':', '_').replace('/', '_').replace('\\', '_').replace(' ', '_')
                    .filter { c -> c.isLetterOrDigit() || c in "_-().+=,[]" }
                    .trim('.', '_', '-')
            }
            .filter { it.isNotEmpty() }
            .take(n).toList()
        return parts.joinToString("-").take(150).ifEmpty { if (search.isEmpty()) "latest" else "search" }
    }

    /** [path] null: each image goes to the folder of the search it was found with */
    fun addImages(images: List<Image>, filename: String = defaultFilename(), path: String? = null) {
        val items = images.map { img ->
            SingleItem(
                image = img.write(), thumbnail = img.url(io.github.theelevatedone.boorugrabber.core.SizeType.Thumbnail),
                title = "${img.site?.name ?: ""} #${img.id.takeIf { it > 0 } ?: img.md5.take(8)}", filename = filename, path = path ?: searchFolder(img.search),
            )
        }
        singles.update { it + items }
        save()
        onStateChanged?.invoke()
    }

    fun addGroup(g: GroupItem) {
        groups.update { it + g }
        save()
        onStateChanged?.invoke()
    }

    fun removeGroup(id: String) {
        groups.update { l -> l.filterNot { it.id == id } }
        save()
    }

    fun removeSingle(id: String) {
        singles.update { l -> l.filterNot { it.id == id } }
        save()
    }

    /** Pauses one batch; the queue goes on with the others */
    fun pauseGroup(id: String) {
        val g = groups.value.firstOrNull { it.id == id } ?: return
        if (g.status == ItemStatus.Done || g.status == ItemStatus.Failed) return
        updateGroup(id) { it.copy(held = true, status = if (it.status == ItemStatus.Running) it.status else ItemStatus.Paused) }
        if (g.status == ItemStatus.Running && runningGroupId == id) groupJob?.cancel()
        save()
    }

    /** Lets a paused batch run again, where it stopped; the caller starts the service */
    fun resumeGroup(id: String) {
        updateGroup(id) { if (it.status == ItemStatus.Paused) it.copy(held = false, status = ItemStatus.Pending) else it.copy(held = false) }
        save()
    }

    fun retry(id: String) {
        groups.update { l -> l.map { if (it.id == id) it.copy(status = ItemStatus.Pending, counters = Counters(), processed = 0, message = "", held = false) else it } }
        singles.update { l -> l.map { if (it.id == id) it.copy(status = ItemStatus.Pending, result = "") else it } }
        save()
        onStateChanged?.invoke()
    }

    fun clearFinished() {
        groups.update { l -> l.filterNot { it.status == ItemStatus.Done } }
        singles.update { l -> l.filterNot { it.status == ItemStatus.Done } }
        save()
    }

    fun clearAll() {
        pause()
        groups.value = emptyList()
        singles.value = emptyList()
        save()
    }

    // ---- running -------------------------------------------------------------------------------

    /** Runs everything pending; returns when done or paused. Called by DownloadService. */
    suspend fun run() {
        if (_running.value) return
        _running.value = true
        groups.update { l -> l.map { if (it.status == ItemStatus.Paused && !it.held) it.copy(status = ItemStatus.Pending) else it } }
        try {
            coroutineScope {
                job = coroutineContext[Job]
                runSingles()
                while (isActive) {
                    val next = groups.value.firstOrNull { it.status == ItemStatus.Pending && !it.held } ?: break
                    // Its own job, so pausing this batch alone (pauseGroup) cancels only it
                    val gj = launch { runGroup(next) }
                    groupJob = gj
                    runningGroupId = next.id
                    gj.join()
                    groupJob = null
                    runningGroupId = null
                    updateGroup(next.id) { if (it.held && it.status == ItemStatus.Running) it.copy(status = ItemStatus.Paused) else it }
                    save()
                }
                runSingles()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            groups.update { l -> l.map { if (it.status == ItemStatus.Running) it.copy(status = ItemStatus.Paused) else it } }
            singles.update { l -> l.map { if (it.status == ItemStatus.Running) it.copy(status = ItemStatus.Pending) else it } }
        } finally {
            job = null
            active.value = emptyMap()
            _running.value = false
            save()
        }
    }

    fun pause() {
        job?.cancel()
    }

    private val simultaneous get() = profile.settings.getInt("Save/simultaneous", 4).toInt().coerceIn(1, 16)

    private suspend fun runSingles() = coroutineScope {
        val sem = Semaphore(simultaneous)
        while (true) {
            val batch = singles.value.filter { it.status == ItemStatus.Pending }
            if (batch.isEmpty()) break
            singles.update { l -> l.map { if (it.status == ItemStatus.Pending && batch.any { b -> b.id == it.id }) it.copy(status = ItemStatus.Running) else it } }
            val jobs = batch.map { item ->
                launch {
                    sem.withPermit {
                        val img = Image.read(item.image, profile)
                        val res = if (img == null) listOf(ImageSaveResult("", SaveResult.Error)) else downloadOne(img, item.filename, item.path, 0, item.title, item.thumbnail, true)
                        val r = res.firstOrNull()?.result ?: SaveResult.Error
                        val ok = r.isSuccess || r.isAlreadyThere || r == SaveResult.Blacklisted
                        singles.update { l ->
                            l.map {
                                if (it.id == item.id) it.copy(
                                    status = if (ok) ItemStatus.Done else ItemStatus.Failed, result = r.name,
                                    savedPath = res.firstOrNull()?.path ?: ""
                                ) else it
                            }
                        }
                        save()
                    }
                }
            }
            jobs.forEach { it.join() }
        }
    }

    private suspend fun downloadOne(img: Image, filename: String, path: String, count: Int, title: String, thumb: String, getBlacklisted: Boolean): List<ImageSaveResult> {
        val key = img.key + System.nanoTime()
        active.update { it + (key to ActiveDownload(key, title, thumb, 0, 0)) }
        onStateChanged?.invoke()
        try {
            val res = ImageDownloader(profile, img, filename, path, count, getBlacklisted = getBlacklisted, progress = { d, t ->
                active.update { m -> m[key]?.let { m + (key to it.copy(done = d, total = t)) } ?: m }
            }).save()
            res.firstOrNull { it.result == SaveResult.Saved || it.result.isAlreadyThere }?.let { r -> saved.update { it + (img.key to r.path) } }
            for (r in res) AppLog.log("Image ${img.id}: ${r.result} ${r.path}", if (r.result == SaveResult.Error) AppLog.Level.Error else AppLog.Level.Debug)
            return res
        } finally {
            active.update { it - key }
            onStateChanged?.invoke()
        }
    }

    private fun updateGroup(id: String, f: (GroupItem) -> GroupItem) {
        groups.update { l -> l.map { if (it.id == id) f(it) else it } }
        onStateChanged?.invoke()
    }

    private suspend fun runGroup(g: GroupItem) = coroutineScope {
        // A paused batch goes on where it stopped: the first `resumeFrom` images were handled before, so the ones still
        // there are not counted again (a new file among them still is)
        val resumeFrom = g.processed
        updateGroup(g.id) { it.copy(status = ItemStatus.Running, found = 0, message = "") }
        val site = profile.site(g.site)
        if (site == null) {
            updateGroup(g.id) { it.copy(status = ItemStatus.Failed, message = "Unknown site ${g.site}") }
            return@coroutineScope
        }
        if (site.autoLogin) site.login()
        val query = SearchQuery.fromJson(g.query, profile).copy(download = true)
        // Each image with the post (gallery) it belongs to, if any
        val images = Channel<Pair<Image, String?>>(capacity = 200)
        val seen = HashSet<String>()
        // Producer: pages (and galleries) until the wanted number of images
        val producer = launch {
            var page = g.page
            var found = 0
            var last = PageInformation()
            try {
                while (found < g.total && isActive) {
                    val p = Page(profile, site, listOf(site), query, page, g.perPage, g.postFiltering, smart = true, last = last)
                    if (!p.load()) {
                        if (found == 0) updateGroup(g.id) { it.copy(message = p.errors.lastOrNull() ?: "Error") }
                        break
                    }
                    last = p.pageInformation()
                    if (p.images.isEmpty()) break
                    for (img in p.images) {
                        if (found >= g.total) break
                        if (!seen.add(img.key)) continue
                        if (img.isGallery) {
                            val gImages = loadGallery(img, site, g)
                            if (g.galleriesCountAsOne) found++ else found += gImages.size
                            for (x in gImages) images.send(x to img.key)
                        } else {
                            found++
                            images.send(img to null)
                        }
                        updateGroup(g.id) { it.copy(found = found) }
                    }
                    if (!p.hasNext) break
                    page++
                }
            } finally {
                images.close()
            }
        }
        val sem = Semaphore(simultaneous)
        var count = 0
        val workers = ArrayList<Job>()
        // Posts listed with none of their files on the site (pawchive): after 3 failed files the rest of the post is
        // skipped, instead of every file waiting for its timeout
        val postFailures = java.util.concurrent.ConcurrentHashMap<String, Int>()
        val skippedPosts = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        for ((img, post) in images) {
            count++
            val c = count
            if (post != null && post in skippedPosts) {
                if (c > resumeFrom) updateGroup(g.id) { it.copy(counters = it.counters.add(SaveResult.NotFound), processed = it.processed + 1) }
                continue
            }
            sem.acquire()
            if (post != null && post in skippedPosts) {
                sem.release()
                if (c > resumeFrom) updateGroup(g.id) { it.copy(counters = it.counters.add(SaveResult.NotFound), processed = it.processed + 1) }
                continue
            }
            workers.add(launch {
                try {
                    val res = downloadOne(img, g.filename, g.path, c, "${site?.name ?: g.site} #${img.id.takeIf { it > 0 } ?: img.md5.take(8)}", img.url(io.github.theelevatedone.boorugrabber.core.SizeType.Thumbnail), g.getBlacklisted)
                    val r = res.firstOrNull()?.result ?: SaveResult.Error
                    if (post != null && !(r.isSuccess || r.isAlreadyThere || r == SaveResult.Blacklisted)) {
                        val fails = postFailures.merge(post, 1, Int::plus) ?: 1
                        if (fails >= POST_FAILURES_BEFORE_SKIP && skippedPosts.add(post))
                            AppLog.log("[${g.site}] $fails files of a post are missing, skipping the rest of it", AppLog.Level.Warning)
                    }
                    if (c > resumeFrom) updateGroup(g.id) { it.copy(counters = it.counters.add(r), processed = it.processed + 1) }
                    else if (r == SaveResult.Saved) updateGroup(g.id) { it.copy(counters = it.counters.add(r)) }
                } finally {
                    sem.release()
                }
            })
        }
        producer.join()
        workers.forEach { it.join() }
        updateGroup(g.id) { it.copy(processed = maxOf(it.processed, count), status = if (it.counters.errors > 0 && it.counters.downloaded == 0 && it.counters.alreadyExists == 0) ItemStatus.Failed else ItemStatus.Done) }
        save()
    }

    private suspend fun loadGallery(gallery: Image, site: io.github.theelevatedone.boorugrabber.core.Site, g: GroupItem): List<Image> {
        val out = ArrayList<Image>()
        var page = 1
        var last = PageInformation()
        while (page < 500) {
            val p = Page(profile, site, listOf(site), SearchQuery(gallery = gallery), page, 100, g.postFiltering, last = last)
            if (!p.load() || p.images.isEmpty()) break
            out.addAll(p.images)
            last = p.pageInformation()
            if (!p.hasNext) break
            page++
        }
        return out
    }
}

/** Failed files of one post before its remaining files are skipped */
private const val POST_FAILURES_BEFORE_SKIP = 3
