package io.github.theelevatedone.boorugrabber.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import io.github.theelevatedone.boorugrabber.js.JsEngine
import kotlinx.serialization.json.JsonNull

// ---- AST --------------------------------------------------------------------------------------

sealed class FilenameNode {
    class Root(val exprs: MutableList<FilenameNode> = ArrayList()) : FilenameNode()
    class Text(var text: String) : FilenameNode()
    class Variable(val name: String, val opts: Map<String, String>) : FilenameNode()
    class JavaScript(val script: String) : FilenameNode()
    class Conditional(var condition: Condition? = null, var ifTrue: FilenameNode? = null, var ifFalse: FilenameNode? = null) : FilenameNode()

    sealed class Condition : FilenameNode()
    class Op(val and: Boolean, val left: Condition, val right: Condition) : Condition()
    class Invert(val node: Condition) : Condition()
    class Ignore(val node: Condition) : Condition()
    class TagCond(text: String) : Condition() {
        val tag = Tag(text)
        val filter = buildFilter(tag.text)
    }
    class TokenCond(val name: String, val opts: Map<String, String>) : Condition()
    class JsCond(val script: String) : Condition()
}

private class ParseError(msg: String) : Exception(msg)

class FilenameParser(private val str: String) {
    private var index = 0
    private var parenDepth = 0
    var error = ""
        private set

    private fun finished() = index >= str.length
    private fun peek(): Char = if (index < str.length) str[index] else '\u0000'

    private fun skipSpaces() {
        while (!finished() && peek().isWhitespace()) index++
    }

    private fun isEscape(i: Int): Boolean {
        val c = str[i]
        return c == '^' || ((c == '<' || c == '>') && i + 1 < str.length && c == str[i + 1])
    }

    private fun indexOf(chars: String, max: Int = -1): Int {
        var escapeNext = false
        val limit = if (max < 0) str.length else minOf(max, str.length)
        for (i in index until limit) {
            val c = str[i]
            val esc = isEscape(i)
            if (esc && !escapeNext) escapeNext = true
            else if (c in chars && !escapeNext) return i
            if (!esc && escapeNext) escapeNext = false
        }
        return -1
    }

    private fun readUntil(chars: String, allowEnd: Boolean = false): String {
        val ret = StringBuilder()
        var escapeNext = false
        while (!finished()) {
            val c = str[index]
            val esc = isEscape(index)
            if (esc && !escapeNext) {
                escapeNext = true
            } else {
                if (c in chars && !escapeNext) return ret.toString()
                ret.append(c)
            }
            if (!esc && escapeNext) escapeNext = false
            index++
        }
        if (!allowEnd) throw ParseError("Unexpected EOF")
        return ret.toString()
    }

    fun parseRoot(): FilenameNode.Root? = try {
        val root = FilenameNode.Root()
        while (!finished()) root.exprs.add(parseExpr())
        root
    } catch (e: Exception) {
        error = e.message ?: "error"
        null
    }

    fun parseCondition(): FilenameNode.Condition? = try {
        parseConditionNode()
    } catch (e: Exception) {
        error = e.message ?: "error"
        null
    }

    private fun parseExprs(chars: String): FilenameNode {
        val root = FilenameNode.Root()
        while (!finished() && peek() !in chars) root.exprs.add(parseExpr(chars))
        return root.exprs.singleOrNull() ?: root
    }

    private fun parseExpr(addChars: String = ""): FilenameNode {
        if (str.startsWith("javascript:", index)) {
            index += 11
            val script = str.substring(index)
            index = str.length
            return FilenameNode.JavaScript(script)
        }
        val txt = readUntil("<%$addChars", true)
        if (txt.isEmpty()) {
            val p = peek()
            if (p == '<' && (index + 1 >= str.length || str[index + 1] != '<')) return parseConditional()
            if (p == '%') return parseVariable()
        }
        return FilenameNode.Text(txt)
    }

