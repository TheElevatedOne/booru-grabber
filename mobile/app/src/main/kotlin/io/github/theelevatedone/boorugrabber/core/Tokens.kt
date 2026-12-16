package io.github.theelevatedone.boorugrabber.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

// ---- dates ------------------------------------------------------------------------------------

object Dates {
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private fun monthIndex(m: String) = months.indexOf(m.take(3).lowercase()) + 1

    fun fromIso(input: String, assumeUtc: Boolean = true): ZonedDateTime? {
        var s = input.trim()
        if (s.length < 10) return null
        if (s.length == 10) s += "T00:00:00"
        if (s[10] == ' ' || s[10] == 't') s = s.substring(0, 10) + "T" + s.substring(11)
        s = s.replace(Regex("([+-]\\d{2})(\\d{2})$"), "$1:$2")
        val zone: ZoneId = if (assumeUtc) ZoneOffset.UTC else ZoneId.systemDefault()
        return try {
            OffsetDateTime.parse(s).toZonedDateTime()
        } catch (e: Exception) {
            try {
                ZonedDateTime.parse(s)
            } catch (e: Exception) {
                try {
                    LocalDateTime.parse(s).atZone(zone)
                } catch (e: Exception) {
                    null
                }
            }
        }
    }

    fun parse(input: String): ZonedDateTime? {
        val str = input.trim()
        if (str.isEmpty()) return null
        str.toLongOrNull()?.let { if (it != 0L) return Instant.ofEpochSecond(it).atZone(ZoneOffset.UTC) }
        if (str.length >= 16 && str[4] == '-' && (str[10] == 'T' || str[10] == ' ')) return fromIso(str, true)
        if (str.length == 10 && str[4] == '-' && str[7] == '-') return fromIso(str, true)
        try {
            if (str.length >= 16 && str[4] == '/' && str[7] == '/') {
                val y = str.substring(0, 4).toInt()
                val mo = str.substring(5, 7).toInt()
                val d = str.substring(8, 10).toInt()
                val h = str.substring(11, 13).toInt()
                val mi = str.substring(14, 16).toInt()
                val s = if (str.length >= 19) str.substring(17, 19).toIntOrNull() ?: 0 else 0
                return ZonedDateTime.of(y, mo, d, h, mi, s, 0, ZoneOffset.UTC)
            }
            val parts = splitSkipEmpty(str)
            if (parts.size >= 5 && monthIndex(parts[1]) > 0) {
                val mo = monthIndex(parts[1])
                val d = parts[2].toInt()
                val t = parts[3].split(':')
                val h = t.getOrNull(0)?.toIntOrNull() ?: 0
                val mi = t.getOrNull(1)?.toIntOrNull() ?: 0
                val s = t.getOrNull(2)?.toDoubleOrNull()?.toInt() ?: 0
                return if (parts.size >= 6 && (parts[4][0] == '+' || parts[4][0] == '-') && parts[4].length == 5) {
                    val off = ZoneOffset.of(parts[4].substring(0, 3) + ":" + parts[4].substring(3, 5))
                    ZonedDateTime.of(parts[5].toInt(), mo, d, h, mi, s, 0, off)
                } else ZonedDateTime.of(parts[4].toInt(), mo, d, h, mi, s, 0, ZoneOffset.UTC)
            }
        } catch (e: Exception) {
            return null
        }
        return try {
            ZonedDateTime.parse(str, DateTimeFormatter.RFC_1123_DATE_TIME)
        } catch (e: Exception) {
            null
        }
    }

    fun parseDate(s: String): ZonedDateTime? = try {
        when {
            s.length == 10 && s[4] == '-' -> LocalDate.parse(s).atStartOfDay(ZoneId.systemDefault())
            s.length == 10 && s[2] == '/' -> LocalDate.of(s.substring(6, 10).toInt(), s.substring(0, 2).toInt(), s.substring(3, 5).toInt())
                .atStartOfDay(ZoneId.systemDefault())
            else -> null
        }
    } catch (e: Exception) {
        null
    }

    fun toIso(d: ZonedDateTime): String = d.truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    private val dayNames = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
    private val monthNames = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

