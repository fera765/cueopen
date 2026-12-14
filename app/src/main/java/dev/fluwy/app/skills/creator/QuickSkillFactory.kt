package dev.fluwy.app.skills.creator

import dev.fluwy.app.skills.SkillRepository

/**
 * Modo rápido do skill-creator para especialistas criados na hora (exército e seções): reaproveita uma skill
 * instalada que sirva ([SkillMatcher]) ou planeja + gera com o MESMO gerador do skill-creator ([SkillPlanner],
 * [SkillGenerator]: validação de frontmatter, caminhos e tamanho, com até 2 correções) e instala ativa — sem as
 * rodadas de avaliação. Sem Android: testável com um [CreatorModel] fake.
 */
class QuickSkillFactory(private val model: CreatorModel, private val repo: SkillRepository, tokenBudget: Long = 120_000, private val sessionId: String? = null) {
    sealed class Result {
        abstract val name: String?
        data class Reused(override val name: String) : Result()
        data class Created(override val name: String, val files: List<String>) : Result()
        data class Failed(val reason: String) : Result() { override val name: String? = null }
    }

    private val meter = TokenMeter(tokenBudget)
    val tokensUsed get() = meter.used

    /**
     * [role] = papel/nome desejado (ex.: "devops"); [task] = o que o especialista vai fazer. Só reutiliza uma skill
     * instalada que cubra o papel E tenha a estrutura completa ([SpecialistSkillSpec]); senão cria. [reserve] é chamado
     * só quando vai criar (cota de skills novas compartilhada entre chamadas paralelas).
     */
    suspend fun ensure(role: String, task: String, allowCreate: Boolean = true, reserve: () -> Boolean = { true }): Result {
        val scripts = SpecialistSkillSpec.needsScripts(role, task)
        val installed = repo.enabled().filter { it.valid && SpecialistSkillSpec.missing(it.files(), scripts).isEmpty() }
            .map { SkillMatcher.Candidate(it.name, it.description) }
        SkillMatcher.best(role, task, installed)?.let { return Result.Reused(it) }
        if (!allowCreate || !reserve()) return Result.Failed("nenhuma skill instalada cobre \"$role\" e o limite de skills novas foi atingido")
        if (meter.exhausted) return Result.Failed("orçamento de tokens do modo rápido esgotado")
        val request = dev.fluwy.app.prompts.Prompts.render("skill_creator.quick_request", mapOf("role" to role.take(80), "task" to task.take(1_500)),
            mapOf("scripts" to scripts))
        return runCatching {
            val plan = SkillPlanner(model, meter).plan(request, repo.skills.value.map { it.name })
            val gen = SkillGenerator(model, meter)
            var files = gen.generate(request, plan)
            var errs = SkillGenerator.validate(files, plan.name) + SpecialistSkillSpec.check(files, scripts)
            var tries = 0
            // Incompleta (sem conhecimento/, assets/ ou scripts/) ou insegura: volta ao modelo para refazer.
            while (errs.isNotEmpty() && tries < MAX_REDOS && !meter.exhausted) {
                tries++
                files = gen.revise(request, plan.name, files, "estrutura incompleta", errs.joinToString("\n") { "- $it" }, strict = false)
                errs = SkillGenerator.validate(files, plan.name) + SpecialistSkillSpec.check(files, scripts)
            }
            if (errs.isNotEmpty()) return Result.Failed("skill incompleta: " + errs.take(3).joinToString("; "))
            val name = repo.installGenerated(files, enabled = true, sessionId = sessionId) ?: return Result.Failed("não consegui gravar a skill")
            Result.Created(name, files.keys.sorted())
        }.getOrElse { Result.Failed(it.message ?: it.javaClass.simpleName) }
    }

    companion object { const val MAX_REDOS = 2 }
}

/** Escolhe uma skill instalada que cubra um papel: nome igual/contido ou palavras do papel na descrição. Puro. */
object SkillMatcher {
    data class Candidate(val name: String, val description: String)

    private val STOP = setOf("para", "com", "uma", "que", "dos", "das", "de", "do", "da", "e", "o", "a", "em", "no", "na", "use", "quando", "usuario", "pedir")
    private fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
    private fun words(s: String) = norm(s).split(Regex("[^a-z0-9]+")).filter { it.length >= 4 && it !in STOP }.map { it.take(6) }.toSet()

    fun best(role: String, task: String, skills: List<Candidate>): String? {
        val slug = SkillPlanner.slug(role)
        skills.firstOrNull { it.name == slug }?.let { return it.name }
        val roleWords = words(role)
        if (roleWords.isEmpty()) return null
        val taskWords = words(task)
        return skills.map { c ->
            val nameW = words(c.name.replace('-', ' '))
            val descW = words(c.description)
            val score = roleWords.count { it in nameW } * 3 + roleWords.count { it in descW } * 2 + taskWords.count { it in descW }
            c to score
        }.filter { (c, sc) -> sc >= 5 && words(c.name.replace('-', ' ')).any { it in roleWords || it in taskWords } }
            .maxByOrNull { it.second }?.first?.name
    }
}
