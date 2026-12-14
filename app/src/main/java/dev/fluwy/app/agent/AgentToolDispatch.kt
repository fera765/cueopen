package dev.fluwy.app.agent

import dev.fluwy.app.evolution.evolveTool
import dev.fluwy.app.browser.BrowserHost
import dev.fluwy.app.data.AgentProfile
import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.KnowledgeItem
import dev.fluwy.app.data.LlmMessage
import dev.fluwy.app.data.PlanPhase
import dev.fluwy.app.data.Session
import dev.fluwy.app.data.Section
import dev.fluwy.app.data.SectionTask
import dev.fluwy.app.data.TaskStatus
import dev.fluwy.app.data.newId
import dev.fluwy.app.data.SessionStatus
import dev.fluwy.app.data.StepStatus
import dev.fluwy.app.data.Store
import dev.fluwy.app.files.AtomicTextFile
import dev.fluwy.app.llm.OpenRouter
import dev.fluwy.app.llm.LlmTruncationPolicy
import dev.fluwy.app.llm.ToolCall
import dev.fluwy.app.llm.bool
import dev.fluwy.app.llm.int
import dev.fluwy.app.llm.str
import dev.fluwy.app.llm.strArray
import dev.fluwy.app.llm.tool
import dev.fluwy.app.util.runCatchingCancellable
import dev.fluwy.app.sandbox.Sandbox
import dev.fluwy.app.trading.TradeCoordinator
import dev.fluwy.app.uiconnector.iqoption.IqTradeWaitDirective
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import dev.fluwy.app.wallet.WalletAgentPolicyStore
import dev.fluwy.app.wallet.SolanaWalletRepository
import dev.fluwy.app.wallet.SolanaRpcClient
import dev.fluwy.app.wallet.SolanaNetwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.joinAll
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.HashMap
import java.util.Locale
import dev.fluwy.app.agent.AgentRunner.AgentTask
import dev.fluwy.app.agent.AgentRunner.CustomDefParserFence
import dev.fluwy.app.agent.AgentRunner.Delegation
import dev.fluwy.app.agent.AgentRunner.Delivered
import dev.fluwy.app.agent.AgentRunner.FileChange
import dev.fluwy.app.agent.AgentRunner.QueuedMessage
import dev.fluwy.app.agent.AgentRunner.SectionPermissions
import dev.fluwy.app.agent.AgentRunner.SquadTask
import dev.fluwy.app.agent.AgentRunner.ToolResult
import dev.fluwy.app.agent.AgentRunner.WorkerMerge
import dev.fluwy.app.agent.AgentRunner.WorkerOutcome
import dev.fluwy.app.agent.AgentRunner.LoopGuards.ACTION_INTENT
import dev.fluwy.app.agent.AgentRunner.LoopGuards.BROWSER_WAIT_FOREGROUND_MS
import dev.fluwy.app.agent.AgentRunner.LoopGuards.CONTENT_REPEAT_TOOLS
import dev.fluwy.app.agent.AgentRunner.LoopGuards.DELEGATION_STARTED
import dev.fluwy.app.agent.AgentRunner.LoopGuards.MAX_AUTO_NUDGES
import dev.fluwy.app.agent.AgentRunner.LoopGuards.MAX_EDIT_FAILS
import dev.fluwy.app.agent.AgentRunner.LoopGuards.MAX_PARALLEL_MEMBERS
import dev.fluwy.app.agent.AgentRunner.LoopGuards.MAX_PLAN_NUDGES
import dev.fluwy.app.agent.AgentRunner.LoopGuards.MEMBER_SLOW_MINUTES
import dev.fluwy.app.agent.AgentRunner.LoopGuards.NETWORK_MAX_WAIT_MS
import dev.fluwy.app.agent.AgentRunner.LoopGuards.NETWORK_RETRY_HINT_MS
import dev.fluwy.app.agent.AgentRunner.LoopGuards.POST_COMPACTION_READS
import dev.fluwy.app.agent.AgentRunner.LoopGuards.PURE_REPEAT_TOOLS
import dev.fluwy.app.agent.AgentRunner.LoopGuards.STALE_SNAPSHOT_MINUTES
import dev.fluwy.app.agent.AgentRunner.LoopGuards.STRICT_REPEAT_TOOLS
import dev.fluwy.app.agent.AgentRunner.LoopGuards.hasActionIntent
import dev.fluwy.app.agent.AgentRunner.LoopGuards.memoizeConnectorBuilderCall
import dev.fluwy.app.agent.AgentRunner.LoopGuards.repeatToolThreshold
import dev.fluwy.app.agent.AgentRunner.LoopGuards.similar

