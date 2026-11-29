package dev.fluwy.app.agent

import dev.fluwy.app.data.GeneralAgent
import dev.fluwy.app.data.Session

/**
 * Isolamento do exército de skills: cada especialista roda em contexto próprio e enxerga SOMENTE a sua skill.
 * Vale para agentes do build_team ([Session.specialistSkill] / [Session.squadParentId]) e membros de seção
 * (agentId `skill:<nome>`). Puro (testável na JVM).
 */
object SpecialistScope {
    fun skillOf(s: Session): String? = s.specialistSkill?.ifBlank { null } ?: GeneralAgent.skillOf(s.agentId)

    fun isSpecialist(s: Session): Boolean = s.squadParentId != null || skillOf(s) != null

    /** Skills visíveis no `<available_skills>` deste contexto: todas (chat comum), só a dele, ou nenhuma. */
    fun <T> visible(s: Session, all: List<T>, name: (T) -> String): List<T> {
        if (!isSpecialist(s)) return all
        val mine = skillOf(s) ?: return emptyList()
        return all.filter { name(it) == mine }
    }

    /** skill_load: o especialista só carrega a própria skill. */
    fun canLoad(s: Session, requested: String): Boolean = !isSpecialist(s) || requested.trim() == skillOf(s)

    /** Limites do exército: concorrência (1..8) e skills novas por exército (1..40), a partir das configurações. */
    fun concurrency(setting: Int, requested: Int? = null): Int = (requested ?: setting).coerceIn(1, 8)
    fun maxNewSkills(setting: Int): Int = setting.coerceIn(1, 40)

    /** Arquivos mostrados no cartão "Skill carregada": SKILL.md, conhecimento/, assets/, scripts/ e o resto, nessa ordem. */
    fun orderedFiles(files: List<String>): List<String> {
        fun rank(p: String) = when {
            p == "SKILL.md" -> 0
            p.startsWith("conhecimento/") -> 1
            p.startsWith("assets/") -> 2
            p.startsWith("scripts/") -> 3
            else -> 4
        }
        return files.filterNot { it.startsWith("evals/") }.sortedWith(compareBy<String>({ rank(it) }, { it }))
    }
}