    fun parseVariable(): FilenameNode.Variable {
        index++ // %
        val name = readUntil(":%")
        val opts = LinkedHashMap<String, String>()
        while (peek() != '%') {
            index++ // : or ,
            val opt = readUntil("=,%")
            var v = ""
            if (peek() == '=') {
                index++
                v = readUntil(",%")
            }
            opts[opt] = v
        }
        index++
        return FilenameNode.Variable(name, opts)
    }

    private fun cloneCondition(c: FilenameNode.Condition): FilenameNode.Condition = when (c) {
        is FilenameNode.TagCond -> FilenameNode.TagCond(c.tag.text)
        is FilenameNode.TokenCond -> FilenameNode.TokenCond(c.name, c.opts)
        is FilenameNode.Invert -> FilenameNode.Invert(cloneCondition(c.node))
        is FilenameNode.Ignore -> FilenameNode.Ignore(cloneCondition(c.node))
        is FilenameNode.JsCond -> FilenameNode.JsCond(c.script)
        is FilenameNode.Op -> FilenameNode.Op(c.and, cloneCondition(c.left), cloneCondition(c.right))
    }

    private fun parseConditional(): FilenameNode.Conditional {
        index++ // <
        val node = FilenameNode.Conditional()
        val endIndex = indexOf(">")
        val sepIndex = indexOf("?", endIndex)
        if (sepIndex < 0) {
            val root = FilenameNode.Root()
            val conds = ArrayList<FilenameNode.Condition>()
            val stop = ">-!\"%"
            val stopCond = "\"%"
            while (peek() != '>') {
                if (finished()) throw ParseError("Unexpected EOF")
                val notStop = peek() !in stop
                if (notStop) root.exprs.add(parseExpr(stop))
                if ((peek() == '-' || peek() == '!') && index + 1 < str.length && (str[index + 1] !in stopCond || str[index + 1] == '>')) {
                    val xpr = parseExpr(">\"%")
                    val last = if (notStop) root.exprs.lastOrNull() as? FilenameNode.Text else null
                    if (xpr is FilenameNode.Text && last != null) last.text += xpr.text else root.exprs.add(xpr)
                }
                if (peek() != '>') {
                    val cond = parseSingleCondition(true)
                    conds.add(cloneCondition(cond))
                    root.exprs.add(cond)
                }
            }
            if (conds.isEmpty()) throw ParseError("No condition found in conditional")
            var condition = conds[0]
            for (i in 1 until conds.size) condition = FilenameNode.Op(true, condition, conds[i])
            node.condition = condition
            node.ifTrue = root.exprs.singleOrNull() ?: root
        } else {
            node.condition = parseConditionNode()
            if (finished() || peek() != '?') throw ParseError("Expected '?' after condition")
            index++
            node.ifTrue = parseExprs(":>")
            if (peek() == ':') {
                index++
                node.ifFalse = parseExprs(">")
            }
            if (finished() || peek() != '>') throw ParseError("Expected '>' at the end of conditional")
        }
        index++
        return node
    }

    private fun parseConditionNode(): FilenameNode.Condition {
        if (str.startsWith("javascript:", index)) {
            index += 11
            val script = str.substring(index)
            index = str.length
            return FilenameNode.JsCond(script)
        }
        skipSpaces()
        val ops = ArrayList<Char>()
        val terms = ArrayList<FilenameNode.Condition>()
        fun reduce() {
            val right = terms.removeAt(terms.size - 1)
            val left = terms.removeAt(terms.size - 1)
            val op = ops.removeAt(ops.size - 1)
            terms.add(FilenameNode.Op(op == '&', left, right))
        }
        terms.add(parseSingleCondition())
        while (!finished()) {
            skipSpaces()
            val p = peek()
            val c = if (p == '"' || p == '%') '&' else p
            if (c != '&' && c != '|') break
            val prec = if (c == '&') 2 else 1
            while (ops.isNotEmpty()) {
                val stackPrec = if (ops.last() == '&') 2 else 1
                if (prec > stackPrec) break
                reduce()
            }
            ops.add(c)
            if (p == c) {
                index++
                skipSpaces()
            }
            terms.add(parseSingleCondition())
        }
        while (ops.isNotEmpty()) reduce()
        skipSpaces()
        return terms.last()
    }

