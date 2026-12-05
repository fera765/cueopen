package dev.fluwy.app.evolution

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * Valida módulos da camada evolutiva. A camada só toca parâmetros numéricos de políticas e tokens de tema:
 * nunca prompts/instruções, schemas de ferramentas, cofre, confirmações, guardas, envio externo, anti-spam ou permissões.
 */
object EvolutionGuard {
    const val MAX_BYTES = 16 * 1024
    const val MAX_RULES = 50
    private val PATH = Regex("^(policy/[a-z0-9_-]{1,40}|ui/(theme|components))\\.json$")
    private val SUBJECT = Regex("^[A-Za-z0-9_.:-]{1,60}$")

    /** Termos proibidos em qualquer chave ou texto do módulo (denylist explícita, além da allowlist de chaves). */
    val DENY = listOf("prompt", "instru", "schema", "descri", "vault", "cofre", "secret", "segredo", "senha", "password", "token", "2fa",
        "cartao", "cartão", "approv", "aprova", "confirm", "guard", "permiss", "spam", "send", "envi", "http", "url", "shell", "exec")

    /** Faixas por prefixo de chave (o valor é cortado para dentro dela também na leitura). */
    val RANGES: Map<String, ClosedFloatingPointRange<Double>> = linkedMapOf(
        "order:" to -5.0..5.0, "timeout:webapi:" to 1.0..2.5, "retries:webapi:" to 0.0..2.0,
        "poll:" to 1.0..8.0, "compact:factor" to 0.6..1.5,
    )
    val COLOR_KEYS = setOf("bg", "surface", "surface2", "line", "ink", "ink2", "ink3", "accent", "accentSoft", "ok", "warn", "err", "bubble")
    val COMPONENTS = setOf("card", "chip", "input", "button")
    private val COMPONENT_KEYS = mapOf("radius" to 0.0..28.0, "padding" to 2.0..24.0, "height" to 36.0..64.0)
    private val WHEN_KEYS = setOf("type", "tool", "failRateAbove", "failRateBelow", "failRateByTypeAbove", "failRateByTypeBelow")
    private val HEX = Regex("^#[0-9A-Fa-f]{6}$")

    data class Verdict(val ok: Boolean, val reason: String = "")
    private fun no(r: String) = Verdict(false, r)

    fun rangeOf(key: String): ClosedFloatingPointRange<Double>? =
        RANGES.entries.firstOrNull { (p, _) -> if (p.endsWith(":")) key.startsWith(p) && SUBJECT.matches(key.removePrefix(p)) else key == p }?.value

    fun validPath(path: String) = PATH.matches(path)

    fun check(path: String, content: String?): Verdict {
        if (!validPath(path)) return no("caminho fora da camada: $path")
        if (content == null) return Verdict(true)
        if (content.toByteArray().size > MAX_BYTES) return no("módulo maior que 16 KB")
        val root = runCatching { Json.parseToJsonElement(content) }.getOrNull() as? JsonObject ?: return no("JSON inválido")
        denied(root)?.let { return no("denylist: '$it' não pode ser alterado pela camada") }
        return if (path.startsWith("policy/")) checkPolicy(root) else checkUi(path, root)
    }

    private fun denied(e: JsonElement): String? = when (e) {
        is JsonObject -> e.entries.firstNotNullOfOrNull { (k, v) -> hit(k) ?: denied(v) }
        is JsonArray -> e.firstNotNullOfOrNull { denied(it) }
        is JsonPrimitive -> if (e.isString) hit(e.content) else null
        else -> null
    }
    private fun hit(s: String): String? = s.lowercase().let { l -> DENY.firstOrNull { l.contains(it) } }

    private fun checkParams(o: JsonObject?): Verdict {
        o?.forEach { (k, v) ->
            if (k == "model") { if (v !is JsonPrimitive || !v.isString || v.content.length > 120) return no("model precisa ser texto"); return@forEach }
            val r = rangeOf(k) ?: return no("chave não permitida: $k")
            val d = (v as? JsonPrimitive)?.doubleOrNull ?: return no("valor numérico esperado em $k")
            if (d !in r) return no("$k fora da faixa ${r.start}..${r.endInclusive}")
        }
        return Verdict(true)
    }

    private fun checkPolicy(root: JsonObject): Verdict {
        val allowed = setOf("params", "rules", "canary", "note")
        root.keys.firstOrNull { it !in allowed }?.let { return no("campo não permitido: $it") }
        checkParams(root["params"] as? JsonObject).takeIf { !it.ok }?.let { return it }
        val rules = root["rules"]?.let { it as? JsonArray ?: return no("rules deve ser lista") } ?: JsonArray(emptyList())
        if (rules.size > MAX_RULES) return no("mais de $MAX_RULES regras")
        rules.forEach { r ->
            val o = r as? JsonObject ?: return no("regra inválida")
            o.keys.firstOrNull { it != "when" && it != "set" }?.let { return no("campo de regra não permitido: $it") }
            val w = o["when"]?.let { it as? JsonObject ?: return no("when deve ser objeto") }
            w?.keys?.firstOrNull { it !in WHEN_KEYS }?.let { return no("condição não permitida: $it") }
            checkParams(o["set"] as? JsonObject ?: return no("regra sem set")).takeIf { !it.ok }?.let { return it }
        }
        (root["canary"] as? JsonObject)?.get("tasks")?.let { t -> val n = (t as? JsonPrimitive)?.doubleOrNull ?: -1.0; if (n !in 2.0..50.0) return no("canary.tasks entre 2 e 50") }
        return Verdict(true)
    }

    private fun checkUi(path: String, root: JsonObject): Verdict {
        if (path == "ui/components.json") {
            root.forEach { (name, v) ->
                if (name !in COMPONENTS) return no("componente desconhecido: $name (use card, chip, input, button)")
                (v as? JsonObject ?: return no("componentes: objeto por componente")).forEach { (k, x) ->
                    val r = COMPONENT_KEYS[k] ?: return no("$name.$k não permitido (radius, padding, height)")
                    num(x, r) ?: return no("$name.$k fora da faixa ${r.start}..${r.endInclusive}")
                }
            }
            return Verdict(true)
        }
        root.forEach { (k, v) ->
            when (k) {
                "light", "dark" -> (v as? JsonObject ?: return no("$k deve ser objeto")).forEach { (ck, cv) ->
                    if (ck !in COLOR_KEYS) return no("cor desconhecida: $ck")
                    if (cv !is JsonPrimitive || !HEX.matches(cv.content)) return no("cor $ck deve ser #RRGGBB")
                }
                "fontScale" -> num(v, 0.85..1.3) ?: return no("fontScale 0.85..1.3")
                "radius" -> num(v, 0.0..28.0) ?: return no("radius 0..28")
                "spacing" -> num(v, 2.0..24.0) ?: return no("spacing 2..24")
                else -> return no("token de tema desconhecido: $k")
            }
        }
        return Verdict(true)
    }

    private fun num(v: JsonElement, r: ClosedFloatingPointRange<Double>): Double? =
        (v as? JsonPrimitive)?.takeIf { it !is JsonNull && it.booleanOrNull == null }?.doubleOrNull?.takeIf { it in r }
}
