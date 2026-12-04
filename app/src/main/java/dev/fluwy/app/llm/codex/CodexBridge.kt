package dev.fluwy.app.llm.codex

import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.LlmMessage
import dev.fluwy.app.llm.CredentialGate
import dev.fluwy.app.llm.LlmLimitErrors
import dev.fluwy.app.llm.LlmReply
import dev.fluwy.app.llm.LlmRequestFailure
import dev.fluwy.app.llm.ToolCall
import dev.fluwy.app.llm.codex.CodexProtocol.o
import dev.fluwy.app.llm.codex.CodexProtocol.s
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Ponte do loop do agente (mensagens + tool_calls) para o Codex App Server: cada pedido novo abre uma thread
 * efêmera com as instruções e as ferramentas do Fluwy como dynamicTools. Quando o Codex chama uma ferramenta
 * (item/tool/call), a chamada volta como tool_call para o AgentLoop; o próximo chat() com os resultados responde
 * o pedido pendente e o MESMO turno continua (sem reenviar o histórico).
 */
object CodexBridge {
    sealed class Ev {
        data class Delta(val text: String) : Ev()
        data class Message(val text: String) : Ev()
        data class Call(val reqId: JsonElement, val callId: String, val tool: String, val args: String) : Ev()
        data class Done(val status: String, val message: String?, val info: String) : Ev()
    }

    private class Conv(val threadId: String) {
        @Volatile var turnId: String? = null
        val events = Channel<Ev>(Channel.UNLIMITED)
        val pending = ConcurrentHashMap<String, JsonElement>()
    }

    private val convs = ConcurrentHashMap<String, Conv>()
    private val byThread = ConcurrentHashMap<String, Conv>()
    @Volatile private var wired = false
    const val IDLE_TIMEOUT_MS = 180_000L

    fun wire() {
        if (wired) return
        synchronized(this) {
            if (wired) return
            wired = true
            CodexAppServer.onServerRequest = { m ->
                val conv = byThread[m.params.s("threadId")]
                if (m.method == "item/tool/call" && conv != null) {
                    conv.events.trySend(Ev.Call(m.id, m.params.s("callId"), m.params.s("tool"), m.params["arguments"]?.toString() ?: "{}"))
                } else CodexAppServer.declineDefault(m)
            }
            FluwyApp.instance.applicationScope.launch {
                CodexAppServer.notifications.collect { n -> route(n) }
            }
        }
    }

    private fun route(n: CodexProtocol.Incoming.Notification) {
        CodexProvider.onNotification(n)
        val conv = byThread[n.params.s("threadId")] ?: return
        when (n.method) {
            "item/agentMessage/delta" -> conv.events.trySend(Ev.Delta(n.params.s("delta")))
            "item/completed" -> CodexProtocol.agentText(n.params.o("item"))?.let { conv.events.trySend(Ev.Message(it)) }
            "turn/started" -> conv.turnId = n.params.o("turn")?.s("id") ?: conv.turnId
            "turn/completed" -> n.params.o("turn")?.let { t ->
                val err = t.o("error")
                conv.events.trySend(Ev.Done(t.s("status"), err?.s("message"), CodexProtocol.errorInfo(err)))
            }
            "error" -> if (n.params.s("willRetry") != "true") n.params.o("error")?.let { e ->
                conv.events.trySend(Ev.Done("failed", e.s("message"), CodexProtocol.errorInfo(e)))
            }
        }
    }

    suspend fun chat(messages: List<LlmMessage>, tools: JsonArray?, model: String, conversationId: String?): LlmReply {
        wire()
        LlmLimitErrors.pausedFailure(CodexProvider.KEY)?.let { throw it }
        val key = conversationId ?: "default"
        val results = messages.takeLastWhile { it.role == "tool" }
        var conv = convs[key]
        if (conv != null && conv.pending.isNotEmpty() && results.isNotEmpty() && results.all { conv!!.pending.containsKey(it.toolCallId.orEmpty()) }) {
            results.forEach { r ->
                conv!!.pending.remove(r.toolCallId.orEmpty())?.let { id ->
                    val out = r.content.orEmpty()
                    CodexAppServer.reply(id, CodexProtocol.toolResponse(out, !out.startsWith("ERRO") && !out.startsWith("RECUSADO")))
                }
            }
            conv.pending.values.forEach { CodexAppServer.reply(it, CodexProtocol.toolResponse("Chamada descartada.", false)) }
            conv.pending.clear()
        } else {
            conv?.let { abort(key, it) }
            conv = start(key, messages, tools, model)
        }
        return collect(key, conv, model)
    }

