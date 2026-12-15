package io.github.theelevatedone.boorugrabber.core

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

/** SQLite for the MD5 list (files already downloaded) and the tag database (tag types and ids per site). */
class AppDatabase(context: Context) : SQLiteOpenHelper(context, "booru-grabber.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE md5s (md5 TEXT NOT NULL, path TEXT NOT NULL, PRIMARY KEY (md5, path))")
        db.execSQL("CREATE TABLE tags (site TEXT NOT NULL, name TEXT NOT NULL, type TEXT, tag_id INTEGER, count INTEGER, PRIMARY KEY (site, name))")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
}

class Md5Database(private val helper: AppDatabase, private val settings: Settings, private val fileExists: (String) -> Boolean) {
    fun paths(md5: String): List<String> {
        if (md5.isEmpty()) return emptyList()
        helper.readableDatabase.rawQuery("SELECT path FROM md5s WHERE md5 = ?", arrayOf(md5)).use { c ->
            val out = ArrayList<String>()
            while (c.moveToNext()) out.add(c.getString(0))
            return out
        }
    }

    fun add(md5: String, path: String) {
        if (md5.isEmpty() || path.isEmpty()) return
        helper.writableDatabase.insertWithOnConflict("md5s", null, ContentValues().apply {
            put("md5", md5); put("path", path)
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun remove(md5: String, path: String = "") {
        if (path.isEmpty()) helper.writableDatabase.delete("md5s", "md5 = ?", arrayOf(md5))
        else helper.writableDatabase.delete("md5s", "md5 = ? AND path = ?", arrayOf(md5, path))
    }

    fun count(): Int = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM md5s", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun clear() {
        helper.writableDatabase.delete("md5s", null, null)
    }

    /** Paths of an MD5 that still exist (missing ones are forgotten unless "keep deleted" is on) */
    fun exists(md5: String): List<String> {
        val keepDeleted = settings.getBool("Save/keepDeletedMd5", false)
        return paths(md5).filter { p ->
            val e = fileExists(p)
            if (!e && !keepDeleted) remove(md5, p)
            e || keepDeleted
        }
    }

    /** What to do with a file whose MD5 is already known: ("save"|"ignore"|"copy"|"move", existing path) */
    fun action(md5: String, target: String): Pair<String, String> {
        val all = paths(md5)
        if (all.isEmpty()) return "save" to ""
        val dir = target.substringBeforeLast('/', "")
        val sameDir = all.filter { it.substringBeforeLast('/', "") == dir }
        val otherDir = all - sameDir.toSet()
        if (sameDir.isNotEmpty()) {
            val r = actionFor(md5, sameDir, settings.get("Save/md5DuplicatesSameDir", "save"))
            if (r.first.isNotEmpty()) return r
        }
        if (otherDir.isNotEmpty()) {
            val r = actionFor(md5, otherDir, settings.get("Save/md5Duplicates", "save"))
            if (r.first.isNotEmpty()) return r
        }
        return "save" to ""
    }

    private fun actionFor(md5: String, paths: List<String>, act: String): Pair<String, String> {
        val keepDeleted = settings.getBool("Save/keepDeletedMd5", false)
        for (p in paths) {
            if (fileExists(p)) return act to p
            if (!keepDeleted) remove(md5, p)
        }
        if (keepDeleted) return (if (act != "ignore") "save" else act) to paths.first()
        return "" to ""
    }
}

class TagDatabase(defaultTypes: String?, private val typesFile: File, private val helper: AppDatabase, private val site: String) {
    private val types = sortedMapOf<Int, TagType>()

    init {
        val text = if (typesFile.exists()) typesFile.readText() else defaultTypes ?: ""
        for (line in text.lines()) {
            val parts = line.trim().split(',')
            if (parts.size != 2) continue
            types[parts[0].toIntOrZero()] = TagType(parts[1])
        }
    }

    fun tagTypes(): Map<Int, TagType> = synchronized(types) { HashMap(types) }

    fun setTagTypes(list: List<Pair<Int, String>>) {
        synchronized(types) {
            types.clear()
            for ((id, n) in list) types[id] = TagType(Tag.getType(n))
            typesFile.parentFile?.mkdirs()
            typesFile.writeText(types.entries.joinToString("") { "${it.key},${it.value.name}\n" })
        }
    }

    fun setTags(tags: List<Tag>) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            for (t in tags) {
                if (t.type.isUnknown && t.id == 0) continue
                db.insertWithOnConflict("tags", null, ContentValues().apply {
                    put("site", site); put("name", t.text); put("type", if (t.type.isUnknown) null else t.type.name)
                    put("tag_id", t.id); put("count", t.count)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun <T> query(names: List<String>, column: String, read: (android.database.Cursor) -> T?): Map<String, T> {
        val out = HashMap<String, T>()
        if (names.isEmpty()) return out
        val db = helper.readableDatabase
        for (chunk in names.chunked(400)) {
            val q = "SELECT name, $column FROM tags WHERE site = ? AND name IN (${chunk.joinToString(",") { "?" }})"
            db.rawQuery(q, arrayOf(site) + chunk.toTypedArray()).use { c ->
                while (c.moveToNext()) read(c)?.let { out[c.getString(0)] = it }
            }
        }
        return out
    }

    fun getTagTypes(names: List<String>): Map<String, TagType> = query(names, "type") { c -> c.getString(1)?.let { TagType(it) } }
    fun getTagIds(names: List<String>): Map<String, Int> = query(names, "tag_id") { c -> c.getInt(1).takeIf { it > 0 } }

    /** Tag names starting with a prefix, most used first (completion) */
    fun complete(prefix: String, limit: Int = 20): List<Tag> {
        val out = ArrayList<Tag>()
        helper.readableDatabase.rawQuery(
            "SELECT name, type, count FROM tags WHERE site = ? AND name LIKE ? ESCAPE '\\' ORDER BY count DESC LIMIT ?",
            arrayOf(site, prefix.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%", limit.toString())
        ).use { c ->
            while (c.moveToNext()) out.add(Tag(c.getString(0), TagType(c.getString(1) ?: ""), c.getInt(2)))
        }
        return out
    }
}
