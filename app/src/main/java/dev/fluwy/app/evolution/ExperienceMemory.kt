package dev.fluwy.app.evolution

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Memória de experiência: o "aprender com o erro" do agente, no padrão erro → correção.
 *
 * Inspirada no sinal de erro de previsão do cérebro: cada falha de ferramenta vira uma assinatura normalizada.
 * Se, na mesma tarefa, a mesma ferramenta volta a funcionar logo depois, a chamada que funcionou é guardada como
 * a correção daquela assinatura. Na próxima vez que o mesmo erro aparecer, em qualquer chat, a correção aprendida
 * vai junto do resultado da ferramenta. Não mexe no prompt de sistema: só entra quando o erro acontece.
 */
@Serializable
data class Experience(
    val sig: String,
    val tool: String,
    val example: String,
    val seen: Int = 1,
    val resolved: Int = 0,
    val fix: String = "",
    val recalled: Int = 0,
    /** Vezes em que a correção lembrada foi seguida de sucesso (aprendizado que funcionou). */
    val recallWins: Int = 0,
    val firstTs: Long = 0,
    val lastTs: Long = 0,
)

/** Momento de aprendizado para o diário da página Evolução. */
@Serializable
data class LearningEvent(val ts: Long, val text: String)

class ExperienceMemory(private val file: File?) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val ser = ListSerializer(Experience.serializer())
    private var book: MutableMap<String, Experience> = load()
    /** sessão + ferramenta → assinatura da última falha ainda sem correção nesta tarefa (e se a dica foi dada). */
    private data class Pending(val sig: String, val hinted: Boolean)
    private val pending = ConcurrentHashMap<String, Pending>()
    private val diaryFile = file?.let { File(it.parentFile, "diary.json") }
    private val diarySer = ListSerializer(LearningEvent.serializer())
    private var diary: MutableList<LearningEvent> = runCatching {
        diaryFile?.takeIf { it.isFile }?.readText()?.let { json.decodeFromString(diarySer, it) }.orEmpty().toMutableList()
    }.getOrDefault(mutableListOf())

    fun diary(): List<LearningEvent> = synchronized(this) { diary.toList() }

    private fun note(now: Long, text: String) {
        diary.add(LearningEvent(now, text)); while (diary.size > MAX_DIARY) diary.removeAt(0)
        runCatching { diaryFile?.writeText(json.encodeToString(diarySer, diary)) }
    }

    private fun load(): MutableMap<String, Experience> = runCatching {
        file?.takeIf { it.isFile }?.readText()?.let { json.decodeFromString(ser, it) }.orEmpty().associateBy { it.sig }.toMutableMap()
    }.getOrDefault(mutableMapOf())

    private fun save() {
        val f = file ?: return
        runCatching { f.parentFile?.mkdirs(); f.writeText(json.encodeToString(ser, book.values.sortedByDescending { it.lastTs }.take(MAX))) }
    }

    fun all(): List<Experience> = synchronized(this) { book.values.toList() }

    /** Falha de ferramenta: registra e devolve a dica, se este erro já tem correção aprendida. */
    fun onFailure(sessionId: String, tool: String, error: String, now: Long = System.currentTimeMillis()): String? = synchronized(this) {
        val sig = signature(tool, error) ?: return null
        val prev = book[sig]
        val hint = prev?.takeIf { it.fix.isNotBlank() }?.let { e ->
            runCatching { dev.fluwy.app.prompts.Prompts.render("learning.experience_hint",
                mapOf("seen" to e.seen, "resolved" to e.resolved, "tool" to tool, "fix" to e.fix)) }.getOrNull()
        }
        book[sig] = (prev ?: Experience(sig, tool, error.trim().take(160), seen = 0, firstTs = now)).let {
            it.copy(seen = it.seen + 1, lastTs = now, recalled = it.recalled + if (hint != null) 1 else 0)
        }
        pending[key(sessionId, tool)] = Pending(sig, hint != null)
        save()
        hint
    }

    /** Sucesso logo depois de uma falha da mesma ferramenta: a chamada que funcionou vira a correção. */
    fun onSuccess(sessionId: String, tool: String, args: String, now: Long = System.currentTimeMillis()) = synchronized(this) {
        val p = pending.remove(key(sessionId, tool)) ?: return@synchronized
        val e = book[p.sig] ?: return@synchronized
        book[p.sig] = e.copy(resolved = e.resolved + 1, fix = summarizeArgs(args).ifBlank { e.fix }, lastTs = now,
            recallWins = e.recallWins + if (p.hinted) 1 else 0)
        when {
            p.hinted -> note(now, "Lembrei como resolver um erro de $tool e acertei.")
            e.fix.isBlank() -> note(now, "Aprendi a resolver um erro novo em $tool: \"${e.example.take(70)}\".")
        }
        save()
    }

    /**
     * Consolidação (como o sono): esquece erros raros sem correção e antigos, e guarda o que se repete ou foi resolvido.
     * Devolve quantas memórias foram esquecidas.
     */
    fun consolidate(now: Long = System.currentTimeMillis()): Int = synchronized(this) {
        val before = book.size
        book.values.removeIf { it.fix.isBlank() && it.seen < 3 && now - it.lastTs > FORGET_MS }
        val dropped = before - book.size
        if (dropped > 0) { note(now, "Consolidei a memória: esqueci $dropped erro(s) raro(s) que não voltaram."); save() }
        dropped
    }

    fun endTask(sessionId: String) { pending.keys.removeIf { it.startsWith("$sessionId\u0000") } }

    private fun key(sessionId: String, tool: String) = "$sessionId\u0000$tool"

    companion object {
        const val MAX = 300
        const val MAX_DIARY = 60
        const val FORGET_MS = 30L * 24 * 3600 * 1000

        /**
         * Assinatura estável do erro: ferramenta + primeira linha útil, sem números, caminhos, URLs, ids e aspas
         * (o mesmo erro com outro arquivo ou outra URL é a mesma experiência).
         */
        fun signature(tool: String, error: String): String? {
            val line = error.lineSequence().map { it.trim() }.firstOrNull { it.length > 3 } ?: return null
            val norm = line.lowercase()
                .replace(Regex("https?://\\S+"), "<url>")
                .replace(Regex("(?:/[\\w.@+-]+){2,}/?"), "<caminho>")
                .replace(Regex("[\"'`][^\"'`]{0,80}[\"'`]"), "<txt>")
                .replace(Regex("\\b[0-9a-f]{8,}\\b"), "<id>")
                .replace(Regex("\\d+"), "#")
                .replace(Regex("\\s+"), " ")
                .take(120).trim()
            return if (norm.isBlank()) null else "$tool|$norm"
        }

        /** Resumo curto dos argumentos que funcionaram (sem segredos longos nem conteúdo de arquivo). */
        fun summarizeArgs(args: String): String = args.replace(Regex("\\s+"), " ")
            .replace(Regex("\"(token|password|senha|secret|api_key|key)\"\\s*:\\s*\"[^\"]*\"", RegexOption.IGNORE_CASE), "\"$1\":\"***\"")
            .trim().take(220)
    }
}
