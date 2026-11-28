package dev.fluwy.app.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Valida TODAS as skills nativas embarcadas em assets/skills (geradas por tools/skills/build_skills.py). */
class BuiltinSkillsAssetsTest {
    private val root = listOf(File("src/main/assets/skills"), File("app/src/main/assets/skills")).first { it.isDirectory }
    private val dirs = root.listFiles()!!.filter { it.isDirectory }.sortedBy { it.name }

    @Test fun has56ValidSkills() {
        assertEquals(56, dirs.size)
        val problems = mutableListOf<String>()
        for (d in dirs) {
            val md = File(d, "SKILL.md")
            if (!md.isFile) { problems += "${d.name}: sem SKILL.md"; continue }
            val p = SkillFrontmatter.parse(md.readText())
            p.errors.forEach { problems += "${d.name}: $it" }
            if (p.name != d.name) problems += "${d.name}: name '${p.name}' difere da pasta"
            if (!p.description.contains("Use quando")) problems += "${d.name}: descrição não diz quando usar"
            if (p.description.length < 80) problems += "${d.name}: descrição curta demais"
            listOf("## Fluxo de trabalho", "## Critérios de qualidade", "## Formato de saída", "## Limites e segurança").forEach {
                if (it !in p.body) problems += "${d.name}: falta a seção '$it'"
            }
            // Arquivos citados no corpo existem.
            Regex("`((?:conhecimento|scripts|assets)/[^`\\s]+)`").findAll(p.body).forEach { m ->
                if (!File(d, m.groupValues[1]).isFile) problems += "${d.name}: cita ${m.groupValues[1]}, que não existe"
            }
            val kb = File(d, "conhecimento").listFiles().orEmpty().filter { it.name.endsWith(".md") }
            if (kb.size !in 1..3) problems += "${d.name}: ${kb.size} referência(s) em conhecimento/ (esperado 1–3)"
            // Pacote passa pelas mesmas regras de importação.
            val pkg = SkillPackage.read(d, builtIn = true, enabled = true)!!
            pkg.errors.forEach { problems += "${d.name}: $it" }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test fun indexListsEveryFileAndOnlyThose() {
        val lines = File(root, "index.txt").readLines().filter { it.isNotBlank() }
        assertTrue(lines.first().startsWith("version="))
        val listed = lines.drop(1).toSet()
        val actual = dirs.flatMap { d -> d.walkTopDown().filter { it.isFile }.map { d.name + "/" + it.relativeTo(d).invariantSeparatorsPath } }.toSet()
        assertEquals(actual, listed)
        listed.forEach { assertTrue(it, SkillZipImporter.safeRelative(it)) }
    }

    @Test fun seederInstallsAllFromAssets() {
        val base = java.nio.file.Files.createTempDirectory("seed").toFile()
        val repo = SkillRepository(File(base, "skills"), File(base, "state.json"))
        val r = repo.seedBuiltins(BuiltinSkillSeeder(repo.root, object : BuiltinSkillSeeder.Assets {
            override fun read(path: String) = File(root.parentFile, path).takeIf { it.isFile }?.readBytes()
        }))!!
        assertEquals(56, r.installed.size)
        assertEquals(56, repo.enabled().size)
    }
}
