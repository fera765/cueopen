package dev.fluwy.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AppUpdateTest {
    private fun zip(entries: Map<String, String>): ByteArrayInputStream {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z -> entries.forEach { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() } }
        return ByteArrayInputStream(bos.toByteArray())
    }

    private fun tmp() = java.io.File(System.getProperty("java.io.tmpdir"), "upd_test_" + System.nanoTime()).apply { mkdirs() }

    @Test fun validBundleReachesDoneAndParsesManifest() {
        val input = zip(mapOf("update.json" to """{"format":"fluwy-update/1","name":"Pacote X","version":"2.0","changelog":["melhoria A"]}"""))
        val r = AppUpdate.install(input, tmp(), appliers = emptyList())
        assertEquals(AppUpdate.Phase.DONE, r.phase)
        assertEquals("Pacote X", r.manifest?.name)
        assertEquals(listOf("melhoria A"), r.changelog)
    }

    @Test fun wrongFormatFails() {
        val input = zip(mapOf("update.json" to """{"format":"outro/9"}"""))
        val r = AppUpdate.install(input, tmp(), appliers = emptyList())
        assertEquals(AppUpdate.Phase.ERROR, r.phase)
        assertTrue(r.error!!.contains("formato"))
    }

    @Test fun missingManifestFails() {
        val input = zip(mapOf("prompts/x.md" to "oi"))
        val r = AppUpdate.install(input, tmp(), appliers = emptyList())
        assertEquals(AppUpdate.Phase.ERROR, r.phase)
        assertTrue(r.error!!.contains("update.json"))
    }

    @Test fun zipSlipIsRejected() {
        val input = zip(mapOf("update.json" to """{"format":"fluwy-update/1"}""", "../evil.txt" to "x"))
        val r = AppUpdate.install(input, tmp(), appliers = emptyList())
        assertEquals(AppUpdate.Phase.ERROR, r.phase)
    }
}
