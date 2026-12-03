package dev.fluwy.app.triggers.guided

import java.text.Normalizer

/**
 * Intenção de criação (Kotlin puro): FLUXO = workflow com nós executáveis (gatilho do fluxo como 1º nó, condição,
 * ações); GATILHO = acordar ESTE chat quando algo acontecer. Usado pelo assistente guiado e pelas ferramentas
 * (chat_webhook_trigger/trigger_create recusam pedido de fluxo; workflow_manage create recusa pedido de gatilho).
 */
object SetupIntent {
    private const val L = "(?<![a-z])"; private const val R = "(?![a-z])"
    private val FLOW = Regex(L + "(fluxos?|workflows?|flow|fluxo de trabalho|n8n)" + R)
    private val TRIGGER = Regex(L + "(gatilhos?|trigger|acord\\w*|despert\\w*|neste chat|nesse chat|nesta conversa|nessa conversa|aqui no chat|este chat|esse chat)" + R)

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    /** null = pedido não diz (segue o que a ferramenta pediu). Fluxo vence: "fluxo com gatilho do WhatsApp" é fluxo. */
    fun classify(text: String): GuidedSetup.Kind? {
        val t = norm(text)
        if (Regex(L + "(nao|sem)( e| criar| crie)?( um| o)? (fluxos?|workflows?)" + R).containsMatchIn(t)) return if (TRIGGER.containsMatchIn(t)) GuidedSetup.Kind.TRIGGER else null
        return when {
            FLOW.containsMatchIn(t) -> GuidedSetup.Kind.FLOW
            TRIGGER.containsMatchIn(t) -> GuidedSetup.Kind.TRIGGER
            else -> null
        }
    }

    /**
     * Intenção vigente na conversa: a do pedido mais recente que diz fluxo ou gatilho. Respostas curtas a perguntas
     * (nome do grupo, "sim") não apagam a intenção do pedido original.
     */
    fun fromHistory(userTexts: List<String>): GuidedSetup.Kind? = userTexts.asReversed().firstNotNullOfOrNull { classify(it) }

    /** Ferramenta de [tool] contra a intenção do pedido: devolve a intenção conflitante (null = ok). */
    fun conflict(tool: GuidedSetup.Kind, request: String): GuidedSetup.Kind? = classify(request)?.takeIf { it != tool }

    fun conflict(tool: GuidedSetup.Kind, history: List<String>): GuidedSetup.Kind? = fromHistory(history)?.takeIf { it != tool }
}
