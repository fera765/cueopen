package dev.fluwy.app.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SkillZipImporterTest {
    private val skillMd = "---\nname: minha-skill\ndescription: Faz algo. Use quando pedirem algo.\n---\n# Minha skill\nPasso 1."

    private fun zip(vararg files: Pair<String, ByteArray>, extra: Map<String, ByteArray> = emptyMap()): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            files.forEach { (n, b) -> z.putNextEntry(ZipEntry(n).apply { extra[n]?.let { setExtra(it) } }); z.write(b); z.closeEntry() }
        }
        return bos.toByteArray()
    }
    private fun s(t: String) = t.toByteArray()
    private fun tmp(): File = Files.createTempDirectory("skills").toFile()

    @Test fun installsFromSingleFolder() {
        val root = tmp()
        val r = SkillZipImporter.import(zip("minha-skill/SKILL.md" to s(skillMd), "minha-skill/scripts/x.py" to s("print(1)"), "__MACOSX/._x" to s("lixo")), root) { false }
        assertTrue(r.toString(), r is SkillZipImporter.Result.Ok)
        assertTrue(File(root, "minha-skill/scripts/x.py").isFile)
        assertEquals(listOf("SKILL.md", "scripts/x.py"), (r as SkillZipImporter.Result.Ok).files)
    }

    @Test fun installsFromRootAndRejectsDuplicate() {
        val root = tmp()
        val repo = SkillRepository(root, File(root.parentFile, root.name + ".json"))
        assertTrue(repo.importZip(zip("SKILL.md" to s(skillMd))) is SkillZipImporter.Result.Ok)
        assertEquals(listOf("minha-skill"), repo.skills.value.map { it.name })
        val dup = repo.importZip(zip("SKILL.md" to s(skillMd)))
        assertTrue(dup is SkillZipImporter.Result.Failed && dup.errors.single().contains("Já existe"))
    }

    @Test fun rejectsZipSlip() {
        val root = tmp()
        listOf("../evil.sh", "minha-skill/../../evil.sh", "/etc/passwd", "C:/x.txt").forEach { bad ->
            val r = SkillZipImporter.import(zip("SKILL.md" to s(skillMd), bad to s("x")), root) { false }
            assertTrue("aceitou $bad", r is SkillZipImporter.Result.Failed)
        }
        assertTrue(File(root.parentFile, "evil.sh").exists().not())
        assertEquals(0, root.listFiles()!!.size)
    }

    @Test fun rejectsStructureAndContentProblems() {
        val root = tmp()
        fun failed(z: ByteArray) = SkillZipImporter.import(z, root) { false } is SkillZipImporter.Result.Failed
        assertTrue(failed(zip("a/SKILL.md" to s(skillMd), "b/SKILL.md" to s(skillMd))))
        assertTrue(failed(zip("README.md" to s("oi"))))
        assertTrue(failed(zip("SKILL.md" to s("sem frontmatter"))))
        assertTrue(failed(zip("SKILL.md" to s(skillMd), "bin/tool" to byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 1))))
        assertTrue(failed(zip("SKILL.md" to s(skillMd), "x.exe" to s("MZ"))))
        assertTrue(failed(zip("SKILL.md" to s(skillMd), ".env" to s("K=1"))))
        assertTrue(failed(byteArrayOf(1, 2, 3)))
        assertTrue(failed(zip("SKILL.md" to s(skillMd), "big.txt" to ByteArray((SkillZipImporter.MAX_FILE_BYTES + 1).toInt()))))
        val many = (0..SkillZipImporter.MAX_FILES).map { "f$it.md" to s("x") }.toTypedArray()
        assertTrue(failed(zip("SKILL.md" to s(skillMd), *many)))
        // link simbólico (modo S_IFLNK no extra field ASi Unix 0x756e)
        val asi = byteArrayOf(0x6e, 0x75, 10, 0, 0, 0, 0, 0, 0xff.toByte(), 0xa1.toByte(), 0, 0, 0, 0)
        assertTrue(failed(zip("SKILL.md" to s(skillMd), "link" to s("/etc/passwd"), extra = mapOf("link" to asi))))
        assertEquals(0, root.listFiles()!!.size)
    }

    @Test fun reportIsReadable() {
        val r = SkillZipImporter.import(zip("README.md" to s("oi")), tmp()) { false }
        assertTrue(SkillZipImporter.report(r).startsWith("Não foi possível importar a skill:\n• "))
    }
}
