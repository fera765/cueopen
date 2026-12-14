package dev.fluwy.app.agent

import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.Connector
import dev.fluwy.app.data.StepStatus
import dev.fluwy.app.skills.SkillDraft
import dev.fluwy.app.skills.SkillFrontmatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Instalação de capacidades pedida pelo usuário no chat: "set up https://.../SKILL.md", "instalar esse mcp https://.../v1",
 * etc. Resolve o que foi pedido em SKILL (instruções) e/ou conector MCP e instala DENTRO DO FLUWY (app-wide) — nunca só
 * no workspace nem só neste chat. Conector MCP que precise de login mostra um botão no chat (card install_connector);
 * ao concluir, o conector fica disponível em todos os chats. Pago/por chamada continua sob as regras de aprovação do app.
 */
const val INSTALL_CONNECTOR_STEP = "install_connector"

private fun http() = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()

private fun slug(s: String): String = s.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "mcp" }

private fun hostOf(url: String): String = runCatching { URI(url).host?.removePrefix("www.") ?: url }.getOrDefault(url)

/** Heurística: parece um endpoint de servidor MCP (host mcp.*, caminho /mcp ou /v1). */
internal fun looksLikeMcp(url: String): Boolean {
    val h = hostOf(url); val p = runCatching { URI(url).path.orEmpty() }.getOrDefault("")
    return h.startsWith("mcp.") || h.contains(".mcp.") || p.trimEnd('/').endsWith("/mcp") || p.trimEnd('/').endsWith("/v1")
}

/** Acha uma URL de servidor MCP citada dentro de um texto (SKILL.md, docs). */
internal fun findMcpUrl(text: String): String? =
    Regex("""https?://[^\s"'`)\]]+""").findAll(text).map { it.value.trimEnd('.', ',', ')') }
        .firstOrNull { looksLikeMcp(it) }

internal suspend fun AgentRunner.installCapability(sessionId: String, source: String): String {
    val s = source.trim()
    if (s.isEmpty()) return "Me diga o que instalar: a URL de um SKILL.md ou de um servidor MCP."
    val url = Regex("""https?://[^\s"'`)\]]+""").find(s)?.value?.trimEnd('.', ',', ')')
        ?: return "Não achei uma URL no pedido. Ex.: \"set up https://site/SKILL.md\" ou \"instalar mcp https://mcp.site/v1\"."
    val mentionsMcp = Regex("\\bmcp\\b", RegexOption.IGNORE_CASE).containsMatchIn(s)
    val mentionsSkill = Regex("skill", RegexOption.IGNORE_CASE).containsMatchIn(s)

    return when {
        url.endsWith("SKILL.md", true) || url.endsWith(".md", true) || (mentionsSkill && !mentionsMcp) ->
            installFromSkillUrl(sessionId, url)
        mentionsMcp || looksLikeMcp(url) -> installMcp(sessionId, url)
        else -> installFromSkillUrl(sessionId, url) // tenta como SKILL.md; se trouxer MCP dentro, instala o conector também
    }
}

private suspend fun AgentRunner.installFromSkillUrl(sessionId: String, url: String): String = withContext(Dispatchers.IO) {
    val text = runCatching {
        http().newCall(Request.Builder().url(url).header("Accept", "text/markdown, text/plain, */*").build()).execute().use { r ->
            if (!r.isSuccessful) return@withContext "Não consegui baixar $url (HTTP ${r.code})."
            r.body?.string().orEmpty()
        }
    }.getOrElse { return@withContext "Falha ao baixar $url: ${it.message}" }
    if (text.isBlank()) return@withContext "O arquivo em $url veio vazio."

    val parsed = runCatching { SkillFrontmatter.parse(text) }.getOrNull()
    val results = StringBuilder()

    // 1) Instala as instruções como skill no Fluwy (app-wide), se houver frontmatter de skill válido.
    if (parsed != null && SkillFrontmatter.isValidName(parsed.name)) {
        when (val res = FluwyApp.instance.skills.createFromEditor(text)) {
            is SkillDraft.Result.Ok -> {
                store.addItem(sessionId, ChatItem.Step(tool = "skill_create", title = "Skill \"${res.name}\" instalada no Fluwy",
                    args = parsed.name, result = "Disponível em todos os chats (em <available_skills>).", status = StepStatus.OK))
                results.append("Skill \"${res.name}\" instalada no Fluwy. ")
            }
            is SkillDraft.Result.Failed -> results.append("Não deu para instalar a skill: ${res.errors.joinToString("; ")}. ")
        }
    }

    // 2) Se o SKILL.md aponta um servidor MCP, instala o conector também.
    findMcpUrl(text)?.let { mcp ->
        results.append(installMcp(sessionId, mcp))
    }

    if (results.isEmpty())
        "Baixei $url, mas não encontrei nem um SKILL.md válido nem um servidor MCP para instalar."
    else results.toString().trim()
}

private fun AgentRunner.installMcp(sessionId: String, url: String): String {
    val host = hostOf(url)
    val id = "mcp_" + slug(host)
    val name = host.substringBefore('.').replaceFirstChar { it.uppercase() }.ifBlank { host }
    val existing = store.state.value.connectors.firstOrNull { it.id == id }
    if (existing?.connectedAt != null)
        return "O conector MCP \"$name\" já está instalado e conectado no Fluwy."
    // Persiste no Fluwy (app-wide), ainda sem conectar: o login acontece pelo botão do card.
    store.upsertConnector((existing ?: Connector(id = id, name = name, url = url)).copy(url = url, enabled = true))
    store.addItem(sessionId, ChatItem.Step(tool = INSTALL_CONNECTOR_STEP, title = "Instalar \"$name\" no Fluwy",
        args = id, result = "Toque em Entrar para fazer login e concluir a instalação. Depois fica disponível em todos os chats.",
        status = StepStatus.RUNNING))
    return "Conector MCP \"$name\" adicionado ao Fluwy ($url). Mostrei um botão no chat para o usuário entrar; ao concluir, fica disponível em todos os chats. Lembre que é pago por chamada quando houver cobrança."
}
