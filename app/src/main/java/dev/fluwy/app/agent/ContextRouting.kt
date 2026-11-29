package dev.fluwy.app.agent

/**
 * Onde cada trabalho roda (recomendação da Anthropic em "Effective context engineering for AI agents" e
 * "How we built our multi-agent research system"):
 * - skill usada pelo próprio agente → carrega no contexto dele (divulgação progressiva: name+description → SKILL.md → arquivos);
 * - trabalho delegado ou paralelo (membro de seção, especialista do exército, worker de multi_agents) → subagente com
 *   janela própria, recebe só o necessário (briefing) e devolve um resumo condensado; o coordenador fica limpo.
 * Puro, testável na JVM.
 */
object ContextRouting {
    enum class Mode { INLINE_SKILL, SUBAGENT }
    enum class Work { OWN_TASK, SECTION_MEMBER, ARMY_SPECIALIST, PARALLEL_WORKER }

    fun mode(work: Work): Mode = if (work == Work.OWN_TASK) Mode.INLINE_SKILL else Mode.SUBAGENT

    /** Tamanho máximo do retorno de um subagente ao coordenador (a Anthropic cita ~1–2 mil tokens). */
    const val SUMMARY_CHARS = 1_500

    /**
     * Escopo do cofre de um contexto: seção compartilha o cofre da seção; subagente de exército/worker usa o
     * próprio (não herda segredos do chat pai). Nunca devolve o escopo de outro chat comum.
     */
    fun vaultScope(sessionId: String, sectionId: String?): String = sectionId?.let { "section_$it" } ?: sessionId

    /**
     * Resumo condensado do relatório do subagente: tira blocos de código e linhas vazias repetidas, corta em [max]
     * e marca o corte. Segredos devem ser removidos antes ([SecretVault.redact]).
     */
    fun condense(report: String, max: Int = SUMMARY_CHARS): String {
        val noCode = report.replace(Regex("```[\\s\\S]*?```"), "[bloco de código omitido]")
        val compact = noCode.lines().map { it.trimEnd() }.fold(mutableListOf<String>()) { acc, l ->
            if (!(l.isBlank() && acc.lastOrNull()?.isBlank() == true)) acc += l; acc
        }.joinToString("\n").trim()
        return if (compact.length <= max) compact else compact.take(max).trimEnd() + " … [resumo cortado; detalhes no chat do agente]"
    }
}