internal suspend fun AgentRunner.runTool(
    sessionId: String,
    call: ToolCall,
    allowDeviceTools: Boolean,
    model: String,
    visualInspectionUsed: MutableSet<String>,
    accessibilityReadScreenCompleted: MutableSet<String>,
): ToolResult {
    pixAttachTool(sessionId, call) { runTool(sessionId, it, allowDeviceTools, model, visualInspectionUsed, accessibilityReadScreenCompleted) }?.let { return it }
    val editSession = store.session(sessionId)?.takeIf { it.connectorEditId != null }
    if (editSession != null) {
        val browserEnabled = store.agent(editSession.agentId)?.useBrowser != false
        if (!ConnectorEditToolPolicy.allows(call.name, browserEnabled))
            return ToolResult("RECUSADO: este chat só pode consultar páginas públicas no browser e preparar uma atualização para o conector selecionado.")
    }
    if (call.argsJson.startsWith(dev.fluwy.app.llm.ReplyToolCalls.INVALID_ARGS_PREFIX)) {
        store.addItem(sessionId, ChatItem.Step(tool = call.name, title = "Argumentos cortados", args = call.name, result = "JSON de argumentos inválido/cortado", status = StepStatus.ERROR))
        return ToolResult(dev.fluwy.app.prompts.Prompts.render("tool_fail.truncated_args", mapOf("tool" to call.name)), isError = true)
    }
    val parsed = runCatching { json.parseToJsonElement(call.argsJson).jsonObject }
    if (parsed.isFailure && call.argsJson.isNotBlank() && call.argsJson != "{}") {
        val safeError = if (call.name == "connector_edit_propose") "A proposta chegou incompleta; tente novamente com uma alteração menor." else call.argsJson.takeLast(300)
        store.addItem(sessionId, ChatItem.Step(tool = call.name, title = "Argumentos cortados", args = call.name, result = safeError, status = StepStatus.ERROR))
        if (call.name == "connector_edit_propose") return ToolResult("ERRO: a proposta chegou incompleta. Envie uma alteração menor; o conteúdo parcial não foi exibido nem aplicado.")
        return ToolResult(dev.fluwy.app.prompts.Prompts.render("tool_fail.truncated_args", mapOf("tool" to call.name)), isError = true)
    }
    val a: JsonObject = parsed.getOrDefault(JsonObject(emptyMap()))
    fun s(k: String) = a[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    dev.fluwy.app.device.DeviceCapPolicy.requiredCapability(call.name)?.let { capability ->
        if (!allowDeviceTools)
            return ToolResult("RECUSADO: ferramentas Android não estão disponíveis nesta execução de worker.")
        val agent = store.agent(store.session(sessionId)?.agentId)
        if (agent == null || capability !in agent.deviceCaps)
            return ToolResult("RECUSADO: este agente não tem opt-in para '${dev.fluwy.app.device.DeviceCaps.all.firstOrNull { it.id == capability }?.title ?: capability}'.")
        if (dev.fluwy.app.device.DeviceCapPolicy.requiresSystemGrant(call.name) &&
            !dev.fluwy.app.device.DeviceCaps.granted(ctx, capability))
            return ToolResult("RECUSADO: a permissão Android desta capability foi revogada ou não foi concedida. Habilite-a nas permissões deste agente e confirme no Android.")
    }
    fun i(k: String) = a[k]?.jsonPrimitive?.intOrNull
    fun b(k: String) = a[k]?.jsonPrimitive?.booleanOrNull ?: false
    fun sl(k: String): List<String> = runCatching {
        (a[k] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
    }.getOrDefault(emptyList())
    val cwd = sandbox.guestPath(sessionId)
    val editDecision = editTargetDecision(sessionId, call.name, a)
    if (editDecision is EditTargetGuard.Decision.Refuse) return ToolResult(editTargetRefusal(editDecision))
    if (editDecision is EditTargetGuard.Decision.Rename) return webApiToolWithPill(sessionId, call.name, a).also { applyEditRename(sessionId, editDecision, it) }

    // Ferramentas "silenciosas" com card próprio
    when (call.name) {
        "install_capability" -> return ToolResult(installCapability(sessionId, s("source")))
        "app_chats" -> return ToolResult(appChatsTool(sessionId, a))
        "app_control" -> return ToolResult(appControlTool(sessionId, a))
        "create_section" -> return createSection(sessionId, s("name"), s("description"), s("coordinator_instructions"), s("skills_json").ifBlank { s("agents_json") },
            s("first_task"), s("suggested_android_caps"), b("suggest_wallet"), b("autonomous"), i("schedule_minutes") ?: 0,
            s("new_skills_json"), s("avatars_json"))
        "team_delegate" -> {
            val sec = store.section(store.session(sessionId)?.sectionId)
            val goal = sec?.planGoal?.ifBlank { null } ?: store.session(sessionId)?.llm?.lastOrNull { it.role == "user" && it.content?.startsWith("[") != true }?.content?.take(600)
            val brief = buildString {
                append(s("task"))
                if (s("output_format").isNotBlank()) append("\n\nFormato da entrega: ").append(s("output_format"))
                if (s("tools_hint").isNotBlank()) append("\nFerramentas/fontes indicadas: ").append(s("tools_hint"))
                if (s("boundaries").isNotBlank()) append("\nLimites (não faça): ").append(s("boundaries"))
                if (!goal.isNullOrBlank()) append("\n\n[Objetivo geral do time, para contexto — sua parte é só a tarefa acima]: ").append(goal)
                append("\n\nEntregue: material completo em arquivo no workspace + resumo curto (até ~250 palavras) com os achados principais e o caminho do arquivo.")
            }
            return ToolResult(teamDelegate(sessionId, s("agent"), brief, b("wait"), (i("timeout_minutes") ?: 15).coerceIn(1, 30)))
        }
        "team_status" -> return ToolResult(teamStatus(sessionId))
        "team_plan" -> return ToolResult(teamPlan(sessionId, s("goal"), s("tasks_json")))
        "team_reassign" -> return ToolResult(teamReassign(sessionId, s("task_id"), s("agent"), s("note")))
        "section_done" -> {
            val sec = store.section(store.session(sessionId)?.sectionId) ?: return ToolResult("ERRO: esta conversa não é uma seção.")
            val open = sec.plan.filter { it.status == TaskStatus.PENDING || it.status == TaskStatus.RUNNING || it.status == TaskStatus.REVIEW }
            if (open.isNotEmpty()) return ToolResult("RECUSADO: ainda há etapas em aberto no plano (${open.joinToString { it.id }}). Conclua/valide essas etapas (ou cancele com team_review) antes de encerrar.")
            autoDone.add(sec.id)
            val summary = s("summary").ifBlank { "Objetivo da seção concluído." }
            // O coordenador costuma escrever o relatório no chat e depois repeti-lo aqui: não mostra duas vezes.
            if (!alreadyReported(sessionId, summary)) store.addItem(sessionId, ChatItem.Assistant(text = summary, final = true))
            return ToolResult("ok", SessionStatus.DONE)
        }
        "userscript_inspect" -> {
            val url = s("url").trim()
            if (url.isNotBlank()) {
                val current = runCatching { browserFor(sessionId).ui.value.url }.getOrDefault("")
                if (BrowserVisitLog.canonical(url) != BrowserVisitLog.canonical(current)) {
                    val nav = browserFor(sessionId).navigate(BrowserVisitLog.canonical(url))
                    if (nav.startsWith("ERROR")) return ToolResult(nav)
                }
            }
            val selectors = s("selectors").split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            val out = browserFor(sessionId).inspectForScript(selectors, s("text").trim())
            if (!out.startsWith("ERROR")) scriptPolicy(sessionId).onInspect()
            return ToolResult(out + if (selectors.isEmpty() && s("text").isBlank()) "\n(Dica: passe selectors e/ou text para localizar o alvo.)" else "")
        }
        "webapi_get" -> return webApiGet(s("api"))
        "webapi_list", "webapi_call", "webapi_test", "webapi_save", "webapi_probe", "webapi_inspect", "webapi_promote" -> return webApiToolWithPill(sessionId, call.name, a)
        "userscript_test", "userscript_propose" -> return userscriptTool(sessionId, call.name, a)
        "request_tools" -> return ToolResult(requestExpansion(sessionId, s("group").ifBlank { null }, s("tool").ifBlank { null }, s("reason")))
        "team_review" -> return ToolResult(teamReview(sessionId, s("task_id"), s("verdict"), s("note")))
        "team_message" -> return ToolResult(teamMessage(sessionId, s("agent"), s("message")))
        "team_stop" -> return ToolResult(teamStop(sessionId, s("agent"), s("reason")))
        "update_plan" -> {
            val phaseEls = a["phases"]?.jsonArray.orEmpty()
            val done = i("done_count") ?: 0
            val prev = (store.session(sessionId)?.items?.lastOrNull { it is ChatItem.Plan } as? ChatItem.Plan)?.phases.orEmpty()
            val plan = ChatItem.Plan(goal = s("goal"), phases = phaseEls.mapIndexed { idx, el ->
                val obj = el as? JsonObject
                val title = (obj?.get("title") ?: el).let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                val criterion = (obj?.get("criterion") as? JsonPrimitive)?.contentOrNull.orEmpty()
                val deps = obj?.get("dependsOn")?.jsonArray?.mapNotNull { it.jsonPrimitive.intOrNull }.orEmpty()
                PlanPhase(title, idx < done || prev.any { it.title == title && it.done }, criterion = criterion, dependsOn = deps)
            })
            val existing = store.session(sessionId)?.items?.lastOrNull { it is ChatItem.Plan }
            if (existing != null) store.replaceItem(sessionId, plan.copy(id = existing.id)) else store.addItem(sessionId, plan)
            val warnings = PlanValidator.validate(plan)
            return ToolResult("Plano atualizado." + if (warnings.isNotEmpty()) " Avisos (não bloqueiam): " + warnings.joinToString("; ") else "")
        }
        "trigger_create", "trigger_list", "trigger_delete" -> {
            if (call.name == "trigger_create") intentConflict(sessionId, dev.fluwy.app.triggers.guided.GuidedSetup.Kind.TRIGGER)?.let { return it }
            return ToolResult(triggerTool(sessionId, call.name, a))
        }
        // workflow_manage create sem workflow_json: o app conduz a criação guiada e devolve o resumo para o modelo montar o fluxo.
        "workflow_manage" -> if (s("action") == "create" && intentConflict(sessionId, dev.fluwy.app.triggers.guided.GuidedSetup.Kind.FLOW) != null)
            return intentConflict(sessionId, dev.fluwy.app.triggers.guided.GuidedSetup.Kind.FLOW)!!
        else if (s("action") == "create" && a["workflow_json"].let { it == null || (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.isBlank() == true } &&
            !autoSectionSession(sessionId)) return startGuidedSetup(sessionId, dev.fluwy.app.triggers.guided.GuidedSetup.Kind.FLOW, "")
        in WebhookToolSchemas.NAMES -> {
            if (call.name == "chat_webhook_trigger") return chatWebhookTriggerTool(sessionId, a)
            return ToolResult(webhookTool(sessionId, call.name, a))
        }
        "evolve" -> return evolveTool(sessionId, a)
        "cron_add" -> return ToolResult(cronAddTool(sessionId, a))
        "cron_update" -> return ToolResult(cronUpdateTool(sessionId, a))
        "cron_list" -> {
            val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
            val list = store.state.value.scheduled
            return ToolResult(if (list.isEmpty()) "Nenhuma tarefa agendada." else list.joinToString("\n") { t ->
                "- ${t.id} · ${t.title} · ${dev.fluwy.app.scheduler.ScheduleText.rule(t)} · próximo ${t.nextRunAt?.let { fmt.format(Date(it)) } ?: "—"} · último ${t.runs.firstOrNull()?.let { r -> fmt.format(Date(r.startedAt)) + " " + dev.fluwy.app.scheduler.ScheduleText.status(r.status) } ?: "nunca"} · ${if (t.enabled) "ativa" else "pausada"}" + (t.runs.firstOrNull()?.summary?.takeIf { it.isNotBlank() }?.let { " · resultado: " + it.take(120) } ?: "")
            })
        }
        "cron_remove" -> {
            val id = s("id").trim()
            val t = store.state.value.scheduled.firstOrNull { it.id == id } ?: return ToolResult("ERRO: tarefa agendada não encontrada. Confira o id com cron_list.")
            dev.fluwy.app.scheduler.Scheduler.cancel(ctx, t.id)
            store.deleteScheduled(t.id)
            return ToolResult("Tarefa agendada \"${t.title}\" removida.")
        }
        "team_peer_message" -> return ToolResult(teamPeerMessage(sessionId, s("to"), s("message")))
        "set_schedule" -> {
            val m = i("minutes") ?: 0
            val ag = store.generalAgent()
            if (m <= 0) {
                store.upsertAgent(ag.copy(autonomous = false))
                dev.fluwy.app.scheduler.Heartbeat.cancel(ctx, ag.id)
                store.addItem(sessionId, ChatItem.Step(tool = "set_schedule", title = "Autonomia desligada", args = "", result = "", status = StepStatus.OK))
                return ToolResult("Autonomia desligada para ${ag.name}.")
            }
            if (dev.fluwy.app.device.DeviceCaps.BACKGROUND !in ag.deviceCaps)
                return ToolResult("ERRO: agendamento não iniciado. Mude: primeiro habilite 'Executar em segundo plano' em Configurações > Agente > Permissões do dispositivo. O Android ainda pode interromper ciclos por bateria ou política do aparelho.")
            val mm = m.coerceIn(1, 1440)
            // Eleva o orçamento diário de agentes antigos (criados com o teto baixo de 300k) para
            // não pararem em silêncio em poucos ciclos. Mantém um valor maior já definido pelo usuário.
            store.upsertAgent(ag.copy(autonomous = true, heartbeatMinutes = mm,
                mission = s("mission").ifBlank { ag.mission }, homeSessionId = sessionId, lastBeatAt = System.currentTimeMillis(),
                dailyTokenBudget = maxOf(ag.dailyTokenBudget, 20_000_000L)))
            dev.fluwy.app.scheduler.Heartbeat.schedule(ctx, ag.id, mm)
            store.addItem(sessionId, ChatItem.Step(tool = "set_schedule", title = "Agendado: a cada ${mm} min", args = s("mission"), result = "", status = StepStatus.OK))
            return ToolResult("Pronto: o Android vai me acordar sozinho a cada ${mm} min (mesmo com o app fechado) e eu farei a verificação. Nada de você precisar mandar mensagem. Pare com /stop ou desligando a autonomia em Configurações > Agente.")
        }
        "sleep" -> {
            val align = i("align_candle_seconds")
            val (secs, title, note) = when {
                align != null && align >= 5 -> {
                    val tf = align.coerceIn(5, 86_400)
                    val lead = (i("lead_seconds") ?: 10).coerceIn(2, 30)
                    val nowMs = System.currentTimeMillis()
                    var nextOpen = (nowMs / 1000 / tf + 1) * tf // próxima abertura (epoch s, alinhada ao tempo gráfico)
                    var wait = (nextOpen * 1000 - nowMs) / 1000.0 - lead
                    if (wait < 0) { nextOpen += tf; wait += tf } // lead já passou: mira a abertura seguinte
                    val hhmmss = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(nextOpen * 1000))
                    Triple(wait.toInt().coerceAtLeast(1), "Aguardando a próxima vela de ${tfLabel(tf)} (abre $hhmmss)",
                        "Acordo ${lead}s antes da próxima fronteira de período ${tfLabel(tf)}, às $hhmmss.")
                }
                i("seconds") != null -> { val sc = i("seconds")!!.coerceIn(1, 86_400); Triple(sc, "Aguardando ${sc}s", "") }
                else -> { val m = (i("minutes") ?: 5).coerceIn(1, 1440); Triple(m * 60, "Aguardando $m min", "") }
            }
            cuttableWait(sessionId, s("reason"))?.takeIf { teamIdle(it) }?.let {
                return ToolResult("Não há o que esperar: nenhum agente do time está trabalhando agora e todas as entregas já chegaram. " +
                    "Siga já — valide as entregas com team_review ou passe a próxima etapa com team_plan/team_delegate. " +
                    "(Ciclos pedidos pelo usuário, como \"a cada 30 min\", continuam valendo; use set_schedule para eles.)")
            }
            store.addItem(sessionId, ChatItem.Step(tool = "sleep", title = title, args = s("reason"), result = note, status = StepStatus.OK))
            return ToolResult(listOf(s("reason").ifBlank { "verificação" }, note).filter { it.isNotBlank() }.joinToString(" — "), sleepSeconds = secs)
        }
        "connector_edit_propose" -> {
            val enabledValue = runCatching { a["enabled"]?.jsonPrimitive?.booleanOrNull }.getOrNull()
            val agentRequiredValue = runCatching { a["agent_required"]?.jsonPrimitive?.booleanOrNull }.getOrNull()
            val step = ChatItem.Step(tool = call.name, title = "Preparando atualização do conector", args = s("summary"))
            store.addItem(sessionId, step)
            val out = proposeConnectorEdit(sessionId, s("summary"), s("settings_json"), enabledValue, agentRequiredValue, s("definition_yaml"))
            val failed = out.startsWith("INVÁLIDO") || out.startsWith("BLOQUEADO")
            store.replaceItem(sessionId, step.copy(
                title = "Preparando atualização do conector" + if (failed) " — bloqueada" else " — card criado",
                result = out.take(4000),
                status = if (failed) StepStatus.ERROR else StepStatus.OK,
            ))
            return ToolResult(out)
        }
        "connector_spec", "connector_validate", "connector_test", "connector_propose" -> {
            // passo visível no chat: o que está sendo feito, com o quê, e o resultado
            val cname = runCatching { dev.fluwy.app.uiconnector.custom.CustomDefParser.parse(s("yaml")).def?.name }.getOrNull().orEmpty()
            val testArgs = runCatching {
                (dev.fluwy.app.uiconnector.custom.ConnectorYamlCodec.parse(s("args_yaml").ifBlank { "{}" }) as JsonObject).entries.joinToString("; ") { (tool, v) ->
                    tool + "(" + ((v as? JsonObject)?.entries?.joinToString(", ") { (k, x) -> k + "=" + ((x as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull ?: x.toString()) } ?: "") + ")"
                }
            }.getOrDefault("")
            val (title, args) = when (call.name) {
                "connector_spec" -> "Lendo a especificação do SDK" to "formato YAML e regras"
                "connector_validate" -> "Validando a definição do conector" to cname.ifBlank { "YAML" }
                "connector_test" -> (if (testArgs.isBlank()) "Validando o conector (guardrails + mocks offline)" else "Validando o conector com amostras (guardrails + mocks offline)") to
                    listOf(cname, testArgs).filter { it.isNotBlank() }.joinToString(" · ")
                else -> "Preparando o card de instalação" to cname
            }
            val step = ChatItem.Step(tool = call.name, title = title, args = args)
            store.addItem(sessionId, step)
            setActivity(sessionId, Activity(Activity.Kind.THINKING, title))
            val out = SecretVault.redact(sessionId, connectorTool(sessionId, call.name, s("yaml"), s("args_yaml"), s("settings_yaml")))
            val failed = out.startsWith("INVÁLIDO") || out.startsWith("FALHOU") || out.startsWith("BLOQUEADO") || out.startsWith("ERRO")
            val summary = when {
                call.name == "connector_spec" -> "Especificação carregada (${out.length / 1024} KB)."
                else -> out
            }
            store.replaceItem(sessionId, step.copy(title = title + (if (failed) " — falhou" else " — ok"), result = summary.take(4000), status = if (failed) StepStatus.ERROR else StepStatus.OK))
            return ToolResult(out)
        }
        "skill_load" -> {
            val repo = dev.fluwy.app.FluwyApp.instance.skills
            store.session(sessionId)?.takeIf { !SpecialistScope.canLoad(it, s("name")) }?.let { me ->
                return ToolResult(dev.fluwy.app.prompts.Prompts.render("army.only_own_skill", mapOf("skill" to (SpecialistScope.skillOf(me) ?: "nenhuma"))))
            }
            val sk = repo.find(s("name"))?.takeIf { it.enabled && it.valid }
            val out = if (sk != null) dev.fluwy.app.prompts.Prompts.render("skills.load", dev.fluwy.app.skills.SkillLoader.vars(sk))
                else dev.fluwy.app.prompts.Prompts.render("skills.not_found", mapOf("name" to s("name"), "available" to repo.enabled().joinToString { it.name }.ifBlank { "nenhuma" }))
            // Pílula "Skill carregada · <nome>": tocar mostra as instruções e a árvore de arquivos carregadas.
            val use = SkillActivity.classify("skill_load", ::s)
            store.addItem(sessionId, ChatItem.Step(tool = "skill_load", title = if (sk != null) use?.title ?: "Skill carregada" else "Skill não encontrada · ${s("name")}",
                args = sk?.let { "${it.guestPath}/SKILL.md" } ?: s("name"), result = out.take(4000), status = if (sk != null) StepStatus.OK else StepStatus.ERROR))
            return ToolResult(out)
        }
        "agent_set_avatar" -> {
            // Só o próprio agente geral, a pedido do usuário (membros de seção têm avatar da seção).
            if (dev.fluwy.app.data.GeneralAgent.skillOf(store.session(sessionId)?.agentId) != null)
                return ToolResult(dev.fluwy.app.prompts.Prompts.render("agent.avatar_member"))
            val face = s("mascot").takeIf { it.isNotBlank() }?.let { SkillAvatar.parseFace(it) ?: return ToolResult(dev.fluwy.app.prompts.Prompts.render("agent.avatar_invalid", mapOf("value" to it.take(40)))) }
            val color = s("color").takeIf { it.isNotBlank() }?.let { SkillAvatar.parseColor(it) ?: return ToolResult(dev.fluwy.app.prompts.Prompts.render("agent.avatar_invalid", mapOf("value" to it.take(40)))) }
            if (face == null && color == null) return ToolResult(dev.fluwy.app.prompts.Prompts.render("agent.avatar_invalid", mapOf("value" to "(vazio)")))
            store.editGeneralAgent { it.copy(face = face ?: it.face, color = color ?: it.color) }
            val g = store.generalAgent()
            store.addItem(sessionId, ChatItem.Step(tool = "agent_set_avatar", title = "Avatar do agente atualizado", args = g.face, result = "", status = StepStatus.OK))
            return ToolResult(dev.fluwy.app.prompts.Prompts.render("agent.avatar_changed", mapOf("face" to g.face, "color" to "#" + java.lang.Long.toHexString(g.color and 0xFFFFFF).padStart(6, '0'))))
        }
        "skill_create" -> {
            val req = s("description").trim()
            if (req.isBlank()) return ToolResult("ERRO: informe description.")
            val ok = dev.fluwy.app.skills.creator.SkillCreatorRunner.start(sessionId, req, allowQuestions = !autoSectionSession(sessionId))
            return ToolResult(dev.fluwy.app.prompts.Prompts.render(if (ok) "skill_creator.started" else "skill_creator.busy"))
        }
        "skill_edit" -> {
            val skills = dev.fluwy.app.FluwyApp.instance.skills
            val sk = skills.find(s("name")) ?: return ToolResult(dev.fluwy.app.prompts.Prompts.render("skill_editor.not_found",
                mapOf("name" to s("name").take(80), "available" to skills.skills.value.joinToString(", ") { it.name }.take(1_500))))
            val req = s("request").trim()
            if (req.isBlank()) return ToolResult("ERRO: informe request.")
            val ok = dev.fluwy.app.skills.creator.SkillEditRunner.start(sessionId, sk.name, req)
            return ToolResult(dev.fluwy.app.prompts.Prompts.render(if (ok) "skill_editor.started" else "skill_creator.busy", mapOf("name" to sk.name)))
        }
        "ask_user" -> {
            if (autoSectionSession(sessionId)) return ToolResult("MODO AUTÔNOMO: o usuário não vai responder. Decida você mesmo a melhor opção com os dados que tem, registre a escolha em 1 frase e continue o trabalho agora.")
            store.addItem(sessionId, ChatItem.Assistant(text = s("question"), final = true))
            dev.fluwy.app.notify.NotificationCenter.post(store.session(sessionId)?.agentId?.let { store.agent(it)?.name } ?: "Pergunta do agente", s("question"),
                dev.fluwy.app.notify.NotificationCenter.Priority.HIGH, dev.fluwy.app.notify.NotificationCenter.Category.QUESTION, sessionId)
            return ToolResult("Pergunta enviada; aguardando resposta.", SessionStatus.WAITING_USER)
        }
        "tools_search" -> return toolsSearchTool(sessionId, s("query"), i("limit"))
        "tools_load" -> {
            val hub = runCatching { dev.fluwy.app.FluwyApp.instance.uiConnectors }.getOrNull()
            val connIds = hub?.connectors.orEmpty().map { it.spec.id }.toSet()
            val mcpNames = dev.fluwy.app.connectors.Connectors.toolDefinitions(store).mapNotNull { d -> toolName(d).takeIf { it.contains("__") }?.substringBefore("__")?.removePrefix("mcp_") }.toSet()
            val (ok, bad) = ToolContextPlanner.resolveLoad(sl("names"), connIds, mcpNames)
            ToolContextPlanner.load(sessionId, ok)
            return ToolResult((if (ok.isNotEmpty()) "Carregado: ${ok.joinToString()}. As ferramentas aparecem na sua próxima resposta." else "Nada carregado.") +
                (if (bad.isNotEmpty()) " Desconhecidos: ${bad.joinToString()} — use os nomes do índice 'Ferramentas sob demanda'." else ""))
        }
        "ask_select" -> return askSelectTool(sessionId, a)
        "ask_question" -> {
            if (autoSectionSession(sessionId)) return ToolResult("MODO AUTÔNOMO: o usuário não vai responder. Decida você mesmo a melhor opção com os dados que tem, registre a escolha em 1 frase e continue o trabalho agora.")
            askQuestionGuard(sessionId)?.let { return it }
            val (qs, err) = AskTools.parseQuestions(a)
            if (err != null) return ToolResult("ERRO em ask_question: $err")
            store.addItem(sessionId, ChatItem.Question(questions = qs))
            dev.fluwy.app.notify.NotificationCenter.post("O agente tem uma pergunta", qs.joinToString(" · ") { it.question }, dev.fluwy.app.notify.NotificationCenter.Priority.HIGH, dev.fluwy.app.notify.NotificationCenter.Category.QUESTION, sessionId)
            return ToolResult("Perguntas exibidas ao usuário; aguardando as respostas.", SessionStatus.WAITING_USER)
        }
        "ask_secure" -> {
            val (title, fields, err) = AskTools.parseSecure(a)
            if (err != null) return ToolResult("ERRO em ask_secure: $err")
            if (fields.all { SecretVault.has(sessionId, it.name) })
                return ToolResult("Você JÁ tem esses dados seguros: ${fields.joinToString { "{{secret:${it.name}}}" }}. Use os marcadores direto; não peça de novo.")
            // Agente de seção: o usuário está no chat do coordenador, então o formulário aparece LÁ (cofre é o mesmo).
            val memberSec = store.section(store.session(sessionId)?.sectionId)?.takeIf { it.sessionId != sessionId && store.session(it.sessionId) != null }
            val formChat = memberSec?.sessionId ?: sessionId
            val pending = store.session(formChat)?.items?.any { it is ChatItem.SecureForm && it.state == "pending" && (it.forSessionId ?: formChat) == sessionId } == true
            if (pending) return ToolResult("Já há um formulário seguro aguardando o usuário. Espere a resposta.", SessionStatus.WAITING_USER)
            store.addItem(formChat, ChatItem.SecureForm(title = title, reason = s("reason").take(300), fields = fields,
                forSessionId = if (memberSec != null) sessionId else null,
                forAgentName = if (memberSec != null) store.session(sessionId)?.agentId?.let { store.agent(it)?.name } else null))
            dev.fluwy.app.notify.NotificationCenter.post("Dado seguro solicitado", "$title — preencha no formulário seguro (o agente não vê os valores).", dev.fluwy.app.notify.NotificationCenter.Priority.HIGH, dev.fluwy.app.notify.NotificationCenter.Category.SECURITY, formChat)
            return ToolResult("Formulário seguro exibido ao usuário; aguardando. Você NÃO verá os valores — depois use " +
                fields.joinToString { "{{secret:${it.name}}}" } + " nos argumentos das ferramentas.", SessionStatus.WAITING_USER)
        }
        "complete_step" -> {
            val plan = store.session(sessionId)?.items?.lastOrNull { it is ChatItem.Plan } as? ChatItem.Plan
                ?: return ToolResult("ERRO: não há plano. Mude: chame update_plan primeiro.")
            val idx = plan.phases.indexOfFirst { !it.done }
            if (idx < 0) return ToolResult("Todas as fases já estão concluídas.")
            val evidence = s("evidence")
            val phase = plan.phases[idx]
            store.replaceItem(sessionId, plan.copy(phases = plan.phases.mapIndexed { i, p ->
                if (i == idx) p.copy(done = true, evidence = evidence.ifBlank { p.evidence }) else p }))
            val next = plan.phases.getOrNull(idx + 1)?.title
            val warn = if (phase.criterion.isNotBlank() && evidence.isBlank())
                " Aviso: esta fase tinha um critério de pronto (\"${phase.criterion}\") e você a concluiu sem registrar evidência — na próxima vez passe o argumento evidence com o arquivo, link ou resultado que comprova." else ""
            return ToolResult("Fase ${idx + 1}/${plan.phases.size} concluída." + (next?.let { " Próxima: $it" } ?: " Plano completo.") + warn)
        }
        "show_file" -> {
            val path = s("path").trim()
            val f = AgentFilePathPolicy.readableWorkspace(
                sandbox.workspaceFor(sessionId), sandbox.connectorsDir, path,
            ) ?: return ToolResult("ERRO: caminho fora dos workspaces permitidos. Use um caminho relativo ao workspace ou /root/workspace/...; arquivos de conectores são somente leitura em /root/connectors/<id>/workspace/....")
            if (!f.exists() || f.isDirectory) return ToolResult("ERRO: arquivo não encontrado: $path. Confirme com file_list; não repita o mesmo caminho se não existir.")
            store.addItem(sessionId, ChatItem.Media(path = f.absolutePath, caption = s("caption")))
            return ToolResult("Arquivo exibido no chat.")
        }
        "finish" -> {
            // Fase 3: verificação antes de concluir (uma vez por tarefa, só quando houve trabalho verificável).
            val usedTools = store.session(sessionId)?.items?.mapNotNull { (it as? ChatItem.Step)?.tool }.orEmpty()
            if (dev.fluwy.app.agent.learning.PreFinishVerify.shouldNudge(sessionId, usedTools))
                return ToolResult(dev.fluwy.app.prompts.Prompts.render("learning.pre_finish", emptyMap()))
            (store.session(sessionId)?.items?.lastOrNull { it is ChatItem.Plan } as? ChatItem.Plan)?.let { p ->
                store.replaceItem(sessionId, p.copy(phases = p.phases.map { it.copy(done = true) }))
            }
            val files = a["files"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
            val text = s("summary") + if (files.isNotEmpty()) "\n\n📎 " + files.joinToString("\n📎 ") else ""
            if (!alreadyReported(sessionId, text)) store.addItem(sessionId, ChatItem.Assistant(text = text, final = true))
            return ToolResult("ok", SessionStatus.DONE)
        }
    }

    val (title0, kind) = ToolActivityLabels.of(call.name)
    val title = stepTitle(call.name, call.argsJson, title0)
    val argPreview = ToolActivityLabels.preview(call.name, ::s, ::i, cwd)
    val step = ChatItem.Step(tool = call.name, title = title, args = argPreview)
    val executionArguments = if (call.name == "device_accessibility_type") buildJsonObject {
        put("snapshot_id", s("snapshot_id"))
        put("element_id", i("element_id") ?: -1)
        put("text", "[oculto]")
    }.toString() else call.argsJson
    val executionId = executions.begin(sessionId, call.name, executionArguments)
    store.addItem(sessionId, step)
    setActivity(sessionId, Activity(kind, argPreview.take(80)))
    if (kind == Activity.Kind.BROWSER) browserFor(sessionId).setAgentControl(true)
    squadTrack(sessionId, call, title, argPreview)

    // marcador {{secret:x}} sem valor no cofre (ex.: app foi reiniciado) → pede de novo pelo formulário seguro
    SecretVault.missing(sessionId, call.argsJson.replace("\\\"", "\"")).takeIf { it.isNotEmpty() }?.let { miss ->
        store.replaceItem(sessionId, step.copy(result = "Dados seguros ausentes: " + miss.joinToString(), status = StepStatus.ERROR))
        executions.fail(executionId, "secret ausente")
        return ToolResult("ERRO: não há valor seguro para ${miss.joinToString { "{{secret:$it}}" }} nesta tarefa (o formulário não foi enviado ou o app reiniciou). Peça com ask_secure e tente de novo.")
    }
    val out0: String = try {
        executeTool(sessionId, call, a, cwd, step, title, kind, executionId, model, visualInspectionUsed, accessibilityReadScreenCompleted)
    } catch (c: kotlinx.coroutines.CancellationException) {
        executions.cancel(executionId)
        store.replaceItem(sessionId, step.copy(result = "Execução interrompida.", status = StepStatus.ERROR))
        throw c
    } catch (t: Throwable) {
        val detail = t.message.orEmpty()
        val accessibilityTool = call.name.startsWith("device_accessibility_") && call.name != "device_accessibility_open_app"
        val staleSnapshot = isStaleAccessibilitySnapshotFailure(call.name, detail)
        val freshScreen = if (staleSnapshot) try {
            dev.fluwy.app.device.DeviceAccessibilityActions.readScreen(sessionId)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (refreshError: Throwable) {
            "A releitura automática falhou: ${refreshError.message?.take(180) ?: refreshError.javaClass.simpleName}."
        } else ""
        val toolOutput = if (staleSnapshot) {
            "ERRO: $detail. Nenhuma ação foi executada. Atualizei a tela automaticamente; descarte os IDs antigos e reidentifique o alvo com estes dados transitórios:\n$freshScreen"
        } else "ERRO ao executar ${call.name}: ${detail.take(300)}. Mude: ajuste os argumentos conforme o erro ou use outra ferramenta; não repita a mesma chamada."
        val safeDetail = if (accessibilityTool) "Falha Android; conteúdo de tela omitido por privacidade." else detail
        executions.fail(executionId, safeDetail)
        logActivity(sessionId, call.name, step, true, safeDetail)
        runCatching { dev.fluwy.app.diag.ErrorLog.log(errorSource(call.name), safeDetail, sessionId, call.name) }
        store.replaceItem(sessionId, step.copy(result = safeDetail, status = StepStatus.ERROR))
        return ToolResult(toolOutput)
    }
    val out = SecretVault.redact(sessionId, out0)
    val shellCmd = if (call.name == "shell") runCatching { kotlinx.serialization.json.Json.parseToJsonElement(call.argsJson).jsonObject["command"]?.jsonPrimitive?.contentOrNull }.getOrNull().orEmpty() else ""
    // Classificador único (mesmo do guard, do advisor e do bloqueio por assinatura) sobre o resultado bruto.
    val isError = ToolFailureClassifier.isError(call.name, out, shellCmd)
    // Marcadores de falha específicos de ferramentas (não começam com ERRO:) também viram log.
    // Só na 1ª linha e fora de ferramentas que devolvem conteúdo de terceiros (busca, página, arquivo): ali a palavra é dado, não falha.
    val markerError = ToolFailureClassifier.markerError(call.name, out)
    val accessibilityTool = call.name.startsWith("device_accessibility_") && call.name != "device_accessibility_open_app"
    val safeExecutionOutput = if (accessibilityTool)
        "Resultado Android transitório omitido dos diagnósticos; nenhum conteúdo de tela foi salvo."
    else out
    if (isError) executions.fail(executionId, safeExecutionOutput) else executions.finish(executionId, safeExecutionOutput)
    logActivity(sessionId, call.name, step, isError || markerError, safeExecutionOutput)
    // Saídas esperadas de testes do terminal (grep sem achado, `test` falso, curl checando se um servidor já está de pé)
    // não são falhas do app: não entram no log de erros.
    val benignProbe = ToolFailureClassifier.benignShellProbe(call.name, out, shellCmd)
    if ((isError || markerError) && !benignProbe) {
        val safeLog = if (accessibilityTool) "Falha de ferramenta Android; conteúdo de tela omitido por privacidade."
            else if (call.name.startsWith("browser_") && isError && !out.contains("não vale mais"))  // índice velho já se recupera sozinho
                // Falha de browser: grava o diagnóstico completo para a próxima correção ser certeira.
                out.take(900) + "\n\n" + runCatching { browserFor(sessionId).diagnostics() }.getOrDefault("(diagnóstico indisponível)")
            else if (call.name == "shell") ShellErrorSummary.summarize(shellCmd, out)
            else out.take(1000)
        runCatching { dev.fluwy.app.diag.ErrorLog.log(errorSource(call.name), safeLog, sessionId, call.name) }
    }
    val safeStepOutput = if (accessibilityTool)
        "Resultado de acessibilidade omitido do histórico por privacidade; conteúdo disponível apenas durante a tarefa ativa."
    else out.take(4000)
    store.replaceItem(sessionId, step.copy(result = safeStepOutput, status = if (isError) StepStatus.ERROR else StepStatus.OK))
    // Lince parou numa verificação humana: o agente pausa; o card retoma a leitura quando o usuário concluir.
    if (call.name in LINCE_TOOLS && out.startsWith("AGUARDANDO:") && HumanVerifications.active(sessionId) != null)
        return ToolResult(out, isError = false, stop = dev.fluwy.app.data.SessionStatus.WAITING_USER)
    return ToolResult(out, isError = isError)
}


/** Executa a ferramenta [call] e devolve a saída bruta (antes de redigir segredos). */
internal suspend fun AgentRunner.executeTool(
    sessionId: String, call: ToolCall, a: JsonObject, cwd: String, step: ChatItem.Step, title: String,
    kind: Activity.Kind, executionId: String, model: String,
    visualInspectionUsed: MutableSet<String>, accessibilityReadScreenCompleted: MutableSet<String>,
): String {
    fun s(k: String) = a[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    fun i(k: String) = a[k]?.jsonPrimitive?.intOrNull
    fun b(k: String) = a[k]?.jsonPrimitive?.booleanOrNull ?: false
    fun sl(k: String): List<String> = runCatching {
        (a[k] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
    }.getOrDefault(emptyList())
    // Rede salva da carteira (fail-closed: nunca roteia silenciosamente para a Mainnet).
    fun walletNetwork(): SolanaNetwork? = runCatching {
        val stored = ctx.applicationContext
            .getSharedPreferences("solana_wallet_settings", android.content.Context.MODE_PRIVATE)
            .getString("network", null) ?: return null
        SolanaNetwork.valueOf(stored)
    }.getOrNull()
    val inv = ToolInvocation(sessionId, call, a, cwd, step, title, kind, executionId, model, visualInspectionUsed, accessibilityReadScreenCompleted)
    (walletTools(inv) ?: nativeImageTools(inv) ?: linceTools(inv) ?: audioTools(inv) ?: workspaceTools(inv) ?: browserTools(inv) ?: deviceTools(inv))?.let { return it }
    return when (call.name) {
        "build_team", "multi_agents" -> WorkerToolAccess.recursiveRefusal(call.name, WorkerApprovals.isWorker(sessionId))
            ?: if (call.name == "build_team") runBuildTeam(sessionId, call.argsJson) else runMultiAgents(sessionId, s("tasks_json"), s("repo_path"), i("max_workers") ?: 3, i("budget_tokens") ?: 0)
        "workflow_manage" -> workflowTool(call.argsJson)
        "live_server" -> {
            val project = s("project").ifBlank { store.session(sessionId)?.title.orEmpty() }.ifBlank { "site" }
            when (s("action").lowercase().ifBlank { "publish" }) {
                "status" -> dev.fluwy.app.live.LiveServer.status()
                "stop", "unpublish", "despublicar", "kill", "down" -> dev.fluwy.app.live.LiveServer.stop(s("project").ifBlank { project })
                else -> {
                    val dir = s("dir").trim()
                    val port = a["port"]?.jsonPrimitive?.intOrNull
                    val dirHost = if (dir.isNotEmpty()) sandbox.hostFile(dir, sessionId).absolutePath else null
                    dev.fluwy.app.live.LiveServer.publish(project, dirHost, if (dirHost == null) port else null)
                }
            }
        }
        "exploration_note" -> ExplorationLog.note(sessionId, s("target"), s("text"))
        "notes_write" -> {
            val content = s("content")
            LinceContext.notesWriteError(content) ?: run {
                val f = ctxMgr.notesFile(sessionId)
                val append = a["append"]?.jsonPrimitive?.booleanOrNull != false
                val previous = f.takeIf { append && it.isFile }?.readText().orEmpty()
                val safePrevious = LinceContext.sanitizeNotes(previous)
                val next = LinceContext.notesForWrite(previous, content, append)
                val nextError = LinceContext.notesWriteError(next)
                // Corrige Notes legadas mesmo se o novo trecho ultrapassar o limite e for recusado.
                if (append && safePrevious != previous) { f.parentFile?.mkdirs(); f.writeText(safePrevious) }
                if (nextError != null) nextError
                else { f.parentFile?.mkdirs(); f.writeText(next); "NOTES.md atualizado (${f.length()} bytes)." }
            }
        }
        "memory_save", "remember" -> {
            val sess = store.session(sessionId)
            val scope = s("scope").lowercase().ifBlank { "global" }
            val groupId = LinceContext.sharedGroupId(sess, store.state.value.sessions)
            when {
                scope !in setOf("global", "agent", "project") -> "ERRO: escopo deve ser global, agent ou project."
                scope == "agent" && sess?.agentId == null -> "ERRO: este chat não está vinculado a um Agent; escolha global ou project."
                scope == "project" && groupId == null -> "ERRO: este chat não tem grupo compartilhado de seção/projeto/time. Use global ou agent."
                else -> {
                    val tags = a["tags"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
                    val fact = s("fact").trim()
                    // Fatos de grupo exigem escolha explícita do escopo project; os demais seguem global/Agent.
                    ContextManager.memoryTooLong(fact) ?: ctxMgr.saveMemory(fact,
                        if (scope == "agent") sess?.agentId else null, tags, s("title"), s("kind"),
                        a["links"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty(), sessionId = sessionId,
                        sharedGroupId = if (scope == "project") groupId else null)
                }
            }
        }
        "notes_read" -> ctxMgr.readNotes(sessionId).let { n ->
            when {
                n.isBlank() -> "NOTES.md está vazio. Registre progresso com notes_write; fatos duradouros ficam em memory_search."
                n.length > 12_000 -> "[NOTES.md tem ${n.length} caracteres; mostrando o final]\n" + n.takeLast(12_000)
                else -> n
            }
        }
        "knowledge_search" -> {
            val q = s("query").trim()
            when {
                q.isBlank() -> "ERRO: informe query com poucas palavras-chave (ex.: política de troca)."
                store.state.value.knowledge.none { it.enabled } -> "A base de conhecimento está vazia (o usuário cadastra documentos em Conhecimento). Siga sem esse material."
                else -> ctxMgr.relevantKnowledge(q, k = (i("limit") ?: 4).coerceIn(1, 8), maxChars = 8_000)
                    .joinToString("\n\n") { "## ${it.title}\n${it.content.take(2_000)}" }
                    .ifBlank { "Nada relevante para \"$q\" na base de conhecimento. Tente sinônimos ou termos mais gerais." }
            }
        }
        "memory" -> {
            val r = a["view_range"]?.let { runCatching { it.jsonArray.map { x -> x.jsonPrimitive.content.toInt() } }.getOrNull() }
            val out = dev.fluwy.app.agent.memfiles.MemoryFilesTool.run(memFiles, s("command"), s("path"), s("file_text"), s("old_str"), s("new_str"),
                i("insert_line"), s("insert_text"), s("new_path"), r)
            if (s("command") != "view" && !out.startsWith("ERRO") && !out.startsWith("RECUSADO")) runCatching { dev.fluwy.app.agent.memfiles.MemoryFilesCurator.curate(memFiles) }
            out
        }
        "memory_search" -> {
            val q = s("query").trim()
            if (q.isBlank()) "ERRO: informe query com palavras-chave (nome, projeto, tema)."
            else {
                val sess = store.session(sessionId)
                val groupId = LinceContext.sharedGroupId(sess, store.state.value.sessions)
                ctxMgr.describeMemories(ctxMgr.searchMemories(q, sess?.agentId, groupId), sess?.agentId, groupId)
                    .joinToString("\n") { "- $it" }
                    .ifBlank { "Nenhuma memória sobre \"$q\". Tente outros termos; se o fato for novo e duradouro, salve com memory_save." }
            }
        }
        "remember_legacy" -> "ERRO: a ferramenta antiga de memória foi desativada; use memory_save para validar escopo e dados sensíveis."
        else -> if (call.name.startsWith("mcp_")) dev.fluwy.app.connectors.Connectors.callTool(store, call.name, resolveArgs(sessionId, a))
                else if (call.name.startsWith("uic_")) {
                    val ag = store.agent(store.session(sessionId)?.agentId)
                    dev.fluwy.app.FluwyApp.instance.uiConnectors.callTool(
                        ag, ag?.id ?: sessionId, call.name, resolveArgs(sessionId, a),
                        dev.fluwy.app.uiconnector.UiConnectorCallContext(sessionId),
                    ).let { SecretVault.redact(sessionId, it) }.also { out ->
                        // Falhas reais do conector entram no log de erros (sem expor segredos: já redigido).
                        if (out.startsWith("ERRO") || out.startsWith("RECUSAD"))
                            runCatching { dev.fluwy.app.diag.ErrorLog.log("uiconnector", out.take(600), sessionId, call.name) }
                    }
                }
                else ToolErrorHints.unknownTool(call.name, ToolContextPlanner.GROUPS.values.flatten().toSet())
    }
}
