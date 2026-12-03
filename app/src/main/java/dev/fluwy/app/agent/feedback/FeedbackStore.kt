package dev.fluwy.app.agent.feedback

import dev.fluwy.app.agent.memfiles.MemoryFiles
import dev.fluwy.app.agent.memfiles.MemoryFilesCurator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Estado 👍/👎 por mensagem (persistido em feedback.json) e registro da lição na memória em arquivos. */
class FeedbackStore(private val file: File, private val memory: MemoryFiles) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _all = MutableStateFlow(load())
    val all: StateFlow<Map<String, FeedbackEntry>> = _all

    private fun load(): Map<String, FeedbackEntry> = runCatching {
        json.decodeFromString(ListSerializer(FeedbackEntry.serializer()), file.readText()).associateBy { it.messageId }
    }.getOrDefault(emptyMap())

    /** Avisado a cada voto (o ciclo de aprendizado pontua as lições usadas na tarefa). */
    @Volatile var onRated: ((FeedbackEntry) -> Unit)? = null

    fun of(messageId: String): FeedbackEntry? = _all.value[messageId]

    /** Registra (ou troca) o voto; mesmo voto de novo = desfaz. Devolve a entrada atual (null se desfeito). */
    @Synchronized
    fun rate(messageId: String, sessionId: String, rating: Int, note: String, request: String): FeedbackEntry? {
        val prev = _all.value[messageId]
        if (prev != null && prev.rating == rating && note.isBlank()) { save(_all.value - messageId); return null }
        val e = FeedbackLessons.entry(messageId, sessionId, rating, note, request)
        save(_all.value + (messageId to e))
        remember(e)
        onRated?.invoke(e)
        return e
    }

    private fun save(m: Map<String, FeedbackEntry>) {
        _all.value = m
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.encodeToString(ListSerializer(FeedbackEntry.serializer()), m.values.sortedBy { it.time }.takeLast(2_000)))
            tmp.renameTo(file)
        }.onFailure { dev.fluwy.app.diag.ErrorLog.log("feedback", it) }
    }

    /** Grava a lição em /memories/feedback/<tipo>.md (curado: sem repetição, tamanho máximo). */
    private fun remember(e: FeedbackEntry) = runCatching {
        val path = FeedbackLessons.path(e.taskType)
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(e.time))
        val f = memory.resolve(path) ?: return@runCatching
        val line = FeedbackLessons.line(e, date)
        if (f.isFile) memory.insert(path, Int.MAX_VALUE, line) else memory.create(path, FeedbackLessons.header(e.taskType) + line)
        MemoryFilesCurator.curate(memory)
    }

    /** Bloco compacto para o tipo de tarefa do pedido atual ("" se não houver feedback). */
    fun lessonsFor(request: String): String {
        val f = memory.resolve(FeedbackLessons.path(FeedbackLessons.taskType(request)))?.takeIf { it.isFile } ?: return ""
        return FeedbackLessons.compact(f.readText())
    }
}
