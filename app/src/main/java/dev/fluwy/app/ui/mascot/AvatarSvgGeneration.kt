package dev.fluwy.app.ui.mascot

/** Extrai somente o elemento SVG quando o modelo acrescenta cercas ou texto ao redor do código. */
internal object AvatarSvgGeneration {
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
}
