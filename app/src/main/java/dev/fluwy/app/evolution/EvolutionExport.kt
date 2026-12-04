package dev.fluwy.app.evolution

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pacote "melhorias.zip" para o desenvolvedor portar ao código-fonte: modules/, history.json, metrics.json,
 * diffs/<id>.diff, extras (skills/APIs/workflows/lições alterados, quando passados), README.md e MANIFEST.json.
 */
object EvolutionExport {
    /** Ponto do código Kotlin que cada chave/módulo sobrepõe. */
    private val TARGETS = linkedMapOf(
        "order:" to "app/src/main/java/dev/fluwy/app/agent/SourceOrder.kt (sortTools) via AgentLearning.param",
        "skill:" to "app/src/main/java/dev/fluwy/app/agent/learning/SkillRanker.kt (rank) via AgentLearning.param",
        "timeout:webapi:" to "app/src/main/java/dev/fluwy/app/browser/WebApiRunner.kt (TuneHooks.timeoutFactor)",
        "retries:webapi:" to "app/src/main/java/dev/fluwy/app/browser/WebApiRunner.kt (TuneHooks.extraRetries)",
        "poll:" to "app/src/main/java/dev/fluwy/app/webhooks/WebhookPollPolicy.kt (TuneHooks.pollFactor)",
        "compact:factor" to "app/src/main/java/dev/fluwy/app/agent/MemoryHygiene.kt (shouldCompact)",
        "model" to "app/src/main/java/dev/fluwy/app/agent/learning/AgentLearning.kt (preferredModel)",
    )
    private const val THEME = "app/src/main/java/dev/fluwy/app/ui/theme/Theme.kt (LightFluwy/DarkFluwy, Typography)"
    private const val COMPONENTS = "app/src/main/java/dev/fluwy/app/ui/components (FluwyCard e afins)"

    fun targetsFor(path: String, content: String?): List<String> = when {
        path == "ui/theme.json" -> listOf(THEME)
        path == "ui/components.json" -> listOf(COMPONENTS)
        path.startsWith(EvolutionRepo.EXTRAS) -> listOf("dados do app (Web API/skill/workflow/lição), não código: ${path.removePrefix(EvolutionRepo.EXTRAS)}")
        content == null -> emptyList()
        else -> TARGETS.filter { (k, _) -> content.contains("\"$k") }.values.toList().ifEmpty { listOf("app/src/main/java/dev/fluwy/app/agent/learning/AgentLearning.kt") }
    }

    fun manifest(repo: EvolutionRepo, appVersion: String): String = Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), buildJsonObject {
        put("format", "fluwy-evolution/1"); put("appVersion", appVersion)
        putJsonArray("modules") {
            repo.modules().forEach { p -> val c = repo.read(p)
                add(buildJsonObject {
                    put("path", "modules/$p")
                    put("kotlinTargets", buildJsonArray { targetsFor(p, c).forEach { add(JsonPrimitive(it)) } })
                    put("commits", buildJsonArray { repo.history().filter { it.path == p }.forEach { add(JsonPrimitive(it.id)) } })
                })
            }
        }
    })

    fun readme(repo: EvolutionRepo): String = buildString {
        val h = repo.history()
        append("# Melhorias da camada evolutiva do Fluwy\n\n")
        append("Gerado no aparelho. Cada módulo em `modules/` sobrepõe um ponto do código Kotlin (veja `MANIFEST.json`).\n")
        append("Para incorporar: aplique os valores no ponto indicado, rode os testes e apague o módulo.\n\n## Mudanças\n\n")
        h.forEach { c -> append("- `${c.id}` ${c.status} — ${c.path}: ${c.goal}").append(c.note.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()).append('\n') }
        if (h.isEmpty()) append("(nenhuma)\n")
    }

    /** Escreve o ZIP. [extras]: pasta no zip → pasta local (ex.: "skills" → filesDir/skills). */
    fun write(repo: EvolutionRepo, out: OutputStream, appVersion: String, extras: Map<String, File> = emptyMap()) {
        ZipOutputStream(out).use { z ->
            fun put(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
            put("README.md", readme(repo).toByteArray())
            put("MANIFEST.json", manifest(repo, appVersion).toByteArray())
            repo.modules().forEach { p -> repo.read(p)?.let { put("modules/$p", it.toByteArray()) } }
            File(repo.root, "history.json").takeIf { it.isFile }?.let { put("history.json", it.readBytes()) }
            File(repo.root, "extras-snapshot.json").takeIf { it.isFile }?.let { put("extras-snapshot.json", it.readBytes()) }
            File(repo.root, "metrics.json").takeIf { it.isFile }?.let { put("metrics.json", it.readBytes()) }
            repo.history().forEach { put("diffs/${it.id}.diff", it.diff.toByteArray()) }
            extras.forEach { (name, dir) ->
                if (dir.isDirectory) dir.walkTopDown().filter { it.isFile && it.length() < 2_000_000 }.take(500)
                    .forEach { put("extras/$name/" + it.relativeTo(dir).invariantSeparatorsPath, it.readBytes()) }
            }
        }
    }
}
