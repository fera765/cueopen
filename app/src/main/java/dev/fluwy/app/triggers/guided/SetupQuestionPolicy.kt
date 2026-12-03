package dev.fluwy.app.triggers.guided

/**
 * Limite de rodadas do ask_question por pedido. Configuração de gatilho/fluxo é feita em etapas encadeadas
 * (origem → alvo → condição → ação), então não pode cair no limite de 1 pergunta: antes o agente respondia
 * "a pergunta foi bloqueada" logo depois de o usuário escolher "WhatsApp".
 */
object SetupQuestionPolicy {
    const val NORMAL = 1
    const val INTERVIEW = 4
    const val SETUP = 6
    private val TOPIC = Regex("gatilho|fluxo|automa|webhook|whatsapp|gmail|agendament|trigger|conector|web ?api", RegexOption.IGNORE_CASE)

    fun isSetup(texts: List<String>) = texts.any { TOPIC.containsMatchIn(it) }

    /** [lastUser] = pedido atual; [asked] = textos/cabeçalhos das perguntas já feitas neste pedido. */
    fun maxRounds(interview: Boolean, lastUser: String, asked: List<String>): Int = when {
        isSetup(listOf(lastUser) + asked) -> SETUP
        interview -> INTERVIEW
        else -> NORMAL
    }
}