    private fun parseSingleCondition(legacy: Boolean = false): FilenameNode.Condition {
        val c = peek()
        if (c == '(') {
            index++
            parenDepth++
            val ret = parseConditionNode()
            if (finished() || peek() != ')') throw ParseError("Expected ')' after condition in parenthesis")
            index++
            parenDepth--
            return ret
        }
        if (legacy && c == '-') {
            index++
            return FilenameNode.Ignore(parseSingleCondition(true))
        }
        if (c == '!' || c == '-') {
            index++
            return FilenameNode.Invert(parseSingleCondition())
        }
        if (c == '%') {
            val v = parseVariable()
            return FilenameNode.TokenCond(v.name, v.opts)
        }
        if (c == '"') {
            index++
            val tag = readUntil("\"")
            index++
            return FilenameNode.TagCond(tag)
        }
        if (!legacy) {
            val tag = if (parenDepth == 0) readUntil(" &|?", true) else readUntil(" &|?)", true)
            return FilenameNode.TagCond(tag)
        }
        throw ParseError("Expected '!', '%' or '\"' for condition")
    }
}

// ---- JavaScript variables -------------------------------------------------------------------------

fun cleanTokenValue(input: String, replaceBlanks: Boolean): String {
    var res = input
    for (c in listOf("\\", "%", "/", ":", "|", "*", "?", "\"", "<", ">")) res = res.replace(c, "_")
    repeat(3) { res = res.replace("__", "_") }
    res = res.trim()
    if (!replaceBlanks) res = res.replace("_", " ")
    return res
}

private fun separatorFor(settings: Settings?, key: String): String {
    val main = settings?.get("Save/separator", " ") ?: " "
    val sep = settings?.get("Save/${key}_sep", main) ?: main
    return sep.replace("\\n", "\n").replace("\\r", "\r")
}

fun javaScriptVariables(tokens: TokenMap, settings: Settings?): JsonObject {
    val replaceBlanks = settings?.getBool("Save/replaceblanks", false) ?: false
    val out = LinkedHashMap<String, JsonElement>()
    for ((name, token) in tokens) {
        when (val v = token.value) {
            is Var.ListV, is Var.Str -> {
                var res: String
                if (v is Var.ListV) {
                    if (name != "all" && name != "tags") out[name + "s"] = JsonArray(v.v.map { JsonPrimitive(it) })
                    res = v.v.joinToString(separatorFor(settings, name))
                } else res = v.toString()
                if (name != "allo") res = cleanTokenValue(res, replaceBlanks)
                out[name] = JsonPrimitive(res)
            }
            is Var.MapV -> out[name] = javaScriptVariables(v.v, settings)
            is Var.IntV -> out[name] = JsonPrimitive(v.v)
            is Var.DoubleV -> out[name] = JsonPrimitive(v.v)
            is Var.Bool -> out[name] = JsonPrimitive(v.v)
            is Var.Date -> out[name] = JsonObject(mapOf("__date" to JsonPrimitive(v.v.toInstant().toEpochMilli())))
            is Var.Tags -> out[name] = JsonArray(v.v.map { JsonPrimitive(it.text) })
            is Var.Json -> out[name] = v.v
            Var.Null -> {}
        }
    }
    return JsonObject(out)
}

// ---- execution -----------------------------------------------------------------------------------

class FilenameExecutionVisitor(private val tokens: TokenMap, private val settings: Settings?) {
    var keepInvalid = false
    private val result = StringBuilder()

    fun run(node: FilenameNode): String {
        result.setLength(0)
        visit(node)
        return result.toString()
    }

