package dev.fluwy.app.agent

import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.QuestionOption
import dev.fluwy.app.data.QuestionSpec
import dev.fluwy.app.data.SelectOption
import dev.fluwy.app.data.SessionStatus
import dev.fluwy.app.prompts.Prompts
import dev.fluwy.app.triggers.guided.GuidedSetup
import dev.fluwy.app.triggers.guided.GuidedSetup.Src
import dev.fluwy.app.triggers.guided.GuidedSetup.StepId
import dev.fluwy.app.triggers.guided.GuidedSetupOptions
import dev.fluwy.app.webhooks.ChatWebhookTrigger
import dev.fluwy.app.webhooks.FilterRule
import dev.fluwy.app.webhooks.HubWebhook
import dev.fluwy.app.webhooks.WebhookFilterLogic
import dev.fluwy.app.webhooks.WebhookHub
import dev.fluwy.app.webhooks.WebhookSchema
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Executor do [GuidedSetup] no chat: mostra cada etapa como cartão (pergunta ou lista de seleção com dados reais),
 * recebe a resposta direto do cartão (sem passar pelo modelo) e, no fim, cria o gatilho ou entrega o resumo ao modelo
 * para montar o fluxo. O limite de perguntas do ask_question não se aplica: as etapas são do app.
 */
object GuidedSetupRunner {
    data class State(val draft: GuidedSetup.Draft, val itemId: String = "", val step: StepId = StepId.SOURCE, val options: List<GuidedSetup.Opt> = emptyList())
    private val map = ConcurrentHashMap<String, State>()
    fun active(sessionId: String) = map.containsKey(sessionId)
    fun cancel(sessionId: String) { map.remove(sessionId) }

    /** Resposta de um cartão de pergunta do assistente: true = consumida (não vai ao modelo). */
    fun onQuestion(r: AgentRunner, sessionId: String, itemId: String, answers: List<List<String>>): Boolean {
        val st = map[sessionId]?.takeIf { it.itemId == itemId } ?: return false
        val a = answers.firstOrNull().orEmpty().firstOrNull { it.isNotBlank() }
        if (a == null && st.step != StepId.CONDITION) { map.remove(sessionId); r.send(sessionId, Prompts.render("setup.cancelled"), showUserMessage = false); return true }
        advance(r, sessionId, st, a.orEmpty()); return true
    }

    fun onSelect(r: AgentRunner, sessionId: String, itemId: String, ids: List<String>): Boolean {
        val st = map[sessionId]?.takeIf { it.itemId == itemId } ?: return false
        advance(r, sessionId, st, ids.firstOrNull() ?: GuidedSetup.ANY); return true
    }

    private fun advance(r: AgentRunner, sessionId: String, st: State, answer: String) {
        val d = GuidedSetup.apply(st.draft, st.step, answer, st.options)
        map[sessionId] = st.copy(draft = d, itemId = "")
        r.scope.launch { runCatching { r.postGuidedStep(sessionId) }.onFailure { dev.fluwy.app.diag.ErrorLog.log("setup", it, "assistente guiado", sessionId) } }
    }

    internal fun start(sessionId: String, d: GuidedSetup.Draft) { map[sessionId] = State(d) }
    internal fun get(sessionId: String) = map[sessionId]
    internal fun put(sessionId: String, s: State) { map[sessionId] = s }
    internal fun done(sessionId: String) { map.remove(sessionId) }
}

/** Inicia o assistente (ferramenta chamada sem os dados): a origem citada no pedido já pula a 1ª etapa. */
internal suspend fun AgentRunner.startGuidedSetup(sessionId: String, kind: GuidedSetup.Kind, hint: String): AgentRunner.ToolResult {
    val lastUser = store.session(sessionId)?.items?.lastOrNull { it is ChatItem.User }?.let { (it as ChatItem.User).text }.orEmpty()
    // A intenção do pedido manda: "crie um fluxo" nunca vira gatilho de chat (e vice-versa).
    val k = dev.fluwy.app.triggers.guided.SetupIntent.fromHistory(userRequests(sessionId)) ?: kind
    GuidedSetupRunner.start(sessionId, GuidedSetup.Draft(k, source = GuidedSetup.detectSource("$hint $lastUser")))
    postGuidedStep(sessionId)
    return AgentRunner.ToolResult(Prompts.render("setup.started"), SessionStatus.WAITING_USER)
}

