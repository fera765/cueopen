package dev.fluwy.app.ui.code

/**
 * Realce de sintaxe leve e próprio (sem dependência): devolve trechos tipados para Markdown (com frontmatter YAML),
 * YAML, Python, JavaScript, Shell e JSON. Puro Kotlin, testável na JVM; a cor fica em [CodeVisualTransformation].
 */
object SyntaxHighlighter {
    enum class Lang { MARKDOWN, YAML, PYTHON, JS, SHELL, JSON, PLAIN }
    enum class Kind { KEYWORD, STRING, COMMENT, NUMBER, KEY, HEADING, CODE, PUNCT }
    data class Token(val start: Int, val end: Int, val kind: Kind)

    fun langFor(fileName: String): Lang = when (fileName.substringAfterLast('.', "").lowercase()) {
        "md", "markdown" -> Lang.MARKDOWN
        "yml", "yaml" -> Lang.YAML
        "py" -> Lang.PYTHON
        "js", "mjs", "cjs", "ts" -> Lang.JS
        "sh", "bash" -> Lang.SHELL
        "json" -> Lang.JSON
        else -> Lang.PLAIN
    }

    private val PY = setOf("def", "class", "return", "if", "elif", "else", "for", "while", "in", "not", "and", "or", "import", "from", "as",
        "try", "except", "finally", "with", "raise", "pass", "break", "continue", "lambda", "yield", "None", "True", "False", "is", "global", "async", "await")
    private val JS = setOf("function", "return", "if", "else", "for", "while", "const", "let", "var", "new", "class", "extends", "import", "from",
        "export", "default", "try", "catch", "finally", "throw", "async", "await", "null", "undefined", "true", "false", "this", "typeof", "of", "in", "switch", "case", "break", "continue")
    private val SH = setOf("if", "then", "else", "elif", "fi", "for", "do", "done", "while", "case", "esac", "function", "in", "echo", "exit",
        "return", "export", "local", "set", "cd")
    private val JSON_KW = setOf("true", "false", "null")
    private val YAML_KW = setOf("true", "false", "null", "yes", "no", "~")

    fun tokenize(text: String, lang: Lang): List<Token> = when (lang) {
        Lang.MARKDOWN -> markdown(text)
        Lang.YAML -> yaml(text, 0, text.length)
        Lang.PYTHON -> code(text, PY, hash = true, slash = false, backtick = false, triple = true)
        Lang.JS -> code(text, JS, hash = false, slash = true, backtick = true, triple = false)
        Lang.SHELL -> code(text, SH, hash = true, slash = false, backtick = false, triple = false)
        Lang.JSON -> json(text)
        Lang.PLAIN -> emptyList()
    }

    private fun lineEnd(t: String, from: Int): Int = t.indexOf('\n', from).let { if (it < 0) t.length else it }

