package dev.fluwy.app.agent

import dev.fluwy.app.FluwyApp
import dev.fluwy.app.llm.bool
import dev.fluwy.app.llm.int
import dev.fluwy.app.llm.str
import dev.fluwy.app.llm.tool
import dev.fluwy.app.prompts.Prompts
import dev.fluwy.app.webhooks.ChatWebhookTrigger
import dev.fluwy.app.webhooks.FilterRule
import dev.fluwy.app.webhooks.HubWebhook
import dev.fluwy.app.webhooks.WebhookFilter
import dev.fluwy.app.webhooks.WebhookFilterLogic
import dev.fluwy.app.webhooks.WebhookHub
import dev.fluwy.app.webhooks.WebhookPollWorker
import dev.fluwy.app.webhooks.WebhookSchema
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Ferramentas de webhooks do API Hub para o agente geral. Tokens e segredos HMAC nunca aparecem nas respostas. */
internal object WebhookToolSchemas {
    val NAMES = setOf("webhook_list", "webhook_save", "webhook_test", "webhook_delete", "chat_webhook_trigger")

    fun all(): List<JsonObject> = listOf(
        tool("webhook_list", Prompts.render("webhook.tool_list"), buildJsonObject {}),
        tool("webhook_save", Prompts.render("webhook.tool_save"), buildJsonObject {
            put("slug", str("Identificador: minúsculas, números e _ (3-40), ex.: novos_emails_gmail"))
            put("name", str("Nome curto")); put("description", str("O que o evento representa"))
            put("origin", enumP("poll", "push"))
            put("event_schema", str("Formato de saída: JSON Schema (type=object, properties, required) OU um exemplo real do item, como texto JSON"))
            put("sample", str("Opcional: exemplo de payload (texto JSON) que segue o schema"))
            put("poll_kind", enumP("connector", "webapi"))
            put("webapi", str("poll_kind=webapi: slug da Web API do Hub (só leitura)"))
            put("conector", str("poll_kind=connector: conector, ex.: gmail")); put("acao", str("Ação de LEITURA do conector"))
            put("campos", buildJsonObject { put("type", "object"); put("description", "Campos da ação/args da Web API (ex.: filtro, limite 20)") })
            put("conexao", str("Id da conexão (opcional)"))
            put("intervalo_s", int("poll: de quanto em quanto tempo verificar, em segundos (padrão 60, mínimo 15)"))
            put("hmac", bool("push: exigir assinatura HMAC (o segredo é gerado e mostrado só ao usuário na tela)"))
        }, listOf("slug", "name", "origin", "event_schema")),
        tool("webhook_test", Prompts.render("webhook.tool_test"), buildJsonObject { put("slug", str("Slug do webhook")); put("check", bool("poll: roda uma verificação real da fonte")) }, listOf("slug")),
        tool("webhook_delete", Prompts.render("webhook.tool_delete"), buildJsonObject { put("slug", str("Slug do webhook")) }, listOf("slug")),
        tool("chat_webhook_trigger", Prompts.render("webhook.tool_chat_trigger"), buildJsonObject {
            put("action", enumP("preview", "create", "list", "pause", "resume", "delete"))
            put("webhook", str("preview/create: slug do webhook escolhido, exatamente como em webhook_list (ex.: \"whatsapp\"). Aceita também slug.")); put("condition", str("Condição em texto, nas palavras do usuário (ex.: \"mensagem do número 5511999990000\")"))
            put("filter", buildJsonObject {
                put("type", "object"); put("description", "Filtro estruturado opcional")
                put("properties", buildJsonObject {
                    put("rules", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "object"); put("properties", buildJsonObject {
                        put("field", str("Campo do formato de saída (a.b)")); put("op", str(WebhookFilterLogic.OPS.joinToString("|") + " (in/not_in/contains: alternativas com |; before/after: datas AAAA-MM-DD, hoje, 7d; regex: até 200 caracteres)")); put("value", str("Valor"))
                    }) }) })
                    put("mode", str("all (E) ou any (OU)")); put("text", str("Fallback: palavras que precisam aparecer no evento"))
                })
            })
            put("instruction", str("O que fazer quando disparar")); put("confirmed", bool("create: true só depois que o usuário confirmou o resumo"))
            put("id", str("pause/resume/delete: id do gatilho"))
            put("debounce_s", int("Janela de agrupamento em segundos (padrão 60)")); put("max_por_hora", int("Máximo de despertares por hora (padrão 12)"))
        }, listOf("action")),
    )

    private fun enumP(vararg v: String) = buildJsonObject { put("type", "string"); put("enum", buildJsonArray { v.forEach { add(JsonPrimitive(it)) } }) }
}