internal suspend fun AgentRunner.postGuidedStep(sessionId: String) {
    val st = GuidedSetupRunner.get(sessionId) ?: return
    val d = st.draft
    if (GuidedSetup.next(d) == StepId.DONE) { GuidedSetupRunner.done(sessionId); finishGuided(sessionId, d); return }
    val dyn = if (GuidedSetup.next(d) == StepId.TARGET) guidedOptions(sessionId, d.source!!) else emptyList()
    val step = GuidedSetup.step(d, dyn)
    val item: ChatItem = if (step.dynamic) ChatItem.Select(title = step.title.take(80), items = step.options.map { SelectOption(it.value, it.label, it.sub) }, multi = false)
        else ChatItem.Question(questions = listOf(QuestionSpec(step.question, step.title, step.options.map { QuestionOption(it.label.take(80), it.sub) }, allowOther = step.allowOther)))
    GuidedSetupRunner.put(sessionId, st.copy(itemId = item.id, step = step.id, options = step.options))
    store.addItem(sessionId, item)
    store.editSession(sessionId) { if (it.status != SessionStatus.RUNNING) it.copy(status = SessionStatus.WAITING_USER) else it }
}

/** Último pedido visível do usuário na sessão (para a intenção fluxo × gatilho). */
internal fun AgentRunner.lastUserRequest(sessionId: String): String =
    store.session(sessionId)?.items?.lastOrNull { it is ChatItem.User }?.let { (it as ChatItem.User).text }.orEmpty()

/** Pedidos visíveis do usuário (mais antigos primeiro; últimos 12). */
internal fun AgentRunner.userRequests(sessionId: String): List<String> =
    store.session(sessionId)?.items?.filterIsInstance<ChatItem.User>()?.map { it.text }.orEmpty().takeLast(12)

/** Ferramenta de [tool] usada para um pedido do outro tipo: erro curto (null = ok). */
internal fun AgentRunner.intentConflict(sessionId: String, tool: GuidedSetup.Kind): AgentRunner.ToolResult? =
    dev.fluwy.app.triggers.guided.SetupIntent.conflict(tool, userRequests(sessionId))?.let {
        AgentRunner.ToolResult(Prompts.render(if (it == GuidedSetup.Kind.FLOW) "setup.intent_flow" else "setup.intent_trigger"), isError = true)
    }

/** Opções reais da etapa de alvo; falha da fonte não trava: sobram "Qualquer" e "Outro". */
private suspend fun AgentRunner.guidedOptions(sessionId: String, s: Src): List<GuidedSetup.Opt> = runCatching {
    when (s) {
        Src.WHATSAPP -> GuidedSetupOptions.whatsapp(selectSource(sessionId, "whatsapp_chats", null).map { Triple(it.id, it.label, it.sub) })
        Src.GMAIL -> GuidedSetupOptions.gmail(gmailHook()?.let { h -> WebhookHub.queue(ctx).events(h.slug).take(50).mapNotNull {
            runCatching { kotlinx.serialization.json.Json.parseToJsonElement(it.payload) as? JsonObject }.getOrNull() } }.orEmpty())
        Src.WEBAPI -> GuidedSetupOptions.webapis(dev.fluwy.app.browser.WebApiHub.all(ctx).filter { it.enabled && !it.sensitive }.map { it.slug to it.name })
        Src.CONNECTOR -> GuidedSetupOptions.connectors(dev.fluwy.app.connectors.HubConnectors.connections(store).map { Triple(it.pieceName, it.externalId, it.displayName) })
        Src.WEBHOOK -> GuidedSetupOptions.hooks(WebhookHub.all(ctx).map { it.slug to it.name })
    }
}.getOrElse { dev.fluwy.app.diag.ErrorLog.log("setup", it, "opções de ${s.label}", sessionId); emptyList() }

