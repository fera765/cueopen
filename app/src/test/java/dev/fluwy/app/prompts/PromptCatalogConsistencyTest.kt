package dev.fluwy.app.prompts

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Todo id usado no código existe no catálogo, e todo default do catálogo é usado (sem órfãos nem legados). */
class PromptCatalogConsistencyTest {
    private val root = File("src/main/java/dev/fluwy/app")
    private val code = root.walkTopDown().filter { it.isFile && it.extension == "kt" && !it.path.contains("/prompts/Defaults") }
        .joinToString("\n") { it.readText() }
    private val ids = PromptCatalog.all.map { it.id }.toSet()

    @Test fun everyUsedIdExists() {
        val used = Regex("Prompts\\.render\\(\\s*\"([^\"]+)\"").findAll(code).map { it.groupValues[1] }.toSet()
        val missing = used - ids
        assertTrue("ids usados sem default: $missing", missing.isEmpty())
    }

    @Test fun noOrphanDefaults() {
        val orphans = ids.filter { "\"$it\"" !in code }
        assertTrue("defaults sem uso: $orphans", orphans.isEmpty())
    }

    @Test fun legacyAgentPromptsAreGone() {
        val legacy = listOf("runner.3", "runner.24", "runner.25", "runner.28", "runner.29", "runner.31")
        assertTrue(legacy.none { it in ids })
        assertTrue(PromptCatalog.all.none { it.group.contains("Catálogo", ignoreCase = true) })
    }
}
