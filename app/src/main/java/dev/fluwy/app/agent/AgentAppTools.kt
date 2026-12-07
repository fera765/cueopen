package dev.fluwy.app.agent

import dev.fluwy.app.data.AppState
import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.FluwyChat
import dev.fluwy.app.data.Session
import dev.fluwy.app.data.SessionStatus
import dev.fluwy.app.llm.bool
import dev.fluwy.app.llm.int
import dev.fluwy.app.llm.str
import dev.fluwy.app.llm.tool
import dev.fluwy.app.prompts.Prompts
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ferramentas do Fluwy (grupo "app"): só existem no chat fixo do Fluwy. */
internal fun appToolSchemas(): List<JsonObject> = listOf(
    tool("app_chats", Prompts.render("fluwy.tool_chats"), buildJsonObject {
        put("action", str("list | summarize | send | create | pause | resume | stop"))
        put("target", str("Id ou título do chat/sessão"))
        put("message", str("Mensagem/tarefa (send, create)"))
        put("title", str("Título do novo chat (create)"))
        put("wait", bool("send: aguarda a resposta final"))
        put("timeout_seconds", int("send com wait: limite em segundos (10-1800; padrão 300)"))
        put("all", bool("list: inclui workers internos"))
    }, listOf("action")),
    tool("app_control", Prompts.render("fluwy.tool_control"), buildJsonObject {
        put("action", str("settings_list | settings_set | navigate"))
        put("key", str("Chave da configuração (settings_set)"))
        put("value", str("Novo valor (settings_set)"))
        put("confirmed", bool("settings_set: true só depois de o usuário aprovar"))
        put("screen", str("Tela (navigate)"))
        put("id", str("Id do chat/sessão/fluxo (navigate)"))
    }, listOf("action")),
)

private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
private fun JsonObject.b(k: String) = this[k]?.jsonPrimitive?.let { it.booleanOrNull ?: (it.contentOrNull == "true") } ?: false

private fun kindOf(s: Session, st: AppState): String = when {
    FluwyChat.isFluwy(s.id) -> "fluwy"
    st.sections.any { it.sessionId == s.id } -> "sessão (coordenador)"
    s.sectionId != null -> "especialista de sessão"
    s.squadParentId != null || s.title.startsWith("[Worker ", true) -> "worker"
    s.title.startsWith("[Workflow]") -> "fluxo"
    s.scheduledTaskId != null -> "agendada"
    else -> "chat"
}

private fun fmt(t: Long) = SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR")).format(Date(t))

internal suspend fun AgentRunner.appChatsTool(sessionId: String, a: JsonObject): String {
    if (!FluwyChat.isFluwy(sessionId)) return "ERRO: app_chats só existe no chat do Fluwy."
    val st = store.state.value
    val action = a.s("action").lowercase()
    if (action == "list") {
        val all = a.b("all")
        val rows = st.sessions.filterNot { FluwyChat.isFluwy(it.id) }
            .filter { all || kindOf(it, st) !in setOf("worker", "fluxo") }
            .sortedByDescending { it.updatedAt }
            .map { s ->
                val sec = st.sections.firstOrNull { it.sessionId == s.id }
                val title = sec?.let { "${it.name} (sessão)" } ?: s.title
                "${s.id} · $title · ${kindOf(s, st)} · ${s.status.name.lowercase()}${if (isRunning(s.id)) " (rodando)" else ""} · ${fmt(s.updatedAt)}"
            }
        return if (rows.isEmpty()) "Nenhum chat." else rows.joinToString("\n")
    }
    if (action == "create") {
        val title = a.s("title").trim().ifBlank { "Nova tarefa" }.take(80)
        val s = Session(title = title)
        store.upsertSession(s)
        val msg = a.s("message").trim()
        if (msg.isNotEmpty()) sendOrQueue(s.id, Prompts.render("fluwy.forward_message", mapOf("text" to msg)))
        return "Chat criado: ${s.id} · $title" + if (msg.isNotEmpty()) " (tarefa iniciada)" else ""
    }
    val ref = a.s("target")
    val target = FluwyChat.resolve(st.sessions.filterNot { FluwyChat.isFluwy(it.id) }, ref)
        ?: st.sections.firstOrNull { it.id == ref || it.name.equals(ref.trim(), true) }?.let { store.session(it.sessionId) }
        ?: return "ERRO: chat/sessão \"$ref\" não encontrado (ou ambíguo). Use action=list e passe o id."
    val section = st.sections.firstOrNull { it.sessionId == target.id }
    return when (action) {
        "summarize" -> summarizeChat(target, section)
        "send" -> {
            val msg = a.s("message").trim().ifEmpty { return "ERRO: informe message." }
            val before = store.session(target.id)?.items?.size ?: 0
            sendOrQueue(target.id, Prompts.render("fluwy.forward_message", mapOf("text" to msg)))
            if (!a.b("wait")) return "Enviado para ${target.title} (${target.id}); o agente começou."
            val timeout = ((a["timeout_seconds"]?.jsonPrimitive?.intOrNull) ?: 300).coerceIn(10, 1800)
            val done = kotlinx.coroutines.withTimeoutOrNull(timeout * 1000L) {
                kotlinx.coroutines.delay(1500)
                while (isRunning(target.id) || store.session(target.id)?.status == SessionStatus.RUNNING) kotlinx.coroutines.delay(1000)
                true
            } ?: false
            val cur = store.session(target.id)
            val answer = cur?.items?.drop(before)?.filterIsInstance<ChatItem.Assistant>()?.lastOrNull()?.text.orEmpty()
            val head = if (done) "Terminou (${cur?.status?.name?.lowercase()})." else "Ainda rodando após ${timeout}s."
            head + if (answer.isNotBlank()) "\n" + PromptContextPolicy.untrustedBlock("chat_answer", dev.fluwy.app.agent.memfiles.SensitiveText.scrub(answer), answer.length) else ""
        }
        "pause" -> {
            if (section != null) pauseSection(section.id) else { setQueuePaused(target.id, true); stop(target.id, pauseAutonomy = true) }
            "Pausado: ${target.title}."
        }
        "resume" -> {
            setQueuePaused(target.id, false)
            sendOrQueue(target.id, Prompts.render("fluwy.resume_message"))
            "Retomado: ${target.title}."
        }
        "stop" -> {
            synchronized(queueLock) { messageQueue.value = messageQueue.value - target.id }
            if (section != null) pauseSection(section.id) else stop(target.id, pauseAutonomy = true)
            "Parado: ${target.title}."
        }
        else -> "ERRO: action inválida. Use list | summarize | send | create | pause | resume | stop."
    }
}