    private suspend fun start(key: String, messages: List<LlmMessage>, tools: JsonArray?, model: String): Conv =
        CredentialGate.gate(CodexProvider.KEY).run {
            val system = messages.filter { it.role == "system" }.mapNotNull { it.content }.joinToString("\n\n")
            val th = try {
                CodexAppServer.request("thread/start", CodexProtocol.threadStartParams(model, CodexInstaller.GUEST_DIR + "/work", system, tools))
            } catch (e: Exception) { throw LlmRequestFailure("Codex: não abriu a conversa (${e.message})", retryable = true, cause = e) }
            val threadId = th.o("thread")?.s("id").orEmpty()
            if (threadId.isBlank()) throw LlmRequestFailure("Codex: thread/start sem id.", retryable = true)
            val conv = Conv(threadId)
            convs[key] = conv; byThread[threadId] = conv
            val turn = CodexAppServer.request("turn/start", CodexProtocol.turnStartParams(threadId, CodexProtocol.transcript(messages)))
            conv.turnId = turn.o("turn")?.s("id") ?: conv.turnId
            conv
        }

    private suspend fun collect(key: String, conv: Conv, model: String): LlmReply {
        val text = StringBuilder()
        var final: String? = null
        val calls = mutableListOf<Ev.Call>()
        while (true) {
            val ev = withTimeoutOrNull(if (calls.isEmpty()) IDLE_TIMEOUT_MS else 400) { conv.events.receive() }
            if (ev == null) {
                if (calls.isNotEmpty()) break
                abort(key, conv)
                throw LlmRequestFailure("Codex: sem resposta há ${IDLE_TIMEOUT_MS / 1000}s; turno cancelado.", retryable = true)
            }
            when (ev) {
                is Ev.Delta -> text.append(ev.text)
                is Ev.Message -> final = ev.text
                is Ev.Call -> { calls += ev; conv.pending[ev.callId] = ev.reqId }
                is Ev.Done -> {
                    forget(key, conv)
                    if (ev.status == "completed") { CredentialGate.gate(CodexProvider.KEY).onSuccess(); return LlmReply((final ?: text.toString()).ifBlank { null }, emptyList(), null) }
                    throw failure(ev, model)
                }
            }
        }
        CredentialGate.gate(CodexProvider.KEY).onSuccess()
        val toolCalls = calls.map { ToolCall(it.callId, it.tool, it.args) }
        val raw = JsonArray(calls.map { c -> buildJsonObject {
            put("id", c.callId); put("type", "function")
            put("function", buildJsonObject { put("name", c.tool); put("arguments", c.args) })
        } }).toString()
        return LlmReply(text.toString().ifBlank { null }, toolCalls, raw)
    }

    private suspend fun failure(ev: Ev.Done, model: String): LlmRequestFailure {
        val msg = ev.message ?: "turno ${ev.status}"
        val now = System.currentTimeMillis()
        return when (ev.info) {
            "usageLimitExceeded" -> {
                val limits = runCatching { CodexProvider.readLimits() }.getOrNull()
                val until = CredentialGate.gate(CodexProvider.KEY).onAppCap(now, limits?.resetAtMs())
                val at = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(until))
                val src = if (limits?.resetAtMs() != null) "informado pelo Codex" else "estimado"
                LlmRequestFailure("HTTP 429 — Limite de uso do seu plano do ChatGPT (Codex) atingido; libera às $at ($src).", retryable = false, retryAfterMillis = until - now)
            }
            "rateLimitExceeded", "serverOverloaded" -> LlmRequestFailure("HTTP 429 — Codex: limite de requisições por minuto ($msg).", retryable = true, retryAfterMillis = 5_000)
            "modelNotFound" -> LlmRequestFailure("HTTP 404 — o modelo $model não está disponível no Codex para esta conta. Troque em Configurações › Modelos.", retryable = false)
            "contextWindowExceeded" -> LlmRequestFailure("context length exceeded (Codex): $msg", retryable = false)
            else -> LlmRequestFailure("Codex: $msg", retryable = ev.status != "interrupted")
        }
    }

    private fun forget(key: String, conv: Conv) { convs.remove(key, conv); byThread.remove(conv.threadId) }

    /** Cancela o turno em andamento (troca de assunto, timeout ou tarefa cancelada). */
    private suspend fun abort(key: String, conv: Conv) {
        conv.pending.values.forEach { CodexAppServer.reply(it, CodexProtocol.toolResponse("Cancelado.", false)) }
        conv.pending.clear()
        conv.turnId?.let { t -> runCatching { CodexAppServer.request("turn/interrupt", buildJsonObject { put("threadId", conv.threadId); put("turnId", t) }, 10_000) } }
        forget(key, conv)
    }
}