    private fun visit(n: FilenameNode) {
        when (n) {
            is FilenameNode.Root -> n.exprs.forEach { visit(it) }
            is FilenameNode.Text -> result.append(n.text)
            is FilenameNode.Variable -> visitVariable(n.name, n.opts)
            is FilenameNode.JavaScript -> {
                val r = JsEngine.evalWith(javaScriptVariables(tokens, settings), n.script)
                if (r.error != null) AppLog.log("Error in JavaScript filename evaluation: ${r.error}", AppLog.Level.Error)
                else result.append(r.value.str ?: "")
            }
            is FilenameNode.Conditional -> {
                val valid = n.condition?.let { FilenameConditionVisitor(tokens, settings).run(it) } ?: false
                if (valid) n.ifTrue?.let { visit(it) } else n.ifFalse?.let { visit(it) }
            }
            is FilenameNode.TagCond -> result.append(cleanVariable(n.tag.text, emptyMap()))
            is FilenameNode.TokenCond -> visitVariable(n.name, n.opts)
            is FilenameNode.Op -> { visit(n.left); visit(n.right) }
            is FilenameNode.Invert -> visit(n.node)
            is FilenameNode.Ignore -> {}
            is FilenameNode.JsCond -> {}
        }
    }

    private fun optionsToString(opts: Map<String, String>) = opts.entries.joinToString(",") { if (it.value.isEmpty()) it.key else "${it.key}=${it.value}" }

    private fun visitVariable(fullName: String, opts: Map<String, String>) {
        val parts = fullName.split('.').toMutableList()
        var name = parts.removeAt(0)
        var context: TokenMap = tokens
        var found = true
        while (found && parts.isNotEmpty()) {
            val t = context[name]
            if (t != null) {
                val v = t.value
                if (v is Var.MapV) {
                    context = v.v
                    name = parts.removeAt(0)
                    continue
                }
                break
            }
            found = false
        }
        val token = context[name]
        if (!found || token == null) {
            if (keepInvalid || name == "path" || name == "num") {
                val o = optionsToString(opts)
                result.append("%").append(fullName).append(if (o.isEmpty()) "" else ":$o").append("%")
            }
            return
        }
        val v = token.value
        var res: String
        var clean = false
        if (v is Var.ListV || v is Var.Tags) {
            res = listToString(name, v.toList(), opts)
            clean = true
        } else res = variableToString(name, v, opts)
        opts["maxlength"]?.let { ml -> res = res.take(maxOf(0, ml.toIntOrZero())) }
        if ("htmlescape" in opts) res = org.jsoup.nodes.Entities.escape(res)
        val raw = name == "allo" || name.startsWith("url_") || name == "filename" || name == "directory" || name == "old_filename" || name == "old_directory"
        if (!raw && !clean) res = cleanVariable(res, opts)
        result.append(res)
    }

