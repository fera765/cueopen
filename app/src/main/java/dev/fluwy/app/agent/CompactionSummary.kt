package dev.fluwy.app.agent

import dev.fluwy.app.data.LlmMessage
import dev.fluwy.app.prompts.Prompts

/**
 * Resumo estruturado da compactação (estilo /compact do Claude Code): pedido original do usuário verbatim,
 * objetivo, plano, decisões, descobertas, arquivos, erros e próximo passo. Valida o texto do LLM e, se vier
 * vazio/incompleto, monta um resumo determinístico a partir do histórico — nunca só identificadores.
 */
object CompactionSummary {
    /** Cabeçalhos obrigatórios (prefixo numérico); o texto dos títulos vem do prompt. */
    val SECTIONS = (1..8).map { "## $it." }
    const val MIN_SECTIONS = 6
    const val USER_MSG_MAX = 3_000
    const val USER_TOTAL_MAX = 14_000

    /** Texto do usuário, sem marcadores internos do app. Mensagens gigantes viram início + fim. */
    private fun clip(t: String, max: Int = USER_MSG_MAX): String =
        if (t.length <= max) t else t.take(max * 2 / 3) + "\n…[${t.length - max} caracteres omitidos]…\n" + t.takeLast(max / 3)

    /** Mensagens do usuário (literais), sempre com a primeira e as mais recentes dentro do teto total. */
    fun userRequests(msgs: List<LlmMessage>): List<String> {
        val all = msgs.filter { it.role == "user" && !it.content.isNullOrBlank() }.map { clip(it.content!!.trim()) }
        if (all.sumOf { it.length } <= USER_TOTAL_MAX) return all
        val first = all.first()
        val rest = ArrayList<String>()
        var used = first.length
        for (m in all.drop(1).asReversed()) { if (used + m.length > USER_TOTAL_MAX) break; rest.add(0, m); used += m.length }
        val omitted = all.size - 1 - rest.size
        return listOf(first) + (if (omitted > 0) listOf("[$omitted mensagem(ns) intermediária(s) omitida(s)]") else emptyList()) + rest
    }

    fun originalRequest(msgs: List<LlmMessage>): String? = msgs.firstOrNull { it.role == "user" && !it.content.isNullOrBlank() }?.content?.trim()

    /** Ignora o "> " da citação: pedido de várias linhas citado também conta como presente. */
    private fun norm(s: String) = s.lines().joinToString(" ") { it.trimStart().removePrefix(">") }.lowercase().replace(Regex("\\s+"), " ").trim()

    /** Resumo aceitável: seções suficientes, conteúdo real (não só identificadores) e o pedido original presente. */
    fun isValid(summary: String?, original: String?): Boolean {
        if (summary.isNullOrBlank()) return false
        // Modelos variam o cabeçalho ("### 1)", "## **1.**", "**1. …**"); exigir o literal "## 1." descartava
        // resumos bons e caía no determinístico.
        val found = (1..8).count { n -> Regex("""(?m)^\s*(?:#+\s*\**|\*\*)\s*$n\s*[.)\-–:]""").containsMatchIn(summary) }
        val body = summary.lines().filterNot { it.trimStart().startsWith("#") || it.trimStart().startsWith("- http") }.joinToString(" ").trim()
        if (body.length < 120) return false
        // Estrutura: idealmente 6 seções numeradas; mas um resumo com ALGUMAS seções (>=3) e corpo substancial
        // (>=400 chars) também é aceito — modelos nem sempre numeram as 6, e descartá-lo caía no determinístico,
        // perdendo a síntese do modelo (era o "Resumo inválido/vazio (646 chars)" do diagnóstico). Lista plana sem
        // cabeçalho nenhum (found=0) continua rejeitada.
        val enoughStructure = found >= MIN_SECTIONS || (found >= 3 && body.length >= 400)
        if (!enoughStructure) return false
        return original == null || hasOriginal(summary, original)
    }

    fun hasOriginal(summary: String, original: String): Boolean = norm(summary).contains(norm(original).take(80))

    /** Garante o pedido original verbatim no topo quando o LLM parafraseou (seções OK, mas sem a citação). */
    fun withOriginal(summary: String, msgs: List<LlmMessage>, prior: String): String {
        // Mesmo critério do isValid (original anterior tem prioridade), senão o resumo bom era rejeitado.
        val prev = priorOriginal(prior)
        val need = prev ?: originalRequest(msgs) ?: return summary
        if (hasOriginal(summary, need)) return summary
        val reqs = if (prev != null) listOf(prev) + userRequests(msgs) else userRequests(msgs)
        return Prompts.render("context.compact_user_block", mapOf("requests" to quoteAll(reqs))) + "\n\n" + summary
    }