    private fun markdown(t: String): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        // Frontmatter YAML no topo.
        if (t.startsWith("---")) {
            val firstEnd = lineEnd(t, 0)
            if (t.substring(0, firstEnd).trim() == "---") {
                out += Token(0, firstEnd, Kind.PUNCT)
                var p = if (firstEnd < t.length) firstEnd + 1 else firstEnd
                while (p < t.length) {
                    val e = lineEnd(t, p)
                    if (t.substring(p, e).trim() == "---") {
                        out += yaml(t, firstEnd + 1, p)
                        out += Token(p, e, Kind.PUNCT)
                        i = if (e < t.length) e + 1 else e
                        break
                    }
                    p = if (e < t.length) e + 1 else t.length
                }
            }
        }
        var inFence = false
        while (i < t.length) {
            val e = lineEnd(t, i)
            val line = t.substring(i, e)
            val trimmed = line.trimStart()
            when {
                trimmed.startsWith("```") -> { out += Token(i, e, Kind.CODE); inFence = !inFence }
                inFence -> out += Token(i, e, Kind.CODE)
                trimmed.startsWith("#") -> out += Token(i, e, Kind.HEADING)
                else -> {
                    var k = line.indexOf('`')
                    while (k >= 0) {
                        val close = line.indexOf('`', k + 1)
                        if (close < 0) break
                        out += Token(i + k, i + close + 1, Kind.CODE)
                        k = line.indexOf('`', close + 1)
                    }
                    if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
                        val off = line.length - trimmed.length
                        out += Token(i + off, i + off + 1, Kind.PUNCT)
                    }
                }
            }
            i = e + 1
        }
        return out.sortedBy { it.start }
    }

    private fun yaml(t: String, from: Int, to: Int): List<Token> {
        val out = ArrayList<Token>()
        var i = from
        while (i < to) {
            val e = minOf(lineEnd(t, i), to)
            var p = i
            while (p < e && (t[p] == ' ' || t[p] == '\t')) p++
            if (p < e && t[p] == '#') { out += Token(p, e, Kind.COMMENT); i = e + 1; continue }
            if (p + 1 < e && t[p] == '-' && t[p + 1] == ' ') { out += Token(p, p + 1, Kind.PUNCT); p += 2 }
            val colon = t.indexOf(':', p).takeIf { it in p until e }
            var vStart = p
            if (colon != null && t.substring(p, colon).let { k -> k.isNotBlank() && k.none { it == ' ' || it == '"' || it == '\'' } }) {
                out += Token(p, colon, Kind.KEY)
                vStart = colon + 1
            }
            while (vStart < e && t[vStart] == ' ') vStart++
            if (vStart < e) {
                val value = t.substring(vStart, e)
                val hash = value.indexOf(" #")
                val vEnd = if (hash >= 0 && value[0] != '"' && value[0] != '\'') vStart + hash else e
                val v = t.substring(vStart, vEnd).trim()
                when {
                    v.startsWith("\"") || v.startsWith("'") -> out += Token(vStart, vEnd, Kind.STRING)
                    v.toDoubleOrNull() != null -> out += Token(vStart, vStart + v.length, Kind.NUMBER)
                    v.lowercase() in YAML_KW -> out += Token(vStart, vStart + v.length, Kind.KEYWORD)
                    v == "|" || v == ">" || v == "|-" || v == ">-" -> out += Token(vStart, vStart + v.length, Kind.PUNCT)
                }
                if (vEnd < e) out += Token(vEnd + 1, e, Kind.COMMENT)
            }
            i = e + 1
        }
        return out
    }

    private fun isIdStart(c: Char) = c.isLetter() || c == '_' || c == '$'
    private fun isId(c: Char) = c.isLetterOrDigit() || c == '_' || c == '$'

    private fun readString(t: String, i: Int, q: Char): Int {
        var j = i + 1
        while (j < t.length) {
            val c = t[j]
            if (c == '\\') { j += 2; continue }
            if (c == q) return j + 1
            if (c == '\n' && q != '`') return j
            j++
        }
        return t.length
    }

    private fun code(t: String, kw: Set<String>, hash: Boolean, slash: Boolean, backtick: Boolean, triple: Boolean): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        while (i < t.length) {
            val c = t[i]
            when {
                hash && c == '#' && (i == 0 || !isId(t[i - 1]) && t[i - 1] != '$') -> { val e = lineEnd(t, i); out += Token(i, e, Kind.COMMENT); i = e }
                slash && c == '/' && i + 1 < t.length && t[i + 1] == '/' -> { val e = lineEnd(t, i); out += Token(i, e, Kind.COMMENT); i = e }
                slash && c == '/' && i + 1 < t.length && t[i + 1] == '*' -> {
                    val e = t.indexOf("*/", i + 2).let { if (it < 0) t.length else it + 2 }; out += Token(i, e, Kind.COMMENT); i = e
                }
                triple && (t.startsWith("\"\"\"", i) || t.startsWith("'''", i)) -> {
                    val q = t.substring(i, i + 3)
                    val e = t.indexOf(q, i + 3).let { if (it < 0) t.length else it + 3 }; out += Token(i, e, Kind.STRING); i = e
                }
                c == '"' || c == '\'' || (backtick && c == '`') -> { val e = readString(t, i, c); out += Token(i, e, Kind.STRING); i = e }
                c.isDigit() && (i == 0 || !isId(t[i - 1])) -> {
                    var e = i + 1
                    while (e < t.length && (t[e].isLetterOrDigit() || t[e] == '.' || t[e] == '_')) e++
                    out += Token(i, e, Kind.NUMBER); i = e
                }
                isIdStart(c) -> {
                    var e = i + 1
                    while (e < t.length && isId(t[e])) e++
                    val word = t.substring(i, e)
                    if (word in kw) out += Token(i, e, Kind.KEYWORD)
                    else if (!slash && hash && !triple && word.startsWith("$")) out += Token(i, e, Kind.KEY)
                    i = e
                }
                else -> i++
            }
        }
        return out
    }

    private fun json(t: String): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        while (i < t.length) {
            val c = t[i]
            when {
                c == '"' -> {
                    val e = readString(t, i, '"')
                    var k = e
                    while (k < t.length && (t[k] == ' ' || t[k] == '\t')) k++
                    out += Token(i, e, if (k < t.length && t[k] == ':') Kind.KEY else Kind.STRING); i = e
                }
                c == '-' || c.isDigit() -> {
                    var e = i + 1
                    while (e < t.length && (t[e].isDigit() || t[e] in ".eE+-")) e++
                    if (e > i + 1 || c.isDigit()) out += Token(i, e, Kind.NUMBER); i = e
                }
                c.isLetter() -> {
                    var e = i + 1
                    while (e < t.length && t[e].isLetter()) e++
                    if (t.substring(i, e) in JSON_KW) out += Token(i, e, Kind.KEYWORD); i = e
                }
                else -> i++
            }
        }
        return out
    }
}
