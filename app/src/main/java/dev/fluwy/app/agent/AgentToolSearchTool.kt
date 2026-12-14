package dev.fluwy.app.agent

import dev.fluwy.app.prompts.Prompts

/**
 * tools_search: BM25 sobre todas as ferramentas que o agente pode usar (nativas, conectores uic_* e MCP mcp_*)
 * e carrega os grupos/conectores encontrados para a próxima resposta.
 */
internal fun AgentRunner.toolsSearchTool(sessionId: String, query: String, limit: Int?): AgentRunner.ToolResult {
    val q = query.trim()
    if (q.isBlank()) return AgentRunner.ToolResult("ERRO: informe query com o que precisa fazer (ex.: agendar todo dia).", isError = true)
    val catalog = ToolContextPlanner.catalogFor(sessionId)
        ?: tools(store.agent(store.session(sessionId)?.agentId))
    val hub = runCatching { dev.fluwy.app.FluwyApp.instance.uiConnectors }.getOrNull()
    val connIds = hub?.connectors.orEmpty().map { it.spec.id }.toSet()
    val groupOf = { n: String -> loadNameOf(n, connIds) }
    val hits = ToolSearch.search(q, ToolSearch.docs(catalog, groupOf) { ToolContextPlanner.categoryOf(it) }, limit ?: 6)
    if (hits.isEmpty()) return AgentRunner.ToolResult(Prompts.render("tools.search_empty", mapOf("query" to q.take(120))))
    val mcpNames = hits.mapNotNull { it.group?.takeIf { g -> g.startsWith("mcp:") }?.removePrefix("mcp:") }.toSet()
    val (ok, _) = ToolContextPlanner.resolveLoad(hits.mapNotNull { it.group }.filter { it != "core" }.distinct(), connIds, mcpNames)
    ToolContextPlanner.load(sessionId, ok)
    val lines = hits.joinToString("\n") { "- ${it.name} [${it.group ?: "core"}${it.category?.let { c -> " · $c" } ?: ""}]: ${ToolSearch.oneLine(it.description)}" }
    return AgentRunner.ToolResult(Prompts.render("tools.search_result", mapOf("loaded" to ok.joinToString().ifBlank { "-" }, "lines" to lines)))
}

/** Nome que tools_load entende para a ferramenta: grupo nativo, connector:<id> ou mcp:<servidor>. */
internal fun loadNameOf(tool: String, connectorIds: Set<String>): String? = when {
    tool.startsWith("uic_") -> connectorIds.filter { tool.startsWith("uic_${it}_") }.maxByOrNull { it.length }?.let { "connector:$it" }
    tool.startsWith("mcp_") && tool.contains("__") -> "mcp:" + tool.substringBefore("__").removePrefix("mcp_")
    else -> ToolContextPlanner.groupOf(tool)
}
