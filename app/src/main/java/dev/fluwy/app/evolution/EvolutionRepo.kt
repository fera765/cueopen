package dev.fluwy.app.evolution

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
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

    /** Web APIs (código JS), skills, workflows-modelo e lições: versionados aqui, gravados pelas próprias lojas. */
    interface ExtrasPort {
        /** "extras/<tipo>/<nome>" → conteúdo atual. */
        fun snapshot(): Map<String, String>
        /** Grava (null = apaga) pelo dono do dado, com as validações dele. */
        fun restore(path: String, content: String?)
    }
    @Volatile var extras: ExtrasPort? = null
    private val snapshotFile get() = File(root, "extras-snapshot.json")
    private val mapSer = kotlinx.serialization.builtins.MapSerializer(String.serializer(), String.serializer())

    private fun isExtra(path: String) = path.startsWith(EXTRAS)
    private fun current(path: String): String? = if (isExtra(path)) runCatching { extras?.snapshot()?.get(path) }.getOrNull() else read(path)
    private fun put(path: String, content: String?) {
        if (isExtra(path)) { extras?.restore(path, content); saveSnapshot(read(snapshotFile) { json.decodeFromString(mapSer, it) }.orEmpty().let { m -> if (content == null) m - path else m + (path to content) }) }
        else writeModule(path, content)
    }
    private fun saveSnapshot(m: Map<String, String>) = write(snapshotFile, json.encodeToString(mapSer, m))

    /**
     * Compara Web APIs/skills/workflows/lições com a última foto e registra cada alteração como commit "aplicada"
     * (com diff), para aparecer no histórico, ser revertida, resetada e ir no ZIP. Primeira chamada só tira a foto.
     */
    @Synchronized fun trackExtras(now: Long): List<EvoCommit> {
        val port = extras ?: return emptyList()
        val cur = runCatching { port.snapshot() }.getOrNull()?.filterValues { it.length <= MAX_EXTRA_CHARS } ?: return emptyList()
        val prev = read(snapshotFile) { json.decodeFromString(mapSer, it) }
        saveSnapshot(cur)
        if (prev == null) return emptyList()
        val made = (prev.keys + cur.keys).sorted().filter { prev[it] != cur[it] }.map { p ->
            EvoCommit(id(now, p, cur[p]), now, "Alteração em ${p.removePrefix(EXTRAS).substringBefore('/')}", "registrada no fim da tarefa", p,
                prev[p], cur[p], UnifiedDiff.diff(p, prev[p], cur[p]), EvoCommit.APLICADA)
        }
        if (made.isNotEmpty()) saveHistory(history() + made)
        return made
    }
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
        val current = current(c.path)
        // Mudança antiga com mudanças posteriores no mesmo arquivo: desfaz só as linhas dela (merge de 3 vias).
        val target = if (current == c.after) c.before else {
            val m = ThreeWayMerge.merge(c.after, current, c.before)
            if (!m.ok) {
                val later = h.filter { it.path == c.path && it.ts >= c.ts && it.id != c.id && it.status != EvoCommit.REVERTIDA }.joinToString { it.id }
                return Result(false, "BLOQUEADO: mudanças posteriores em ${c.path} ($later) alteraram as mesmas linhas. Reverta-as primeiro.")
            }
            m.content
        }
        if (!isExtra(c.path)) EvolutionGuard.check(c.path, target).let { if (!it.ok) return Result(false, "BLOQUEADO: o resultado da reversão ficaria inválido (${it.reason}).") }
        put(c.path, target)
        val r = EvoCommit(id(now, "revert:" + c.path, target), now, "Reverter ${c.id}", reason.take(300), c.path, current, target,
            UnifiedDiff.diff(c.path, current, target), EvoCommit.APLICADA, revertOf = c.id)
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
    @Synchronized fun reset() {
        // Web APIs/skills/workflows/lições voltam ao conteúdo de antes da primeira alteração registrada.
        history().filter { isExtra(it.path) && it.revertOf == null }.groupBy { it.path }
            .forEach { (p, cs) -> runCatching { extras?.restore(p, cs.minByOrNull { it.ts }!!.before) } }
        root.deleteRecursively()
    }

    private fun writeModule(path: String, content: String?) {
        val f = moduleFile(path)
        if (content == null) f.delete() else { f.parentFile?.mkdirs(); f.writeText(content) }
    }
    private fun saveHistory(h: List<EvoCommit>) = write(historyFile, json.encodeToString(ListSerializer(EvoCommit.serializer()), h.takeLast(MAX_HISTORY)))
    private fun <T> read(f: File, p: (String) -> T): T? = runCatching { if (f.isFile) p(f.readText()) else null }.getOrNull()
    private fun write(f: File, s: String) { f.parentFile?.mkdirs(); val tmp = File(f.path + ".tmp"); tmp.writeText(s); if (!tmp.renameTo(f)) { f.writeText(s); tmp.delete() } }

    private fun id(now: Long, path: String, content: String?): String =
        MessageDigest.getInstance("SHA-1").digest("$now|$path|$content|${history().size}".toByteArray()).joinToString("") { "%02x".format(it) }.take(10)

    companion object { const val MAX_METRICS = 1000; const val MAX_HISTORY = 500; const val EXTRAS = "extras/"; const val MAX_EXTRA_CHARS = 64_000 }
}
