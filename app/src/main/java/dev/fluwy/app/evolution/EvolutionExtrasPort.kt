package dev.fluwy.app.evolution

import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.WebApi
import dev.fluwy.app.workflow.Workflow
import dev.fluwy.app.workflow.WorkflowStore
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Liga o histórico versionado da camada às lojas reais: Web APIs do usuário/IA (com o código JS), skills
 * (arquivos), workflows e lições. Restaurar usa as próprias lojas; nada aqui toca prompts do sistema, ferramentas,
 * cofre, confirmações ou guardas.
 */
class EvolutionExtrasPort(private val filesDir: File) : EvolutionRepo.ExtrasPort {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    private val skills get() = File(filesDir, "skills")
    private val lessons get() = File(File(filesDir, "memories"), dev.fluwy.app.agent.learning.LessonBook.DIR.removePrefix("/memories/").trimStart('/'))

    private fun files(prefix: String, dir: File): Map<String, String> =
        if (!dir.isDirectory) emptyMap() else dir.walkTopDown().filter { it.isFile && it.length() <= EvolutionRepo.MAX_EXTRA_CHARS }.take(400)
            .associate { "$prefix${it.relativeTo(dir).invariantSeparatorsPath}" to it.readText() }

    override fun snapshot(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        FluwyApp.instance.store.state.value.webApis.filter { !it.builtin }.forEach { w ->
            // Estatísticas de execução mudam a cada uso; só a definição (código, parâmetros, descrição) é versionada.
            out["${EvolutionRepo.EXTRAS}webapi/${w.slug}.json"] = json.encodeToString(WebApi.serializer(), w.copy(runs = 0, errors = 0, lastError = "", lastRunAt = null, failStreak = 0))
        }
        WorkflowStore.flows.value.forEach { f -> out["${EvolutionRepo.EXTRAS}workflow/${f.id}.json"] = json.encodeToString(Workflow.serializer(), f) }
        out += files("${EvolutionRepo.EXTRAS}skill/", skills)
        out += files("${EvolutionRepo.EXTRAS}licao/", lessons)
        return out
    }

    override fun restore(path: String, content: String?) {
        val rel = path.removePrefix(EvolutionRepo.EXTRAS)
        val kind = rel.substringBefore('/'); val name = rel.substringAfter('/')
        require(!name.contains("..")) { "caminho inválido" }
        when (kind) {
            "webapi" -> {
                val store = FluwyApp.instance.store
                if (content == null) store.deleteWebApi(name.removeSuffix(".json"))
                else {
                    val w = json.decodeFromString(WebApi.serializer(), content)
                    val cur = store.state.value.webApis.firstOrNull { it.slug == w.slug }
                    store.upsertWebApi(cur?.let { w.copy(runs = it.runs, errors = it.errors, lastError = it.lastError, lastRunAt = it.lastRunAt, failStreak = it.failStreak) } ?: w)
                }
            }
            "workflow" -> if (content == null) WorkflowStore.delete(name.removeSuffix(".json")) else WorkflowStore.upsert(json.decodeFromString(Workflow.serializer(), content))
            "skill" -> write(File(skills, name), content)
            "licao" -> write(File(lessons, name), content)
        }
    }

    private fun write(f: File, content: String?) { if (content == null) f.delete() else { f.parentFile?.mkdirs(); f.writeText(content) } }
}