    /** Pedido original preservado em um resumo anterior (compactações em sequência). */
    fun priorOriginal(prior: String): String? =
        prior.substringAfter(ORIGINAL_MARK, "").lineSequence().drop(1).takeWhile { it.startsWith(">") }
            .joinToString("\n") { it.removePrefix(">").removePrefix(" ") }.trim().ifBlank { null }

    const val ORIGINAL_MARK = "<<pedido-original>>"

    private fun quoteAll(reqs: List<String>): String = reqs.mapIndexed { i, r ->
        (if (i == 0) "$ORIGINAL_MARK\n" else "") + r.lines().joinToString("\n") { "> $it" }
    }.joinToString("\n\n")

    /** Fatos que alimentam o resumo determinístico (tudo opcional). */
    data class Facts(
        val messages: List<LlmMessage>,
        val prior: String = "",
        val planGoal: String? = null,
        val planPhases: List<Pair<String, Boolean>> = emptyList(),
        val exploration: String = "",
        val notes: String = "",
        val identifiers: List<String> = emptyList(),
    )

    /** Resumo sem LLM, com as mesmas 8 seções. */
    fun fallback(f: Facts): String {
        val msgs = f.messages
        val priorOrig = priorOriginal(f.prior)
        val reqs = userRequests(msgs).let { if (priorOrig != null && msgs.none { it.role == "user" && norm(it.content.orEmpty()).startsWith(norm(priorOrig).take(80)) }) listOf(priorOrig) + it else it }
        val lastUser = msgs.lastOrNull { it.role == "user" }?.content?.trim().orEmpty()
        val goal = f.planGoal?.takeIf { it.isNotBlank() } ?: lastUser.ifBlank { priorOrig.orEmpty() }.take(600)
        val plan = if (f.planPhases.isEmpty()) "-" else f.planPhases.joinToString("\n") { (t, d) -> "- [${if (d) "x" else " "}] $t" }
        val calls = msgs.filter { it.role == "tool" }.takeLast(10).joinToString("\n") { m ->
            "- ${m.name ?: "ferramenta"}: " + (m.content ?: "").replace(Regex("\\s+"), " ").take(260)
        }.ifBlank { "-" }
        val errors = msgs.filter { it.role == "tool" && (it.content ?: "").let { c -> c.startsWith("ERRO") || c.startsWith("ERROR") || c.contains("HTTP 4") || c.contains("HTTP 5") } }
            .takeLast(6).joinToString("\n") { "- ${it.name}: ${(it.content ?: "").replace(Regex("\\s+"), " ").take(220)}" }.ifBlank { "-" }
        val files = f.identifiers.filter { !it.startsWith("http") && (it.contains('/') || it.contains('.')) }.take(20).joinToString("\n") { "- $it" }.ifBlank { "-" }
        val urls = f.identifiers.filter { it.startsWith("http") }.take(20).joinToString("\n") { "- $it" }.ifBlank { "-" }
        val lastAssistant = msgs.lastOrNull { it.role == "assistant" && !it.content.isNullOrBlank() }?.content?.trim()?.take(600).orEmpty()
        val nextPending = f.planPhases.firstOrNull { !it.second }?.first
        return Prompts.render("context.compact_fallback", mapOf(
            "requests" to quoteAll(reqs.ifEmpty { listOf("(sem mensagem do usuário nesta parte)") }),
            "goal" to goal,
            "plan" to plan,
            "decisions" to (f.notes.trim().take(1_500).ifBlank { lastAssistant.ifBlank { "-" } }),
            "discoveries" to (f.exploration.trim().take(1_800).ifBlank { "-" } + "\n" + urls),
            "files" to files,
            "errors" to errors,
            "recent_calls" to calls,
            "next" to (nextPending ?: lastAssistant.ifBlank { goal }).take(400),
            "prior" to f.prior.trim().take(2_500).ifBlank { "-" },
        ))
    }

    /** Objetivo e próximo passo extraídos do resumo (para NOTES.md). */
    fun section(summary: String, n: Int): String =
        summary.substringAfter("## $n.", "").substringBefore("\n## ").substringAfter('\n').trim()

    /** Ponto de corte: mantém os últimos [userTurns] turnos do usuário inteiros (mín. [minKeep] mensagens), sem separar pares de ferramenta. */
    fun safeCut(llm: List<LlmMessage>, minKeep: Int, userTurns: Int = 2, maxTailTokens: Int = Int.MAX_VALUE, estimate: (List<LlmMessage>) -> Int = { l -> l.sumOf { (it.content?.length ?: 0) / 3 } }): Int {
        if (llm.size < 4) return 0
        var cut = (llm.size - minKeep).coerceAtLeast(1)
        val users = llm.indices.filter { llm[it].role == "user" }
        val byTurns = users.takeLast(userTurns).firstOrNull()
        if (byTurns != null && byTurns in 1 until cut && estimate(llm.subList(byTurns, llm.size)) <= maxTailTokens) cut = byTurns
        while (cut > 0 && llm[cut].role == "tool") cut--
        return cut
    }
}
