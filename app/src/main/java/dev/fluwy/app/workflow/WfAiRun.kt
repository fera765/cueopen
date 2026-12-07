package dev.fluwy.app.workflow

import dev.fluwy.app.FluwyApp
import dev.fluwy.app.agent.PromptContextPolicy
import dev.fluwy.app.data.LlmMessage
import dev.fluwy.app.llm.LlmModelLimits
import dev.fluwy.app.prompts.Prompts

/** Chamadas de IA dos nós de fluxo sem teto artificial: saída no máximo do modelo; entrada grande condensada em blocos. */
internal object WfAiRun {
    private suspend fun fastLimits(): LlmModelLimits? = runCatching {
        val app = FluwyApp.instance
        app.llm.modelLimits(app.store.settings.fastModel)
    }.getOrNull()

    /** Chamada rápida (modelo rápido) sem limite de entrada/saída artificial. */
    suspend fun quick(prompt: String, conversationId: String, userMax: Int? = null): String {
        val app = FluwyApp.instance
        val lim = fastLimits()
        val input = fitToContext(prompt, lim, conversationId)
        val max = WfAiBudget.outputTokens(userMax, lim?.maxCompletionTokens, lim?.contextTokens, input.length)
        return app.llm.quick(input, maxTokens = max, conversationId = conversationId).trim()
    }

    /** Se a entrada passa da janela conhecida, condensa bloco a bloco (sem perder nada silenciosamente). */
    suspend fun fitToContext(prompt: String, lim: LlmModelLimits?, conversationId: String): String {
        val ctx = lim?.contextTokens
        if (ctx == null || WfAiBudget.fitsContext(prompt.length, ctx)) return prompt
        val app = FluwyApp.instance
        val parts = WfAiBudget.chunks(prompt, WfAiBudget.chunkChars(ctx))
        val notes = parts.mapIndexed { i, part ->
            val ask = Prompts.render("workflow.ai_chunk", mapOf<String, Any?>("n" to i + 1, "total" to parts.size, "chunk" to part, "lb" to "{{"))
            val max = WfAiBudget.outputTokens(null, lim.maxCompletionTokens, ctx, ask.length)
            app.llm.quick(ask, maxTokens = max, conversationId = "$conversationId-c$i").trim().ifBlank { part }
        }.joinToString("\n\n---\n\n")
        val merged = Prompts.render("workflow.ai_merge", mapOf<String, Any?>("notes" to notes, "lb" to "{{"))
        // Notas ainda grandes: repete a condensação (converge porque cada rodada resume).
        return if (merged.length < prompt.length) fitToContext(merged, lim, conversationId) else merged
    }

    /**
     * Rodada final do nó agente, sem ferramentas: entrega com o que as ferramentas já coletaram.
     * Usa o histórico da sessão (resultados de ferramentas e textos do assistente).
     */
    suspend fun agentFinal(task: String, history: List<LlmMessage>, draft: String, conversationId: String): String {
        val app = FluwyApp.instance
        val collected = history.filter { (it.role == "tool" || it.role == "assistant") && !it.content.isNullOrBlank() }
            .joinToString("\n\n") { (if (it.role == "tool") "[${it.name ?: "ferramenta"}]\n" else "[nota do agente]\n") + it.content!!.trim() }
        val lim = runCatching { app.llm.modelLimits(null) }.getOrNull()
        val results = PromptContextPolicy.untrustedBlock("collected_results", collected.ifBlank { "(nada coletado)" }, Int.MAX_VALUE)
        val prompt = Prompts.render("workflow.agent_final",
            mapOf<String, Any?>("task" to task, "results" to results, "answer" to draft.trim(), "lb" to "{{"),
            mapOf("se_answer" to draft.isNotBlank()))
        val input = fitToContext(prompt, lim, conversationId)
        val max = WfAiBudget.outputTokens(null, lim?.maxCompletionTokens, lim?.contextTokens, input.length)
        for (attempt in 0..1) {
            val out = runCatching {
                app.llm.chat(listOf(LlmMessage("user", input)), tools = null, maxTokens = max,
                    conversationId = conversationId + if (attempt > 0) "-r$attempt" else "").content.orEmpty().trim()
            }.getOrDefault("")
            if (out.isNotBlank()) return out
        }
        return ""
    }
}
