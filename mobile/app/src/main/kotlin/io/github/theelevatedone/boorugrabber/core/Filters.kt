package io.github.theelevatedone.boorugrabber.core

import java.time.ZonedDateTime
import java.time.ZoneOffset

/** A single filter; match() returns "" when the image passes, or the reason it does not. */
abstract class Filter(val invert: Boolean) {
    abstract fun match(tokens: TokenMap, invert: Boolean = false): String
    abstract fun toString(escape: Boolean): String
    override fun toString() = toString(true)
}

class TagFilter(val tag: String, invert: Boolean) : Filter(invert) {
    private val regex = if ('*' in tag) wildcardRegex(tag) else null
    override fun toString(escape: Boolean) = (if (invert) "-" else "") + (if (escape) tag.replace(":", "::") else tag)
    override fun match(tokens: TokenMap, invert: Boolean): String {
        val inv = if (this.invert) !invert else invert
        val tags = tokens.value("allos").toList()
        val cond = tags.any { if (regex != null) regex.matches(it) else it == tag }
        if (!cond && !inv) return "image does not contain \"$tag\""
        if (cond && inv) return "image contains \"$tag\""
        return ""
    }
}

class TokenFilter(val token: String, invert: Boolean) : Filter(invert) {
    override fun toString(escape: Boolean) = (if (invert) "-" else "") + "%$token%"
    override fun match(tokens: TokenMap, invert: Boolean): String {
        val inv = if (this.invert) !invert else invert
        val cond = tokens.containsKey(token) && !tokens.value(token).isEmpty()
        if (cond && inv) return "image has a \"$token\" token"
        if (!cond && !inv) return "image does not have a \"$token\" token"
        return ""
    }
}

class MetaFilter(val type: String, val value: String, invert: Boolean) : Filter(invert) {
    override fun toString(escape: Boolean) = (if (invert) "-" else "") + "$type:$value"

    private fun <T : Comparable<T>> rangeCheck(conv: (String) -> T?, input: T, v: String): Boolean {
        fun c(s: String): T? = conv(s)
        return when {
            v.startsWith("..") || v.startsWith("<=") -> c(v.substring(2))?.let { input <= it } ?: false
            v.endsWith("..") -> c(v.dropLast(2))?.let { input >= it } ?: false
            v.startsWith(">=") -> c(v.substring(2))?.let { input >= it } ?: false
            v.startsWith("<") -> c(v.substring(1))?.let { input < it } ?: false
            v.startsWith(">") -> c(v.substring(1))?.let { input > it } ?: false
            ".." in v -> {
                val a = c(v.substringBefore("..")); val b = c(v.substringAfter(".."))
                a != null && b != null && input >= a && input <= b
            }
            else -> c(v)?.let { input.compareTo(it) == 0 } ?: false
        }
    }

    private fun ageToDate(text: String, now: ZonedDateTime): ZonedDateTime? {
        val m = Regex("^(\\d+)(\\w+)$").find(text) ?: return null
        val count = m.groupValues[1].toLong()
        val t = m.groupValues[2]
        return when {
            t.startsWith("y") -> now.minusYears(count)
            t.startsWith("mo") -> now.minusMonths(count)
            t.startsWith("w") -> now.minusDays(count * 7)
            t.startsWith("d") -> now.minusDays(count)
            t.startsWith("h") -> now.minusHours(count)
            t.startsWith("mi") -> now.minusMinutes(count)
            t.startsWith("s") -> now.minusSeconds(count)
            else -> null
        }
    }

    override fun match(tokens: TokenMap, invert: Boolean): String {
        val inv = if (this.invert) !invert else invert
        fun result(cond: Boolean, no: String, yes: String) = when {
            !cond && !inv -> no
            cond && inv -> yes
            else -> ""
        }
        if (type == "app") {
            val cond = tokens.value("app").toList().any { it.equals(value, true) }
            return result(cond, "image is not \"$value\"", "image is \"$value\"")
        }
        if (type == "age") {
            val date = tokens.value("date").toDate() ?: return "an image needs a date to be filtered by age"
            val now = ZonedDateTime.now(ZoneOffset.UTC)
            // Older than "1w" means a date before now-1w: the comparison is reversed
            val cond = rangeCheck({ ageToDate(it, now) }, date, value)
            return if (cond && !inv) "image's age does not match" else if (!cond && inv) "image's age matches" else ""
        }
        if (type.startsWith("%") && type.endsWith("%")) {
            val input = executeVariableExpression(type, tokens)
            val n = input.trim().toLongOrNull()
            val cond = if (n != null) rangeCheck({ it.trim().toLongOrNull() }, n, value) else input == value
            return result(cond, "expression '$type' ('$input') does not match", "expression '$type' ('$input') matches")
        }
        if (!tokens.containsKey(type)) {
            return "unknown type \"$type\" (available types: \"${tokens.keys.joinToString("\", \"")}\")"
        }
        val token = tokens.value(type)
        if (token is Var.IntV || token is Var.Date || type == "score") {
            val cond = when {
                token is Var.Date -> rangeCheck({ Dates.parseDate(it) }, token.v, value)
                type == "score" -> rangeCheck({ it.trim().toDoubleOrNull()?.let { d -> Math.round(d * 1000) } }, Math.round(token.toDouble() * 1000), value)
                type == "filesize" -> rangeCheck({ parseFileSize(it) }, token.toLong(), value)
                else -> rangeCheck({ it.trim().toLongOrNull() }, token.toLong(), value)
            }
            return result(cond, "image's $type does not match", "image's $type matches")
        }
        if (type == "rating") {
            val assoc = mapOf("g" to "general", "s" to "safe", "q" to "questionable", "e" to "explicit")
            val v = assoc[value] ?: value
            val rating = token.toString().lowercase()
            val cond = v.isNotEmpty() && rating.isNotEmpty() && rating[0] == v[0]
            return result(cond, "image is not \"$v\"", "image is \"$v\"")
        }
        if (type == "source") {
            val cond = token.toString().lowercase().startsWith(value.lowercase())
            return result(cond, "image's source does not start with \"$value\"", "image's source starts with \"$value\"")
        }
        val cond = token.toString() == value
        return result(cond, "image's $type does not match", "image's $type matches")
    }
}

