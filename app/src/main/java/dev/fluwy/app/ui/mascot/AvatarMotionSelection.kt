package dev.fluwy.app.ui.mascot

import java.text.Normalizer
import java.util.Locale

/** Detecta pedidos explícitos de movimento sem depender do provedor ou de uma chamada extra ao modelo. */
internal object AvatarMotionSelection {
    private data class Rule(val motion: MascotMotion, val phrases: List<String>)
    private data class Match(val index: Int, val motion: MascotMotion)

    private val nonWord = Regex("[^a-z0-9]+")
    private val clauseBreak = Regex("[,;.!?\\n]+|\\b(?:mas|porem|but|however)\\b")
    private val negatedAtEnd = Regex("(?:^|\\s)(?:nao|nunca|evite|evitar|sem|avoid|dont|do not)(?:\\s+\\w+){0,5}\\s*$")
    private val rules = listOf(
        Rule(MascotMotion.NONE, listOf(
            "sem movimento", "sem animacao", "ficar parado", "ficar parada", "permanecer parado",
            "parado", "parada", "imovel", "estatico", "no motion", "no animation", "static", "still",
        )),
        Rule(MascotMotion.SPIN, listOf(
            "rodopiar", "rodopiando", "rodopio", "girar", "girando", "gira", "rodar", "rodando",
            "rotacionar", "spin", "spinning", "rotate", "rotating",
        )),
        Rule(MascotMotion.JELLY, listOf(
            "movimento de gelatina", "movimento gelatina", "efeito gelatina", "como gelatina",
            "gelatinoso", "jiggly", "jelly motion",
        )),
        Rule(MascotMotion.BOUNCE, listOf(
            "pular", "pulando", "pula", "pule", "saltar", "saltando", "saltitar", "quicar", "quicando",
            "bounce", "bouncing", "jump", "jumping",
        )),
        Rule(MascotMotion.PULSE, listOf(
            "pulsar", "pulsando", "pulsa", "pulsante", "pulse", "pulsing", "pulsating",
        )),
        Rule(MascotMotion.SWAY, listOf(
            "balancar", "balancando", "oscilar", "oscilando", "oscila", "sway", "swaying", "rocking",
        )),
        Rule(MascotMotion.FLOAT, listOf(
            "flutuar", "flutuando", "flutua", "pairar", "pairando", "voar", "voando",
            "float", "floating", "hover", "hovering",
        )),
    ).map { rule -> rule.copy(phrases = rule.phrases.map(::normalize)) }

    /** Retorna null quando o texto não pede um movimento com clareza. */
    fun detect(prompt: String): MascotMotion? {
        for (clause in clauseBreak.split(prompt)) {
            val text = normalize(clause)
            if (text.isBlank()) continue
            val padded = " $text "
            val match = rules.flatMap { rule ->
                rule.phrases.mapNotNull { phrase ->
                    val index = padded.indexOf(" $phrase ")
                    if (index < 0 || isNegated(text, index - 1)) null else Match(index, rule.motion)
                }
            }.minByOrNull { it.index }
            if (match != null) return match.motion
            }
        return null
    }

    /** No modo automático, um movimento encontrado no prompt prevalece; caso contrário, usa o chip. */
    fun resolve(prompt: String, listMotion: MascotMotion, usePromptMotion: Boolean): MascotMotion =
        if (usePromptMotion) detect(prompt) ?: listMotion else listMotion

    private fun isNegated(text: String, phraseStart: Int): Boolean {
        val prefix = text.substring(0, phraseStart.coerceIn(0, text.length))
        return negatedAtEnd.containsMatchIn(prefix)
    }

    private fun normalize(value: String): String = Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .let { nonWord.replace(it, " ") }
        .trim()
}
