package dev.fluwy.app.voice.dictation

/**
 * Estado puro do ditado do composer. [committed] = segmentos finais já reconhecidos nesta gravação;
 * [partial] = texto ao vivo do segmento atual. Nada aqui toca no Android (testável na JVM).
 */
data class Dictation(val state: State = State.CLOSED, val committed: String = "", val partial: String = "") {
    enum class State { CLOSED, RECORDING, PAUSED }

    /** O que aparece na caixa: finais + parcial atual, sem duplicar. */
    val preview: String get() = DictationSegments.join(committed, partial)

    /** Mic: abre (ou continua depois da pausa) com texto zerado — o anterior já foi para a textarea. */
    fun record(): Dictation = Dictation(State.RECORDING)

    fun onPartial(text: String): Dictation = if (state != State.RECORDING) this else copy(partial = text.trim())

    fun onSegment(text: String): Dictation =
        if (state != State.RECORDING) this else copy(committed = DictationSegments.join(committed, text), partial = "")

    /** Pausa: devolve o texto pronto para inserir na textarea (pode ser vazio) e o novo estado. */
    fun pause(): Pair<Dictation, String> = Dictation(State.PAUSED) to DictationText.polish(preview)

    /** X: fecha e descarta o que não foi inserido. */
    fun close(): Dictation = Dictation(State.CLOSED)

    /** Enviar: fecha devolvendo o texto a enviar. */
    fun send(): Pair<Dictation, String> = Dictation(State.CLOSED) to DictationText.polish(preview)
}

/** Junção de segmentos de reconhecimento contínuo (o motor reinicia a cada pausa), sem repetir palavras. */
object DictationSegments {
    private fun norm(w: String) = w.lowercase().trim { !it.isLetterOrDigit() }

    fun join(prev: String, next: String): String {
        val a = prev.trim(); val b = next.trim()
        if (b.isEmpty()) return a
        if (a.isEmpty()) return b
        val aw = a.split(Regex("\\s+")); val bw = b.split(Regex("\\s+"))
        val an = aw.map(::norm); val bn = bw.map(::norm)
        // O segmento novo inteiro já está no fim do anterior (reenvio do motor): ignora.
        if (bn.size <= an.size && an.takeLast(bn.size) == bn && bn.size >= 2) return a
        // Sobreposição: fim do anterior repetido no começo do novo (mín. 2 palavras, para não comer "não não").
        for (k in minOf(an.size, bn.size) downTo 2) {
            if (an.takeLast(k) == bn.take(k)) return (aw + bw.drop(k)).joinToString(" ")
        }
        return "$a $b"
    }
}
