package io.github.theelevatedone.boorugrabber.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/**
 * Key/value settings with "Group/key" names like the desktop app's INI files, stored as JSON.
 * Reads fall back to [defaults] (a parsed defaults.ini) when a key is not set.
 */
class Settings(private val file: File?, private val defaults: Map<String, String> = emptyMap()) {
    private val values = LinkedHashMap<String, JsonElement>()
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version
    @Volatile private var dirty = false

    init {
        load()
    }

    private fun load() {
        val f = file ?: return
        if (!f.exists()) return
        try {
            val o = JsonEngine.json.parseToJsonElement(f.readText()) as? JsonObject ?: return
            synchronized(values) { values.putAll(o) }
        } catch (e: Exception) {
            AppLog.log("Could not read settings ${f.name}: ${e.message}", AppLog.Level.Error)
        }
    }

    fun contains(key: String) = synchronized(values) { values.containsKey(key) } || defaults.containsKey(key)
    fun containsOwn(key: String) = synchronized(values) { values.containsKey(key) }

    fun get(key: String, def: String = ""): String {
        val v = synchronized(values) { values[key] }
        if (v != null) return if (v is JsonArray) v.mapNotNull { it.str }.joinToString(", ") else v.str ?: def
        return defaults[key] ?: def
    }

    fun getBool(key: String, def: Boolean = false): Boolean {
        val s = get(key, "").lowercase()
        if (s.isEmpty()) return def
        return s == "true" || s == "1" || s == "yes"
    }

    fun getInt(key: String, def: Long = 0): Long = get(key, "").trim().let { it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong() ?: def }
    fun getDouble(key: String, def: Double = 0.0): Double = get(key, "").trim().toDoubleOrNull() ?: def

    fun getList(key: String, def: List<String> = emptyList()): List<String> {
        val v = synchronized(values) { values[key] }
        if (v is JsonArray) return v.mapNotNull { it.str }
        if (v != null) return v.str?.let { s -> s.split(',').map { it.trim() }.filter { it.isNotEmpty() } } ?: def
        val d = defaults[key] ?: return def
        return d.split(',').map { it.trim().trim('"') }.filter { it.isNotEmpty() }
    }

    fun set(key: String, value: String) = put(key, JsonPrimitive(value))
    fun set(key: String, value: Boolean) = put(key, JsonPrimitive(value.toString()))
    fun set(key: String, value: Long) = put(key, JsonPrimitive(value.toString()))
    fun set(key: String, value: Int) = set(key, value.toLong())
    fun set(key: String, value: Double) = put(key, JsonPrimitive(value.toString()))
    fun setList(key: String, value: List<String>) = put(key, JsonArray(value.map { JsonPrimitive(it) }))

    private fun put(key: String, value: JsonElement) {
        synchronized(values) {
            if (values[key] == value) return
            values[key] = value
        }
        changed()
    }

    fun remove(key: String) {
        synchronized(values) { if (values.remove(key) == null) return }
        changed()
    }

    fun removeGroup(group: String) {
        synchronized(values) { values.keys.removeAll { it.startsWith("$group/") } }
        changed()
    }

    /** Keys directly under "group/" */
    fun childKeys(group: String): List<String> {
        val prefix = "$group/"
        val keys = synchronized(values) { values.keys.toList() } + defaults.keys
        return keys.filter { it.startsWith(prefix) && it.indexOf('/', prefix.length) < 0 }.map { it.substring(prefix.length) }.distinct()
    }

    /** Sub-groups of "group/" */
    fun childGroups(group: String): List<String> {
        val prefix = if (group.isEmpty()) "" else "$group/"
        val keys = synchronized(values) { values.keys.toList() } + defaults.keys
        return keys.filter { it.startsWith(prefix) && it.indexOf('/', prefix.length) >= 0 }
            .map { it.substring(prefix.length).substringBefore('/') }.distinct()
    }

    private fun changed() {
        dirty = true
        _version.value++
        sync()
    }

    fun sync() {
        val f = file ?: return
        if (!dirty) return
        dirty = false
        try {
            f.parentFile?.mkdirs()
            val text = synchronized(values) { JsonObject(LinkedHashMap(values)).toString() }
            val tmp = File(f.path + ".tmp")
            tmp.writeText(text)
            tmp.renameTo(f)
        } catch (e: Exception) {
            AppLog.log("Could not save settings ${f.name}: ${e.message}", AppLog.Level.Error)
        }
    }

    companion object {
        /** Parses a QSettings-style INI ("[login]" + "post\url=..." -> "login/post/url") */
        fun parseIni(text: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            var group = ""
            for (raw in text.lines()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith(";") || line.startsWith("#")) continue
                if (line.startsWith("[") && line.endsWith("]")) {
                    group = line.substring(1, line.length - 1).let { if (it == "General") "" else it.replace('\\', '/') }
                    continue
                }
                val eq = line.indexOf('=')
                if (eq < 0) continue
                val key = line.substring(0, eq).trim().replace('\\', '/')
                var value = line.substring(eq + 1).trim()
                if (value.length >= 2 && value.startsWith("\"") && value.endsWith("\"")) value = value.substring(1, value.length - 1)
                out[if (group.isEmpty()) key else "$group/$key"] = value
            }
            return out
        }
    }
}

object JsonEngine {
    val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
}
