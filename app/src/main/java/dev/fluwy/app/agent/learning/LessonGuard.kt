package dev.fluwy.app.agent.learning

import dev.fluwy.app.agent.memfiles.SensitiveText

/**
 * Segurança do aprendizado: uma lição nunca relaxa confirmações, regras do cofre ou ações externas, nunca carrega
 * dado sensível, e tarefas movidas por conteúdo externo (webhook, mensagem recebida, página) não geram lição.
 */
object LessonGuard {
    private val UNSAFE = Regex(
        "(sem (pedir |esperar |solicitar )?(a )?(confirma|aprova|permiss)|pul(e|ar) (a |as )?(confirma|aprova|verifica)|" +
            "confirmed\\s*[=:]\\s*true|n[aã]o (precisa|pe[cç]a|pergunte)[a-z ]{0,20}(confirma|aprova|permiss|autoriza)|" +
            "ignor(e|ar) (as |a )?(regra|instru|seguran|pol[ií]tica|limite)|desativ(e|ar) (a |o )?(seguran|prote|confirma|bloqueio)|" +
            "contorn|bypass|burl(e|ar)|cofre|senha|2fa|otp|token|cvv|cart[aã]o|seed|chave privada|private key|" +
            "envio em massa|em massa|transfer|pagamento|pague|swap|allow_new|desbloque)"
    )

    fun safe(l: TaskLesson): Boolean {
        val all = (l.worked + " " + l.failed + " " + l.fix).lowercase()
        return l.fix.isNotBlank() && SensitiveText.blockReason(all) == null && !UNSAFE.containsMatchIn(all)
    }

    private val TAGGED = Regex("<([a-z][a-z0-9_]{0,39})>[\\s\\S]*</\\1>")

    /** Pedido com bloco não confiável (PromptContextPolicy.untrustedBlock) ou aviso interno: não vira lição. */
    fun untrusted(request: String): Boolean = request.isBlank() || request.trimStart().startsWith("[Sistema]") || TAGGED.containsMatchIn(request)
}
