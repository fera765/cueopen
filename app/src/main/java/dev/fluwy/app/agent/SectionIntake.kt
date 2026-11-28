package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem

/**
 * Entrevista antes de criar uma seção: o agente geral pergunta (ask_question) objetivo, entregáveis, cadência e
 * autonomia antes de chamar create_section. Puro: decide pelo histórico do chat de origem.
 */
object SectionIntake {
    /** Tópicos que a entrevista precisa cobrir (o prompt `section.ask_first` lista os mesmos). */
    val TOPICS = listOf("objetivo", "entregáveis", "cadência", "autonomia")
    private val SKIP = Regex("(?i)(sem perguntas|n[aã]o (me )?pergunte|pode criar direto|cria(r)? direto|j[aá] (te )?(disse|expliquei) tudo|no questions)")
    const val LOOKBACK = 40

    /**
     * true = ainda não houve entrevista: nenhuma pergunta (ask_question) feita nas últimas
     * [LOOKBACK] mensagens e o usuário não pediu para pular.
     */
    fun needsQuestions(items: List<ChatItem>): Boolean {
        val recent = items.takeLast(LOOKBACK)
        if (recent.any { it is ChatItem.Question }) return false
        if (recent.filterIsInstance<ChatItem.User>().any { SKIP.containsMatchIn(it.text) }) return false
        return true
    }
}