fun buildFilter(input: String): Filter? {
    var filter = input
    var invert = false
    if (filter.startsWith("-")) {
        filter = filter.substring(1)
        invert = true
    }
    if (filter.length >= 2 && filter.startsWith("%") && filter.endsWith("%") && filter.indexOf('%', 1) == filter.length - 1)
        return TokenFilter(filter.substring(1, filter.length - 1), invert)
    val colon = if (filter.startsWith("%")) filter.lastIndexOf(':') else filter.indexOf(':')
    if (colon >= 0) {
        if (colon > 0 && colon < filter.length - 1 && filter[colon + 1] != ':')
            return MetaFilter(filter.substring(0, colon).lowercase(), filter.substring(colon + 1).lowercase(), invert)
        filter = filter.replace("::", ":")
    }
    filter = filter.trim()
    return if (filter.isNotEmpty()) TagFilter(filter, invert) else null
}

/** Blacklist: each line is a set of filters that must all match */
class Blacklist(lines: List<String> = emptyList()) {
    private val filters = ArrayList<List<Filter>>()

    init {
        lines.forEach { add(it) }
    }

    val isEmpty get() = filters.isEmpty()

    private fun indexOf(tags: List<String>): Int = filters.indexOfFirst { f ->
        f.size == tags.size && f.indices.all { f[it].toString(false).equals(tags[it], true) }
    }

    fun contains(tag: String) = indexOf(listOf(tag)) >= 0

    fun add(line: String) {
        val l = line.trim()
        if (l.isEmpty() || l.startsWith("#")) return
        val fs = splitSkipEmpty(l).mapNotNull { buildFilter(it) }
        if (fs.isNotEmpty()) filters.add(fs)
    }

    fun remove(line: String): Boolean {
        val idx = indexOf(splitSkipEmpty(line.trim()))
        if (idx < 0) return false
        filters.removeAt(idx)
        return true
    }

    fun lines(): List<String> = filters.map { f -> f.joinToString(" ") { it.toString() } }

    fun match(tokens: TokenMap, invert: Boolean = true): List<String> {
        val detected = ArrayList<String>()
        for (f in filters) {
            val res = ArrayList<String>()
            var all = true
            for (x in f) {
                if (x.match(tokens, invert).isEmpty()) {
                    all = false
                    break
                }
                res.add(x.toString(false))
            }
            if (all) detected.add(res.joinToString(" "))
        }
        return detected
    }
}

class PostFilter(filters: String, private val settings: Settings?) {
    private val list = ArrayList<Filter>()
    private var ast: FilenameNode.Condition? = null

    constructor(filters: List<String>, settings: Settings?) : this(filters.joinToString(" "), settings)

    init {
        if (filters.isNotBlank()) {
            if (Regex("[()&|]").containsMatchIn(filters)) {
                val p = FilenameParser(filters)
                val a = p.parseCondition()
                if (p.error.isEmpty()) ast = a
                else AppLog.log("Error parsing post-filter '$filters': ${p.error}", AppLog.Level.Error)
            } else {
                splitSkipEmpty(filters).mapNotNullTo(list) { buildFilter(it) }
            }
        }
    }

    val isEmpty get() = list.isEmpty() && ast == null

    fun match(tokens: TokenMap): List<String> {
        val ret = ArrayList<String>()
        ast?.let { if (!FilenameConditionVisitor(tokens, settings).run(it)) ret.add("post-filter") }
        for (f in list) {
            val err = f.match(tokens)
            if (err.isNotEmpty()) ret.add(err)
        }
        return ret
    }
}

/** Tags removed from filenames ("removed tags"), with * wildcards */
class TagFilterList {
    private val raw = HashSet<String>()
    private val star = ArrayList<Regex>()

    fun add(word: String) {
        if (word.isEmpty()) return
        if ('*' in word) star.add(wildcardRegex(word)) else raw.add(word)
    }

    fun clear() {
        raw.clear()
        star.clear()
    }

    fun filterTags(tags: List<Tag>): List<Tag> = tags.filter { t -> t.text !in raw && star.none { it.matches(t.text) } }
}
