package dev.fluwy.app.workflow

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.Session
import dev.fluwy.app.data.SessionStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

// Família IA: IA (texto), Decisão por IA e Agente IA. Rodam uma vez por item.

internal suspend fun nodeAgent(c: WfCall): NodeResult {
    val app = FluwyApp.instance; val w = c.w; val run = c.run; val node = c.node; val prev = c.prev
    val r = c::r; val rt = c::rt; val rh = c::rh; val setStatus = c::setStatus
    return kotlin.run {
                val prompt = r("prompt").trim()
                if (prompt.isBlank()) return NodeResult(error = "Instrução vazia.")
                // Agente geral único: o campo "agent" antigo é ignorado (a tarefa roda com o agente geral).
                val session = Session(title = "[Workflow] ${w.name} · ${WfLogic.label(node)}", agentId = null)
                app.store.upsertSession(session)
                val timeoutMin = (r("timeout").toIntOrNull() ?: 20).coerceIn(1, 240)
                val msg = "[Fluxo automático \"${w.name}\" — ninguém está acompanhando agora; execute e responda com o resultado final, sem perguntas. " +
                    "Os dados que vieram dos nós anteriores já estão nesta mensagem: use-os direto, não busque de novo nos conectores. " +
                    "Prefira web_search e web_fetch; só use o navegador se for indispensável. Quando tiver material suficiente, pare de pesquisar e escreva a entrega. " +
                    "Links: use o endereço direto da fonte (nunca links de redirecionamento como news.google.com/read); não tente abrir ou decodificar links de redirecionamento. " +
                    "Sua ÚLTIMA mensagem é a entrega que segue para os próximos nós: escreva nela o resultado completo (ex.: o briefing pronto), nunca um relato do que fez nem o próximo passo. Não use ask_question nem peça confirmação." +
                    (if (run.trigger == "test") " MODO TESTE: pesquise e leia de verdade, mas NÃO envie nada para fora (e-mail, mensagem, POST, publicação, compra); descreva o que enviaria." else "") + "]\n\n$prompt" + flowKnowledgeBlock(w)
                // Sem teto prático de passos/tokens (pesquisa precisa de muitas rodadas); o tempo do nó controla.
                // Valores salvos menores (padrões antigos 10/14 e 200 mil) são ignorados.
                val maxSteps = WfAiBudget.agentSteps(r("maxSteps").toIntOrNull())
                val budget = WfAiBudget.agentBudget(r("budget").toLongOrNull())
                val finished = withTimeoutOrNull(timeoutMin * 60_000L) { app.agent.runBudgeted(session.id, msg, maxSteps, budget); true }
                if (finished == null) { app.agent.stop(session.id); return NodeResult(error = "O agente passou de $timeoutMin min.", sessionId = session.id) }
                val s = app.store.session(session.id)
                val assistants = s?.items?.filterIsInstance<ChatItem.Assistant>().orEmpty()
                var answer = (assistants.lastOrNull { it.final } ?: assistants.lastOrNull())?.text.orEmpty()
                val sessionOk = s != null && s.status != SessionStatus.ERROR && s.status != SessionStatus.WAITING_USER
                // Terminou vazio, só com intenção ("Vou buscar…") ou no limite: rodada final sem ferramentas com o que coletou.
                if (s != null && WfAiBudget.needsFinalRound(answer, sessionOk)) {
                    setStatus("Escrevendo a resposta final")
                    val final = WfAiRun.agentFinal(prompt, s.llm, answer, "workflow-${w.id}-${node.id}-final")
                    if (final.isNotBlank()) answer = final
                }
                when {
                    s?.status == SessionStatus.ERROR -> NodeResult(error = (s.items.lastOrNull { it is ChatItem.Error } as? ChatItem.Error)?.text ?: "O agente falhou.", sessionId = session.id)
                    s?.status == SessionStatus.WAITING_USER -> NodeResult(error = "O agente parou pedindo uma confirmação ou resposta. Abra o chat da execução.", sessionId = session.id)
                    answer.isBlank() -> NodeResult(error = "O agente terminou sem resposta.", sessionId = session.id)
                    WfQuality.agentUnfinished(answer) -> NodeResult(answer, error = "O agente parou no meio do trabalho (\"${answer.take(120)}\"). Deixe a instrução mais direta, aumente passos/tempo ou divida em nós.", sessionId = session.id)
                    else -> WfQuality.aiOutputProblem("A resposta do agente", answer)?.let { NodeResult(answer, error = it, sessionId = session.id) } ?: NodeResult(answer, sessionId = session.id)
                }
            }
}

