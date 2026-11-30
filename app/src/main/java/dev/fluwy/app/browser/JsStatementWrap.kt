package dev.fluwy.app.browser

/**
 * browser_js com instruções soltas ("const s = …; s.length"): embrulha numa função própria (sem vazar const/let
 * para o escopo global — rodar duas vezes dava "already declared" e virava "sem valor") e devolve a ÚLTIMA expressão
 * automaticamente, como o console do DevTools. Com `await`, a função é async (o host já espera a Promise).
 */
object JsStatementWrap {
    private val NOT_EXPR = Regex("^(const|let|var|if|for|while|do|switch|function|class|return|throw|try|import|export|async\\s+function)\\b|^\\}")

    /** Índice onde começa a última instrução de nível superior (após ; ou quebra de linha fora de strings/blocos). */
    fun lastStatementStart(code: String): Int {
        var depth = 0; var i = 0; var last = 0
        var quote: Char? = null
        while (i < code.length) {
            val c = code[i]
            if (quote != null) {
                if (c == '\\') { i += 2; continue }
                if (c == quote) quote = null
            } else when {
                c == '/' && code.getOrNull(i + 1) == '/' -> { val e = code.indexOf('\n', i); if (e < 0) return last; i = e; continue }
                c == '/' && code.getOrNull(i + 1) == '*' -> { val e = code.indexOf("*/", i + 2); if (e < 0) return last; i = e + 2; continue }
                c == '"' || c == '\'' || c == '`' -> quote = c
                c == '(' || c == '[' || c == '{' -> depth++
                c == ')' || c == ']' || c == '}' -> { depth--; if (depth == 0 && c == '}') last = i + 1 }
                (c == ';' || c == '\n') && depth == 0 -> last = i + 1
            }
            i++
        }
        return last
    }

    /** Expressão JS equivalente ao código (IIFE) ou null se não há o que embrulhar. */
    fun wrap(code: String): String? {
        val trimmed = code.trim().trimEnd(';').trimEnd()
        if (trimmed.isEmpty()) return null
        val cut = lastStatementStart(trimmed)
        val head = trimmed.substring(0, cut)
        val tail = trimmed.substring(cut).trim()
        val async = Regex("\\bawait\\b").containsMatchIn(trimmed)
        val body = if (tail.isEmpty() || NOT_EXPR.containsMatchIn(tail)) trimmed else "$head\nreturn ($tail);"
        return "(${if (async) "async " else ""}function(){\n$body\n})()"
    }
}
