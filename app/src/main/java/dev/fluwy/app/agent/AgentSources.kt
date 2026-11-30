package dev.fluwy.app.agent

import dev.fluwy.app.browser.WebApiHub
import dev.fluwy.app.prompts.Prompts
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.ConcurrentHashMap

/** Turno atual de cada sessão para a ordem de fontes (APIs relevantes, tentadas, aviso dado). */
private val sourceTurns = ConcurrentHashMap<String, SourceOrder.Turn>()

/** Conectores ligados e relevantes ao pedido, com como chamar (MCP: mcp_x__*; hub: conector_acoes/executar). */
internal fun AgentRunner.relevantConnectorSources(query: String): List<SourceOrder.Src> = runCatching {
    val hubRef = dev.fluwy.app.connectors.ActivepiecesHub.REF
    val conns = store.state.value.connectors.filter { it.enabled && it.connectedAt != null }.map { cn ->
        val isHub = cn.gatewayRef == hubRef
        val how = if (isHub) "conector_acoes / conector_executar" else "ferramentas mcp_" + cn.id.replace(Regex("[^A-Za-z0-9_]"), "_") + "__*"
        SourceOrder.Src(cn.name, cn.description.ifBlank { if (isHub) "apps conectados: " + cn.inventory.orEmpty() else cn.name }, how) to
            ConnectorRouting.keywordsFor(cn.name, cn.description, if (isHub) emptyList() else dev.fluwy.app.connectors.Connectors.toolNames(cn).map { it.first }, false, cn.inventory)
    }
    SourceOrder.relevantConnectors(query, conns)
}.getOrDefault(emptyList())

/** Bloco curto <fontes_sugeridas> do turno (Hub → conectores → web) + detalhes do WhatsApp quando houver. */
internal fun AgentRunner.sourcesHint(sessionId: String, lastUser: String): String = runCatching {
    // Pedido de imagem sem formato: geradores de imagem do Hub/conectores vêm primeiro (antes de desenhar por código).
    val image = SourceOrder.imageIntent(lastUser)
    val imageApis = if (image) WebApiHub.enabled(ctx).filter { !it.sensitive && SourceOrder.isImageGenerator(it.slug, it.name, it.description) } else emptyList()
    val apis = (imageApis + WebApiHub.relevant(ctx, lastUser)).distinctBy { it.slug }.take(8)
    sourceTurns[sessionId] = SourceOrder.nextTurn(sourceTurns[sessionId], lastUser.trim().hashCode(), apis.filter { !it.sensitive }.map { it.slug }, image)
    val conns = (relevantConnectorSources(lastUser) + (if (image) relevantConnectorSources("imagem image gerar generate ilustração") else emptyList())).distinctBy { it.name }.take(5)
    val imageRule = if (image) "\n" + Prompts.render("sources.image_first", mapOf("apis" to imageApis.joinToString { it.slug }), mapOf("apis" to imageApis.isNotEmpty())) else ""
    if (apis.isEmpty() && conns.isEmpty()) return@runCatching imageRule.trim()
    val apiLines = apis.joinToString("\n") { WebApiHub.doc(it) + "\n    → webapi_call(api=\"${it.slug}\", args={…})" }
    val block = Prompts.render("sources.block", mapOf("apis" to apiLines, "connectors" to conns.joinToString("\n") { it.line() }),
        mapOf("apis" to apis.isNotEmpty(), "connectors" to conns.isNotEmpty()))
    // Instruções específicas do WhatsApp (envio, arquivos, bloqueados) continuam vindo do bloco antigo.
    val wa = if (apis.any { it.slug.startsWith("whatsapp_") }) webApiHint(lastUser).substringAfter("\n", "").lines().filter { !it.startsWith("- ") && !it.startsWith("    ") && !it.startsWith("##") && it.isNotBlank() }.joinToString("\n") else ""
    block + (if (wa.isNotBlank()) "\n$wa" else "") + imageRule
}.getOrDefault("")

/** Depois de cada ferramenta: registra webapi_call tentada; web/browser com API relevante não tentada → aviso (1×/turno). */
internal fun AgentRunner.sourceOrderAfter(sessionId: String, tool: String, argsJson: String): String {
    val t0 = sourceTurns[sessionId] ?: return ""
    val api = if (tool == "webapi_call") runCatching { Json.parseToJsonElement(argsJson).jsonObject["api"]?.jsonPrimitive?.contentOrNull }.getOrNull() else null
    val t = SourceOrder.recordCall(t0, tool, api)
    val n = SourceOrder.nudge(t, tool)
    sourceTurns[sessionId] = if (n != null) t.copy(nudged = true) else t
    return n?.let { "\n\n" + Prompts.render(if (t.image && tool in SourceOrder.CODE_TOOLS) "sources.image_nudge" else "sources.nudge", mapOf("apis" to it.joinToString())) }.orEmpty()
}

/** file_read/shell sobre .fluwy/ (exceto out/ e logs de comando): aviso curto com a fonte certa. */
internal fun internalStateNote(tool: String, argsJson: String): String {
    if (tool !in InternalStatePolicy.TOOLS) return ""
    val args = runCatching { Json.parseToJsonElement(argsJson).jsonObject.mapValues { (_, v) -> (v as? kotlinx.serialization.json.JsonPrimitive)?.content ?: v.toString() } }.getOrDefault(emptyMap())
    val ref = InternalStatePolicy.internalRef(tool, args) ?: return ""
    return "\n\n" + Prompts.render("internal.fluwy_read", mapOf("path" to ref))
}
