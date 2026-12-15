package io.github.theelevatedone.boorugrabber.download

import io.github.theelevatedone.boorugrabber.core.AppLog
import io.github.theelevatedone.boorugrabber.core.Filename
import io.github.theelevatedone.boorugrabber.core.Image
import io.github.theelevatedone.boorugrabber.core.Profile
import io.github.theelevatedone.boorugrabber.core.QueryType
import io.github.theelevatedone.boorugrabber.core.RequestOptions
import io.github.theelevatedone.boorugrabber.core.SizeType
import io.github.theelevatedone.boorugrabber.core.getCustoms
import io.github.theelevatedone.boorugrabber.core.headerExtension
import io.github.theelevatedone.boorugrabber.core.urlHost
import io.github.theelevatedone.boorugrabber.core.urlSetExtension
import kotlinx.coroutines.delay
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

enum class SaveResult {
    AlreadyExistsDisk, AlreadyExistsMd5, AlreadyExistsDeletedMd5, Blacklisted, Saved, Error, NotFound, NetworkError, DetailsLoadError;

    val isSuccess get() = this == Saved
    val isAlreadyThere get() = this == AlreadyExistsDisk || this == AlreadyExistsMd5 || this == AlreadyExistsDeletedMd5
}

data class ImageSaveResult(val path: String, val result: SaveResult)

/**
 * Downloads one image to the paths built from its filename format, like the desktop ImageDownloader:
 * details page when the filename needs tags, MD5 duplicates, extension rotation, sample/thumbnail fallbacks,
 * alternative copies and rate limit retries.
 */