internal suspend fun AgentRunner.webhookTool(sessionId: String, name: String, a: JsonObject): String {
    fun s(k: String) = (a[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
    fun i(k: String) = s(k).toIntOrNull()
    fun b(k: String) = s(k) == "true"
    val app = ctx.applicationContext as FluwyApp
    when (name) {
        "webhook_list" -> {
            val hooks = WebhookHub.all(ctx)
            val mine = WebhookHub.queue(ctx).state().chatTriggers.filter { dev.fluwy.app.triggers.TriggerRegistry.mine(ctx, sessionId, it.sessionId) }
            return (if (hooks.isEmpty()) "Nenhum webhook no Hub." else "Webhooks do API Hub:\n" + hooks.joinToString("\n") { WebhookHub.describeForModel(ctx, it) }) +
                "\n\nGatilhos de webhook nesta conversa: " + (if (mine.isEmpty()) "nenhum" else "\n" + mine.joinToString("\n") { t ->
                    "- ${t.id} · ${t.slug} · ${if (t.enabled) "ativo" else "pausado"} · ${WebhookFilterLogic.summary(t.filter)} · disparos: ${t.fired}" })
        }
        "webhook_save" -> {
            val slug = s("slug")
            if (!Regex("^[a-z][a-z0-9_]{2,39}$").matches(slug)) return "ERRO: slug inválido (minúsculas, números e _, 3 a 40)."
            if (slug == HubWebhook.WHATSAPP_SLUG) return "ERRO: o webhook do WhatsApp é nativo; ajuste em API Hub › WhatsApp."
            val origin = s("origin").ifBlank { HubWebhook.ORIGIN_POLL }
            if (origin !in setOf(HubWebhook.ORIGIN_POLL, HubWebhook.ORIGIN_PUSH)) return "ERRO: origin deve ser poll ou push."
            val schemaText = s("event_schema").ifBlank { (a["event_schema"] as? JsonObject)?.toString().orEmpty() }
            val schema = WebhookSchema.normalize(schemaText) ?: return "ERRO: event_schema precisa ser um objeto JSON (JSON Schema ou exemplo do item)."
            if (WebhookSchema.fields(schema).isEmpty()) return "ERRO: o formato de saída não tem campos."
            val sampleText = s("sample").ifBlank { (a["sample"] as? JsonObject)?.toString().orEmpty() }
            val so = if (sampleText.isNotBlank()) WebhookSchema.parse(sampleText) ?: return "ERRO: sample precisa ser um objeto JSON." else null
            val recent = WebhookHub.queue(ctx).events(slug).mapNotNull { WebhookSchema.parse(it.payload) }
            val errs = dev.fluwy.app.webhooks.WebhookSchemaHealth.check(schema, so, recent)
            if (errs.isNotEmpty()) return "ERRO: o formato de saída não aceita estes payloads (marque como opcional/nullable o que pode faltar ou vir nulo):\n" + errs.take(8).joinToString("\n") { "• $it" }
            val campos = dev.fluwy.app.connectors.HubConnectors.fields(a["campos"]) ?: return "ERRO: campos precisa ser objeto JSON."
            val pollKind = s("poll_kind").ifBlank { if (s("webapi").isNotBlank()) "webapi" else "connector" }
            if (origin == HubWebhook.ORIGIN_POLL) {
                if (pollKind == "webapi") {
                    val api = dev.fluwy.app.browser.WebApiHub.find(ctx, s("webapi")) ?: return "ERRO: Web API ${s("webapi")} não existe no Hub."
                    if (api.sensitive) return "ERRO: ${api.slug} é ação externa; a origem poll só aceita leitura."
                } else if (s("conector").isBlank() || s("acao").isBlank()) return "ERRO: poll de conector precisa de conector e acao (de leitura)."
            }
            val old = WebhookHub.find(ctx, slug)
            val h = (old ?: HubWebhook(slug = slug, name = s("name"), eventSchema = schemaText)).copy(
                name = s("name").take(60), description = s("description").take(400), origin = origin, eventSchema = schemaText, sample = sampleText,
                pollKind = if (origin == HubWebhook.ORIGIN_POLL) pollKind else "", webApiSlug = s("webapi"), piece = s("conector"), action = s("acao"),
                input = campos.toString(), connection = s("conexao"), intervalSeconds = (i("intervalo_s") ?: i("intervalo_min")?.times(60) ?: old?.intervalSeconds ?: dev.fluwy.app.webhooks.WebhookPollPolicy.DEFAULT_INTERVAL_S)
                    .coerceIn(dev.fluwy.app.webhooks.WebhookPollPolicy.MIN_INTERVAL_S, dev.fluwy.app.webhooks.WebhookPollPolicy.MAX_INTERVAL_S), nextPollAt = null, failures = 0, retryUntil = 0,
                hmacSecret = if (b("hmac")) old?.hmacSecret?.ifBlank { null } ?: dev.fluwy.app.webhooks.WebhookSecurity.newToken() else "",
                // Mudou a fonte: nova linha de base.
                baselineDone = old != null && old.piece == s("conector") && old.action == s("acao") && old.webApiSlug == s("webapi") && old.baselineDone,
                seen = if (old != null && old.piece == s("conector") && old.action == s("acao") && old.webApiSlug == s("webapi")) old.seen else emptyList(),
                lastError = "")
            WebhookHub.save(ctx, h)
            val first = if (origin == HubWebhook.ORIGIN_POLL && !h.baselineDone) WebhookPollWorker.poll(app, slug) else ""
            return "OK: webhook \"${h.name}\" ($slug) salvo · origem $origin" + (if (first.isNotBlank()) " · 1ª verificação: $first" else "") +
                (if (origin == HubWebhook.ORIGIN_PUSH) " · endereço local /hook/$slug/<token> (o token aparece só na tela do Hub)" else "") +
                "\nFormato de saída:\n" + WebhookSchema.describe(schema) + "\nPróximo passo: webhook_test slug=$slug."
        }
        "webhook_test" -> {
            val h = WebhookHub.resolve(ctx, s("slug")) ?: return "ERRO: webhook não existe. Slugs válidos: " + WebhookHub.all(ctx).joinToString { it.slug }
            if (b("check") && h.origin == HubWebhook.ORIGIN_POLL) return "Verificação real: " + WebhookPollWorker.poll(app, h.slug)
            val ex = WebhookHub.sampleOf(h)
            val errs = WebhookSchema.validate(WebhookHub.schemaOf(h), ex)
            val r = WebhookHub.test(ctx, h.slug)
            return (if (r.ok) "OK: evento de teste aceito (${r.note})." else "ERRO: ${r.note}") +
                (if (errs.isEmpty()) " Exemplo válido contra o formato de saída." else " Exemplo fora do formato:\n" + errs.joinToString("\n") { "• $it" })
        }
        "webhook_delete" -> {
            val h = WebhookHub.resolve(ctx, s("slug")) ?: return "ERRO: webhook não existe. Slugs válidos: " + WebhookHub.all(ctx).joinToString { it.slug }
            if (h.origin == HubWebhook.ORIGIN_WHATSAPP) return "ERRO: o webhook do WhatsApp é nativo e não pode ser removido (pode ser pausado na tela)."
            WebhookHub.remove(ctx, h.slug); return "Webhook ${h.slug} removido."
        }
        "chat_webhook_trigger" -> return chatWebhookTrigger(sessionId, a).text
    }
    return "ERRO: ferramenta desconhecida."
}

/** Resultado de chat_webhook_trigger: [preview] = prévia válida pronta para confirmar ([summary] vai no cartão). */
internal data class ChatTriggerOut(val text: String, val preview: Boolean = false, val summary: String = "")

internal fun AgentRunner.chatWebhookTrigger(sessionId: String, a0: JsonObject): ChatTriggerOut {
    val action = WebhookTriggerArgs.action(a0)
    // Confirmação só vale depois de uma prévia mostrada ao usuário nesta conversa (create direto vira prévia).
    val confirmed = WebhookTriggerArgs.confirmed(a0) && ChatTriggerPending.get(sessionId) != null
    // Confirmação curta ({action:create, confirmed:true}) reaproveita a prévia guardada: sem isso o modelo entrava em loop.
    val a = if (action == "create" && confirmed) ChatTriggerPending.merge(ChatTriggerPending.get(sessionId), a0) else a0
    fun s(k: String) = (a[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
    fun i(k: String) = s(k).toIntOrNull()
    return chatWebhookTriggerText(sessionId, a, action, confirmed, ::s, ::i)
}

private fun AgentRunner.chatWebhookTriggerText(sessionId: String, a: JsonObject, action: String, confirmed: Boolean, s: (String) -> String, i: (String) -> Int?): ChatTriggerOut {
    val q = WebhookHub.queue(ctx)
    fun mine(id: String) = q.state().chatTriggers.firstOrNull { it.id == id && dev.fluwy.app.triggers.TriggerRegistry.mine(ctx, sessionId, it.sessionId) }
    fun t(x: String) = ChatTriggerOut(x)
    when (action) {
        "list" -> return t(dev.fluwy.app.triggers.TriggerStatus.list(dev.fluwy.app.triggers.TriggerRegistry.forSession(ctx, sessionId)))
        "pause", "resume" -> {
            val g = mine(s("id")) ?: return t("ERRO: gatilho não encontrado nesta conversa (veja action=list).")
            q.upsertChatTrigger(g.copy(enabled = action == "resume")); WebhookHub.kick()
            return t("Gatilho ${g.id} ${if (action == "resume") "reativado" else "pausado"}.")
        }
        "delete" -> {
            val g = mine(s("id")) ?: return t("ERRO: gatilho não encontrado nesta conversa.")
            q.removeChatTrigger(g.id); return t("Gatilho ${g.id} removido.")
        }
        "preview", "create" -> {
            val hooks = WebhookHub.all(ctx)
            val key = WebhookTriggerArgs.webhookKey(a, hooks.flatMap { listOf(it.slug, it.name) })
            val h = when (val p = WebhookTriggerArgs.pick(key, hooks.map { it.slug to it.name }, WebhookHub.resolve(ctx, key)?.slug)) {
                is WebhookTriggerArgs.Pick.Use -> WebhookHub.find(ctx, p.slug)!!
                WebhookTriggerArgs.Pick.None -> return t(Prompts.render("webhook.trigger_none"))
                is WebhookTriggerArgs.Pick.Ask -> return t(Prompts.render("webhook.trigger_pick", mapOf("list" to p.options.joinToString("; ") { "${it.first} · ${it.second}" })))
                is WebhookTriggerArgs.Pick.Unknown -> return t(Prompts.render("webhook.trigger_unknown", mapOf("key" to p.key, "list" to hooks.joinToString("; ") { "${it.slug} · ${it.name}" })))
            }
            val cond = WebhookTriggerArgs.condition(a)
            if (cond.isBlank() && (a["filter"] as? JsonObject).isNullOrEmpty())
                return t(Prompts.render("webhook.trigger_need_condition", mapOf("slug" to h.slug, "name" to h.name)))
            val typed = WebhookSchema.fields(WebhookHub.schemaOf(h))
            val fields = typed.map { it.first }
            val given = (a["filter"] as? JsonObject)?.let(::parseFilter)
            val f = given?.takeIf { it.rules.isNotEmpty() || it.text.isNotBlank() } ?: WebhookFilterLogic.parse(cond, fields)
            val recent = WebhookHub.queue(ctx).events(h.slug).take(30).mapNotNull { runCatching { kotlinx.serialization.json.Json.parseToJsonElement(it.payload) }.getOrNull() }
            val pv = WebhookFilterLogic.preview(f, fields, typed.toMap(), WebhookHub.sampleOf(h), recent)
            val problems = pv.problems
            if (problems.isNotEmpty()) return t("ERRO no filtro:\n" + problems.joinToString("\n") { "• $it" } + "\nCampos disponíveis: " + fields.joinToString() +
                "\nPróximo passo: chame action=preview com webhook=${h.slug} e a condição corrigida.")
            val summary = "Webhook: ${h.name} (${h.slug})\nQuando: ${WebhookFilterLogic.summary(f)}\nFazer: ${s("instruction").ifBlank { cond }}\n" +
                "Limites: agrupa eventos em ${(i("debounce_s") ?: 60)} s, no máximo ${(i("max_por_hora") ?: 12)} despertares/hora"
            val sampleHit = pv.sampleMatches
            if (action == "preview" || !confirmed) {
                // Guarda a prévia: a confirmação ({action:create, confirmed:true}) completa o resto daqui.
                ChatTriggerPending.put(sessionId, JsonObject(a + mapOf("webhook" to JsonPrimitive(h.slug), "condition" to JsonPrimitive(cond),
                    "filter" to kotlinx.serialization.json.Json.parseToJsonElement(filterJson(f)))))
                val stats = "O evento de exemplo " + (if (sampleHit) "casa" else "não casa") + " com o filtro; ${pv.matched} de ${pv.total} evento(s) recente(s) casam."
                return ChatTriggerOut(Prompts.render("webhook.trigger_preview", mapOf("summary" to summary, "filter" to filterJson(f), "stats" to stats)), preview = true, summary = summary)
            }
            val g = ChatWebhookTrigger(sessionId = dev.fluwy.app.triggers.TriggerRegistry.canonicalSession(ctx, sessionId), slug = h.slug, condition = cond.take(300), filter = f,
                instruction = s("instruction").take(800), debounceSeconds = (i("debounce_s") ?: 60).coerceIn(0, 3600), maxPerHour = (i("max_por_hora") ?: 12).coerceIn(1, 120))
            q.upsertChatTrigger(g)
            ChatTriggerPending.clear(sessionId)
            dev.fluwy.app.webhooks.WebhookAudit.log("gatilho de chat criado id=${g.id} slug=${g.slug} sess=${sessionId.take(8)} quando: ${WebhookFilterLogic.summary(f)}")
            if (h.slug == HubWebhook.WHATSAPP_SLUG) runCatching { dev.fluwy.app.browser.WhatsAppHub.start(ctx) }
            return t(Prompts.render("webhook.trigger_created", mapOf("id" to g.id, "slug" to g.slug, "summary" to summary)))
        }
    }
    return t("ERRO: action inválida (preview, create, list, pause, resume, delete). Próximo passo: chame com action=preview, webhook=<slug> e condition.")
}

private fun parseFilter(o: JsonObject): WebhookFilter = WebhookFilter(
    rules = (o["rules"] as? JsonArray).orEmpty().mapNotNull { r ->
        val ro = r as? JsonObject ?: return@mapNotNull null
        fun v(k: String) = (ro[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        FilterRule(v("field"), v("op").lowercase(), v("value")).takeIf { it.field.isNotEmpty() }
    },
    mode = (o["mode"] as? JsonPrimitive)?.contentOrNull?.takeIf { it == "any" } ?: "all",
    text = (o["text"] as? JsonPrimitive)?.contentOrNull.orEmpty().take(200))

private fun filterJson(f: WebhookFilter): String = kotlinx.serialization.json.Json.encodeToString(WebhookFilter.serializer(), f)

/** chat_webhook_trigger sem webhook e com vários no Hub: mostra o cartão de escolha em vez de erro. */
internal fun AgentRunner.chatWebhookAskCard(sessionId: String, a: JsonObject): AgentRunner.ToolResult? {
    if (WebhookTriggerArgs.action(a) !in setOf("preview", "create")) return null
    val hooks = WebhookHub.all(ctx)
    val key = WebhookTriggerArgs.webhookKey(a, hooks.flatMap { listOf(it.slug, it.name) })
    val p = WebhookTriggerArgs.pick(key, hooks.map { it.slug to it.name }, WebhookHub.resolve(ctx, key)?.slug) as? WebhookTriggerArgs.Pick.Ask ?: return null
    val opts = p.options.map { dev.fluwy.app.data.QuestionOption(it.second.take(80), it.first) } + dev.fluwy.app.data.QuestionOption("Criar novo webhook", "webhook_save")
    val q = dev.fluwy.app.data.QuestionSpec(Prompts.render("webhook.trigger_pick_question"), "Webhook", opts.take(4))
    store.addItem(sessionId, dev.fluwy.app.data.ChatItem.Question(questions = listOf(q)))
    return AgentRunner.ToolResult(Prompts.render("webhook.trigger_pick_shown"), dev.fluwy.app.data.SessionStatus.WAITING_USER)
}
