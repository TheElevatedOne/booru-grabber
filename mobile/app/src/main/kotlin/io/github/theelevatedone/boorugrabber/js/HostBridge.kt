package io.github.theelevatedone.boorugrabber.js

import io.github.theelevatedone.boorugrabber.core.AppLog
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.CDataNode
import org.jsoup.nodes.Comment
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import java.util.regex.Pattern

/**
 * The natives behind BooruGrabber.* in bootstrap.js: HTML nodes (Jsoup), XML to objects, PCRE-style regexes.
 * Node handles live until [reset] is called after each top-level call into a source.
 */
class HostBridge : QuickJs.Host {
    private val nodes = ArrayList<Node>()

    fun reset() = nodes.clear()

    private fun id(n: Node): String {
        nodes.add(n)
        return (nodes.size - 1).toString()
    }

    private fun node(id: String?): Node? = id?.toIntOrNull()?.let { nodes.getOrNull(it) }

    override fun call(name: String?, a: String?, b: String?): String? = try {
        when (name) {
            "log" -> {
                AppLog.log("[JavaScript] ${b.orEmpty()}", if (a == "error") AppLog.Level.Error else if (a == "warn") AppLog.Level.Warning else AppLog.Level.Debug)
                null
            }
            "htmlDecode" -> Parser.unescapeEntities(a.orEmpty(), false)
            "regexMatches" -> regexMatches(a.orEmpty(), b.orEmpty())
            "parseXML" -> parseXml(a.orEmpty())
            "parseHTML" -> parseHtml(a.orEmpty(), !b.isNullOrEmpty())
            "html.outer" -> node(a)?.outerHtml()
            "html.inner" -> (node(a) as? Element)?.html() ?: ""
            "html.text" -> when (val n = node(a)) {
                is Element -> n.wholeText()
                is TextNode -> n.wholeText
                else -> ""
            }
            "html.tag" -> (node(a) as? Element)?.tagName()?.lowercase() ?: ""
            "html.attr" -> (node(a) as? Element)?.attr(b.orEmpty()) ?: ""
            "html.path" -> {
                val names = ArrayList<String>()
                var p = node(a)?.parent()
                while (p != null) {
                    if (p is Element && p !is Document) names.add(0, p.tagName().lowercase())
                    p = p.parent()
                }
                JsonArray(names.map { JsonPrimitive(it) }).toString()
            }
            "html.pathIds" -> {
                val ids = ArrayList<String>()
                var p = node(a)?.parent()
                while (p != null && p.parent() != null) {
                    ids.add(0, System.identityHashCode(p).toString())
                    p = p.parent()
                }
                JsonArray(ids.map { JsonPrimitive(it) }).toString()
            }
            "html.parent" -> node(a)?.parent()?.takeIf { it !is Document }?.let { id(it) }
            "html.find" -> {
                val n = node(a) as? Element
                if (n == null) "[]" else {
                    val found = try {
                        n.select(b.orEmpty()).filter { it !== n }
                    } catch (e: Exception) {
                        AppLog.log("[JavaScript] Invalid CSS selector: $b", AppLog.Level.Warning)
                        emptyList()
                    }
                    JsonArray(found.distinct().map { JsonPrimitive(id(it).toInt()) }).toString()
                }
            }
            else -> null
        }
    } catch (e: Throwable) {
        AppLog.log("[JavaScript] native $name failed: ${e.message}", AppLog.Level.Error)
        null
    }

    private fun parseHtml(html: String, fragment: Boolean): String? {
        if (fragment) {
            val body = Jsoup.parseBodyFragment(html).body()
            val only = body.childNodes().singleOrNull()
            return id(only ?: body)
        }
        val doc = Jsoup.parse(html)
        return id(doc.body())
    }

    // ---- XML -------------------------------------------------------------------------------

    private fun parseXml(xml: String): String? {
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        return xmlToJson(doc).toString()
    }