    /** Qt-style date formats ("yyyy-MM-dd HH.mm", "dddd", "MMM", "AP", quoted literals) */
    fun format(dt: ZonedDateTime, f: String): String {
        var ampm = false
        run {
            var q = false
            for (c in f) {
                if (c == '\'') q = !q else if (!q && (c == 'a' || c == 'A')) ampm = true
            }
        }
        val out = StringBuilder()
        var i = 0
        fun two(v: Int) = if (v < 10) "0$v" else v.toString()
        while (i < f.length) {
            val c = f[i]
            if (c == '\'') {
                val j = i + 1
                if (j < f.length && f[j] == '\'') {
                    out.append('\''); i += 2; continue
                }
                val end = f.indexOf('\'', j)
                out.append(if (end < 0) f.substring(j) else f.substring(j, end))
                i = if (end < 0) f.length else end + 1
                continue
            }
            var n = 1
            while (i + n < f.length && f[i + n] == c) n++
            val hour12 = if (dt.hour % 12 == 0) 12 else dt.hour % 12
            when (c) {
                'y' -> out.append(if (n >= 4) dt.year.toString() else two(dt.year % 100)).also { if (n != 2 && n < 4) n = n }
                'M' -> out.append(
                    when (n) {
                        1 -> dt.monthValue.toString(); 2 -> two(dt.monthValue)
                        3 -> monthNames[dt.monthValue - 1].take(3); else -> monthNames[dt.monthValue - 1]
                    }
                )
                'd' -> out.append(
                    when (n) {
                        1 -> dt.dayOfMonth.toString(); 2 -> two(dt.dayOfMonth)
                        3 -> dayNames[dt.dayOfWeek.value - 1].take(3); else -> dayNames[dt.dayOfWeek.value - 1]
                    }
                )
                'h' -> { val v = if (ampm) hour12 else dt.hour; out.append(if (n >= 2) two(v) else v.toString()) }
                'H' -> out.append(if (n >= 2) two(dt.hour) else dt.hour.toString())
                'm' -> out.append(if (n >= 2) two(dt.minute) else dt.minute.toString())
                's' -> out.append(if (n >= 2) two(dt.second) else dt.second.toString())
                'z' -> out.append(if (n >= 3) "%03d".format(dt.nano / 1_000_000) else (dt.nano / 1_000_000).toString())
                'a', 'A' -> {
                    val s = if (dt.hour < 12) "AM" else "PM"
                    out.append(if (c == 'a') s.lowercase() else s)
                    if (n == 1 && i + 1 < f.length && (f[i + 1] == 'p' || f[i + 1] == 'P')) n = 2
                }
                't' -> out.append(dt.zone.id)
                else -> out.append(c.toString().repeat(n))
            }
            i += n
        }
        return out.toString()
    }
}

// ---- Var / Token --------------------------------------------------------------------------------

/** Dynamically typed token values used by filenames, filters and conditions. */
sealed class Var {
    object Null : Var()
    data class Bool(val v: Boolean) : Var()
    data class IntV(val v: Long) : Var()
    data class DoubleV(val v: Double) : Var()
    data class Str(val v: String) : Var()
    data class ListV(val v: List<String>) : Var()
    data class Date(val v: ZonedDateTime) : Var()
    data class Tags(val v: List<Tag>) : Var()
    data class MapV(val v: Map<String, Token>) : Var()
    data class Json(val v: JsonElement) : Var()

    fun isEmpty(): Boolean = when (this) {
        Null -> true
        is Bool -> !v
        is IntV -> v == 0L
        is DoubleV -> v == 0.0
        is Str -> v.isEmpty()
        is ListV -> v.isEmpty()
        is Tags -> v.isEmpty()
        is MapV -> v.isEmpty()
        is Json -> v is JsonNull || (v is JsonArray && v.isEmpty()) || (v is JsonObject && v.isEmpty())
        is Date -> false
    }

