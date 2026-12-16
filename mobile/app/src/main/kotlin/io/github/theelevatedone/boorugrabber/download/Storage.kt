package io.github.theelevatedone.boorugrabber.download

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import io.github.theelevatedone.boorugrabber.core.AppLog
import io.github.theelevatedone.boorugrabber.core.Profile
import java.io.File

/**
 * Where downloads go. Paths are relative ("artist/abc.jpg"):
 *  - a folder picked by the user (Storage Access Framework tree), or
 *  - by default Pictures/Booru Grabber through MediaStore (videos too; other files go to Download/Booru Grabber).
 * Stored paths are "tree:<relative>" or "ms:<relative>" so the MD5 list knows where each file lives.
 */
class Storage(private val context: Context, private val profile: Profile) {
    private val resolver get() = context.contentResolver
    private val dirCache = HashMap<String, String>() // relative dir -> document id (tree mode)
    // Folder listings (tree mode): document id -> (time read, name -> document id). Asking the provider for one file
    // means listing the whole folder, so a folder with hundreds of downloads made every saved file wait seconds.
    private val listings = HashMap<String, Pair<Long, HashMap<String, String>>>()

    val treeUri: Uri? get() = profile.settings.get("Save/treeUri").takeIf { it.isNotEmpty() }?.let { Uri.parse(it) }

    val rootLabel: String
        get() = treeUri?.let { DocumentsContract.getTreeDocumentId(it).substringAfter(':').let { p -> "Storage/" + p.ifEmpty { "(root)" } } }
            ?: "Pictures/$FOLDER"

    fun setTree(uri: Uri?) {
        synchronized(dirCache) { dirCache.clear() }
        synchronized(listings) { listings.clear() }
        if (uri == null) profile.settings.remove("Save/treeUri") else profile.settings.set("Save/treeUri", uri.toString())
    }

    fun key(rel: String): String = (if (treeUri != null) "tree:" else "ms:") + rel

    private fun mime(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
    }

    private fun msCollection(mime: String): Pair<Uri, String> = when {
        mime.startsWith("image/") -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to Environment.DIRECTORY_PICTURES
        mime.startsWith("video/") -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to Environment.DIRECTORY_PICTURES
        else -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to Environment.DIRECTORY_DOWNLOADS
    }

    private fun msRelDir(top: String, relDir: String) = "$top/$FOLDER/" + (if (relDir.isEmpty()) "" else "$relDir/")

    private fun msFind(rel: String): Uri? {
        val name = rel.substringAfterLast('/')
        val dir = rel.substringBeforeLast('/', "")
        val (coll, top) = msCollection(mime(name))
        resolver.query(
            coll, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
            arrayOf(msRelDir(top, dir), name), null
        )?.use { c ->
            if (c.moveToFirst()) return android.content.ContentUris.withAppendedId(coll, c.getLong(0))
        }
        return null
    }

    // ---- tree (SAF) ------------------------------------------------------------------------------