    private fun xmlToJson(node: Node): JsonElement {
        if (node is TextNode) return JsonPrimitive(node.wholeText)
        val obj = LinkedHashMap<String, JsonElement>()
        if (node is Element && node !is Document && node.attributesSize() > 0) {
            obj["@attributes"] = JsonObject(node.attributes().associate { it.key to JsonPrimitive(it.value) })
        }
        for (c in node.childNodes()) {
            val name = when (c) {
                is CDataNode -> "#cdata-section"
                is TextNode -> if (c.isBlank) continue else "#text"
                is Comment -> "#comment"
                is Element -> c.tagName()
                else -> continue
            }
            val child = if (c is Comment) JsonPrimitive(c.data) else xmlToJson(c)
            val existing = obj[name]
            obj[name] = when (existing) {
                null -> child
                is JsonArray -> JsonArray(existing + child)
                else -> JsonArray(listOf(existing, child))
            }
        }
        return JsonObject(obj)
    }

    // ---- regexes ---------------------------------------------------------------------------

    private val cache = object : LinkedHashMap<String, Pair<Pattern, List<String>>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Pattern, List<String>>>?) = size > 200
    }

    private fun regexMatches(pattern: String, text: String): String {
        val (rx, names) = synchronized(cache) {
            cache.getOrPut(pattern) {
                try {
                    PcreRegex.compile(pattern, Pattern.DOTALL)
                } catch (e: Exception) {
                    AppLog.log("[JavaScript] Invalid regular expression: ${e.message}", AppLog.Level.Warning)
                    return "[]"
                }
            }
        }
        val out = ArrayList<JsonElement>()
        val m = rx.matcher(text)
        while (m.find()) {
            val obj = LinkedHashMap<String, JsonElement>()
            names.forEachIndexed { i, original ->
                val v = m.group("g$i")
                if (!v.isNullOrEmpty()) {
                    val us = original.lastIndexOf('_')
                    val n = if (us > 0 && original.substring(us + 1).toIntOrNull() != null) original.substring(0, us) else original
                    obj[n] = JsonPrimitive(v)
                }
            }
            for (g in 0..m.groupCount()) obj[g.toString()] = JsonPrimitive(m.group(g) ?: "")
            out.add(JsonObject(obj))
            if (m.end() == m.start() && m.end() >= text.length) break
        }
        return JsonArray(out).toString()
    }
}

/** Converts PCRE named groups ((?<name_1>..), (?P<name>..), (?P=name), \k<name>) to Java-compatible ones. */
object PcreRegex {
    fun compile(pattern: String, flags: Int): Pair<Pattern, List<String>> {
        val names = ArrayList<String>()
        val sb = StringBuilder()
        var i = 0
        var inClass = false
        while (i < pattern.length) {
            val c = pattern[i]
            if (c == '\\' && i + 1 < pattern.length) {
                if (!inClass && pattern.startsWith("\\k<", i)) {
                    val end = pattern.indexOf('>', i)
                    val idx = names.indexOf(pattern.substring(i + 3, end))
                    sb.append(if (idx >= 0) "\\k<g$idx>" else pattern.substring(i, end + 1))
                    i = end + 1
                    continue
                }
                sb.append(c).append(pattern[i + 1])
                i += 2
                continue
            }
            if (inClass) {
                if (c == ']') inClass = false
                sb.append(c)
                i++
                continue
            }
            if (c == '[') {
                inClass = true
                sb.append(c)
                i++
                if (i < pattern.length && pattern[i] == '^') { sb.append('^'); i++ }
                if (i < pattern.length && pattern[i] == ']') { sb.append("\\]"); i++ }
                continue
            }
            val named = when {
                pattern.startsWith("(?P<", i) -> 4
                pattern.startsWith("(?<", i) && i + 3 < pattern.length && pattern[i + 3] != '=' && pattern[i + 3] != '!' -> 3
                pattern.startsWith("(?'", i) -> 3
                else -> 0
            }
            if (named > 0) {
                val close = if (pattern[i + named - 1] == '\'') '\'' else '>'
                val end = pattern.indexOf(close, i + named)
                names.add(pattern.substring(i + named, end))
                sb.append("(?<g${names.size - 1}>")
                i = end + 1
                continue
            }
            if (pattern.startsWith("(?P=", i)) {
                val end = pattern.indexOf(')', i)
                val idx = names.indexOf(pattern.substring(i + 4, end))
                sb.append("\\k<g$idx>")
                i = end + 1
                continue
            }
            sb.append(c)
            i++
        }
        return Pattern.compile(sb.toString(), flags) to names
    }
}
