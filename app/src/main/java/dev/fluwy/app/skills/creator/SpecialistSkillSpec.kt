package dev.fluwy.app.skills.creator

import dev.fluwy.app.skills.SkillFrontmatter

/**
 * Estrutura obrigatória da skill de um especialista do exército (padrão Anthropic + pastas do Fluwy):
 * `SKILL.md` + `conhecimento/` (≥1 referência) + `assets/` (≥1 modelo de formato de saída) + `scripts/` quando a
 * tarefa pede algo determinístico. Também barra o que uma skill gerada não pode ter: concessão de permissões
 * (`allowed-tools`) e segredos embutidos. Puro (testável na JVM).
 */
object SpecialistSkillSpec {
    const val KNOWLEDGE = "conhecimento"
    /** Pasta de modelos/templates de saída: o app já usa `assets/` para isso (ver docs/features/skills.md). */
    const val OUTPUT = "assets"
    const val SCRIPTS = "scripts"
    private val SCRIPT_EXT = setOf("py", "sh", "js", "mjs")

    private val DETERMINISTIC = Regex(
        "(?i)(calcul|convert|valid|verific|checa|parse|parser|csv|json|yaml|planilha|deploy|build|compil|teste|test|lint|migra|backup|automat|script|formata|estat|soma|m[eé]dia|regex|docker|ci/cd|pipeline)"
    )

    /** A tarefa pede algo repetível/determinístico (cálculo, conversão, verificação, deploy…)? Então exige scripts/. */
    fun needsScripts(role: String, task: String): Boolean = DETERMINISTIC.containsMatchIn("$role $task")

    /** Erros de estrutura (pt-BR); vazio = completa. [paths] = caminhos relativos dos arquivos da skill. */
    fun missing(paths: Collection<String>, needsScripts: Boolean): List<String> {
        val errs = mutableListOf<String>()
        if ("SKILL.md" !in paths) errs += "Falta o SKILL.md na raiz."
        if (paths.none { it.startsWith("$KNOWLEDGE/") && it.length > KNOWLEDGE.length + 1 })
            errs += "Falta ao menos 1 referência em $KNOWLEDGE/ (ex.: $KNOWLEDGE/guia.md)."
        if (paths.none { it.startsWith("$OUTPUT/") && it.length > OUTPUT.length + 1 })
            errs += "Falta ao menos 1 modelo de saída em $OUTPUT/ (ex.: $OUTPUT/modelo-saida.md)."
        if (needsScripts && paths.none { it.startsWith("$SCRIPTS/") && it.substringAfterLast('.', "").lowercase() in SCRIPT_EXT })
            errs += "A tarefa é determinística: inclua ao menos 1 script em $SCRIPTS/ (.py, .sh ou .js)."
        return errs
    }

    private val SECRET = listOf(
        Regex("sk-[A-Za-z0-9_-]{20,}"), Regex("AKIA[0-9A-Z]{16}"), Regex("gh[pousr]_[A-Za-z0-9]{30,}"),
        Regex("xox[abpr]-[A-Za-z0-9-]{10,}"), Regex("AIza[0-9A-Za-z_-]{30,}"), Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----"),
        Regex("(?i)(password|senha|api[_-]?key|token|secret)\\s*[:=]\\s*[\"']?[A-Za-z0-9_\\-/+]{12,}"),
    )

    /** Regras de segurança: skill gerada não concede permissões nem traz segredos. */
    fun security(files: Map<String, String>): List<String> {
        val errs = mutableListOf<String>()
        files["SKILL.md"]?.let { md ->
            val fm = SkillFrontmatter.parse(md)
            if (fm.allowedTools.isNotEmpty() || Regex("(?m)^allowed-tools:").containsMatchIn(md.substringBefore("\n---", md)))
                errs += "Skill gerada não pode conceder permissões: remova 'allowed-tools' do frontmatter."
        }
        files.forEach { (path, content) ->
            if (SECRET.any { it.containsMatchIn(content) }) errs += "Possível segredo em $path: use um placeholder (ex.: <SUA_CHAVE>)."
        }
        return errs
    }

    /** Tudo que a skill de especialista precisa cumprir além da validação comum do gerador. */
    fun check(files: Map<String, String>, needsScripts: Boolean): List<String> = missing(files.keys, needsScripts) + security(files)
}
