package dev.fluwy.app.skills.creator

import dev.fluwy.app.prompts.Prompts
import dev.fluwy.app.skills.SkillFrontmatter

/** Etapa 1: plano da skill (casos de uso, gatilhos, divisão SKILL.md / conhecimento / scripts). */
data class SkillPlan(val name: String, val description: String, val useCases: List<String>, val triggers: List<String>, val raw: String)

class SkillPlanner(private val model: CreatorModel, private val meter: TokenMeter) {
    suspend fun plan(request: String, existing: List<String>): SkillPlan {
        val r = model.complete(null, Prompts.render("skill_creator.plan", mapOf("request" to request, "existing" to existing.joinToString(", ").take(2_000).ifBlank { "nenhuma" })), 3_000, json = true)
        meter.add(r.tokens)
        val o = CreatorJson.obj(r.text)
        val name = slug(CreatorJson.str(o, "name").ifBlank { request })
        val desc = CreatorJson.str(o, "description").take(SkillFrontmatter.DESCRIPTION_MAX).ifBlank { request.take(300) }
        return SkillPlan(name, desc, CreatorJson.list(o, "use_cases"), CreatorJson.list(o, "triggers"), o?.toString() ?: r.text.take(6_000))
    }

    companion object {
        /** Nome válido pelo [SkillFrontmatter] a partir de qualquer texto. */
        fun slug(s: String): String {
            val base = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
                .replace("anthropic", "").replace("claude", "")
                .replace(Regex("[^a-z0-9]+"), "-").trim('-').take(SkillFrontmatter.NAME_MAX).trim('-')
            return base.ifBlank { "nova-skill" }
        }
    }
}

/** Soma de tokens gastos no fluxo, para o orçamento. */
class TokenMeter(val budget: Long) {
    var used = 0L; private set
    fun add(t: Long) { used += t }
    val exhausted get() = used >= budget
}
