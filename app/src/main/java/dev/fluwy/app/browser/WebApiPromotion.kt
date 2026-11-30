package dev.fluwy.app.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Promoção de uma Web API browser para http: só substitui se a versão http devolve OS MESMOS dados.
 * Pura (testada na JVM): compara os dois envelopes com os mesmos argumentos.
 */
object WebApiPromotion {
    data class Verdict(val ok: Boolean, val reason: String)

    private fun results(s: String): JsonArray? = runCatching {
        val o = Json.parseToJsonElement(s) as? JsonObject ?: return null
        if ((o["ok"] as? JsonPrimitive)?.contentOrNull != "true") return null
        o["results"] as? JsonArray
    }.getOrNull()

    private fun strings(e: JsonElement, out: MutableSet<String>) {
        when (e) {
            is JsonObject -> e.values.forEach { strings(it, out) }
            is JsonArray -> e.forEach { strings(it, out) }
            is JsonPrimitive -> e.contentOrNull?.trim()?.takeIf { it.length >= 3 }?.lowercase()?.let { out += it }
        }
    }

    /** Mesmos dados: ambos ok, ambos com resultados, quantidade compatível (≥ 60%) e ≥ 50% dos valores do browser presentes no http. */
    fun compare(browserOut: String, httpOut: String): Verdict {
        val b = results(browserOut) ?: return Verdict(false, "a versão browser atual não devolveu resultados para comparar")
        val h = results(httpOut) ?: return Verdict(false, "a versão http não devolveu ok com results")
        if (b.isEmpty()) return Verdict(false, "a versão browser devolveu 0 resultados: compare com argumentos que tragam dados")
        if (h.isEmpty()) return Verdict(false, "a versão http devolveu 0 resultados")
        if (h.size * 10 < b.size * 6) return Verdict(false, "http trouxe ${h.size} resultado(s) contra ${b.size} do browser")
        val bv = HashSet<String>().also { s -> b.take(10).forEach { strings(it, s) } }
        val hv = HashSet<String>().also { s -> h.forEach { strings(it, s) } }
        if (bv.isEmpty()) return Verdict(false, "resultados do browser sem valores comparáveis")
        val hit = bv.count { it in hv } * 100 / bv.size
        return if (hit >= 50) Verdict(true, "mesmos dados ($hit% dos valores do browser aparecem no http; ${h.size} vs ${b.size} resultados)")
        else Verdict(false, "só $hit% dos valores do browser aparecem no http (mínimo 50%)")
    }
}