    final override fun toString(): String = when (this) {
        Null -> ""
        is Bool -> if (v) "true" else "false"
        is IntV -> v.toString()
        is DoubleV -> if (v == Math.floor(v) && !v.isInfinite() && Math.abs(v) < 1e15) v.toLong().toString() else v.toString()
        is Str -> v
        is ListV -> v.joinToString(" ")
        is Tags -> v.joinToString(" ") { it.text }
        is Date -> Dates.toIso(v)
        is MapV -> ""
        is Json -> (v as? JsonPrimitive)?.content ?: v.toString()
    }

    fun toLong(): Long = when (this) {
        is Bool -> if (v) 1 else 0
        is IntV -> v
        is DoubleV -> v.toLong()
        is Str -> v.toLongOrZero()
        is Date -> v.toEpochSecond()
        is Json -> (v as? JsonPrimitive)?.long ?: 0
        else -> 0
    }

    fun toDouble(): Double = when (this) {
        is IntV -> v.toDouble()
        is DoubleV -> v
        is Str -> v.trim().toDoubleOrNull() ?: 0.0
        is Bool -> if (v) 1.0 else 0.0
        is Json -> (v as? JsonPrimitive)?.doubleOrNull ?: 0.0
        else -> 0.0
    }

    fun toList(): List<String> = when (this) {
        Null -> emptyList()
        is ListV -> v
        is Tags -> v.map { it.text }
        is Str -> if (v.isEmpty()) emptyList() else listOf(v)
        is Json -> v.stringList()
        else -> listOf(toString())
    }

    fun toDate(): ZonedDateTime? = (this as? Date)?.v

    fun toJson(): JsonElement = when (this) {
        Null -> JsonNull
        is Bool -> JsonPrimitive(v)
        is IntV -> JsonPrimitive(v)
        is DoubleV -> JsonPrimitive(v)
        is Str -> JsonPrimitive(v)
        is ListV -> JsonArray(v.map { JsonPrimitive(it) })
        is Tags -> JsonArray(v.map { JsonPrimitive(it.text) })
        is Date -> JsonPrimitive(Dates.toIso(v))
        is MapV -> JsonNull
        is Json -> v
    }

    companion object {
        fun of(s: String) = Str(s)
        fun of(i: Int) = IntV(i.toLong())
        fun of(l: Long) = IntV(l)

        fun fromJson(j: JsonElement?): Var = when (j) {
            null, is JsonNull -> Null
            is JsonPrimitive -> when {
                j.isString -> Str(j.content)
                j.booleanOrNull != null -> Bool(j.booleanOrNull!!)
                j.longOrNull != null -> IntV(j.longOrNull!!)
                j.doubleOrNull != null -> DoubleV(j.doubleOrNull!!)
                else -> Str(j.content)
            }
            is JsonArray -> if (j.all { it is JsonPrimitive && it.isString }) ListV(j.map { (it as JsonPrimitive).content }) else Json(j)
            is JsonObject -> Json(j)
        }
    }
}

class Token private constructor(
    private var value_: Var?,
    private var lazy: (() -> Var)?,
    val whatToDoDefault: String = "",
    val emptyDefault: String = "",
    val multipleDefault: String = "",
) {
    constructor(value: Var, def: Var = Var.Null) : this(if (value.isEmpty() && def !is Var.Null) def else value, null)
    constructor(value: Var, whatToDo: String, empty: String, multiple: String) : this(value, null, whatToDo, empty, multiple)

    val value: Var
        get() {
            value_?.let { return it }
            val v = lazy?.invoke() ?: Var.Null
            value_ = v
            lazy = null
            return v
        }

    fun with(v: Var) = Token(v, null, whatToDoDefault, emptyDefault, multipleDefault)

    companion object {
        fun lazy(f: () -> Var) = Token(null, f)
    }
}

typealias TokenMap = Map<String, Token>

fun TokenMap.value(name: String): Var = this[name]?.value ?: Var.Null

// ---- tags -------------------------------------------------------------------------------------

class TagType(name: String = "") {
    val isUnknown: Boolean
    val name: String

