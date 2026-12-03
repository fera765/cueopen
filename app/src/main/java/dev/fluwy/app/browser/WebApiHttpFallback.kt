package dev.fluwy.app.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Quando uma Web API http cai para o browser. Só falha ESTRUTURAL (endpoint mudou/sumiu, resposta deixou de ser JSON,
 * mapeamento quebrou, especificação inválida, sessão expirada). Verificação humana, limite de ritmo e rede fora NÃO
 * caem para o browser: abrir a página não resolve nada disso e só aumentaria as requisições. Puro (JVM).
 */
object WebApiHttpFallback {
    private val STRUCTURAL = Regex("""HTTP (400|401|404|405|410|415|422)\b|não é JSON|mapeamento|especificação|template inválido|URL inválida|resposta vazia|sem especificação http""")

    private fun obj(out: String): JsonObject? = runCatching { Json.parseToJsonElement(out) as? JsonObject }.getOrNull()

    fun reason(out: String): String = (obj(out)?.get("error") as? JsonPrimitive)?.contentOrNull.orEmpty().take(120)

    fun structural(out: String): Boolean {
        val o = obj(out) ?: return false
        if ((o["ok"] as? JsonPrimitive)?.contentOrNull == "true") return false
        if ((o["needs_human"] as? JsonPrimitive)?.contentOrNull == "true" || o.containsKey("retry_after_s")) return false
        return STRUCTURAL.containsMatchIn(reason(out))
    }
}
