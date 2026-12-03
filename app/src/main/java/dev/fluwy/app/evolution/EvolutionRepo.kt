package dev.fluwy.app.evolution

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/**
 * Repositório local da camada evolutiva em filesDir/evolution/: modules/ (estado atual), history.json (commits com
 * diff e métricas), metrics.json (série de tarefas) e state.json (ligado/módulos desativados). Sem rede, sem GitHub.
 */
class EvolutionRepo(val root: File) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    val modulesDir get() = File(root, "modules")
    private val historyFile get() = File(root, "history.json")
    private val metricsFile get() = File(root, "metrics.json")
    private val stateFile get() = File(root, "state.json")

    data class Change(val path: String, val content: String?)
    data class Result(val ok: Boolean, val message: String, val commits: List<EvoCommit> = emptyList())

    @Synchronized fun history(): List<EvoCommit> = read(historyFile) { json.decodeFromString(ListSerializer(EvoCommit.serializer()), it) } ?: emptyList()
    @Synchronized fun metrics(): List<EvoMetric> = read(metricsFile) { json.decodeFromString(ListSerializer(EvoMetric.serializer()), it) } ?: emptyList()
    @Synchronized fun state(): EvoState = read(stateFile) { json.decodeFromString(EvoState.serializer(), it) } ?: EvoState()
    @Synchronized fun setState(s: EvoState) = write(stateFile, json.encodeToString(EvoState.serializer(), s))

    fun moduleFile(path: String) = File(modulesDir, path)
    fun read(path: String): String? = moduleFile(path).takeIf { EvolutionGuard.validPath(path) && it.isFile }?.readText()
    fun modules(): List<String> = modulesDir.takeIf { it.isDirectory }?.walkTopDown()?.filter { it.isFile }
        ?.map { it.relativeTo(modulesDir).invariantSeparatorsPath }?.filter { EvolutionGuard.validPath(it) }?.sorted()?.toList().orEmpty()

    /** Valida tudo antes de gravar qualquer coisa; cada alteração vira um commit em canário. */
    @Synchronized fun apply(goal: String, evidence: String, changes: List<Change>, now: Long, canaryTasks: (Change) -> Int = { EvoCommit.DEFAULT_CANARY }): Result {
        if (changes.isEmpty()) return Result(false, "nenhuma alteração")
        if (changes.size > 10) return Result(false, "no máximo 10 alterações por vez")
        changes.forEach { c -> EvolutionGuard.check(c.path, c.content).let { if (!it.ok) return Result(false, "RECUSADO: ${it.reason}") } }
        val baseline = Canary.stats(metrics().takeLast(Canary.WINDOW))
        val made = changes.mapNotNull { c ->
            val before = read(c.path)
            if (before == c.content) return@mapNotNull null
            writeModule(c.path, c.content)
            EvoCommit(id(now, c.path, c.content), now, goal.take(300), evidence.take(600), c.path, before, c.content,
                UnifiedDiff.diff(c.path, before, c.content), EvoCommit.CANARIO, canaryTasks(c), 0, baseline)
        }
        if (made.isEmpty()) return Result(false, "nada mudou")
        saveHistory(history() + made)
        return Result(true, "aplicada em canário: " + made.joinToString { "${it.id} ${it.path}" }, made)
    }

    /** Reverte um commit: o módulo volta ao conteúdo anterior e um commit de reversão é registrado. */
    @Synchronized fun revert(id: String, reason: String, now: Long): Result {
        val h = history(); val c = h.firstOrNull { it.id == id } ?: return Result(false, "mudança não encontrada")
        if (c.status == EvoCommit.REVERTIDA) return Result(false, "já revertida")
        val current = read(c.path)
        writeModule(c.path, c.before)
        val r = EvoCommit(id(now, "revert:" + c.path, c.before), now, "Reverter ${c.id}", reason.take(300), c.path, current, c.before,
            UnifiedDiff.diff(c.path, current, c.before), EvoCommit.APLICADA, revertOf = c.id)
        saveHistory(h.map { if (it.id == id) it.copy(status = EvoCommit.REVERTIDA, note = reason.take(300)) else it } + r)
        return Result(true, "revertida", listOf(r))
    }

    /** Registra uma tarefa e fecha canários cuja janela terminou: promove ou reverte pela métrica. */
    @Synchronized fun recordTask(m: EvoMetric): List<Pair<EvoCommit, Canary.Decision>> {
        val all = (metrics() + m).takeLast(MAX_METRICS)
        write(metricsFile, json.encodeToString(ListSerializer(EvoMetric.serializer()), all))
        val out = ArrayList<Pair<EvoCommit, Canary.Decision>>()
        var h = history().map { if (it.status == EvoCommit.CANARIO) it.copy(seen = it.seen + 1) else it }
        saveHistory(h)
        h.filter { it.status == EvoCommit.CANARIO && it.seen >= it.canaryTasks }.forEach { c ->
            val after = Canary.stats(all.filter { it.ts >= c.ts })
            val d = Canary.decide(c.baseline ?: EvoStats(), after)
            if (d.promote) { h = history().map { if (it.id == c.id) it.copy(status = EvoCommit.PROMOVIDA, result = after, note = d.reason) else it }; saveHistory(h) }
            else { revert(c.id, "canário: " + d.reason, m.ts); saveHistory(history().map { if (it.id == c.id) it.copy(result = after) else it }) }
            out += c to d
        }
        return out
    }

    /** Apaga a camada inteira: o app volta ao comportamento original. */
    @Synchronized fun reset() { root.deleteRecursively() }

    private fun writeModule(path: String, content: String?) {
        val f = moduleFile(path)
        if (content == null) f.delete() else { f.parentFile?.mkdirs(); f.writeText(content) }
    }
    private fun saveHistory(h: List<EvoCommit>) = write(historyFile, json.encodeToString(ListSerializer(EvoCommit.serializer()), h.takeLast(MAX_HISTORY)))
    private fun <T> read(f: File, p: (String) -> T): T? = runCatching { if (f.isFile) p(f.readText()) else null }.getOrNull()
    private fun write(f: File, s: String) { f.parentFile?.mkdirs(); val tmp = File(f.path + ".tmp"); tmp.writeText(s); if (!tmp.renameTo(f)) { f.writeText(s); tmp.delete() } }

    private fun id(now: Long, path: String, content: String?): String =
        MessageDigest.getInstance("SHA-1").digest("$now|$path|$content|${history().size}".toByteArray()).joinToString("") { "%02x".format(it) }.take(10)

    companion object { const val MAX_METRICS = 1000; const val MAX_HISTORY = 500 }
}
