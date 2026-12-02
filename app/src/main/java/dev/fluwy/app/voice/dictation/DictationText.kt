package dev.fluwy.app.voice.dictation

/** Pós-processamento leve pt-BR do texto ditado e inserção no cursor da textarea. */
object DictationText {
    private val SPOKEN = listOf(
        "ponto de interrogação" to "?", "ponto de exclamação" to "!", "ponto final" to ".", "ponto e vírgula" to ";",
        "dois pontos" to ":", "vírgula" to ",", "nova linha" to "\n", "novo parágrafo" to "\n\n",
    )
    private val FIXES = linkedMapOf(
        "whatsapp" to "WhatsApp", "whats app" to "WhatsApp", "e mail" to "e-mail", "fluwy" to "Fluwy", "flúi" to "Fluwy",
        "pix" to "Pix", "google" to "Google", "youtube" to "YouTube", "instagram" to "Instagram",
    )
    private val QUESTION_START = setOf("que", "qual", "quais", "quando", "como", "onde", "quem", "quanto", "quantos", "quantas", "será")

    /** Pontuação falada, correções comuns, espaços, maiúsculas e ponto/interrogação final. */
    fun polish(raw: String): String {
        var t = " " + raw.trim().replace(Regex("\\s+"), " ") + " "
        if (t.isBlank()) return ""
        for ((spoken, mark) in SPOKEN) t = t.replace(Regex("(?i)\\s$spoken(?=\\s)"), mark)
        for ((wrong, right) in FIXES) t = t.replace(Regex("(?iu)(?<=\\s)${Regex.escape(wrong)}(?=[\\s,.!?;:])"), right)
        t = t.replace(Regex(" +([,.!?;:])"), "$1").replace(Regex("([,.!?;:])(?=[^\\s\\d])"), "$1 ").replace(Regex(" *\n *"), "\n").trim()
        if (t.isEmpty()) return ""
        t = capitalize(t)
        if (t.last().isLetterOrDigit()) {
            val lastSentence = t.split(Regex("[.!?\\n]")).last().trim()
            val first = lastSentence.substringBefore(' ').lowercase()
            if (lastSentence.split(' ').size >= 2) t += if (first in QUESTION_START || lastSentence.lowercase().startsWith("por que ")) "?" else "."
        }
        return t
    }

    /** Maiúscula no início e depois de . ! ? ou quebra de linha. */
    fun capitalize(t: String): String {
        val sb = StringBuilder(t); var up = true
        for (i in sb.indices) {
            val ch = sb[i]
            if (up && ch.isLetter()) { sb.setCharAt(i, ch.uppercaseChar()); up = false }
            else if (ch.isLetterOrDigit()) up = false
            if (ch == '.' || ch == '!' || ch == '?' || ch == '\n') up = true
        }
        return sb.toString()
    }

    /**
     * Insere [piece] no cursor ([start]..[end] = seleção substituída) com espaços certos; se não for início de frase,
     * a primeira letra fica minúscula. Devolve o novo texto e a posição do cursor depois do trecho.
     */
    fun insertAt(text: String, start: Int, end: Int, piece: String): Pair<String, Int> {
        if (piece.isBlank()) return text to end.coerceIn(0, text.length)
        val s = start.coerceIn(0, text.length); val e = end.coerceIn(s, text.length)
        val before = text.substring(0, s); val after = text.substring(e)
        val prev = before.trimEnd().lastOrNull()
        var p = piece.trim()
        if (prev != null && prev !in ".!?\n" && p.length > 1 && p[1].isLowerCase()) p = p[0].lowercaseChar() + p.substring(1)
        val lead = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
        val trail = if (after.isNotEmpty() && !after.first().isWhitespace()) " " else ""
        val out = before + lead + p + trail + after
        return out to (before.length + lead.length + p.length)
    }
}