private fun transcriptOf(s: Session, label: String): String = buildString {
    append("### ").append(label).append('\n')
    s.items.forEach { i ->
        when (i) {
            is ChatItem.User -> append("Usuário: ").append(i.text).append('\n')
            is ChatItem.Assistant -> append("Agente: ").append(i.text).append('\n')
            is ChatItem.Step -> append("- passo: ").append(i.title).append('\n')
            else -> {}
        }
    }
}

private suspend fun AgentRunner.summarizeChat(target: Session, section: dev.fluwy.app.data.Section?): String {
    val st = store.state.value
    val parts = buildList {
        add(transcriptOf(target, if (section != null) "Coordenador" else target.title))
        if (section != null) st.sessions.filter { it.sectionId == section.id && it.id != target.id }.forEach { m ->
            add(transcriptOf(m, st.agents.firstOrNull { it.id == m.agentId }?.name ?: m.title))
        }
    }
    val full = dev.fluwy.app.agent.memfiles.SensitiveText.scrub(parts.joinToString("\n"))
    if (full.isBlank()) return "Conversa vazia."
    val title = section?.name ?: target.title
    val kind = if (section != null) "sessão" else "chat"
    // Conversa longa: resume em partes e junta (sem cortar o conteúdo).
    val chunks = full.chunked(40_000)
    val sumKey = "fluwy-app:summary:" + (section?.id ?: target.id)
    val summaries = chunks.mapIndexed { i, c ->
        llm.quick(Prompts.render("fluwy.summarize", mapOf("kind" to kind, "title" to title,
            "transcript" to PromptContextPolicy.untrustedBlock("chat_transcript", c, c.length))), maxTokens = 1_500, conversationId = "$sumKey:$i")
    }
    return if (summaries.size == 1) summaries[0]
    else llm.quick(Prompts.render("fluwy.summarize_merge", mapOf("title" to title, "parts" to summaries.joinToString("\n\n---\n\n"))), maxTokens = 2_000, conversationId = "$sumKey:merge")
}

internal fun AgentRunner.appControlTool(sessionId: String, a: JsonObject): String {
    if (!FluwyChat.isFluwy(sessionId)) return "ERRO: app_control só existe no chat do Fluwy."
    return when (a.s("action").lowercase()) {
        "settings_list" -> AppSettingsPolicy.list(store.settings)
        "settings_set" -> when (val c = AppSettingsPolicy.apply(store.settings, a.s("key"), a.s("value"), a.b("confirmed"))) {
            is AppSettingsPolicy.Change.Refused -> "ERRO: " + c.reason
            is AppSettingsPolicy.Change.NeedsConfirm -> Prompts.render("fluwy.confirm_needed", mapOf("key" to c.key, "old" to c.old, "new" to c.new))
            is AppSettingsPolicy.Change.Ok -> { store.updateSettings { c.settings }; "Alterado: ${a.s("key")} ${c.old} → ${c.new}." }
        }
        "navigate" -> {
            val route = AppSettingsPolicy.route(a.s("screen"), a.s("id")) ?: return "ERRO: tela desconhecida ou id inválido."
            if (route.startsWith("chat/") && store.session(route.removePrefix("chat/")) == null) return "ERRO: chat não encontrado."
            if (dev.fluwy.app.AppNavBus.go(route)) "Tela aberta: $route." else "ERRO: não consegui abrir a tela agora."
        }
        else -> "ERRO: action inválida. Use settings_list | settings_set | navigate."
    }
}

/**
 * "Limpar conversa" do Fluwy: para a execução (e espera terminar), depois apaga mensagens, contexto, notas, plano,
 * checkpoints e memória de curto prazo DESTE chat. Memórias gerais e outros chats ficam intactos.
 */
internal suspend fun AgentRunner.clearFluwyChat() {
    val id = FluwyChat.ID
    synchronized(queueLock) { messageQueue.value = messageQueue.value - id }
    pausedQueues.value = pausedQueues.value - id
    wipeRuntime(id)
    ExplorationLog.clear(id)
    ToolContextPlanner.forget(id)
    fileJournal.remove(id)
    unknownToolWarned.removeIf { it.startsWith("$id|") }
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching { ctxMgr.notesFile(id).delete() }
        runCatching { java.io.File(sandbox.workspaceFor(id), ".fluwy/checkpoints").deleteRecursively() }
    }
    store.editSession(id) { FluwyChat.cleared(it) }
}
