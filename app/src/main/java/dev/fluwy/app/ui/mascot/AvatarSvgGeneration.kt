package dev.fluwy.app.ui.mascot

/** Extrai somente o elemento SVG quando o modelo acrescenta cercas ou texto ao redor do código. */
internal object AvatarSvgGeneration {
    /**
     * Orçamento de saída por tentativa. Modelos com raciocínio gastam parte do limite antes de escrever o SVG;
     * 3.500/1.800 tokens cortavam a resposta no meio. A segunda tentativa pede um SVG compacto, não menos tokens.
     */
    val MAX_TOKENS = intArrayOf(12_000, 12_000)

    /** A reconstrução precisa ser uma chamada independente (OpenCode Go associa o ID à sessão remota). */
    fun conversationId(originalId: String, retryId: String, attempt: Int): String = if (attempt == 0) originalId else retryId

    fun wasTruncated(previous: Boolean, current: Boolean): Boolean = previous || current

    fun extractSvg(reply: String): String? {
        val start = reply.indexOf("<svg", ignoreCase = true)
        if (start < 0) return null
        val close = reply.lastIndexOf("</svg>", ignoreCase = true)
        if (close < start) return null
        val svg = reply.substring(start, close + "</svg>".length).trim().removePrefix("\uFEFF")
        return svg.takeIf { it.length <= SvgMascotParser.MAX_BYTES }
    }

    private val tagRegex = Regex("<(/?)([A-Za-z][\\w:-]*)[^<>]*?(/?)>")

    /**
     * Recupera um SVG cortado pelo provedor: descarta o elemento incompleto do fim e fecha as tags abertas.
     * Só devolve algo quando sobrou desenho de verdade (pelo menos uma forma completa).
     */
    fun repairTruncated(reply: String): String? {
        val start = reply.indexOf("<svg", ignoreCase = true)
        if (start < 0) return null
        val body = reply.substring(start).removeSuffix("```").trimEnd()
        val lastClose = body.lastIndexOf('>')
        if (lastClose < 0) return null
        val cut = body.substring(0, lastClose + 1)
        val open = ArrayDeque<String>()
        var shapes = 0
        for (m in tagRegex.findAll(cut)) {
            val closing = m.groupValues[1] == "/"
            val name = m.groupValues[2]
            val selfClosing = m.groupValues[3] == "/"
            when {
                closing -> { if (open.lastOrNull().equals(name, ignoreCase = true)) open.removeLast() }
                selfClosing -> if (name.lowercase() in SHAPES) shapes++
                else -> { open.addLast(name); if (name.lowercase() in SHAPES) shapes++ }
            }
        }
        if (open.isEmpty() || !open.first().equals("svg", ignoreCase = true) || shapes == 0) return null
        val repaired = cut + open.reversed().joinToString("") { "</$it>" }
        return repaired.takeIf { it.length <= SvgMascotParser.MAX_BYTES }
    }

    private val SHAPES = setOf("path", "circle", "ellipse", "rect", "line", "polygon", "polyline")
}