    fun variableToString(name: String, v: Var, opts: Map<String, String>): String {
        val length = opts["length"]
        when (v) {
            is Var.Date -> {
                var d = v.v
                val tz = opts["timezone"]
                if (!tz.isNullOrEmpty() && tz != "server") {
                    d = if (tz == "local") d.withZoneSameInstant(java.time.ZoneId.systemDefault()) else try {
                        d.withZoneSameInstant(java.time.ZoneId.of(tz))
                    } catch (e: Exception) {
                        AppLog.log("Unknown timezone '$tz'", AppLog.Level.Error); d
                    }
                }
                return Dates.format(d, opts["format"] ?: "MM-dd-yyyy HH.mm")
            }
            is Var.IntV, is Var.Bool -> {
                val n = v.toLong()
                var s = n.toString()
                if (length != null) {
                    val w = maxOf(0, length.toIntOrZero())
                    val neg = n < 0
                    var digits = if (neg) s.substring(1) else s
                    if (digits.length + (if (neg) 1 else 0) < w) digits = "0".repeat(w - digits.length - (if (neg) 1 else 0)) + digits
                    s = (if (neg) "-" else "") + digits
                }
                return s
            }
            is Var.DoubleV -> {
                val precision = opts["precision"]?.toIntOrNull() ?: 6
                var s = java.math.BigDecimal(v.v).setScale(precision, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
                if (length != null) s = s.padStart(maxOf(0, length.toIntOrZero()), '0')
                return s
            }
            is Var.ListV, is Var.Tags -> return listToString(name, v.toList(), opts)
            else -> {}
        }
        var s = v.toString()
        if (name == "score" && length != null) {
            val dot = s.indexOf('.')
            s = s.padStart(maxOf(0, length.toIntOrZero()) + (if (dot >= 0) s.length - dot else 0), '0')
        }
        return s
    }

    private fun listToString(name: String, input: List<String>, opts: Map<String, String>): String {
        var v = input
        if ("count" in opts) return variableToString(name, Var.IntV(v.size.toLong()), opts)
        val ignoreNs = opts.containsKey("ignorenamespace")
        val includeNs = opts.containsKey("includenamespace")
        if (ignoreNs || includeNs) {
            var namespaces = tokens.value("all_namespaces").toList()
            fun nsAt(i: Int) = if (name == "all") namespaces.getOrElse(i) { "" } else name
            if (ignoreNs) {
                val ignored = splitSkipEmpty(opts["ignorenamespace"]!!)
                val filtered = ArrayList<String>()
                val filteredNs = ArrayList<String>()
                for (i in v.indices) {
                    val ns = nsAt(i)
                    if (ns !in ignored) {
                        filtered.add(v[i]); filteredNs.add(ns)
                    }
                }
                v = filtered
                namespaces = filteredNs
            }
            if (includeNs) {
                val excluded = opts["excludenamespace"]?.let { splitSkipEmpty(it) } ?: emptyList()
                v = v.mapIndexed { i, t ->
                    val ns = if (name == "all") namespaces.getOrElse(i) { "" } else name
                    (if (ns !in excluded && ns.isNotEmpty()) "$ns:" else "") + t
                }
            }
        }
        if ("sort" in opts) v = v.sorted()
        val c = opts["case"]
        if (c == "lower" || c == "upper_first" || c == "upper" || c == "caps") {
            val fmt = TagNameFormat(c, "_")
            v = v.map { fmt.formatted(it.split('_')) }
        }
        if (!name.startsWith("source")) v = v.map { cleanVariable(it, opts) }
        val sep = opts["separator"]?.replace("\\n", "\n")?.replace("\\r", "\r") ?: separatorFor(settings, name)
        return v.joinToString(sep)
    }

    private fun cleanVariable(input: String, opts: Map<String, String>): String {
        var v = input
        val raw = "raw" in opts
        if ("unsafe" !in opts && !raw) {
            for (c in listOf("\\", "%", "/", ":", "|", "*", "?", "\"", "<", ">")) v = v.replace(c, "_")
            repeat(3) { v = v.replace("__", "_") }
            v = v.trim()
        }
        val replaceBlanks = settings?.getBool("Save/replaceblanks", false) ?: false
        if (!raw && "underscores" !in opts && (!replaceBlanks || "spaces" in opts)) v = v.replace("_", " ")
        return v
    }
}

class FilenameConditionVisitor(private val tokens: TokenMap, private val settings: Settings?) {
    private val tags = tokens.value("allos").toList()

    fun run(node: FilenameNode.Condition): Boolean = eval(node)

    private fun eval(n: FilenameNode.Condition): Boolean = when (n) {
        is FilenameNode.Invert -> !eval(n.node)
        is FilenameNode.Ignore -> eval(n.node)
        is FilenameNode.Op -> if (n.and) eval(n.left) && eval(n.right) else eval(n.left) || eval(n.right)
        is FilenameNode.TagCond -> n.tag.text in tags || (n.filter != null && n.filter.match(tokens).isEmpty())
        is FilenameNode.TokenCond -> {
            val parts = n.name.split('.')
            var context: TokenMap? = tokens
            for (i in 0 until parts.size - 1) {
                val v = context?.get(parts[i])?.value
                context = (v as? Var.MapV)?.v
            }
            val t = context?.get(parts.last())
            t != null && !t.value.isEmpty()
        }
        is FilenameNode.JsCond -> {
            val r = JsEngine.evalWith(javaScriptVariables(tokens, settings), n.script)
            if (r.error != null) {
                AppLog.log("Error in JavaScript condition evaluation: ${r.error}", AppLog.Level.Error)
                true
            } else r.value.bool
        }
    }
}

fun executeVariableExpression(variable: String, tokens: TokenMap): String = try {
    val v = FilenameParser(variable).parseVariable()
    FilenameExecutionVisitor(tokens, null).run(v)
} catch (e: Exception) {
    ""
}

// ---- Filename -------------------------------------------------------------------------------------

class ConditionalFilename(val condition: String, val filename: String, val path: String) {
    private val ast = if (condition.isEmpty()) null else FilenameParser(condition).let { p ->
        val a = p.parseCondition()
        if (p.error.isNotEmpty()) {
            AppLog.log("Error parsing condition '$condition': ${p.error}", AppLog.Level.Error)
            null
        } else a
    }

