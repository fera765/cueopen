package dev.fluwy.app.skills.creator

import dev.fluwy.app.prompts.Prompts
import dev.fluwy.app.skills.SkillFrontmatter
import java.io.File

/**
 * Etapa 2: gera os arquivos da skill, valida (frontmatter, caminhos, tamanho) e grava na pasta de rascunho.
 * Arquivos inválidos voltam uma vez ao modelo com os erros ([MAX_FIXES]).
 */
class SkillGenerator(private val model: CreatorModel, private val meter: TokenMeter) {
    /** Skill MÍNIMA que resolve os [cases] já escritos (evals primeiro). Sem casos (modo rápido), só pelo plano. */
    suspend fun generate(request: String, plan: SkillPlan, cases: List<TestCase> = emptyList()): Map<String, String> {
        val evals = cases.joinToString("\n") { (if (it.shouldTrigger) "[deve acionar] " else "[NÃO deve acionar] ") + it.prompt.take(300) +
            (if (it.criteria.isEmpty()) "" else " — critérios: " + it.criteria.joinToString("; ")) }.ifBlank { "(sem casos)" }
        val r = model.complete(null, Prompts.render("skill_creator.generate", mapOf("request" to request, "plan" to plan.raw, "name" to plan.name, "evals" to evals)), 12_000, json = true)
        meter.add(r.tokens)
        return fixUntilValid(CreatorJson.files(r.text), plan.name)
    }

    suspend fun revise(request: String, name: String, files: Map<String, String>, score: String, failures: String, strict: Boolean = true): Map<String, String> {
        val r = model.complete(null, Prompts.render("skill_creator.revise", mapOf("request" to request, "name" to name, "score" to score,
            "failures" to failures, "files" to CreatorJson.encodeFiles(files))), 12_000, json = true)
        meter.add(r.tokens)
        val next = CreatorJson.files(r.text)
        // Revisão ilegível: mantém a versão anterior (a rodada seguinte avalia de novo).
        // strict = false (modo rápido): devolve a revisão mesmo com erros, para o chamador revalidar a estrutura.
        return if (next.isEmpty()) files else fixUntilValid(next, name).let { if (!strict || validate(it, name).isEmpty()) it else files }
    }

    /** Otimização da description para acionamento: só muda o frontmatter (o corpo já passa na execução). */
    suspend fun optimizeDescription(name: String, files: Map<String, String>, failures: String, cases: List<TestCase>): Map<String, String> {
        val md = files["SKILL.md"] ?: return files
        val fm = SkillFrontmatter.parse(md)
        val r = model.complete(null, Prompts.render("skill_creator.description", mapOf("name" to name, "description" to fm.description, "failures" to failures,
            "should" to cases.filter { it.shouldTrigger }.joinToString("\n") { "- " + it.prompt.take(200) },
            "should_not" to cases.filter { !it.shouldTrigger }.joinToString("\n") { "- " + it.prompt.take(200) })), 1_500, json = true)
        meter.add(r.tokens)
        val desc = CreatorJson.str(CreatorJson.obj(r.text), "description").replace(Regex("\\s+"), " ").trim().take(SkillFrontmatter.DESCRIPTION_MAX)
        if (desc.isBlank()) return files
        val next = files + ("SKILL.md" to replaceDescription(md, desc))
        return next.takeIf { validate(it, name).isEmpty() } ?: files
    }

    /** Modo edição: mudanças mínimas pedidas pelo usuário. Devolve os arquivos completos (alterados + mantidos) e o resumo. */
    suspend fun edit(request: String, name: String, files: Map<String, String>, failures: String = ""): Pair<Map<String, String>, String> {
        val r = model.complete(null, Prompts.render("skill_creator.edit", mapOf("request" to request, "name" to name,
            "files" to CreatorJson.encodeFiles(SkillEvals.skillOnly(files)), "failures" to failures), mapOf("retry" to failures.isNotBlank())), 12_000, json = true)
        meter.add(r.tokens)
        val o = CreatorJson.obj(r.text)
        val changed = CreatorJson.files(r.text).filterKeys { !it.startsWith("evals/") }
        val deleted = CreatorJson.list(o, "deleted").filter { it != "SKILL.md" && !it.startsWith("evals/") }.toSet()
        if (changed.isEmpty() && deleted.isEmpty()) return files to ""
        val merged = (files - deleted) + changed
        return fixUntilValid(merged, name) to CreatorJson.str(o, "summary").take(1_000)
    }

    private suspend fun fixUntilValid(start: Map<String, String>, name: String): Map<String, String> {
        var files = start
        repeat(MAX_FIXES) {
            val errs = validate(files, name)
            if (errs.isEmpty() || meter.exhausted) return files
            val r = model.complete(null, Prompts.render("skill_creator.fix_invalid", mapOf("errors" to errs.joinToString("\n") { "- $it" }, "files" to CreatorJson.encodeFiles(files))), 12_000, json = true)
            meter.add(r.tokens)
            CreatorJson.files(r.text).takeIf { it.isNotEmpty() }?.let { files = it }
        }
        return files
    }

    companion object {
        const val MAX_FIXES = 2
        const val MAX_SKILL_MD_LINES = 500
        const val MAX_FILE_CHARS = 200_000
        const val MAX_FILES = 40
        private val ALLOWED_DIRS = setOf("conhecimento", "scripts", "assets", "evals")

        /** Troca a linha description do frontmatter (aspas duplas, escapadas). */
        fun replaceDescription(md: String, desc: String): String {
            val q = "description: \"" + desc.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
            val re = Regex("(?m)^description:[ \\t]*.*(?:\\n[ \\t]+\\S.*)*$")
            return if (re.containsMatchIn(md)) md.replaceFirst(re, Regex.escapeReplacement(q)) else md
        }

        /** Erros em pt-BR; vazio = pode gravar. */
        fun validate(files: Map<String, String>, name: String): List<String> {
            val errs = mutableListOf<String>()
            val md = files["SKILL.md"] ?: return listOf("Falta o arquivo SKILL.md na raiz.")
            val p = SkillFrontmatter.parse(md)
            errs += p.errors
            if (p.name.isNotEmpty() && p.name != name) errs += "O name do frontmatter precisa ser \"$name\" (veio \"${p.name}\")."
            if (md.lines().size > MAX_SKILL_MD_LINES) errs += "SKILL.md tem ${md.lines().size} linhas; mova detalhes para conhecimento/ (máx. $MAX_SKILL_MD_LINES)."
            if (files.size > MAX_FILES) errs += "Arquivos demais (${files.size}; máx. $MAX_FILES)."
            files.forEach { (path, content) ->
                if (!safePath(path)) errs += "Caminho não permitido: $path (use SKILL.md, conhecimento/, scripts/, assets/ ou evals/)."
                if (content.length > MAX_FILE_CHARS) errs += "Arquivo grande demais: $path."
            }
            return errs
        }

        fun safePath(path: String): Boolean {
            if (path == "SKILL.md") return true
            if (path.startsWith("/") || path.contains('\\') || path.contains('\u0000')) return false
            val parts = path.split('/')
            return parts.size >= 2 && parts.first() in ALLOWED_DIRS && parts.none { it.isBlank() || it == "." || it == ".." || it.startsWith(".") }
        }

        /** Grava os arquivos em [dir] (apagando o conteúdo anterior do rascunho). */
        fun writeDraft(dir: File, files: Map<String, String>) {
            dir.deleteRecursively(); dir.mkdirs()
            files.filterKeys { safePath(it) }.forEach { (p, c) -> File(dir, p).apply { parentFile?.mkdirs() }.writeText(c) }
        }
    }
}
