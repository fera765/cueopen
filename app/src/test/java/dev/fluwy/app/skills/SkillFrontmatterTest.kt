package dev.fluwy.app.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillFrontmatterTest {
    private fun md(fm: String, body: String = "# Corpo\nFaça X.") = "---\n$fm\n---\n$body"

    @Test fun parsesValidSkill() {
        val p = SkillFrontmatter.parse(md("name: meu-relatorio\ndescription: \"Gera relatórios. Use quando pedirem um relatório.\"\nlicense: MIT\nallowed-tools: [shell, file_read]\nmetadata:\n  versao: \"1.2\"\n  autor: fluwy"))
        assertTrue(p.errors.toString(), p.ok)
        assertEquals("meu-relatorio", p.name)
        assertEquals("Gera relatórios. Use quando pedirem um relatório.", p.description)
        assertEquals("MIT", p.license)
        assertEquals(listOf("shell", "file_read"), p.allowedTools)
        assertEquals(mapOf("versao" to "1.2", "autor" to "fluwy"), p.metadata)
        assertEquals("# Corpo\nFaça X.", p.body)
    }

    @Test fun blockScalarsAndLists() {
        val p = SkillFrontmatter.parse(md("name: a1\ndescription: >\n  Linha um\n  linha dois.\nallowed-tools:\n  - shell\n  - file_read"))
        assertTrue(p.errors.toString(), p.ok)
        assertEquals("Linha um linha dois.", p.description)
        assertEquals(listOf("shell", "file_read"), p.allowedTools)
    }

    @Test fun rejectsBadNames() {
        listOf("Meu Nome", "meu_nome", "-a", "a-", "a--b", "x".repeat(65), "claude-helper", "anthropic-x", "").forEach { n ->
            val p = SkillFrontmatter.parse(md("name: $n\ndescription: ok"))
            assertFalse("aceitou '$n'", p.ok)
        }
        assertTrue(SkillFrontmatter.isValidName("a-1-b"))
        assertFalse(SkillFrontmatter.isValidName("A"))
    }

    @Test fun rejectsMissingOrBadDescriptionAndUnknownKeys() {
        assertFalse(SkillFrontmatter.parse(md("name: a")).ok)
        assertFalse(SkillFrontmatter.parse(md("name: a\ndescription: ${"x".repeat(1025)}")).ok)
        assertFalse(SkillFrontmatter.parse(md("name: a\ndescription: usa <b>tags</b>")).ok)
        val p = SkillFrontmatter.parse(md("name: a\ndescription: ok\nversion: 2"))
        assertTrue(p.errors.any { "version" in it })
        assertFalse(SkillFrontmatter.parse("# sem frontmatter").ok)
        assertFalse(SkillFrontmatter.parse(md("name: a\ndescription: ok", "")).ok)
        assertFalse(SkillFrontmatter.parse(md("name: a\nname: b\ndescription: ok")).ok)
    }

    @Test fun `regras do quick_validate da Anthropic`() {
        assertFalse(SkillFrontmatter.parse(md("name: a\ndescription: use quando a > b")).ok)
        assertFalse(SkillFrontmatter.parse(md("name: a--b\ndescription: ok")).ok)
        assertFalse(SkillFrontmatter.parse(md("name: -a\ndescription: ok")).ok)
        assertFalse(SkillFrontmatter.parse(md("name: a\ndescription: ok\nversion: 1")).ok)
        assertTrue(SkillFrontmatter.parse(md("name: a\ndescription: ok\ncompatibility: requer python3")).ok)
        assertFalse(SkillFrontmatter.parse(md("name: a\ndescription: ok\ncompatibility: " + "x".repeat(501))).ok)
        assertFalse(SkillFrontmatter.parse(md("name: a\ndescription: " + "x".repeat(1025))).ok)
        assertTrue(SkillFrontmatter.parse(md("name: " + "a".repeat(64) + "\ndescription: ok")).ok)
        assertFalse(SkillFrontmatter.parse(md("name: " + "a".repeat(65) + "\ndescription: ok")).ok)
    }

    @Test fun `pacote skill exclui evals e lixo como o package_skill`() {
        assertTrue(SkillFiles.excludedFromPackage("evals/evals.json"))
        assertFalse(SkillFiles.excludedFromPackage("conhecimento/evals/x.md"))
        assertTrue(SkillFiles.excludedFromPackage("scripts/__pycache__/a.pyc"))
        assertTrue(SkillFiles.excludedFromPackage("scripts/x.pyc"))
        assertTrue(SkillFiles.excludedFromPackage("node_modules/a/b.js"))
        assertTrue(SkillFiles.excludedFromPackage(".DS_Store"))
        assertFalse(SkillFiles.excludedFromPackage("scripts/run.py"))
        val dir = kotlin.io.path.createTempDirectory().toFile().resolve("minha-skill").apply { mkdirs() }
        dir.resolve("SKILL.md").writeText("---\nname: minha-skill\ndescription: ok\n---\ncorpo")
        dir.resolve("evals").mkdirs(); dir.resolve("evals/evals.json").writeText("{}")
        val names = mutableListOf<String>()
        java.util.zip.ZipInputStream(SkillFiles.zip(dir).inputStream()).use { z -> generateSequence { z.nextEntry }.forEach { names += it.name } }
        assertEquals(listOf("minha-skill/SKILL.md"), names)
    }
}