    fun matches(tokens: TokenMap, settings: Settings?) = ast?.let { FilenameConditionVisitor(tokens, settings).run(it) } ?: false
}

fun getCustoms(settings: Settings?): Map<String, List<String>> {
    if (settings == null) return emptyMap()
    return settings.childKeys("Save/Customs").associateWith { k -> settings.get("Save/Customs/$k").split(' ', '\n').filter { it.isNotEmpty() } }
}

fun getConditionalFilenames(settings: Settings?): List<ConditionalFilename> {
    if (settings == null) return emptyList()
    val count = settings.childKeys("Filenames").size / 3
    return (0 until count).mapNotNull { i ->
        val k = "Filenames/$i"
        if (settings.contains("${k}_cond")) ConditionalFilename(settings.get("${k}_cond"), settings.get("${k}_fn"), settings.get("${k}_dir")) else null
    }
}

class Filename(val format: String) {
    private class Parsed(val ast: FilenameNode.Root?, val error: String, val tokens: Set<String>)

    private val parsed: Parsed = synchronized(cache) {
        cache.getOrPut(format) {
            val p = FilenameParser(format)
            val ast = p.parseRoot()
            val names = HashSet<String>()
            fun collect(n: FilenameNode?) {
                when (n) {
                    is FilenameNode.Root -> n.exprs.forEach { collect(it) }
                    is FilenameNode.Variable -> names.add(n.name)
                    is FilenameNode.TokenCond -> names.add(n.name)
                    is FilenameNode.Conditional -> { collect(n.condition); collect(n.ifTrue); collect(n.ifFalse) }
                    is FilenameNode.Op -> { collect(n.left); collect(n.right) }
                    is FilenameNode.Invert -> collect(n.node)
                    is FilenameNode.Ignore -> collect(n.node)
                    else -> {}
                }
            }
            collect(ast)
            if (cache.size > 500) cache.clear()
            Parsed(ast, p.error, names)
        }
    }

    val tokens: Set<String> get() = parsed.tokens
    val parseError: String get() = parsed.error

    private fun getReplace(key: String, token: Token, settings: Settings?): List<Token> {
        var value = token.value.toList()
        if (token.whatToDoDefault.isEmpty() || settings == null) return listOf(token.with(Var.ListV(value)))
        fun s(k: String, def: String) = settings.get("Save/$key$k", def)
        if (s("_sort", "original") == "name") value = value.sorted()
        if (value.isEmpty()) return listOf(Token(Var.Str(s("_empty", token.emptyDefault))))
        if (value.size > (s("_multiple_limit", "1").toIntOrNull() ?: 1)) {
            return when (s("_multiple", token.whatToDoDefault)) {
                "keepAll" -> listOf(Token(Var.ListV(value)))
                "multiple" -> value.map { Token(Var.Str(it)) }
                "keepN" -> {
                    val n = maxOf(1, s("_multiple_keepN", "1").toIntOrNull() ?: 1)
                    listOf(Token(Var.ListV(value.take(n))))
                }
                "keepNThenAdd" -> {
                    val keepN = s("_multiple_keepNThenAdd_keep", "1").toIntOrNull() ?: 1
                    val thenAdd = s("_multiple_keepNThenAdd_add", " (+ %count%)")
                        .replace("%total%", value.size.toString()).replace("%count%", (value.size - keepN).toString())
                    val kept = value.take(maxOf(1, keepN))
                    if (value.size > keepN) listOf(Token(Var.Str(kept.joinToString(s("_sep", settings.get("Save/separator", " "))) + thenAdd)))
                    else listOf(Token(Var.ListV(kept)))
                }
                else -> listOf(Token(Var.Str(s("_value", token.multipleDefault))))
            }
        }
        return listOf(Token(Var.ListV(value)))
    }