    private fun childId(tree: Uri, parentId: String, name: String): String? {
        val now = System.currentTimeMillis()
        synchronized(listings) { listings[parentId]?.takeIf { now - it.first < LISTING_TTL_MS }?.let { return it.second[name] } }
        val names = HashMap<String, String>()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) c.getString(1)?.let { names[it] = c.getString(0) }
        } ?: return null
        synchronized(listings) { listings[parentId] = now to names }
        return names[name]
    }

    private fun remember(parentId: String, name: String, id: String) {
        synchronized(listings) { listings[parentId]?.second?.put(name, id) }
    }

    private fun dirId(tree: Uri, relDir: String, create: Boolean): String? {
        if (relDir.isEmpty()) return DocumentsContract.getTreeDocumentId(tree)
        synchronized(dirCache) { dirCache[relDir]?.let { return it } }
        val parent = dirId(tree, relDir.substringBeforeLast('/', ""), create) ?: return null
        val name = relDir.substringAfterLast('/')
        var id = childId(tree, parent, name)
        if (id == null && create) {
            val uri = DocumentsContract.createDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, parent), DocumentsContract.Document.MIME_TYPE_DIR, name)
            id = uri?.let { DocumentsContract.getDocumentId(it) }
            if (id != null) remember(parent, name, id)
        }
        if (id != null) synchronized(dirCache) { dirCache[relDir] = id }
        return id
    }

    private fun treeFind(tree: Uri, rel: String): Uri? {
        val dir = dirId(tree, rel.substringBeforeLast('/', ""), false) ?: return null
        return childId(tree, dir, rel.substringAfterLast('/'))?.let { DocumentsContract.buildDocumentUriUsingTree(tree, it) }
    }

    // ---- API -------------------------------------------------------------------------------------

    /** A stored key ("tree:…"/"ms:…") or a relative path in the current mode */
    fun uri(path: String): Uri? = try {
        when {
            path.startsWith("tree:") -> treeUri?.let { treeFind(it, path.substring(5)) }
            path.startsWith("ms:") -> msFind(path.substring(3))
            else -> treeUri?.let { treeFind(it, path) } ?: if (treeUri == null) msFind(path) else null
        }
    } catch (e: Exception) {
        null
    }

    fun exists(path: String): Boolean = uri(path) != null

    fun listDir(relDir: String): List<String> = try {
        val tree = treeUri
        if (tree != null) {
            val id = dirId(tree, relDir, false)
            if (id == null) emptyList() else {
                val out = ArrayList<String>()
                resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
                    while (c.moveToNext()) out.add(c.getString(0))
                }
                out
            }
        } else {
            val out = ArrayList<String>()
            for (top in listOf(Environment.DIRECTORY_PICTURES, Environment.DIRECTORY_DOWNLOADS)) {
                val coll = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                resolver.query(coll, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(msRelDir(top, relDir)), null)?.use { c ->
                    while (c.moveToNext()) out.add(c.getString(0))
                }
            }
            out
        }
    } catch (e: Exception) {
        emptyList()
    }

    /** Copies a downloaded temporary file to rel; returns the stored key, or null on error. */
    fun save(rel: String, file: File, mtimeMs: Long = 0): String? {
        val name = rel.substringAfterLast('/')
        val dir = rel.substringBeforeLast('/', "")
        val m = mime(name)
        try {
            val tree = treeUri
            if (tree != null) {
                val dirId = dirId(tree, dir, true) ?: return null
                val uri = DocumentsContract.createDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, dirId), m, name) ?: return null
                resolver.openOutputStream(uri, "w")?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: return null
                // Providers may rename (name (1).jpg) or change the extension: keep what was actually written
                val actual = DocumentsContract.getDocumentId(uri)
                val shown = resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                remember(dirId, shown ?: name, actual)
                return "tree:" + (if (dir.isEmpty()) "" else "$dir/") + (shown ?: actual.substringAfterLast('/'))
            }
            val (coll, top) = msCollection(m)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, m)
                put(MediaStore.MediaColumns.RELATIVE_PATH, msRelDir(top, dir))
                put(MediaStore.MediaColumns.IS_PENDING, 1)
                if (mtimeMs > 0) {
                    put(MediaStore.MediaColumns.DATE_TAKEN, mtimeMs)
                }
            }
            val uri = resolver.insert(coll, values) ?: return null
            resolver.openOutputStream(uri, "w")?.use { out -> file.inputStream().use { it.copyTo(out) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            val shown = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            return "ms:" + (if (dir.isEmpty()) "" else "$dir/") + (shown ?: name)
        } catch (e: Exception) {
            AppLog.log("Could not save $rel: ${e.message}", AppLog.Level.Error)
            return null
        }
    }

    fun delete(path: String): Boolean = try {
        synchronized(listings) { listings.clear() }
        uri(path)?.let {
            if (path.startsWith("tree:") || (treeUri != null && !path.startsWith("ms:"))) DocumentsContract.deleteDocument(resolver, it)
            else resolver.delete(it, null, null) > 0
        } ?: false
    } catch (e: Exception) {
        false
    }

    companion object {
        const val FOLDER = "Booru Grabber"
        /** Files deleted outside the app show up as missing again after this long */
        private const val LISTING_TTL_MS = 120_000L
    }
}
