package io.github.theelevatedone.boorugrabber.download

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import io.github.theelevatedone.boorugrabber.core.AppLog
import io.github.theelevatedone.boorugrabber.core.Image
import io.github.theelevatedone.boorugrabber.core.Profile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile
import kotlin.coroutines.resume

/**
 * What the desktop version does with ffmpeg, ImageMagick and exiftool, done with Android's own media stack:
 * Pixiv ugoira zips to MP4 videos, WebM to MP4, image format conversion, tags written into the file's EXIF data.
 */
object PostProcessor {
    class Result(val file: File, val ext: String)

    suspend fun process(profile: Profile, image: Image, file: File, ext: String): Result {
        val s = profile.settings
        var cur = Result(file, ext)
        if (cur.ext == "zip" && s.getBool("Save/ConvertUgoira", true)) {
            if (image.ugoiraFrames().isEmpty()) runCatching { image.loadUgoiraDetails() }
            val frames = image.ugoiraFrames()
            if (frames.isNotEmpty()) convertUgoira(profile.context, cur.file, frames)?.let { cur = Result(it, "mp4") }
        }
        if (cur.ext == "webm" && s.getBool("Save/FFmpegConvertWebmToMp4", false)) {
            transcode(profile.context, cur.file)?.let { cur = Result(it, "mp4") }
        }
        val target = s.get("Save/ImageConversion/${cur.ext.uppercase()}/to").lowercase()
        if (target.isNotEmpty() && target != cur.ext && target != "keep") convertImage(cur.file, target, s.getInt("Save/ImageConversionQuality", 92).toInt())?.let { cur = Result(it, target) }
        if (s.getBool("Save/Metadata", false) && cur.ext in listOf("jpg", "jpeg", "png", "webp")) writeMetadata(image, cur.file)
        return cur
    }

    /** "name.txt" next to the image with its tags, like the desktop's tag files */
    fun tagFileText(profile: Profile, image: Image): String? {
        val s = profile.settings
        if (!s.getBool("Save/tagFile", false) || image.tags.isEmpty()) return null
        val spaces = s.getBool("Save/tagFileSpaces", false)
        return image.tags.joinToString(s.get("Save/tagFileSeparator", ", ")) { if (spaces) it.text.replace('_', ' ') else it.text }
    }

    // ---- video ----------------------------------------------------------------------------------------

    @androidx.annotation.OptIn(UnstableApi::class)
    private suspend fun export(context: Context, composition: Composition?, item: MediaItem?, out: File): Boolean = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        AppLog.log("Video conversion failed: ${exportException.message}", AppLog.Level.Warning)
                        if (cont.isActive) cont.resume(false)
                    }
                })
                .build()
            if (composition != null) transformer.start(composition, out.absolutePath) else transformer.start(item!!, out.absolutePath)
            cont.invokeOnCancellation { runCatching { transformer.cancel() } }
        }
    }

    private suspend fun transcode(context: Context, file: File): File? {
        val out = File(file.parentFile, file.nameWithoutExtension + ".mp4")
        val ok = export(context, null, MediaItem.fromUri(Uri.fromFile(file)), out)
        if (!ok) { out.delete(); return null }
        AppLog.log("Converted WebM to MP4", AppLog.Level.Info)
        file.delete()
        return out
    }

    /** Frames of the zip, each shown for its delay, encoded as an H.264 video */
    @androidx.annotation.OptIn(UnstableApi::class)
    private suspend fun convertUgoira(context: Context, zip: File, frames: List<Pair<String, Int>>): File? {
        val dir = File(zip.parentFile, zip.nameWithoutExtension + "_frames").apply { mkdirs() }
        try {
            val items = withContext(Dispatchers.IO) {
                ZipFile(zip).use { z ->
                    frames.mapNotNull { (name, delay) ->
                        val entry = z.getEntry(name) ?: return@mapNotNull null
                        val f = File(dir, name.substringAfterLast('/'))
                        z.getInputStream(entry).use { input -> f.outputStream().use { input.copyTo(it) } }
                        f to delay.coerceAtLeast(10)
                    }
                }
            }
            if (items.isEmpty()) return null
            val minDelay = items.minOf { it.second }
            val fps = (1000f / minDelay).coerceIn(10f, 60f).toInt()
            val edited = items.map { (f, delay) ->
                val item = MediaItem.Builder().setUri(Uri.fromFile(f)).setImageDurationMs(delay.toLong()).build()
                EditedMediaItem.Builder(item).setFrameRate(fps).build()
            }
            val composition = Composition.Builder(EditedMediaItemSequence.Builder(edited).build()).build()
            val out = File(zip.parentFile, zip.nameWithoutExtension + ".mp4")
            if (!export(context, composition, null, out)) { out.delete(); return null }
            AppLog.log("Converted ugoira (${items.size} frames) to MP4", AppLog.Level.Info)
            zip.delete()
            return out
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---- images -----------------------------------------------------------------------------------------

    private suspend fun convertImage(file: File, target: String, quality: Int): File? = withContext(Dispatchers.IO) {
        val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return@withContext null
        val format = when (target) {
            "jpg", "jpeg" -> Bitmap.CompressFormat.JPEG
            "png" -> Bitmap.CompressFormat.PNG
            "webp" -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
            else -> return@withContext null
        }
        val src = if (format == Bitmap.CompressFormat.JPEG && bmp.hasAlpha()) {
            // JPEG has no transparency: flatten on white
            Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888).also { b ->
                android.graphics.Canvas(b).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(bmp, 0f, 0f, null) }
            }
        } else bmp
        val out = File(file.parentFile, file.nameWithoutExtension + ".conv." + target)
        val ok = out.outputStream().use { src.compress(format, quality.coerceIn(1, 100), it) }
        if (src !== bmp) src.recycle()
        bmp.recycle()
        if (!ok) { out.delete(); return@withContext null }
        file.delete()
        out
    }

    /** Tags, artists, series and links into EXIF fields, which gallery and photo apps show and search */
    private suspend fun writeMetadata(image: Image, file: File) = withContext(Dispatchers.IO) {
        try {
            val exif = ExifInterface(file)
            fun of(type: String) = image.tags.filter { it.type.name == type }.joinToString(", ") { it.text }
            val all = image.tags.joinToString(", ") { it.text }
            if (all.isNotEmpty()) exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, all)
            of("artist").takeIf { it.isNotEmpty() }?.let { exif.setAttribute(ExifInterface.TAG_ARTIST, it) }
            of("copyright").takeIf { it.isNotEmpty() }?.let { exif.setAttribute(ExifInterface.TAG_COPYRIGHT, it) }
            val links = listOf(image.pageUrl) + image.sources
            exif.setAttribute(ExifInterface.TAG_USER_COMMENT, links.filter { it.isNotEmpty() }.distinct().joinToString(" "))
            exif.saveAttributes()
        } catch (e: Exception) {
            AppLog.log("Could not write metadata: ${e.message}", AppLog.Level.Warning)
        }
    }
}
