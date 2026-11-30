package dev.fluwy.app.agent

import dev.fluwy.app.agent.ExplorationLog.Finding

/** Extrai achados compactos da saída das ferramentas de exploração (puro, testável na JVM). */
object ExplorationExtract {
    private val URL_RE = Regex("https?://[^\\s\"'<>)\\]]+")
    private val PROBE_REQ = Regex("\"url\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"status\"\\s*:\\s*(\\d+)\\s*,\\s*\"type\"\\s*:\\s*\"([^\"]*)\"")
    private val BLOCK = Regex("(?i)(captcha|cloudflare|access denied|forbidden|\\b403\\b|\\b429\\b|login|fa[çc]a login|entrar na conta|bloque)")

    /** Primeiras URLs de resultado de uma busca (resultados-chave). */
    fun searchTop(output: String, max: Int = 3): List<String> =
        URL_RE.findAll(output).map { it.value.trimEnd('.', ',', ';') }.distinct().take(max).toList()

    private fun firstLine(s: String, n: Int = 160) = s.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim().take(n)

    fun isFailure(output: String): Boolean {
        val t = output.trimStart()
        return t.startsWith("ERRO") || t.startsWith("ERROR") || t.startsWith("TIMEOUT") || t.startsWith("RECUSADO") || t.startsWith("FALHOU")
    }

    fun findings(tool: String, args: Map<String, String>, output: String, now: Long): List<Finding> {
        val out = ArrayList<Finding>()
        if (tool == "webapi_test") {
            out += if (output.startsWith("PASSOU")) Finding("teste", "PASSOU: " + (args["url_template"] ?: "").take(120), now)
            else Finding("teste", "FALHOU: " + output.substringAfter("motivo:", firstLine(output)).let(::firstLine), now)
            return out
        }
        if (isFailure(output)) {
            val kind = if (BLOCK.containsMatchIn(output.take(600))) "bloqueio" else "erro"
            out += Finding(kind, "$tool: " + firstLine(output), now)
            return out
        }
        when (tool) {
            "webapi_probe" -> {
                PROBE_REQ.findAll(output).take(8).forEach { m ->
                    val (u, st, type) = m.destructured
                    val json = type.contains("json")
                    out += Finding(if (json) "endpoint" else "rede", "$st ${type.ifBlank { "?" }} ${u.take(160)}", now)
                }
                Regex("\"embedded\"\\s*:\\s*\\{\\s*\"([A-Za-z_]+)\"").find(output)?.let { out += Finding("estado", "JSON embutido: ${it.groupValues[1]}", now) }
                if (out.isEmpty()) out += Finding("rede", "probe sem requisições de dados úteis", now)
            }
            "browser_js", "webapi_inspect" -> {
                val code = (args["code"] ?: args["script"] ?: "").replace(Regex("\\s+"), " ").trim()
                val res = firstLine(if (tool == "webapi_inspect") output.substringAfter("Saída:\n", output) else output, 100)
                if (code.isNotBlank() && res.isNotBlank() && !res.equals("null", true) && res != "[]" && res != "\"\"")
                    out += Finding("js", code.take(80) + " → " + res, now)
                else if (code.isNotBlank()) out += Finding("js-vazio", code.take(100), now)
            }
            "browser_navigate", "web_fetch", "browser_read" ->
                if (BLOCK.containsMatchIn(output.take(400)) && output.length < 1500) out += Finding("bloqueio", "$tool: " + firstLine(output), now)
        }
        return out
    }
}
