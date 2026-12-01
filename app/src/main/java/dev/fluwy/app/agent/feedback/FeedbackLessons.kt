package dev.fluwy.app.agent.feedback

import dev.fluwy.app.agent.memfiles.SensitiveText
import kotlinx.serialization.Serializable
import java.text.Normalizer

/** Um 👍/👎 numa resposta do agente. [note] = "o que faltou?" (opcional, já sem dados sensíveis). */
@Serializable
data class FeedbackEntry(val messageId: String, val sessionId: String, val rating: Int, val note: String = "", val taskType: String = "geral",
                         val request: String = "", val time: Long = System.currentTimeMillis())

/**
 * Feedback vira sinal para o agente geral: classifica o tipo de tarefa, grava lições curtas em
 * `/memories/feedback/<tipo>.md` e monta um bloco compacto para as próximas respostas do mesmo tipo. Nada sensível sai daqui.
 */
object FeedbackLessons {
    private val TYPES = linkedMapOf(
        "compras" to listOf("comprar", "preco", "produto", "loja", "oferta", "promocao", "mercado livre", "amazon", "shopee"),
        "pesquisa" to listOf("pesquis", "busque", "procure", "noticia", "compare", "quais sao", "o que e", "resuma"),
        "codigo" to listOf("codigo", "app", "site", "bug", "erro", "funcao", "script", "deploy", "build", "kotlin", "python", "javascript"),
        "escrita" to listOf("escreva", "texto", "email", "e-mail", "carta", "post", "legenda", "copy", "roteiro", "traduz"),
        "arquivos" to listOf("planilha", "pdf", "documento", "arquivo", "slides", "apresentacao", "excel", "csv"),
        "agenda" to listOf("agende", "lembre", "todo dia", "toda semana", "alarme", "horario", "agenda"),
        "automacao" to listOf("fluxo", "workflow", "webhook", "gatilho", "automat", "whatsapp", "conector"),
    )

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    fun taskType(request: String): String {
        val q = norm(request)
        return TYPES.maxByOrNull { (_, ks) -> ks.count { q.contains(it) } }?.takeIf { (_, ks) -> ks.any { q.contains(it) } }?.key ?: "geral"
    }

    fun clean(s: String, max: Int) = SensitiveText.scrub(s).replace(Regex("\\s+"), " ").trim().take(max)

    fun entry(messageId: String, sessionId: String, rating: Int, note: String, request: String) =
        FeedbackEntry(messageId, sessionId, if (rating >= 0) 1 else -1, clean(note, 240), taskType(request), clean(request, 80))

    /** Linha de lição gravada no arquivo do tipo. */
    fun line(e: FeedbackEntry, date: String): String =
        if (e.rating > 0) "- 👍 $date: funcionou bem — \"${e.request}\""
        else "- 👎 $date: não atendeu — \"${e.request}\"" + (if (e.note.isNotBlank()) "; faltou: ${e.note}" else "")

    fun path(type: String) = "/memories/feedback/$type.md"

    fun header(type: String) = "# Feedback do usuário · $type\n"

    /** Bloco compacto para o prompt: contagem + últimas lições (👎 primeiro), até [maxChars]. */
    fun compact(fileText: String, maxChars: Int = 600): String {
        val lines = fileText.lines().filter { it.startsWith("- 👍") || it.startsWith("- 👎") }
        if (lines.isEmpty()) return ""
        val up = lines.count { it.startsWith("- 👍") }; val down = lines.size - up
        val pick = (lines.filter { it.startsWith("- 👎") }.takeLast(3) + lines.filter { it.startsWith("- 👍") }.takeLast(2))
        val sb = StringBuilder("👍 $up · 👎 $down\n")
        for (l in pick) { if (sb.length + l.length + 1 > maxChars) break; sb.append(l).append('\n') }
        return sb.toString().trimEnd()
    }
}
