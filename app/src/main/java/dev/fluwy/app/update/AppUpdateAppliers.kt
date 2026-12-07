package dev.fluwy.app.update

import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.Connector
import dev.fluwy.app.data.ScheduledTask
import dev.fluwy.app.data.WebApi
import dev.fluwy.app.prompts.PromptCatalog
import dev.fluwy.app.prompts.Prompts
import dev.fluwy.app.workflow.Workflow
import dev.fluwy.app.workflow.WorkflowStore
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/** Um domínio atualizável pelo pacote. [present] diz se o pacote traz algo para ele; [apply] aplica e relata. */
interface UpdateApplier {
    val id: String
    val title: String
    fun present(root: File): Boolean
    fun apply(root: File, log: (String) -> Unit)
}

/** Registro dos appliers. Para cobrir um novo domínio, basta adicionar um objeto aqui. */
object AppUpdateAppliers {
    private val json get() = AppUpdate.json
    private val store get() = FluwyApp.instance.store
    private val filesDir get() = FluwyApp.instance.filesDir

    val all: List<UpdateApplier> = listOf(
        Prompts_, Skills_, WebApis_, Workflows_, Connectors_, Scheduled_, SettingsApplier_, EvolutionModules_,
    )

    // ---- prompts/<id>.md → override em Prompts (Configurações > Prompts) ----
    private object Prompts_ : UpdateApplier {
        override val id = "prompts"; override val title = "Prompts"
        override fun present(root: File) = AppUpdate.filesUnder(root, "prompts", ".md").isNotEmpty()
        override fun apply(root: File, log: (String) -> Unit) {
            AppUpdate.filesUnder(root, "prompts", ".md").forEach { f ->
                val pid = f.name.removeSuffix(".md")
                if (PromptCatalog.byId(pid) == null) { log("prompt ignorado (id desconhecido): $pid"); return@forEach }
                Prompts.save(pid, f.readText()); log("prompt atualizado: $pid")
            }
            AppUpdate.removals(root, "prompts").forEach { Prompts.reset(it); log("prompt restaurado ao padrão: $it") }
        }
    }

    // ---- skills/<nome>/... → arquivos em filesDir/skills ----
    private object Skills_ : UpdateApplier {
        override val id = "skills"; override val title = "Skills"
        private val dir get() = File(filesDir, "skills")
        override fun present(root: File) = File(root, "skills").isDirectory
        override fun apply(root: File, log: (String) -> Unit) {
            val src = File(root, "skills"); if (!src.isDirectory) return
            src.listFiles()?.filter { it.isDirectory }?.forEach { skill ->
                val dest = File(dir, skill.name)
                skill.walkTopDown().filter { it.isFile }.forEach { f ->
                    val rel = f.relativeTo(skill).invariantSeparatorsPath
                    if (rel.contains("..")) return@forEach
                    File(dest, rel).apply { parentFile?.mkdirs(); writeBytes(f.readBytes()) }
                }
                log("skill instalada/atualizada: ${skill.name}")
            }
            AppUpdate.removals(root, "skills").forEach { name ->
                if (!name.contains("..")) { File(dir, name).deleteRecursively(); log("skill removida: $name") }
            }
        }
    }

    // ---- webapi/<slug>.json → API Hub ----
    private object WebApis_ : UpdateApplier {
        override val id = "webapi"; override val title = "API Hub"
        override fun present(root: File) = AppUpdate.filesUnder(root, "webapi", ".json").isNotEmpty()
        override fun apply(root: File, log: (String) -> Unit) {
            AppUpdate.filesUnder(root, "webapi", ".json").forEach { f ->
                val w = runCatching { json.decodeFromString(WebApi.serializer(), f.readText()) }.getOrNull()
                    ?: return@forEach log("webapi inválida ignorada: ${f.name}")
                val cur = store.state.value.webApis.firstOrNull { it.slug == w.slug }
                // Preserva estatísticas de execução da versão existente; atualiza só a definição.
                store.upsertWebApi(cur?.let { w.copy(runs = it.runs, errors = it.errors, lastError = it.lastError, lastRunAt = it.lastRunAt, failStreak = it.failStreak) } ?: w)
                log("API ${if (cur == null) "adicionada" else "atualizada"}: ${w.slug}")
            }
            AppUpdate.removals(root, "webapi").forEach { store.deleteWebApi(it); log("API removida: $it") }
        }
    }

