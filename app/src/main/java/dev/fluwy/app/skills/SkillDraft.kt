package dev.fluwy.app.skills

import java.io.File

/**
 * "Nova skill" pelo editor: modelo de SKILL.md e criação validada. A pasta só aparece na biblioteca depois que o
 * frontmatter passa em [SkillFrontmatter] e o nome não colide; a gravação usa pasta temporária e renomeia no fim.
 */
object SkillDraft {
    val TEMPLATE = """---
name: minha-skill
description: Diga o que a skill faz e QUANDO o agente deve usá-la (ex.: "Gera roteiros curtos de vídeo. Use quando o usuário pedir roteiro, script ou VSL.").
---

# Minha skill

## Quando usar
- Descreva os pedidos que devem acionar esta skill.

## Passo a passo
1. Primeiro passo.
2. Segundo passo.

## Arquivos
- `conhecimento/` referências carregadas só quando necessário.
- `scripts/` código executável pelo terminal (ex.: `python3 /root/skills/minha-skill/scripts/gerar.py`).
"""

    sealed class Result {
        data class Ok(val name: String) : Result()
        data class Failed(val errors: List<String>) : Result()
    }

    /** Valida [skillMd] e cria `root/<name>/SKILL.md` (+ pastas padrão vazias). [exists] checa colisão na biblioteca. */
    fun create(root: File, skillMd: String, exists: (String) -> Boolean): Result {
        val p = SkillFrontmatter.parse(skillMd)
        if (!p.ok) return Result.Failed(p.errors)
        if (exists(p.name) || File(root, p.name).exists())
            return Result.Failed(listOf("Já existe uma skill chamada \"${p.name}\". Mude o 'name' no frontmatter."))
        root.mkdirs()
        val tmp = File(root, ".new-${System.nanoTime()}")
        return try {
            tmp.mkdirs()
            File(tmp, SkillPackage.SKILL_MD).writeText(skillMd)
            listOf("scripts", "conhecimento").forEach { File(tmp, it).mkdirs() }
            if (!tmp.renameTo(File(root, p.name))) Result.Failed(listOf("Não consegui gravar a skill."))
            else Result.Ok(p.name)
        } finally { if (tmp.exists()) tmp.deleteRecursively() }
    }

    /** Ao salvar o SKILL.md de uma skill existente: o nome no frontmatter precisa continuar igual ao da pasta. */
    fun checkEdit(folderName: String, skillMd: String): List<String> {
        val p = SkillFrontmatter.parse(skillMd)
        val errs = p.errors.toMutableList()
        if (p.name.isNotEmpty() && p.name != folderName) errs += "O 'name' (${p.name}) precisa ser igual ao nome da pasta ($folderName)."
        return errs
    }
}