internal suspend fun nodeAiDecide(c: WfCall): NodeResult {
    val app = FluwyApp.instance; val w = c.w; val run = c.run; val node = c.node; val prev = c.prev
    val r = c::r; val rt = c::rt; val rh = c::rh; val setStatus = c::setStatus
    return kotlin.run {
                val criteria = r("criteria").trim()
                if (criteria.isBlank()) return NodeResult(error = "Defina o critério da decisão.")
                val item = rh("input", false).ifBlank { prev }
                if (item.isBlank()) return NodeResult(error = dev.fluwy.app.prompts.Prompts.render("workflow.3", mapOf<String, Any?>("lb" to "{{")))
                val ask = dev.fluwy.app.prompts.Prompts.render("workflow.2", mapOf<String, Any?>("criteria" to (criteria), "item" to (item), "lb" to "{{")) +
                    dev.fluwy.app.prompts.Prompts.render("workflow.1", mapOf<String, Any?>("lb" to "{{"))
                val raw = WfAiRun.quick(ask, conversationId = "workflow-${w.id}-${node.id}")
                val obj = Regex("\\{[\\s\\S]*\\}").find(raw)?.value?.let { runCatching { Json.parseToJsonElement(it) as JsonObject }.getOrNull() }
                    ?: return NodeResult(error = dev.fluwy.app.prompts.Prompts.render("workflow.4", mapOf<String, Any?>("raw" to (raw.take(200)), "lb" to "{{")))
                val d = obj["decisao"] ?: obj["decision"]
                val yes = (d as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim()?.lowercase() in setOf("true", "sim", "yes", "1")
                NodeResult(buildJsonObject {
                    put("decision", yes)
                    put("reason", (obj["motivo"] ?: obj["reason"])?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty())
                    put("category", (obj["categoria"] ?: obj["category"])?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty())
                    put("confidence", (obj["confianca"] ?: obj["confidence"])?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull() } ?: 0.0)
                }.toString(), port = if (yes) "true" else "false")
            }
}

internal suspend fun nodeAi(c: WfCall): NodeResult {
    val app = FluwyApp.instance; val w = c.w; val run = c.run; val node = c.node; val prev = c.prev
    val r = c::r; val rt = c::rt; val rh = c::rh; val setStatus = c::setStatus
    return kotlin.run {
                val prompt = r("prompt").trim()
                if (prompt.isBlank()) return NodeResult(error = "Instrução vazia.")
                // "maxTokens" é legado: só vale se for maior que o máximo do modelo; a saída usa o máximo suportado.
                val userMax = r("maxTokens").toIntOrNull()
                // Provedores como o OpenCode exigem um id de conversa estável: um por fluxo+nó.
                // Entrada com XML de feed cru: troca pela lista enxuta (o modelo travava com 6–160 KB de XML).
                val input = if (Regex("(?i)<rss[\\s>]|<feed[\\s>]").containsMatchIn(prompt))
                    Regex("(?is)(<\\?xml[^>]*>\\s*)?<(rss|feed)[\\s>].*?(</(rss|feed)>|$)").replace(prompt) { m -> WfFeed.toText(WfFeed.parse(m.value, 500)).ifBlank { m.value } }
                else prompt
                // HTML de página inteira (ex.: corpo do nó http) vira texto legível; o modelo não respondia a 20 mil
                // caracteres de <script>/<style>.
                val readable = WfHtmlText.replaceHtml(input) + flowKnowledgeBlock(w)
                var out = ""
                for (attempt in 0..1) {
                    // Folga para o raciocínio de modelos que pensam (com só 800 tokens a resposta vinha vazia) e id novo
                    // na 2ª tentativa (provedor com sessão remota repetia a falha).
                    out = runCatching { WfAiRun.quick(readable, userMax = userMax,
                        conversationId = "workflow-${w.id}-${node.id}" + if (attempt > 0) "-r$attempt" else "") }.getOrDefault("").trim()
                    if (out.isNotBlank()) break
                    kotlinx.coroutines.delay(2_000)
                }
                // Resposta em bloco de código (```json … ```) vira o conteúdo puro (ex.: uma view do UI kit).
                val clean = Regex("^```[a-zA-Z]*\\s*([\\s\\S]*?)\\s*```$").find(out)?.groupValues?.get(1)?.trim() ?: out
                if (clean.isBlank()) NodeResult(error = "O modelo não respondeu (2 tentativas, entrada de ${readable.length / 1000} mil caracteres). Reduza os dados: use {{id.text}} ou {{id.items}} em vez do corpo inteiro.")
                else WfQuality.aiOutputProblem("A resposta da IA", clean)?.let { NodeResult(clean, error = it) } ?: NodeResult(clean)
            }
}

/** Base de conhecimento do fluxo (Workflow.knowledge) como bloco do prompt; vazio quando não há. */
internal fun flowKnowledgeBlock(w: Workflow): String {
    val kb = w.knowledge.trim()
    return if (kb.isEmpty()) "" else "\n\n" + dev.fluwy.app.prompts.Prompts.render("workflow.flow_knowledge", mapOf<String, Any?>("kb" to kb, "lb" to "{{"))
}