class ImageDownloader(
    private val profile: Profile,
    private val image: Image,
    private val filename: String,
    private val folder: String,
    private val count: Int,
    private val addMd5: Boolean = true,
    private val loadTags: Boolean = true,
    private val rotate: Boolean = true,
    private val force: Boolean = false,
    private val getBlacklisted: Boolean = true,
    private val progress: ((Long, Long) -> Unit)? = null,
) {
    private val storage = profile.storage
    private var size = SizeType.Full

    private fun listDir(dir: String) = storage.listDir(dir)

    private fun paths(): List<String> = Filename(filename).path(image.tokens, profile.settings, folder, count, listDir = ::listDir)

    private fun results(paths: List<String>, r: SaveResult) = paths.ifEmpty { listOf("") }.map { ImageSaveResult(it, r) }

    suspend fun save(): List<ImageSaveResult> {
        val settings = profile.settings
        val site = image.site
        val fn = Filename(filename)
        val customs = getCustoms(settings).keys
        val forced = site?.apis?.flatMap { it.forcedTokens } ?: emptyList()
        val need = fn.needExactTags(forced, customs)
        if (loadTags && (need == 2 || (need == 1 && image.hasUnknownTag)) && !image.detailsLoaded) {
            val r = image.loadDetails()
            if (r != Image.LoadResult.Ok && need == 2) return results(emptyList(), SaveResult.DetailsLoadError)
        }
        if (!getBlacklisted) {
            val hits = profile.blacklisted(image)
            if (hits.isNotEmpty()) {
                AppLog.log("Image ${image.id} blacklisted (${hits.joinToString()})", AppLog.Level.Info)
                return results(emptyList(), SaveResult.Blacklisted)
            }
        }
        if (settings.getBool("Save/downloadoriginals", true).not() && image.url(SizeType.Sample).isNotEmpty()) size = SizeType.Sample
        val skip = settings.get("Save/skipExtensions").split(' ', ',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (image.extension in skip) return results(emptyList(), SaveResult.AlreadyExistsDisk)

        var paths = if (fn.needTemporaryFile(image.tokens)) emptyList() else paths()
        if (paths.isNotEmpty() && !force) {
            val pre = preCheck(paths)
            if (pre != null) return pre
        }

        var processedFile: File? = null
        val temp = File(profile.context.cacheDir, "downloads/${System.nanoTime()}.tmp")
        temp.parentFile?.mkdirs()
        try {
            val r = download(temp)
            if (r != null) return results(paths, r)
            // MD5 and real file type from the file itself
            val md5 = fileMd5(temp)
            image.setMd5(md5)
            image.setFileSize(temp.length(), size)
            val header = FileInputStream(temp).use { val b = ByteArray(16); val n = it.read(b); b.copyOf(maxOf(0, n)) }
            val headerExt = headerExtension(header)
            if (settings.getBool("Save/headerDetection", true) && headerExt.isNotEmpty() && headerExt != image.extension &&
                !(headerExt == "jpg" && image.extension == "jpeg") && size == SizeType.Full
            ) {
                image.setUrl(urlSetExtension(image.url(), headerExt))
            }
            image.refreshTokens()
            if (paths.isEmpty()) paths = paths()
            if (paths.isEmpty()) return results(emptyList(), SaveResult.Error)
            // Conversions (ugoira, WebM, image formats) and metadata, before the file goes to its folder
            val ext = paths.first().substringAfterLast('.', "").lowercase()
            val processed = if (size == SizeType.Full) PostProcessor.process(profile, image, temp, ext) else PostProcessor.Result(temp, ext)
            processedFile = processed.file
            if (processed.ext != ext) paths = paths.map { it.substringBeforeLast('.') + "." + processed.ext }
            val tagText = if (size == SizeType.Full) PostProcessor.tagFileText(profile, image) else null
            val out = ArrayList<ImageSaveResult>()
            for (p in paths) {
                if (!force && storage.exists(p)) {
                    out.add(ImageSaveResult(p, SaveResult.AlreadyExistsDisk))
                    continue
                }
                val (action, dup) = if (force) "save" to "" else profile.md5.action(md5, storage.key(p))
                if (action == "ignore") {
                    out.add(ImageSaveResult(dup, if (storage.exists(dup)) SaveResult.AlreadyExistsMd5 else SaveResult.AlreadyExistsDeletedMd5))
                    continue
                }
                val mtime = if (settings.getBool("Save/keepDate", true)) image.createdAt?.toInstant()?.toEpochMilli() ?: 0 else 0
                val stored = storage.save(p, processed.file, mtime)
                if (stored != null && tagText != null) {
                    val txt = File(temp.parentFile, temp.name + ".txt").apply { writeText(tagText) }
                    storage.save(p.substringBeforeLast('.') + ".txt", txt)
                    txt.delete()
                }
                if (stored == null) {
                    out.add(ImageSaveResult(p, SaveResult.Error))
                    continue
                }
                image.size(size).savePath = stored
                if (addMd5) profile.md5.add(md5, stored)
                out.add(ImageSaveResult(stored, SaveResult.Saved))
            }
            return out
        } finally {
            temp.delete()
            processedFile?.delete()
        }
    }

    private fun preCheck(paths: List<String>): List<ImageSaveResult>? {
        if (paths.all { storage.exists(it) }) return results(paths, SaveResult.AlreadyExistsDisk)
        val md5 = image.md5
        if (md5.isNotEmpty()) {
            val (action, dup) = profile.md5.action(md5, storage.key(paths[0]))
            if (action == "ignore") return results(listOf(dup), if (storage.exists(dup)) SaveResult.AlreadyExistsMd5 else SaveResult.AlreadyExistsDeletedMd5)
        }
        return null
    }

    /** Downloads the file to temp; null on success, or the failure */
    private suspend fun download(temp: File): SaveResult? {
        val site = image.site ?: return SaveResult.Error
        val settings = profile.settings
        var url = image.url(size)
        var alternative = 0
        var tryingSample = size == SizeType.Sample
        var tryingThumbnail = false
        var notFoundRetries = 0
        var rateRetries = 0
        var netRetries = 0
        val maxNotFound = site.settings.getInt("download/retry_not_found", 0).toInt()
        val maxRate = site.settings.getInt("download/retry_rate_limit", 8).toInt()
        val maxNet = settings.getInt("Save/networkRetries", 3).toInt()
        while (true) {
            if (url.isEmpty()) return SaveResult.NotFound
            AppLog.log("Loading image from $url", AppLog.Level.Debug)
            val r = site.get(
                url, if (rateRetries > 0) QueryType.Retry else QueryType.Img,
                RequestOptions(pageUrl = image.parentUrl, ref = "image", imagePageUrl = image.pageUrl, saveTo = temp, progress = progress)
            )
            if (r.ok && r.bytes > 0) {
                if (tryingSample) size = SizeType.Sample
                if (tryingThumbnail) size = SizeType.Thumbnail
                if (url != image.url(size) && size == SizeType.Full) image.setUrl(url)
                return null
            }
            temp.delete()
            if (r.canceled) return SaveResult.NetworkError
            if (r.status == 404 || r.status == 410) {
                val alts = image.alternativeUrls
                if (size == SizeType.Full && !tryingSample && !tryingThumbnail && alternative < alts.size) {
                    url = alts[alternative++]
                    AppLog.log("Not found, trying another copy: $url", AppLog.Level.Info)
                    continue
                }
                if (notFoundRetries < maxNotFound) {
                    notFoundRetries++
                    val base = site.settings.getInt("download/retry_not_found_delay", 30).toInt()
                    val wait = minOf(600, base shl minOf(notFoundRetries - 1, 5))
                    site.pauseDownloads(wait * 1000L)
                    AppLog.log("Not found, retrying in $wait s ($notFoundRetries/$maxNotFound)", AppLog.Level.Warning)
                    delay(wait * 1000L)
                    continue
                }
                val sampleFallback = settings.getBool("Save/samplefallback", true)
                val shouldFallback = size == SizeType.Full && sampleFallback && image.url(SizeType.Sample).isNotEmpty() && image.url(SizeType.Sample) != image.url(SizeType.Full)
                val thumb = image.url(SizeType.Thumbnail)
                val thumbFallback = (settings.getBool("Save/thumbnailfallback", false) || site.settings.getBool("download/thumbnail_fallback", false)) &&
                    !tryingThumbnail && thumb.isNotEmpty() && thumb != url
                val newExt = if (rotate && maxNotFound == 0 && !tryingSample) image.nextExtension() else ""
                when {
                    newExt.isNotEmpty() -> {
                        url = urlSetExtension(image.url(size), newExt)
                        AppLog.log("Image not found, trying extension $newExt", AppLog.Level.Info)
                        image.setUrl(url)
                    }
                    shouldFallback && !tryingSample -> {
                        url = image.url(SizeType.Sample)
                        tryingSample = true
                        AppLog.log("Image not found, trying the sample", AppLog.Level.Info)
                    }
                    thumbFallback -> {
                        url = thumb
                        tryingThumbnail = true
                    }
                    else -> {
                        AppLog.log("Image not found: ${image.url()}", AppLog.Level.Warning)
                        return SaveResult.NotFound
                    }
                }
                continue
            }
            if (r.status == 429 || r.status == 503 || r.status == 509 || r.status == 420) {
                if (rateRetries < maxRate) {
                    rateRetries++
                    val wait = (r.headers["retry-after"]?.toLongOrNull() ?: (10L shl minOf(rateRetries - 1, 5))).coerceAtMost(600)
                    site.pauseDownloads(wait * 1000)
                    AppLog.log("Rate limited by ${urlHost(url)}, waiting $wait s", AppLog.Level.Warning)
                    delay(wait * 1000)
                    continue
                }
                return SaveResult.NetworkError
            }
            if (r.status == 0 && netRetries < maxNet) {
                netRetries++
                AppLog.log("Network error (${r.error}), retrying ($netRetries/$maxNet)", AppLog.Level.Warning)
                delay(3000L * netRetries)
                continue
            }
            AppLog.log("Error downloading $url: ${r.error}", AppLog.Level.Error)
            return if (r.status == 0) SaveResult.NetworkError else SaveResult.Error
        }
    }

    companion object {
        fun fileMd5(f: File): String {
            val md = MessageDigest.getInstance("MD5")
            f.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

