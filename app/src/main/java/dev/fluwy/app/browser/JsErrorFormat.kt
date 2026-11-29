package dev.fluwy.app.browser

/**
 * Erros de script do browser_js com linha/coluna e o trecho do código (regras puras, testadas na JVM).
 * O app embrulha o código do agente: [lineOffset] linhas do embrulho vêm antes da 1ª linha do código.
 */
object JsErrorFormat {
    const val STACK_MARK = "\n__STACK__"
    private val POS = Regex("<anonymous>:(\\d+):(\\d+)")

    fun format(raw: String, code: String, lineOffset: Int = 1): String {
        val msg = raw.substringBefore(STACK_MARK)
        val stack = if (STACK_MARK in raw) raw.substringAfter(STACK_MARK) else raw
        val m = POS.find(stack) ?: return msg
        val line = m.groupValues[1].toInt() - lineOffset
        val col = m.groupValues[2].toInt()
        val lines = code.lines()
        if (line < 1 || line > lines.size) return msg
        val from = (line - 2).coerceAtLeast(1)
        val to = (line + 1).coerceAtMost(lines.size)
        val snippet = (from..to).joinToString("\n") { n ->
            val mark = if (n == line) ">" else " "
            "$mark ${n.toString().padStart(3)} | ${lines[n - 1].take(160)}" +
                if (n == line) "\n      | " + " ".repeat((col - 1).coerceIn(0, 160)) + "^" else ""
        }
        return "$msg\nNa linha $line, coluna $col do seu código:\n$snippet"
    }
}
