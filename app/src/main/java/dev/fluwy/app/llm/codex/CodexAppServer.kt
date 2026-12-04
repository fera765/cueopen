package dev.fluwy.app.llm.codex

import dev.fluwy.app.BuildConfig
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.diag.ErrorLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Processo supervisionado do `codex app-server` dentro do Linux do app (stdio JSONL).
 * - Sobe sob demanda, faz initialize/initialized e reinicia se morrer (no máx. 3 vezes em 5 min).
 * - Pedidos com timeout; ao morrer, todos os pendentes falham na hora.
 * - Pedidos do servidor (item/tool/call, aprovações) vão para [serverRequests]; o resto para [notifications].
 */
object CodexAppServer {
    private val ids = AtomicLong(1)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>()
    private val startLock = Mutex()
    @Volatile private var proc: Process? = null
    private val restarts = ArrayDeque<Long>()

    private val _notifications = MutableSharedFlow<CodexProtocol.Incoming.Notification>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val notifications: SharedFlow<CodexProtocol.Incoming.Notification> = _notifications
    /** Quem atende pedidos do servidor (o [CodexBridge]). Sem atendente: aprovações são recusadas, o resto vira erro. */
    @Volatile var onServerRequest: ((CodexProtocol.Incoming.ServerRequest) -> Unit)? = null

    fun alive(): Boolean = proc?.isAlive == true

    suspend fun ensure() = startLock.withLock {
        if (alive()) return@withLock
        check(CodexInstaller.installed()) { "O Codex não está instalado (Provedores › ChatGPT (Codex))." }
        val now = System.currentTimeMillis()
        while (restarts.isNotEmpty() && now - restarts.first() > 5 * 60_000) restarts.removeFirst()
        if (restarts.size >= 3) throw IOException("O Codex caiu 3 vezes em 5 minutos; veja o log em Diagnóstico e tente de novo mais tarde.")
        restarts.addLast(now)
        withContext(Dispatchers.IO) {
            val err = File(FluwyApp.instance.cacheDir, "codex-app-server.err")
            val p = FluwyApp.instance.sandbox.spawnPiped("exec ${CodexInstaller.GUEST_BIN} app-server", err, mapOf("CODEX_HOME" to CodexInstaller.CODEX_HOME))
            proc = p
            Thread({ readLoop(p) }, "codex-app-server").apply { isDaemon = true }.start()
        }
        request("initialize", CodexProtocol.initializeParams(BuildConfig.VERSION_NAME), 30_000, ensureStarted = false)
        send(CodexProtocol.notification("initialized"))
    }

    private fun readLoop(p: Process) {
        try {
            p.inputStream.bufferedReader().forEachLine { line ->
                when (val m = CodexProtocol.parse(line)) {
                    is CodexProtocol.Incoming.Response -> pending.remove(m.id)?.let { d ->
                        if (m.error != null) d.completeExceptionally(IOException("Codex: ${m.error}")) else d.complete(m.result ?: JsonObject(emptyMap()))
                    }
                    is CodexProtocol.Incoming.Notification -> _notifications.tryEmit(m)
                    is CodexProtocol.Incoming.ServerRequest -> onServerRequest?.invoke(m) ?: declineDefault(m)
                    is CodexProtocol.Incoming.Noise -> Unit
                }
            }
        } catch (_: Throwable) { }
        if (proc === p) proc = null
        val dead = IOException("O processo do Codex terminou.")
        pending.values.forEach { it.completeExceptionally(dead) }; pending.clear()
        runCatching { ErrorLog.log("codex", "app-server terminou (exit=${runCatching { p.exitValue() }.getOrNull()})") }
    }

    @Synchronized private fun send(line: String) {
        val p = proc ?: throw IOException("O Codex não está rodando.")
        p.outputStream.write((line + "\n").toByteArray()); p.outputStream.flush()
    }

    suspend fun request(method: String, params: JsonObject = JsonObject(emptyMap()), timeoutMs: Long = 60_000, ensureStarted: Boolean = true): JsonObject {
        if (ensureStarted) ensure()
        val id = ids.getAndIncrement()
        val d = CompletableDeferred<JsonObject>()
        pending[id] = d
        try {
            withContext(Dispatchers.IO) { send(CodexProtocol.request(id, method, params)) }
            return withTimeout(timeoutMs) { d.await() }
        } finally { pending.remove(id) }
    }

    /** Resposta a um pedido do servidor ([error] != null = erro JSON-RPC). */
    fun reply(id: JsonElement, result: JsonObject?, error: String? = null) {
        runCatching { send(if (error != null) CodexProtocol.error(id, -32000, error) else CodexProtocol.result(id, result ?: JsonObject(emptyMap()))) }
    }

    /** Aprovações de comando/arquivo do Codex são sempre recusadas: quem age no aparelho são as ferramentas do Fluwy. */
    fun declineDefault(m: CodexProtocol.Incoming.ServerRequest) {
        if (m.method.endsWith("requestApproval")) reply(m.id, kotlinx.serialization.json.buildJsonObject { put("decision", kotlinx.serialization.json.JsonPrimitive("decline")) })
        else reply(m.id, null, "não suportado pelo Fluwy: ${m.method}")
    }

    fun stop() { proc?.destroy(); proc = null }
}
