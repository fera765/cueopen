package dev.fluwy.app.agent.learning

/**
 * Ranking de skills para o pedido: palavras da descrição em comum + histórico de sucesso da skill no tipo de tarefa.
 * Skill que falha repetidamente cai no ranking e é sinalizada para revisão (painel do agente).
 */
object SkillRanker {
    data class Cand(val name: String, val description: String, val pinned: Boolean = false)

    fun key(type: String, skill: String) = "$type|skill:$skill"
    fun generalKey(skill: String) = "skill:$skill"

    /** Precisa de revisão: ≥ 3 usos com falha e taxa < 40%. */
    fun needsReview(s: ToolStat?): Boolean = s != null && s.fail >= 3 && s.rate < 0.4

    fun score(c: Cand, qWords: Set<String>, type: String, stats: Map<String, ToolStat>): Double {
        val text = LessonBook.words(c.name.replace('-', ' ') + " " + c.description)
        val match = text.intersect(qWords).size.toDouble()
        val hist = stats[key(type, c.name)] ?: stats[generalKey(c.name)]
        // histórico só pesa quando a descrição já tem relação com o pedido (não promove skill alheia)
        val h = if (hist == null || match == 0.0) 0.0 else (hist.rate - 0.5) * 2.0
        val penalty = if (needsReview(stats[generalKey(c.name)])) 1.5 else 0.0
        return match + h - penalty + if (c.pinned) 0.5 else 0.0
    }

    /** [boost] = ajuste aprendido pelo AutoTune (chave "skill:<nome>", limitado a ±1). */
    fun <T> rank(items: List<T>, request: String, type: String, stats: Map<String, ToolStat>, boost: (String) -> Double = { 0.0 }, cand: (T) -> Cand): List<T> {
        val q = LessonBook.words(request)
        return items.sortedByDescending { val c = cand(it); score(c, q, type, stats) + boost(c.name).coerceIn(-1.0, 1.0) }
    }
}
