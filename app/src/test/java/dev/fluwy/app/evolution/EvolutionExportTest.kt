package dev.fluwy.app.evolution

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipInputStream

class EvolutionExportTest {
    @Test fun zipHasModulesHistoryDiffsReadmeManifestAndExtras() {
        val r = EvolutionRepo(Files.createTempDirectory("evo").toFile())
        r.apply("ordem", "e", listOf(EvolutionRepo.Change("policy/a.json", """{"params":{"order:pdf":2}}"""), EvolutionRepo.Change("ui/theme.json", """{"light":{"accent":"#112233"}}""")), 5)
        r.recordTask(EvoMetric(6, true, 10, 10))
        val skills = Files.createTempDirectory("sk").toFile().also { java.io.File(it, "pdf/SKILL.md").apply { parentFile.mkdirs(); writeText("x") } }
        val out = ByteArrayOutputStream()
        EvolutionExport.write(r, out, "1.0", mapOf("skills" to skills))
        val names = HashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { z -> generateSequence { z.nextEntry }.forEach { names[it.name] = z.readBytes().decodeToString() } }
        listOf("README.md", "MANIFEST.json", "modules/policy/a.json", "modules/ui/theme.json", "history.json", "metrics.json", "extras/skills/pdf/SKILL.md").forEach { assertTrue(it, it in names) }
        assertTrue(names.keys.count { it.startsWith("diffs/") } == 2)
        val man = names["MANIFEST.json"]!!
        assertTrue(man, man.contains("SourceOrder.kt") && man.contains("Theme.kt"))
    }
}
