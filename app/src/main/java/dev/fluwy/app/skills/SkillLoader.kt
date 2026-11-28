package dev.fluwy.app.skills

/** Monta o que `skill_load` devolve: corpo do SKILL.md + árvore de arquivos com caminhos /root/skills/... */
object SkillLoader {
    const val MAX_BODY = 30_000
    const val MAX_TREE = 120

    fun tree(pkg: SkillPackage, files: List<String> = pkg.files()): String {
        val shown = files.take(MAX_TREE).joinToString("\n") { "- ${pkg.guestPath}/$it" }
        return if (files.size > MAX_TREE) "$shown\n- … (+${files.size - MAX_TREE} arquivo(s))" else shown
    }

    /** Variáveis do prompt `skills.load`. */
    fun vars(pkg: SkillPackage): Map<String, Any?> {
        val body = SkillFrontmatter.parse(pkg.skillMd.readText()).body
        return mapOf(
            "name" to pkg.name,
            "path" to pkg.guestPath,
            "tree" to tree(pkg),
            "body" to if (body.length > MAX_BODY) body.take(MAX_BODY) + "\n… (truncado)" else body,
        )
    }
}
