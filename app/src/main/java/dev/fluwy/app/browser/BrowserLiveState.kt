package dev.fluwy.app.browser

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Estado vivo do browser POR CHAT, para o card "Computador": a URL/site que está aberto e um snapshot recente da
 * página. É persistido em disco (um arquivo por sessionId), então sobrevive a fechar o app ou reiniciar o celular —
 * ao voltar, o card mostra o último snapshot e o site daquele chat. Nunca é compartilhado entre chats (chave = sessionId).
 */
object BrowserLiveState {
    @Serializable
    data class Live(val url: String = "", val host: String = "", val snapshotPath: String? = null, val updatedAt: Long = 0L)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _states = MutableStateFlow<Map<String, Live>>(emptyMap())
    /** Mapa sessionId -> estado vivo. O card observa e pega só a sua sessão. */
    val states: StateFlow<Map<String, Live>> = _states

    private fun dir(ctx: Context) = File(ctx.filesDir, "browser_live").apply { mkdirs() }
    private fun meta(ctx: Context, sid: String) = File(dir(ctx), "$sid.json")
    private fun jpg(ctx: Context, sid: String) = File(dir(ctx), "$sid.jpg")

    /** Nome amigável do site a partir da URL: "https://www.globo.com/x" -> "Globo". */
    fun siteName(url: String): String {
        val host = runCatching { java.net.URI(url).host }.getOrNull()?.removePrefix("www.") ?: return ""
        val label = host.substringBefore('.').ifBlank { host }
        return label.replaceFirstChar { it.uppercase() }
    }

    /** Grava URL + snapshot (se houver) do chat e atualiza o fluxo. Chamado pelo BrowserHost ao navegar/carregar. */
    fun update(ctx: Context, sessionId: String, url: String, jpeg: ByteArray?) {
        if (sessionId.isBlank() || sessionId == "__legacy__") return
        if (url.isBlank() || !url.startsWith("http")) return
        runCatching {
            var path: String? = _states.value[sessionId]?.snapshotPath ?: jpg(ctx, sessionId).takeIf { it.exists() }?.absolutePath
            if (jpeg != null && jpeg.isNotEmpty()) { jpg(ctx, sessionId).writeBytes(jpeg); path = jpg(ctx, sessionId).absolutePath }
            val live = Live(url = url, host = siteName(url), snapshotPath = path, updatedAt = System.currentTimeMillis())
            meta(ctx, sessionId).writeText(json.encodeToString(Live.serializer(), live))
            _states.value = _states.value + (sessionId to live)
        }
    }

    /** Carrega do disco para o fluxo (chame ao abrir o chat): após reiniciar, o card volta a mostrar o estado salvo. */
    fun prime(ctx: Context, sessionId: String) {
        if (sessionId.isBlank() || _states.value.containsKey(sessionId)) return
        runCatching {
            val f = meta(ctx, sessionId); if (!f.isFile) return
            val live = json.decodeFromString(Live.serializer(), f.readText())
            val fixed = live.copy(snapshotPath = jpg(ctx, sessionId).takeIf { it.exists() }?.absolutePath)
            _states.value = _states.value + (sessionId to fixed)
        }
    }

    /** Apaga o estado vivo de um chat (ex.: ao limpar/excluir a conversa). */
    fun clear(ctx: Context, sessionId: String) {
        runCatching { meta(ctx, sessionId).delete(); jpg(ctx, sessionId).delete() }
        _states.value = _states.value - sessionId
    }
}
