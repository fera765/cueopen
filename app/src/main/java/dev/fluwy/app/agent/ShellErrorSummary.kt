package dev.fluwy.app.agent

/**
 * Falha do shell no ErrorLog: só um resumo (comando + exit + últimas linhas), não a saída inteira — um `ls` com
 * glob sem correspondência marcava ERRO e gravava o arquivo todo. O status real da ferramenta não muda. Pura.
 */
object ShellErrorSummary {
    fun summarize(command: String, out: String, lines: Int = 6, maxChars: Int = 600): String {
        val exit = Regex("""\[exit (\d+)\]""").findAll(out).lastOrNull()?.groupValues?.get(1) ?: "?"
        val tail = out.replace(Regex("""\[exit \d+\]"""), "").trimEnd().lines().filter { it.isNotBlank() }.takeLast(lines).joinToString("\n").takeLast(maxChars)
        return "comando: ${command.replace(Regex("\\s+"), " ").trim().take(200)}\nexit $exit\núltimas linhas:\n$tail"
    }
}
