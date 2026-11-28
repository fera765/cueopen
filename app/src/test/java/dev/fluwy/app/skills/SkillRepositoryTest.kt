package dev.fluwy.app.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SkillRepositoryTest {
    private class FakeAssets(val files: MutableMap<String, String>) : BuiltinSkillSeeder.Assets {
        override fun read(path: String) = files[path]?.toByteArray()
    }
    private fun md(n: String, d: String = "Faz $n. Use quando pedirem $n.") = "---\nname: $n\ndescription: $d\n---\n# $n\nInstruções."

    @Test fun seedsUpdatesAndKeepsUserEdits() {
        val base = Files.createTempDirectory("repo").toFile()
        val root = File(base, "skills"); val state = File(base, "state.json")
        val assets = FakeAssets(mutableMapOf(
            "skills/index.txt" to "version=1\nalfa/SKILL.md\nalfa/scripts/a.py\nbeta/SKILL.md",
            "skills/alfa/SKILL.md" to md("alfa"), "skills/alfa/scripts/a.py" to "print(1)", "skills/beta/SKILL.md" to md("beta"),
        ))
        val repo = SkillRepository(root, state)
        val r1 = repo.seedBuiltins(BuiltinSkillSeeder(root, assets))!!
        assertEquals(setOf("alfa", "beta"), r1.installed.toSet())
        assertTrue(repo.skills.value.all { it.builtIn && it.enabled && it.valid })
        assertNull(repo.seedBuiltins(BuiltinSkillSeeder(root, assets))) // mesma versão: nada a fazer

        File(root, "beta/SKILL.md").writeText(md("beta", "Editada pelo usuário."))
        assets.files["skills/index.txt"] = "version=2\nalfa/SKILL.md\nalfa/scripts/a.py\nbeta/SKILL.md"
        assets.files["skills/alfa/SKILL.md"] = md("alfa", "Nova versão.")
        assets.files["skills/beta/SKILL.md"] = md("beta", "Nova versão.")
        val r2 = repo.seedBuiltins(BuiltinSkillSeeder(root, assets))!!
        assertEquals(listOf("alfa"), r2.updated)
        assertEquals(listOf("beta"), r2.keptEdited)
        assertEquals("Nova versão.", repo.find("alfa")!!.description)
        assertEquals("Editada pelo usuário.", repo.find("beta")!!.description)
    }

    @Test fun enableDisableDeleteAndFind() {
        val base = Files.createTempDirectory("repo").toFile()
        val root = File(base, "skills"); val state = File(base, "state.json")
        val assets = FakeAssets(mutableMapOf("skills/index.txt" to "version=1\nalfa/SKILL.md", "skills/alfa/SKILL.md" to md("alfa")))
        val repo = SkillRepository(root, state)
        repo.seedBuiltins(BuiltinSkillSeeder(root, assets))
        repo.setEnabled("alfa", false)
        assertFalse(SkillRepository(root, state).find("alfa")!!.enabled)
        assertTrue(repo.enabled().isEmpty())
        repo.setEnabled("alfa", true)
        assertEquals("alfa", repo.find("@alfa")!!.name)
        assertEquals("alfa", repo.find("/root/skills/alfa/")!!.name)
        assertTrue(repo.delete("alfa"))
        assets.files["skills/index.txt"] = "version=2\nalfa/SKILL.md"
        repo.seedBuiltins(BuiltinSkillSeeder(root, assets))
        assertNull(repo.find("alfa")) // nativa apagada não volta
    }

    @Test fun loaderListsGuestPaths() {
        val base = Files.createTempDirectory("repo").toFile()
        val dir = File(base, "skills/alfa").apply { mkdirs() }
        File(dir, "SKILL.md").writeText(md("alfa"))
        File(dir, "conhecimento").mkdirs(); File(dir, "conhecimento/guia.md").writeText("x")
        val pkg = SkillPackage.read(dir, builtIn = false, enabled = true)!!
        val v = SkillLoader.vars(pkg)
        assertEquals("/root/skills/alfa", v["path"])
        assertEquals("- /root/skills/alfa/SKILL.md\n- /root/skills/alfa/conhecimento/guia.md", v["tree"])
        assertEquals("# alfa\nInstruções.", v["body"])
        File(dir, "SKILL.md").writeText(md("outro"))
        assertTrue(SkillPackage.read(dir, false, true)!!.errors.any { "difere" in it })
    }
}
