package dev.fluwy.app.agent

/**
 * Classificador ÚNICO de falha de ferramenta, aplicado ao resultado BRUTO (antes de prefixos, notas, envelopes e
 * diagnósticos). Usado pela pílula da UI, métricas/diagnóstico, RepeatedToolFailureGuard, ToolOutcomeAdvisor e o
 * bloqueio por assinatura. Puro (sem Android).
 */
object ToolFailureClassifier {
    private val prefixes = listOf(
        "ERRO", "ERROR", "Erro", "FALHOU", "Falhou", "RECUSADO", "Recusado", "NEGADO", "PAUSADO", "NÃO EXECUTADO", "REPETIDO",
        "TIMEOUT:", "PARTIAL:", "❌", "Falha", "BLOQUEADO", "interrupted/cancelled",
    )
    /** Avisos que significam "esta chamada não trouxe nada novo" (releitura, página já aberta): contam como falha. */
    private val warnPrefixes = listOf("[Você já leu exatamente", "AVISO: releitura")
    private val exitRe = Regex("""\[exit ([1-9]\d*)\]""")

    fun isError(tool: String, raw: String): Boolean {
        val t = raw.trimStart()
        if (prefixes.any { t.startsWith(it) }) return true
        if (warnPrefixes.any { t.startsWith(it) }) return true
        if (exitRe.containsMatchIn(raw) && !benignShellProbe(tool, raw)) return true
        if (tool.startsWith("webapi_") && raw.take(4_000).contains("\"ok\":false")) return true
        return false
    }

    /** grep sem achado / `test` falso / curl checando servidor: saída esperada, não falha. */
    fun benignShellProbe(tool: String, raw: String): Boolean = tool == "shell" &&
        Regex("""\[exit (1|7|22)\]""").containsMatchIn(raw) && raw.length < 260 &&
        !Regex("(?i)error|erro|traceback|fatal|exception|denied|not found").containsMatchIn(raw)

    /** Primeira linha útil do erro (para mensagens curtas). */
    fun firstLine(raw: String, max: Int = 400): String =
        raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty().take(max)
}