    private fun expandTokens(tokens: TokenMap, settings: Settings?): List<Map<String, Token>> {
        val ret = arrayListOf(HashMap(tokens))
        val isJs = format.startsWith("javascript:")
        for ((key, token) in tokens) {
            val used = if (isJs) format.contains(key) else key in parsed.tokens
            if (!used) continue
            if (token.value !is Var.ListV) continue
            val reps = getReplace(key, token, settings)
            val cnt = ret.size
            for (i in 0 until cnt) {
                ret[i][key] = reps[0]
                for (j in 1 until reps.size) {
                    val copy = HashMap(ret[i])
                    copy[key] = reps[j]
                    ret.add(copy)
                }
            }
        }
        return ret
    }

    /**
     * Relative paths (from the save root) for these tokens. [listDir] lists the file names of a relative folder,
     * for %num%.
     */
    fun path(
        input: TokenMap, settings: Settings?, folderIn: String = "", counter: Int = 0, conditional: Boolean = true,
        listDir: ((String) -> List<String>)? = null,
    ): List<String> {
        val ast = parsed.ast ?: return emptyList()
        var folder = folderIn
        val tokens = HashMap(input)
        tokens["count"] = Token(Var.IntV(counter.toLong()))
        tokens["current_date"] = Token(Var.Date(java.time.ZonedDateTime.now()))
        if (conditional) {
            var override: Filename? = null
            for (fn in getConditionalFilenames(settings)) {
                if (fn.matches(tokens, settings)) {
                    if (fn.path.isNotEmpty()) folder = fn.path
                    if (fn.filename.isNotEmpty()) override = Filename(fn.filename)
                }
            }
            if (override != null) return override.path(tokens, settings, folder, counter, false, listDir)
        }
        if (format.isEmpty()) return emptyList()
        val fns = ArrayList<String>()
        for (replaces in expandTokens(tokens, settings)) {
            val visitor = FilenameExecutionVisitor(replaces, settings)
            var out = visitor.run(ast)
            if (out.isEmpty()) continue
            val numMatch = Regex("%num(?::[^%]*)?%").find(out)
            if (numMatch != null) {
                val hasNum = numMatch.value
                val opts = try {
                    FilenameParser(hasNum).parseVariable().opts
                } catch (e: Exception) {
                    emptyMap()
                }
                val noExt = "noext" in opts
                val mid = out.lastIndexOf('/')
                val dir = listOf(folder, if (mid >= 0) out.substring(0, mid) else "").filter { it.isNotEmpty() }.joinToString("/")
                val right = if (mid >= 0) out.substring(mid + 1) else out
                val pos = right.indexOf(hasNum)
                val prefix = right.substring(0, pos)
                val suffix = right.substring(pos + hasNum.length)
                val ext = replaces.value("ext").toString()
                var suffixRx = Regex.escape(suffix)
                if (noExt && ext.isNotEmpty() && suffix.endsWith(".$ext")) suffixRx = Regex.escape(suffix.dropLast(ext.length + 1)) + "\\.[^.]+"
                val rx = Regex("^" + Regex.escape(prefix) + "(\\d+)" + suffixRx + "$")
                var num = 1L
                for (f in listDir?.invoke(dir) ?: emptyList()) {
                    if (f.endsWith(".tmp")) continue
                    rx.find(f)?.let { num = maxOf(num, it.groupValues[1].toLong() + 1) }
                }
                out = out.replaceRange(numMatch.range, visitor.variableToString("num", Var.IntV(num), opts))
            }
            fns.add(out)
        }
        val limit = settings?.getInt("Save/limit", 0)?.toInt() ?: 0
        return fns.map { raw ->
            var fn = raw.trim().replace(Regex(" */ *"), "/")
            fn = removeInnerExtensions(fn)
            fn = fixFilename(fn, limit)
            if (folder.isNotEmpty()) fn = "$folder/$fn"
            fn.replace(Regex("(.)/{2,}"), "$1/").trim('/')
        }
    }

