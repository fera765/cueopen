package dev.fluwy.app.agent

/**
 * Reconhece uso de skill nas chamadas de ferramenta para a pílula do chat: skill carregada (`skill_load`),
 * arquivo da skill lido (`file_read` em /root/skills/<nome>/…) e script executado (`shell` rodando
 * /root/skills/<nome>/scripts/…). Puro, testável na JVM.
 */
object SkillActivity {
    enum class Kind { LOADED, KNOWLEDGE, FILE, SCRIPT }
    data class Use(val kind: Kind, val skill: String, val detail: String) {
        val title: String get() = when (kind) {
            Kind.LOADED -> "Skill carregada · $skill"
            Kind.KNOWLEDGE -> "Skill $skill · conhecimento lido: $detail"
            Kind.FILE -> "Skill $skill · arquivo lido: $detail"
            Kind.SCRIPT -> "Skill $skill · script executado: $detail"
        }
    }

    const val TITLE_PREFIX = "Skill "
    private val NAME = "[a-z0-9]+(?:-[a-z0-9]+)*"
    private val PATH = Regex("/root/skills/($NAME)/([^\\s'\"`;|&><)]*)")
    private val SCRIPT = Regex("/root/skills/($NAME)/scripts/([^\\s'\"`;|&><)]+)")

    fun classify(tool: String, args: (String) -> String): Use? = when (tool) {
        "skill_load" -> args("name").trim().takeIf { it.isNotEmpty() }?.let { Use(Kind.LOADED, it, "SKILL.md") }
        "file_read" -> PATH.find(args("path").trim())?.let { m ->
            val rel = m.groupValues[2].trimEnd('/')
            when {
                rel.isEmpty() -> null
                rel.startsWith("conhecimento/") || rel.startsWith("references/") -> Use(Kind.KNOWLEDGE, m.groupValues[1], rel.substringAfter('/'))
                else -> Use(Kind.FILE, m.groupValues[1], rel)
            }
        }
        "shell" -> SCRIPT.find(args("command"))?.let { m -> Use(Kind.SCRIPT, m.groupValues[1], m.groupValues[2]) }
        else -> null
    }

    fun isSkillTitle(title: String) = title.startsWith("Skill carregada · ") || (title.startsWith(TITLE_PREFIX) && title.contains(" · "))
}
