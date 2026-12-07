package dev.fluwy.app.workflow

/**
 * Regras puras de orçamento dos nós de IA dos fluxos: sem teto artificial de entrada/saída.
 * A entrada só é dividida em blocos quando passa da janela de contexto conhecida do modelo; nunca é cortada.
 */
object WfAiBudget {
    /** Saída quando o provedor não informa o máximo (mesmo padrão do loop do agente; dá folga a modelos que raciocinam). */
    const val DEFAULT_OUTPUT = 16_000
    /** Mínimo de saída para modelos com raciocínio não gastarem tudo pensando e devolverem vazio. */
    const val MIN_OUTPUT = 4_096
    private const val MARGIN = 2_000
    /** Caracteres por token (estimativa conservadora para pt-BR/HTML). */
    private const val CHARS_PER_TOKEN = 3

    fun estimateTokens(chars: Int): Int = (chars + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN

    /**
     * Tokens de saída: o máximo do modelo (ou [DEFAULT_OUTPUT] se desconhecido). O "maxTokens" legado do nó só vale
     * quando é MAIOR (e nunca passa do máximo conhecido do modelo). Com janela conhecida, cabe junto da entrada.
     */
    fun outputTokens(userMax: Int?, modelMaxOutput: Int?, contextTokens: Int? = null, inputChars: Int = 0): Int {
        val base = modelMaxOutput?.takeIf { it > 0 } ?: DEFAULT_OUTPUT
        var out = if (userMax != null && userMax > base && modelMaxOutput == null) userMax else base
        val ctx = contextTokens?.takeIf { it > 0 }
        if (ctx != null) {
            val room = ctx - estimateTokens(inputChars) - MARGIN
            out = minOf(out, room).coerceAtLeast(minOf(MIN_OUTPUT, base))
        }
        return out
    }

    /** Entrada cabe na janela do modelo (desconhecida = cabe; o provedor decide). */
    fun fitsContext(inputChars: Int, contextTokens: Int?): Boolean {
        val ctx = contextTokens?.takeIf { it > 0 } ?: return true
        return estimateTokens(inputChars) <= ctx - MIN_OUTPUT - MARGIN
    }

    /** Tamanho de bloco (caracteres) para dividir uma entrada que não cabe: metade da janela útil. */
    fun chunkChars(contextTokens: Int): Int = ((contextTokens - MIN_OUTPUT - MARGIN).coerceAtLeast(4_000) / 2) * CHARS_PER_TOKEN

    /** Divide em blocos de até [maxChars], preferindo quebras de parágrafo/linha. Nada se perde: a junção é o texto original. */
    fun chunks(text: String, maxChars: Int): List<String> {
        require(maxChars > 0)
        if (text.length <= maxChars) return listOf(text)
        val out = mutableListOf<String>()
        var i = 0
        while (i < text.length) {
            var end = minOf(i + maxChars, text.length)
            if (end < text.length) {
                val para = text.lastIndexOf("\n\n", end - 1).takeIf { it > i + maxChars / 2 }
                val line = text.lastIndexOf('\n', end - 1).takeIf { it > i + maxChars / 2 }
                end = (para?.plus(2)) ?: (line?.plus(1)) ?: end
            }
            out += text.substring(i, end); i = end
        }
        return out
    }

    // "Vou buscar…", "Agora vou…", "Deixe-me…", "Let me…": só intenção, sem entrega.
    private val INTENT = Regex("(?i)^\\s*(agora\\s+|em seguida,?\\s+|primeiro,?\\s+|ok,?\\s+|certo,?\\s+)?(vou|irei|vamos|deixe-me|deixa eu|preciso|let me|i'll|i will|i'm going to|now i)\\b")
    private const val BUDGET_STUB = "Progresso parcial preservado"

    /** Resposta curta que só anuncia o próximo passo (sem resultado). */
    fun isIntentOnly(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        val lastPara = t.split(Regex("\\n\\s*\\n")).last { it.isNotBlank() }.trim()
        return (t.length < 500 && INTENT.containsMatchIn(t)) || (lastPara.length < 300 && INTENT.containsMatchIn(lastPara) && lastPara.trimEnd().endsWith(":"))
    }

    /** Resposta inutilizável como entrega do nó agente (vazia, só intenção, inacabada ou o aviso de orçamento). */
    fun unusableAgentAnswer(text: String): Boolean {
        val t = text.trim()
        return t.isEmpty() || t.startsWith(BUDGET_STUB) || isIntentOnly(t) || WfQuality.agentUnfinished(t)
    }

    /** Força uma rodada final sem ferramentas quando a resposta não serve (com ou sem resultados de ferramentas). */
    fun needsFinalRound(answer: String, sessionOk: Boolean): Boolean = sessionOk && unusableAgentAnswer(answer)

    /** Passos do agente do fluxo: generosos para pesquisa; valor salvo menor (padrões antigos 10/14) é ignorado. */
    fun agentSteps(saved: Int?): Int = (saved ?: AGENT_STEPS).coerceIn(AGENT_STEPS, 200)
    const val AGENT_STEPS = 80

    /** Orçamento de tokens do agente do fluxo: sem teto prático (o tempo do nó controla); valor salvo só vale se maior. */
    fun agentBudget(saved: Long?): Long = maxOf(saved ?: 0L, AGENT_BUDGET)
    const val AGENT_BUDGET = 50_000_000L
}