    init {
        var n = name.ifEmpty { "unknown" }
        isUnknown = name.isEmpty() || name == "unknown"
        if (!isUnknown) {
            val sp = n.indexOf(' ')
            if (sp >= 0) n = Tag.getType(n.substring(0, sp))
        }
        this.name = n
    }

    val number: Int
        get() = if (isUnknown) -1 else mapOf("general" to 0, "artist" to 1, "copyright" to 3, "character" to 4, "model" to 5, "photo_set" to 6)[name] ?: -1

    override fun equals(other: Any?) = other is TagType && ((isUnknown && other.isUnknown) || name == other.name)
    override fun hashCode() = if (isUnknown) 0 else name.hashCode()
    override fun toString() = name
}

private val PERCENT = Regex("%[0-9A-Fa-f]{2}")

/** Some sources give tag names as they appear in links ("hollow_knight%3A_silksong") */
fun decodePercent(s: String): String {
    if (!PERCENT.containsMatchIn(s)) return s
    return runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)
}

class Tag(text: String, type: TagType = TagType(), var count: Int = 0, val related: List<String> = emptyList(), val id: Int = 0) {
    var text: String
    var type: TagType = type

    init {
        var t = decodePercent(org.jsoup.parser.Parser.unescapeEntities(text, false)).replace(" ", "_")
        if (type.isUnknown || type.name == "origin") {
            if (t.endsWith("(artist)")) this.type = TagType("artist")
            val sep = t.indexOf(':')
            if (sep >= 0) {
                val prep = listOf("artist", "copyright", "character", "model", "species", "meta", "unknown", "oc")
                val pre = getType(t.substring(0, sep))
                if (pre in prep) {
                    this.type = TagType(getType(pre))
                    t = t.substring(sep + 1)
                }
            }
        }
        this.text = t
    }

    fun toJson(): JsonObject = jsonOf("text" to text, "id" to (if (id > 0) id else null), "type" to (if (!type.isUnknown) type.name else null), "count" to (if (count > 0) count else null))
        .let { o -> JsonObject(o.filterValues { it !is JsonNull }) }

    override fun equals(other: Any?) = other is Tag && other.text == text
    override fun hashCode() = text.hashCode()

    companion object {
        private val aliases = mapOf(
            "idol" to "model", "series" to "copyright", "mangaka" to "artist", "origin" to "artist", "game" to "copyright",
            "studio" to "circle", "source" to "general", "genre" to "general", "oc" to "character", "medium" to "meta",
            "metadata" to "meta", "character group" to "general"
        )

        fun getType(input: String, ids: Map<Int, String> = emptyMap()): String {
            var type = input.lowercase().trim()
            val comma = type.indexOf(", ")
            if (comma >= 0) type = type.substring(0, comma).trim()
            aliases[type]?.let { return it }
            if (type.length == 1) type.toIntOrNull()?.let { id -> ids[id]?.let { return it } }
            return type
        }

        fun fromJson(j: JsonElement): Tag {
            if (j is JsonPrimitive) return Tag(j.content)
            val o = j.obj ?: return Tag("")
            return Tag(o["text"].str ?: "", TagType(o["type"].str ?: ""), o["count"].int ?: 0, id = o["id"].int ?: 0)
        }

        private val typeOrder = listOf("unknown", "model", "meta", "lore", "species", "artist", "contributor", "character", "copyright")

        fun sort(tags: List<Tag>, order: String): List<Tag> = when (order) {
            "name" -> tags.sortedBy { it.text }
            "count" -> tags.sortedByDescending { it.count }
            else -> tags.sortedWith(compareByDescending<Tag> { typeOrder.indexOf(it.type.name) }.thenBy { it.text })
        }
    }
}

class TagNameFormat(val case: String = "lower", val separator: String = "_") {
    fun formatted(words: List<String>): String = words.mapIndexed { i, w -> formatted(w, i) }.joinToString(separator)
    fun formatted(word: String, index: Int): String = when (case) {
        "upper_first" -> if (index == 0) word.replaceFirstChar { it.uppercase() } else word.lowercase()
        "upper" -> word.uppercase()
        "caps" -> word.replaceFirstChar { it.uppercase() }
        else -> word.lowercase()
    }
}
