package dev.fluwy.app.vault

/**
 * Leitura de arquivos `.env` (Kotlin puro, testável). Aceita `export`, comentários, aspas simples/duplas,
 * escapes `\n` em aspas duplas e comentário no fim da linha sem aspas. Linhas inválidas viram [Parsed.skipped].
 */
object EnvRules {
    data class Entry(val key: String, val value: String)
    data class Parsed(val entries: List<Entry>, val skipped: List<Int>)

    private val KEY = Regex("^[A-Za-z_][A-Za-z0-9_.-]*$")

    fun parse(text: String): Parsed {
        val out = LinkedHashMap<String, String>()
        val skipped = mutableListOf<Int>()
        val lines = text.replace("\r\n", "\n").split('\n')
        var i = 0
        while (i < lines.size) {
            val lineNo = i + 1
            var line = lines[i].trim(); i++
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line.startsWith("export ")) line = line.removePrefix("export ").trim()
            val eq = line.indexOf('=')
            if (eq <= 0) { skipped += lineNo; continue }
            val key = line.substring(0, eq).trim()
            if (!KEY.matches(key)) { skipped += lineNo; continue }
            var raw = line.substring(eq + 1).trim()
            val value: String
            if (raw.startsWith("\"") || raw.startsWith("'")) {
                val q = raw[0]
                // valor entre aspas pode ocupar várias linhas
                val sb = StringBuilder(raw.substring(1))
                var end = closing(sb, q)
                while (end < 0 && i < lines.size) { sb.append('\n').append(lines[i]); i++; end = closing(sb, q) }
                if (end < 0) { skipped += lineNo; continue }
                val inner = sb.substring(0, end)
                value = if (q == '"') inner.replace("\\n", "\n").replace("\\t", "\t").replace("\\\"", "\"").replace("\\\\", "\\") else inner
            } else {
                val hash = raw.indexOf(" #")
                if (hash >= 0) raw = raw.substring(0, hash)
                value = raw.trim()
            }
            out[key] = value
        }
        return Parsed(out.map { Entry(it.key, it.value) }, skipped)
    }

    private fun closing(sb: CharSequence, q: Char): Int {
        var j = 0
        while (j < sb.length) {
            if (sb[j] == '\\' && q == '"') { j += 2; continue }
            if (sb[j] == q) return j
            j++
        }
        return -1
    }

    /** Nome usado pelo agente no marcador `{{secret:nome}}` (minúsculo, até 32 chars). Null se não couber. */
    fun secretName(key: String): String? {
        val n = key.lowercase().replace(Regex("[^a-z0-9_]"), "_").trimStart('_', '0', '1', '2', '3', '4', '5', '6', '7', '8', '9')
        return n.takeIf { it.isNotEmpty() && it.length <= 32 }
    }

    /** Valor mascarado para a UI: nunca mostra mais que 4 caracteres do fim. */
    fun mask(v: String): String = when {
        v.isEmpty() -> "(vazio)"
        v.length <= 6 -> "••••••"
        else -> "••••••" + v.takeLast(4)
    }

    /** Volta para texto .env (exportar). */
    fun render(entries: List<Entry>): String = entries.joinToString("\n") { e ->
        val needsQuote = e.value.any { it == ' ' || it == '#' || it == '\n' || it == '"' || it == '\'' }
        e.key + "=" + if (needsQuote) "\"" + e.value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"" else e.value
    } + "\n"
}
