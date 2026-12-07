package dev.fluwy.app.update

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Atualização do app por pacote (OTA de CONTEÚDO), sem baixar/instalar APK e sem reiniciar — então o sandbox, a
 * sessão do terminal e tudo mais continuam de pé. Um .zip no formato `fluwy-update/1` é enviado em
 * Configurações > Atualização e cada "applier" aplica a sua parte na loja real do app:
 *   prompts/ · skills/ · webapi/ (API Hub) · workflows/ · connectors/ (inclui MCP) · scheduled/ · settings.json
 *   · evolution/modules/ (políticas da camada evolutiva)
 * Observação honesta: isto atualiza DADOS/config. Código compilado novo (uma tela nova de verdade, um motor de
 * ferramenta/cofre inédito, um bloco de UI Kit que ainda não existe no app) continua exigindo um APK novo.
 */
object AppUpdate {
    const val FORMAT = "fluwy-update/1"
    val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Metadados do pacote (update.json). */
    @kotlinx.serialization.Serializable
    data class Manifest(
        val format: String = "",
        val version: String = "",
        val name: String = "",
        val notes: String = "",
        val changelog: List<String> = emptyList(),
    )

    enum class Phase { IDLE, EXTRACTING, APPLYING, DONE, ERROR }

    /** Estado observado pela tela, atualizado em tempo real. */
    data class Progress(
        val phase: Phase = Phase.IDLE,
        val step: String = "",
        val done: Int = 0,
        val total: Int = 0,
        val log: List<String> = emptyList(),
        val changelog: List<String> = emptyList(),
        val error: String? = null,
        val manifest: Manifest? = null,
    )

    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress
    fun resetProgress() { _progress.value = Progress() }
    private fun emit(fn: (Progress) -> Progress) { _progress.value = fn(_progress.value) }
    private fun line(s: String) = emit { it.copy(log = it.log + s) }

    /**
     * Aplica um pacote lido de [input]. Roda fora da main thread (chame de uma coroutine IO). Nunca lança: erros
     * entram no estado como Phase.ERROR. Retorna o estado final.
     */
    fun install(input: InputStream, cacheDir: File, appliers: List<UpdateApplier> = AppUpdateAppliers.all): Progress {
        resetProgress()
        val work = File(cacheDir, "update_" + System.currentTimeMillis()).apply { mkdirs() }
        try {
            emit { it.copy(phase = Phase.EXTRACTING, step = "Extraindo pacote") }
            val files = unzip(input, work)
            if (files == 0) throw IllegalStateException("pacote vazio ou inválido")
            val manifest = readManifest(work)
            if (manifest.format != FORMAT)
                throw IllegalStateException("formato não suportado: \"${manifest.format}\" (esperado $FORMAT)")
            emit { it.copy(manifest = manifest) }
            line("Pacote: ${manifest.name.ifBlank { "(sem nome)" }} ${manifest.version}".trim())

            val applicable = appliers.filter { runCatching { it.present(work) }.getOrDefault(false) }
            emit { it.copy(phase = Phase.APPLYING, total = applicable.size) }
            val changes = ArrayList<String>()
            applicable.forEachIndexed { i, ap ->
                emit { it.copy(step = ap.title, done = i) }
                line("▶ ${ap.title}")
                runCatching { ap.apply(work) { msg -> changes += msg; line("   • $msg") } }
                    .onFailure { line("   ⚠ falhou: ${it.message}") }
            }
            // Changelog: o declarado no manifesto, senão o que os appliers relataram.
            val changelog = manifest.changelog.ifEmpty { changes }
            emit { it.copy(phase = Phase.DONE, done = applicable.size, step = "Concluído", changelog = changelog) }
        } catch (t: Throwable) {
            emit { it.copy(phase = Phase.ERROR, error = t.message ?: t.javaClass.simpleName) }
            runCatching { dev.fluwy.app.diag.ErrorLog.log("update", "Falha na atualização: ${t.message}") }
        } finally {
            runCatching { work.deleteRecursively() }
        }
        return _progress.value
    }

    private fun readManifest(root: File): Manifest {
        val f = File(root, "update.json")
        if (!f.isFile) throw IllegalStateException("update.json ausente no pacote")
        return runCatching { json.decodeFromString(Manifest.serializer(), f.readText()) }
            .getOrElse { throw IllegalStateException("update.json inválido: ${it.message}") }
    }

    /** Descompacta com proteção contra zip-slip e limites de tamanho. Devolve quantos arquivos foram extraídos. */
    private fun unzip(input: InputStream, dest: File): Int {
        val base = dest.canonicalFile
        var count = 0
        var total = 0L
        ZipInputStream(input.buffered()).use { zin ->
            var e = zin.nextEntry
            while (e != null) {
                val out = File(base, e.name).canonicalFile
                if (!out.path.startsWith(base.path + File.separator) && out != base)
                    throw SecurityException("entrada de caminho inválido no zip: ${e.name}")
                if (e.isDirectory) out.mkdirs()
                else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { os ->
                        val buf = ByteArray(16 * 1024)
                        var n = zin.read(buf)
                        while (n >= 0) {
                            total += n
                            if (total > MAX_TOTAL_BYTES) throw IllegalStateException("pacote grande demais (> ${MAX_TOTAL_BYTES / 1_000_000} MB)")
                            os.write(buf, 0, n); n = zin.read(buf)
                        }
                    }
                    count++
                }
                zin.closeEntry(); e = zin.nextEntry
            }
        }
        return count
    }

    private const val MAX_TOTAL_BYTES = 80_000_000L

    /** Lista os arquivos de um subdiretório do pacote (helper para os appliers). */
    internal fun filesUnder(root: File, sub: String, ext: String? = null): List<File> {
        val d = File(root, sub)
        if (!d.isDirectory) return emptyList()
        return d.walkTopDown().filter { it.isFile && (ext == null || it.name.endsWith(ext)) }.toList()
    }

    /** Lê um arquivo de remoções opcional (remove.json) com listas por tipo. */
    internal fun removals(root: File, key: String): List<String> {
        val f = File(root, "remove.json")
        if (!f.isFile) return emptyList()
        val obj = runCatching { json.parseToJsonElement(f.readText()) as? JsonObject }.getOrNull() ?: return emptyList()
        return runCatching { obj[key]?.jsonArray?.map { it.jsonPrimitive.content } }.getOrNull().orEmpty()
    }
}
