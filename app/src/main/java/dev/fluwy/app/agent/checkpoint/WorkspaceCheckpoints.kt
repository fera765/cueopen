package dev.fluwy.app.agent.checkpoint

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/**
 * Checkpoints leves do workspace, um por mensagem do usuário. Cada checkpoint é um manifesto (caminho → tamanho,
 * mtime, hash do conteúdo); o conteúdo fica num depósito por hash (blobs/), então arquivos iguais entre checkpoints
 * não ocupam espaço de novo e um arquivo inalterado (mesmo tamanho+mtime) nem é relido. Pastas pesadas e geradas
 * (node_modules, .git, saídas arquivadas) ficam fora. Arquivos acima de [maxFileBytes], ou além de [maxTotalBytes]
 * no checkpoint, entram no manifesto sem conteúdo: a restauração os lista como "não restaurados" se mudaram.
 */
class WorkspaceCheckpoints(
    private val root: File,
    private val maxFileBytes: Long = 1_000_000,
    private val maxTotalBytes: Long = 24_000_000,
    private val keep: Int = 30,
) {
    @Serializable
    data class Entry(val path: String, val size: Long, val mtime: Long, val blob: String? = null)

    @Serializable
    data class Manifest(val id: String, val time: Long, val entries: List<Entry>)

    data class RestoreReport(val restored: List<String>, val deleted: List<String>, val notRestored: List<String>)

    private val dir = File(root, ".fluwy/checkpoints")
    private val blobs = File(dir, "blobs")
    private val json = Json { ignoreUnknownKeys = true }

    fun snapshot(id: String, now: Long = System.currentTimeMillis()): Manifest {
        blobs.mkdirs()
        val previous = latest()?.entries?.associateBy { it.path }.orEmpty()
        var total = 0L
        val entries = files().map { (rel, f) ->
            val size = f.length(); val mtime = f.lastModified()
            val prev = previous[rel]
            val blob = when {
                prev != null && prev.size == size && prev.mtime == mtime && prev.blob != null && File(blobs, prev.blob).isFile -> prev.blob
                size > maxFileBytes || total + size > maxTotalBytes -> null
                else -> runCatching { store(f) }.getOrNull()
            }
            if (blob != null) total += size
            Entry(rel, size, mtime, blob)
        }
        val m = Manifest(id, now, entries)
        File(dir, "$id.json").writeText(json.encodeToString(Manifest.serializer(), m))
        prune()
        return m
    }

    fun manifest(id: String): Manifest? = File(dir, "$id.json").takeIf { it.isFile }
        ?.let { runCatching { json.decodeFromString(Manifest.serializer(), it.readText()) }.getOrNull() }

    /** O que [restore] faria, sem mexer em nada. */
    fun plan(id: String): RestoreReport? {
        val m = manifest(id) ?: return null
        val now = files().toMap()
        val byPath = m.entries.associateBy { it.path }
        val restored = ArrayList<String>(); val notRestored = ArrayList<String>()
        for (e in m.entries) {
            val cur = now[e.path]
            val same = cur != null && cur.length() == e.size && (cur.lastModified() == e.mtime || (e.blob != null && hash(cur) == e.blob))
            if (same) continue
            if (e.blob != null && File(blobs, e.blob).isFile) restored += e.path else notRestored += e.path
        }
        val deleted = now.keys.filter { it !in byPath }.sorted()
        return RestoreReport(restored, deleted, notRestored)
    }

    /** Volta o workspace ao checkpoint [id]: restaura alterados/apagados e remove arquivos criados depois. */
    fun restore(id: String): RestoreReport? {
        val m = manifest(id) ?: return null
        val p = plan(id) ?: return null
        val byPath = m.entries.associateBy { it.path }
        for (rel in p.restored) {
            val e = byPath[rel] ?: continue
            val target = File(root, rel)
            target.parentFile?.mkdirs()
            File(blobs, e.blob!!).copyTo(target, overwrite = true)
            target.setLastModified(e.mtime)
        }
        for (rel in p.deleted) File(root, rel).delete()
        // Pastas que ficaram vazias e não existiam no checkpoint.
        val keptDirs = m.entries.flatMap { e -> generateSequence(File(e.path).parent) { File(it).parent }.toList() }.toSet()
        p.deleted.mapNotNull { File(it).parent }.distinct().sortedByDescending { it.length }.forEach { d ->
            var cur: String? = d
            while (cur != null && cur !in keptDirs) { val f = File(root, cur); if (f.list()?.isEmpty() == true) f.delete() else break; cur = File(cur).parent }
        }
        return p
    }

    /** Remove checkpoints (e seus blobs órfãos) — usado quando a conversa é truncada. */
    fun drop(ids: Collection<String>) { ids.forEach { File(dir, "$it.json").delete() }; gc() }

    private fun latest(): Manifest? = dir.listFiles { f -> f.name.endsWith(".json") }?.maxByOrNull { it.lastModified() }
        ?.let { runCatching { json.decodeFromString(Manifest.serializer(), it.readText()) }.getOrNull() }

    private fun prune() {
        val all = dir.listFiles { f -> f.name.endsWith(".json") }?.sortedBy { it.lastModified() }.orEmpty()
        if (all.size > keep) { all.take(all.size - keep).forEach { it.delete() }; gc() }
    }

    private fun gc() {
        val used = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().flatMap { f ->
            runCatching { json.decodeFromString(Manifest.serializer(), f.readText()).entries.mapNotNull { it.blob } }.getOrDefault(emptyList())
        }.toSet()
        blobs.listFiles()?.filter { it.name !in used }?.forEach { it.delete() }
    }

    private fun store(f: File): String {
        val h = hash(f)
        val b = File(blobs, h)
        if (!b.isFile) f.copyTo(b, overwrite = true)
        return h
    }

    private fun hash(f: File): String {
        val md = MessageDigest.getInstance("SHA-1")
        f.inputStream().use { ins -> val buf = ByteArray(64 * 1024); while (true) { val n = ins.read(buf); if (n <= 0) break; md.update(buf, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Arquivos rastreados (caminho relativo com "/"). */
    internal fun files(): List<Pair<String, File>> {
        if (!root.isDirectory) return emptyList()
        return root.walkTopDown().onEnter { d -> d == root || !skip(d.relativeTo(root).invariantSeparatorsPath, d.name) }
            .filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath to it }.toList()
    }

    companion object {
        private val SKIP_NAMES = setOf("node_modules", ".git", "__pycache__", ".venv", "venv", ".cache", ".gradle")
        private val SKIP_PATHS = setOf(".fluwy/out", ".fluwy/checkpoints", ".fluwy/context")
        internal fun skip(rel: String, name: String): Boolean = name in SKIP_NAMES || rel in SKIP_PATHS
    }
}
