package dev.fluwy.app.skills

/**
 * Nível 1 da divulgação progressiva (padrão Anthropic Agent Skills): só `name` + `description` de cada skill ativa
 * entram no prompt, no formato `<available_skills>`. O corpo (SKILL.md) só entra quando o agente chama `skill_load`.
 * As descrições são metadados escritos por terceiros: o texto é escapado (sem tags) e limitado.
 */
object SkillPromptBlock {
    const val TAG = "available_skills"
    const val MAX_DESCRIPTION = SkillFrontmatter.DESCRIPTION_MAX
    const val MAX_TOTAL = 60_000

    data class Entry(val name: String, val description: String)

    fun escape(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    /** Bloco pronto; vazio quando não há skills. Entradas além de [MAX_TOTAL] caracteres são omitidas (com aviso). */
    fun render(entries: List<Entry>): String {
        val valid = entries.filter { it.name.isNotBlank() }.distinctBy { it.name }
        if (valid.isEmpty()) return ""
        val sb = StringBuilder("<$TAG>\n")
        var omitted = 0
        valid.forEach { e ->
            val item = buildString {
                append("<skill>\n")
                append("<name>").append(escape(e.name.trim())).append("</name>\n")
                append("<description>").append(escape(e.description.replace(Regex("\\s+"), " ").trim().take(MAX_DESCRIPTION))).append("</description>\n")
                append("<location>/root/skills/").append(escape(e.name.trim())).append("/SKILL.md</location>\n")
                append("</skill>\n")
            }
            if (sb.length + item.length > MAX_TOTAL) omitted++ else sb.append(item)
        }
        if (omitted > 0) sb.append("<!-- +").append(omitted).append(" skill(s) omitida(s) por tamanho -->\n")
        sb.append("</$TAG>")
        return sb.toString()
    }

    fun of(skills: List<SkillPackage>): String = render(skills.map { Entry(it.name, it.description) })
}
