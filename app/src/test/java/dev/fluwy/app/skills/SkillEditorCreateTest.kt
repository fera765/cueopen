package dev.fluwy.app.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SkillEditorCreateTest {
    private fun tmp(): File = Files.createTempDirectory("skills").toFile()
    private val ok = "---\nname: meu-roteiro\ndescription: Gera roteiros curtos. Use quando pedirem roteiro.\n---\n\n# Roteiro\nPasso 1.\n"

    @Test fun templateIsValidExceptPlaceholderName() {
        val p = SkillFrontmatter.parse(SkillDraft.TEMPLATE)
        assertTrue(p.errors.toString(), p.ok)
        assertEquals("minha-skill", p.name)
    }

    @Test fun createsFolderWhenValid() {
        val root = tmp()
        val repo = SkillRepository(File(root, "skills"), File(root, "state.json"))
        val r = repo.createFromEditor(ok)
        assertTrue(r is SkillDraft.Result.Ok)
        val sk = repo.find("meu-roteiro")!!
        assertTrue(sk.valid)
        assertTrue(File(sk.dir, "scripts").isDirectory && File(sk.dir, "conhecimento").isDirectory)
        assertFalse(root.resolve("skills").listFiles()!!.any { it.name.startsWith(".new-") })
    }

    @Test fun rejectsInvalidFrontmatterAndDuplicates() {
        val root = tmp()
        val repo = SkillRepository(File(root, "skills"), File(root, "state.json"))
        val bad = repo.createFromEditor("---\nname: Nome Ruim\ndescription: x\n---\ncorpo")
        assertTrue(bad is SkillDraft.Result.Failed)
        assertTrue(repo.skills.value.isEmpty())
        assertTrue(repo.createFromEditor(ok) is SkillDraft.Result.Ok)
        val dup = repo.createFromEditor(ok) as SkillDraft.Result.Failed
        assertTrue(dup.errors.single().contains("Já existe"))
    }

    @Test fun editMustKeepFolderName() {
        assertTrue(SkillDraft.checkEdit("meu-roteiro", ok).isEmpty())
        assertTrue(SkillDraft.checkEdit("outro", ok).any { it.contains("pasta") })
    }

    @Test fun fileManagerStaysInsideSkill() {
        val dir = tmp().resolve("s").apply { mkdirs() }
        File(dir, "SKILL.md").writeText(ok)
        assertTrue(SkillFiles.createFolder(dir, "", "scripts").isSuccess)
        assertTrue(SkillFiles.createFile(dir, "scripts", "a.py", "print(1)").isSuccess)
        assertTrue(SkillFiles.createFile(dir, "", "../fora.txt").isFailure)
        assertTrue(SkillFiles.resolve(dir, "../x") == null)
        assertTrue(SkillFiles.delete(dir, "SKILL.md").isFailure)
        assertEquals("scripts/b.py", SkillFiles.rename(dir, "scripts/a.py", "b.py").getOrThrow())
        assertEquals("print(1)", SkillFiles.read(dir, "scripts/b.py").getOrThrow())
        assertEquals(listOf("scripts", "scripts/b.py", "SKILL.md"), SkillFiles.tree(dir).map { it.path })
        val zip = SkillFiles.zip(dir)
        val v = SkillZipImporter.validate(zip)
        assertFalse(v.toString(), v is SkillZipImporter.Validated.Bad)
    }
}
