package dev.fluwy.app.agent.learning

/**
 * Pré-condição antes de chamar: se a mesma "família" (WhatsApp, um conector, um servidor MCP) falhou há pouco por falta
 * de login/conexão, a chamada não roda de novo — o modelo recebe o motivo e pede ao usuário para conectar.
 * Chamadas de status (whatsapp_status, conectores_listar) sempre passam e liberam a família ao dar certo.
 */
object ToolPreconditions {
    const val WINDOW_MS = 10 * 60_000L
    private val PROBES = setOf("whatsapp_status", "conectores_listar", "conector_acoes")

    /** Família da chamada: wa (APIs whatsapp_*), webapi:<slug>, uic:<id>, mcp:<servidor>, hub; null = sem pré-condição. */
    fun family(tool: String, apiSlug: String?): String? = when {
        tool == "webapi_call" && apiSlug != null -> if (apiSlug.startsWith("whatsapp_")) "wa" else "webapi:$apiSlug"
        tool.startsWith("uic_") -> "uic:" + tool.removePrefix("uic_").substringBefore('_')
        tool.startsWith("mcp_") -> "mcp:" + tool.substringBefore("__")
        tool == "conector_executar" -> "hub"
        else -> null
    }

    fun isProbe(tool: String, apiSlug: String?) = tool in PROBES || apiSlug in PROBES

    /** O que não está pronto e por quê (o texto ao modelo vem do prompt learning.precondition). */
    data class Blocked(val what: String, val why: String)

    /** Recusa ou null para seguir. [failedAt] = família → (quando, motivo curto). */
    fun check(family: String?, probe: Boolean, failedAt: Map<String, Pair<Long, String>>, now: Long, waStatus: String = ""): Blocked? {
        if (family == null || probe) return null
        if (family == "wa" && waStatus.startsWith("erro:") && ToolReliability.PRECONDITION.containsMatchIn(waStatus.lowercase()))
            return Blocked("WhatsApp", waStatus.removePrefix("erro:").trim().take(160))
        val (at, why) = failedAt[family] ?: return null
        if (now - at > WINDOW_MS) return null
        return Blocked(label(family), why.take(160))
    }

    private fun label(f: String) = when {
        f == "wa" -> "WhatsApp"
        f == "hub" -> "o hub de conectores"
        else -> f.substringAfter(':')
    }
}
