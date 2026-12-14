package dev.fluwy.app.skills

import java.io.File

/** Uma skill instalada: a pasta `<nome>/` com SKILL.md e arquivos opcionais (scripts/, conhecimento/, assets/). */
data class SkillPackage(
    val name: String,
    val description: String,
    val dir: File,
    val builtIn: Boolean,
    val enabled: Boolean,
    val license: String? = null,
    val allowedTools: List<String> = emptyList(),
    val metadata: Map<String, String> = emptyMap(),
    val errors: List<String> = emptyList(),
    val sessionId: String? = null,
) {
    val skillMd: File get() = File(dir, SKILL_MD)
    val valid get() = errors.isEmpty()

    /** Skill "de sessão": criada dentro de um chat; não aparece na página de Skills. */
    val sessionScoped: Boolean get() = !sessionId.isNullOrBlank()

    /** Caminho visto de dentro do sandbox do agente. */
    val guestPath: String get() = "$GUEST_ROOT/$name"

    /** Arquivos da skill (caminhos relativos, ordenados), sem marcadores internos. */
    fun files(): List<String> = dir.walkTopDown().filter { it.isFile && it.name != BUILTIN_MARKER }
        .map { it.relativeTo(dir).invariantSeparatorsPath }.sorted().toList()

    companion object {
        const val SKILL_MD = "SKILL.md"
        const val GUEST_ROOT = "/root/skills"
        /** Marcador das skills nativas: hash do conteúdo embarcado quando foi copiado. */
        const val BUILTIN_MARKER = ".fluwy-builtin"

        /** Lê a pasta; devolve null se não houver SKILL.md. */
        fun read(dir: File, builtIn: Boolean, enabled: Boolean): SkillPackage? {
            val md = File(dir, SKILL_MD).takeIf { it.isFile } ?: return null
            val p = SkillFrontmatter.parse(md.readText())
            val errs = p.errors.toMutableList()
            if (p.name.isNotEmpty() && p.name != dir.name) errs += "O nome no frontmatter (${p.name}) difere da pasta (${dir.name})."
            return SkillPackage(dir.name, p.description, dir, builtIn, enabled, p.license, p.allowedTools, p.metadata, errs, p.sessionId)
        }
    }
}