    fun isValid(settings: Settings?): Pair<Boolean, String> {
        if (format.isEmpty()) return false to "Filename must not be empty!"
        if (format.startsWith("javascript:")) return true to "JavaScript expressions can't be validated."
        if (parsed.error.isNotEmpty()) return false to "Can't compile your filename: ${parsed.error}"
        val toks = parsed.tokens
        if (!format.endsWith(".%ext%")) return false to "Your filename doesn't end with an extension (%ext%), you may not be able to open saved files."
        if ("md5" !in toks && "id" !in toks && "num" !in toks)
            return false to "Your filename is not unique to each image, an image may overwrite a previous one. Use %md5% to avoid this."
        if ("md5" !in toks && "website" !in toks && "websitename" !in toks && "count" !in toks && "id" in toks)
            return true to "%id% is only unique for a given site, the same ID can identify different images on different sites."
        return true to "Valid filename!"
    }

    fun needTemporaryFile(tokens: TokenMap): Boolean {
        if (format.startsWith("javascript:")) return false
        fun missing(name: String, numeric: Boolean): Boolean {
            if (name !in parsed.tokens) return false
            val t = tokens[name] ?: return true
            return if (numeric) t.value.toLong() <= 0 else t.value.toString().isEmpty()
        }
        return missing("md5", false) || missing("filesize", true) || missing("width", true) || missing("height", true)
    }

    /** 0: no tags needed, 1: typed tags would help, 2: the details page must be loaded */
    fun needExactTags(forcedTokens: List<String>, customTokens: Collection<String>): Int {
        if (format.startsWith("javascript:")) return 2
        if ("*" in forcedTokens) return 2
        val toks = parsed.tokens
        if ("filename" in toks && "filename" in forcedTokens) return 2
        if ("date" in toks && "date" in forcedTokens) return 2
        val typed = listOf("artist", "contributor", "copyright", "character", "model", "photo_set", "species", "lore", "meta", "general")
        if ("tags" in forcedTokens) {
            if ((typed + listOf("tags", "all", "allo")).any { it in toks }) return 2
            if (customTokens.any { it in toks }) return 2
        }
        if (typed.any { it in toks }) return 1
        if ("includenamespace" in format) return 1
        return 0
    }

    companion object {
        private val cache = HashMap<String, Parsed>()

        private fun removeInnerExtensions(name: String): String {
            val slash = name.lastIndexOf('/')
            val dir = if (slash >= 0) name.substring(0, slash + 1) else ""
            var file = name.substring(slash + 1)
            val dot = file.lastIndexOf('.')
            if (dot <= 0) return name
            val ext = file.substring(dot)
            val base = file.substring(0, dot)
            val stripped = stripFileExtensions(base)
            file = (if (stripped.isEmpty()) base else stripped) + ext
            return dir + file
        }

        private fun truncateBytes(s: String, max: Int): String {
            if (s.toByteArray().size <= max) return s
            var r = s
            while (r.isNotEmpty() && r.toByteArray().size > max) r = r.dropLast(1)
            return r
        }

        /** Each path component at most 255 bytes, the file name at most maxLength bytes; no characters Android refuses */
        fun fixFilename(fn: String, maxLength: Int): String {
            val max = if (maxLength <= 0) 255 else maxLength
            val parts = fn.split('/').map { p ->
                p.map { c -> if (c < ' ' || c in "<>:\"|?*\\") '_' else c }.joinToString("").trim().trimEnd('.')
            }.filter { it.isNotEmpty() && it != "." && it != ".." }.toMutableList()
            if (parts.isEmpty()) return ""
            var file = parts.removeAt(parts.size - 1)
            val dot = file.lastIndexOf('.')
            var ext = ""
            if (dot > 0) {
                ext = file.substring(dot + 1)
                file = file.substring(0, dot)
            }
            val extLen = if (ext.isEmpty()) 0 else ext.length + 1
            file = truncateBytes(file, maxOf(1, max - extLen))
            val dirs = parts.map { truncateBytes(it, 255) }
            return (dirs + (file + if (ext.isEmpty()) "" else ".$ext")).joinToString("/")
        }
    }
}