    // ---- workflows/<id>.json → fluxos ----
    private object Workflows_ : UpdateApplier {
        override val id = "workflows"; override val title = "Fluxos"
        override fun present(root: File) = AppUpdate.filesUnder(root, "workflows", ".json").isNotEmpty()
        override fun apply(root: File, log: (String) -> Unit) {
            AppUpdate.filesUnder(root, "workflows", ".json").forEach { f ->
                val wf = runCatching { json.decodeFromString(Workflow.serializer(), f.readText()) }.getOrNull()
                    ?: return@forEach log("fluxo inválido ignorado: ${f.name}")
                WorkflowStore.upsert(wf); log("fluxo atualizado: ${wf.name.ifBlank { wf.id }}")
            }
            AppUpdate.removals(root, "workflows").forEach { WorkflowStore.delete(it); log("fluxo removido: $it") }
        }
    }

    // ---- connectors/<id>.json → conectores (inclui MCP) ----
    private object Connectors_ : UpdateApplier {
        override val id = "connectors"; override val title = "Conectores e MCP"
        override fun present(root: File) = AppUpdate.filesUnder(root, "connectors", ".json").isNotEmpty()
        override fun apply(root: File, log: (String) -> Unit) {
            AppUpdate.filesUnder(root, "connectors", ".json").forEach { f ->
                val c = runCatching { json.decodeFromString(Connector.serializer(), f.readText()) }.getOrNull()
                    ?: return@forEach log("conector inválido ignorado: ${f.name}")
                store.upsertConnector(c); log("conector atualizado: ${c.name.ifBlank { c.id }}")
            }
            AppUpdate.removals(root, "connectors").forEach { store.deleteConnector(it); log("conector removido: $it") }
        }
    }

    // ---- scheduled/<id>.json → agendamentos ----
    private object Scheduled_ : UpdateApplier {
        override val id = "scheduled"; override val title = "Agendamentos"
        override fun present(root: File) = AppUpdate.filesUnder(root, "scheduled", ".json").isNotEmpty()
        override fun apply(root: File, log: (String) -> Unit) {
            AppUpdate.filesUnder(root, "scheduled", ".json").forEach { f ->
                val t = runCatching { json.decodeFromString(ScheduledTask.serializer(), f.readText()) }.getOrNull()
                    ?: return@forEach log("agendamento inválido ignorado: ${f.name}")
                store.upsertScheduled(t); log("agendamento atualizado: ${t.title.ifBlank { t.id }}")
            }
            AppUpdate.removals(root, "scheduled").forEach { store.deleteScheduled(it); log("agendamento removido: $it") }
        }
    }

    // ---- settings.json → ajustes gerais (lista branca de chaves seguras) ----
    private object SettingsApplier_ : UpdateApplier {
        override val id = "settings"; override val title = "Ajustes gerais"
        override fun present(root: File) = File(root, "settings.json").isFile
        override fun apply(root: File, log: (String) -> Unit) {
            val obj = runCatching { json.parseToJsonElement(File(root, "settings.json").readText()) as? JsonObject }.getOrNull()
                ?: return log("settings.json inválido")
            fun i(k: String) = runCatching { obj[k]?.jsonPrimitive?.int }.getOrNull()
            store.updateSettings { s ->
                var r = s
                i("contextBudget")?.let { r = r.copy(contextBudget = it); log("contextBudget = $it") }
                i("keepRecentMessages")?.let { r = r.copy(keepRecentMessages = it); log("keepRecentMessages = $it") }
                i("maxSteps")?.let { r = r.copy(maxSteps = it); log("maxSteps = $it") }
                r
            }
        }
    }

    // ---- evolution/modules/** → políticas da camada evolutiva ----
    private object EvolutionModules_ : UpdateApplier {
        override val id = "evolution"; override val title = "Evolução (políticas)"
        override fun present(root: File) = File(root, "evolution/modules").isDirectory
        override fun apply(root: File, log: (String) -> Unit) {
            val repo = dev.fluwy.app.evolution.Evolution.repo ?: return log("camada de evolução indisponível")
            val src = File(root, "evolution/modules"); if (!src.isDirectory) return
            src.walkTopDown().filter { it.isFile }.forEach { f ->
                val rel = f.relativeTo(src).invariantSeparatorsPath
                if (!dev.fluwy.app.evolution.EvolutionGuard.validPath(rel)) { log("módulo ignorado (inválido): $rel"); return@forEach }
                File(repo.modulesDir, rel).apply { parentFile?.mkdirs(); writeText(f.readText()) }
                log("política atualizada: $rel")
            }
            dev.fluwy.app.evolution.Evolution.reload()
        }
    }
}