private fun AgentRunner.gmailHook(): HubWebhook? = WebhookHub.all(ctx).firstOrNull { it.slug.contains("gmail") || it.name.contains("gmail", true) }

private suspend fun AgentRunner.finishGuided(sessionId: String, d: GuidedSetup.Draft) {
    if (d.cancelled) { send(sessionId, Prompts.render("setup.cancelled"), showUserMessage = false); return }
    val summary = GuidedSetup.summary(d)
    if (d.kind == GuidedSetup.Kind.FLOW) { send(sessionId, Prompts.render("setup.flow_ready", mapOf("summary" to summary, "target" to d.target.orEmpty())), showUserMessage = false); return }
    val created = runCatching { createGuidedTrigger(sessionId, d) }.onFailure { dev.fluwy.app.diag.ErrorLog.log("setup", it, "criar gatilho guiado", sessionId) }.getOrNull()
    send(sessionId, if (created != null) Prompts.render("setup.created", mapOf("summary" to summary, "id" to created))
        else Prompts.render("setup.handoff", mapOf("summary" to summary, "target" to d.target.orEmpty())), showUserMessage = false)
}

/** Cria o gatilho no store único. null = falta algo que só o modelo resolve (ex.: ação de leitura do conector). */
private suspend fun AgentRunner.createGuidedTrigger(sessionId: String, d: GuidedSetup.Draft): String? {
    val app = ctx.applicationContext as dev.fluwy.app.FluwyApp
    val sid = dev.fluwy.app.triggers.TriggerRegistry.canonicalSession(ctx, sessionId)
    val target = d.target.orEmpty(); val cond = d.condition.orEmpty(); val action = d.action.orEmpty()
    if (d.source == Src.WEBAPI && target.isNotBlank()) {
        val r = dev.fluwy.app.triggers.NewTriggerSave.save(app, dev.fluwy.app.triggers.NewTriggerLogic.Draft(name = "Gatilho ${target.take(40)}",
            source = dev.fluwy.app.triggers.NewTriggerLogic.Source.WEBAPI, target = target, condition = cond, sessionId = sid, instruction = action))
        return if (r.startsWith("ativo")) r else null
    }
    val h = when (d.source) {
        Src.WHATSAPP -> WebhookHub.find(ctx, HubWebhook.WHATSAPP_SLUG)
        Src.WEBHOOK -> WebhookHub.find(ctx, target)
        Src.GMAIL -> gmailHook()
        else -> null
    } ?: return null
    val fields = WebhookSchema.fields(WebhookHub.schemaOf(h)).map { it.first }
    val base = WebhookFilterLogic.parse(cond, fields)
    val extra = when {
        target.isBlank() || d.source == Src.WEBHOOK -> null
        d.source == Src.WHATSAPP -> if ('@' in target) FilterRule("chat", "eq", target) else FilterRule("chat_name", "contains", target)
        target.startsWith("label:") -> FilterRule(fields.firstOrNull { it.contains("label", true) } ?: "labels", "contains", target.removePrefix("label:"))
        else -> FilterRule(fields.firstOrNull { it.contains("from", true) } ?: "from", "contains", target.removePrefix("from:"))
    }
    val f = base.copy(rules = listOfNotNull(extra) + base.rules, mode = "all")
    val t = ChatWebhookTrigger(sessionId = sid, slug = h.slug, condition = cond.take(300), filter = f, instruction = action.take(800))
    WebhookHub.queue(ctx).upsertChatTrigger(t); WebhookHub.kick()
    dev.fluwy.app.webhooks.WebhookAudit.log("gatilho guiado criado id=${t.id} slug=${h.slug} sess=${sid.take(8)} quando: ${WebhookFilterLogic.summary(f)}")
    if (h.slug == HubWebhook.WHATSAPP_SLUG) runCatching { dev.fluwy.app.browser.WhatsAppHub.start(ctx) }
    return t.id
}
