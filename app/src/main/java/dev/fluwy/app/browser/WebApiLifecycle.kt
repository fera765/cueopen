package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Teste de contrato de uma Web API: exemplo de args + asserts sobre a saída. Rodado antes de salvar (webapi_save) e de
 * promover (webapi_promote). Puro (JVM).
 */
@Serializable
data class WebApiContract(
    val args: JsonObject = JsonObject(emptyMap()),
    /** Mínimo de itens em `results` (0 = só exige ok:true). */
    val minResults: Int = 1,
    /** Campos que o 1º item de `results` precisa ter (não vazios). */
    val fields: List<String> = emptyList(),
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Contrato derivado de um teste que passou: mesmos args, ≥1 resultado e os campos sempre preenchidos. */
        fun fromOutput(args: JsonObject, out: String): WebApiContract {
            val res = results(out)
            val first = res.firstOrNull() as? JsonObject
            val f = first?.entries?.filter { (_, v) -> filled(v) }?.map { it.key }?.take(6).orEmpty()
            return WebApiContract(JsonObject(args.filterKeys { !it.startsWith("__") }), if (res.isEmpty()) 0 else 1, f)
        }

        internal fun results(out: String): List<kotlinx.serialization.json.JsonElement> =
            ((runCatching { json.parseToJsonElement(out) as? JsonObject }.getOrNull())?.get("results") as? JsonArray).orEmpty()

        private fun filled(v: kotlinx.serialization.json.JsonElement) = when (v) {
            is JsonPrimitive -> v.content.isNotBlank() && v.content != "null"
            is JsonArray -> v.isNotEmpty()
            is JsonObject -> v.isNotEmpty()
        }
    }

    /** Lista de falhas (vazia = passou). */
    fun verify(out: String): List<String> {
        val o = runCatching { json.parseToJsonElement(out) as? JsonObject }.getOrNull() ?: return listOf("saída não é JSON")
        if ((o["ok"] as? JsonPrimitive)?.content != "true") return listOf("ok != true: " + ((o["error"] as? JsonPrimitive)?.content ?: "?").take(160))
        val res = (o["results"] as? JsonArray).orEmpty()
        val errs = ArrayList<String>()
        if (res.size < minResults) errs += "results tem ${res.size} item(ns), esperado ≥ $minResults"
        val first = res.firstOrNull() as? JsonObject
        if (first != null) fields.filter { k -> first[k]?.let { !filled(it) } ?: true }.takeIf { it.isNotEmpty() }?.let { errs += "campos ausentes/vazios: " + it.joinToString() }
        return errs
    }
}

/** Estado e versão de cada Web API: rascunho → testada → ativa ⇄ quebrada. Puro (JVM). */
object WebApiLifecycle {
    const val DRAFT = "draft"; const val TESTED = "tested"; const val ACTIVE = "active"; const val BROKEN = "broken"
    /** Falhas seguidas (não bloqueio/limite de ritmo) que marcam a API como quebrada. */
    const val BROKEN_AFTER = 3

    /** API antiga (sem estado salvo) conta como ativa. */
    fun state(a: WebApi): String = a.state.ifBlank { ACTIVE }

    fun label(state: String) = when (state) { DRAFT -> "rascunho"; TESTED -> "testada"; BROKEN -> "quebrada"; else -> "ativa" }

    private fun definition(a: WebApi) = listOf(a.urlTemplate, a.code, a.mode, a.http?.toString().orEmpty(), a.waitFor, a.inject.joinToString(), a.params.toString())

    /** Ao gravar: definição mudou → nova versão. Estatísticas/estado vindos de [old] não mudam a versão. */
    fun onUpsert(old: WebApi?, new: WebApi): WebApi {
        if (old == null) return new.copy(version = new.version.coerceAtLeast(1))
        val changed = definition(old) != definition(new)
        return new.copy(version = if (changed) maxOf(old.version, new.version) + 1 else maxOf(old.version, new.version))
    }

    /** Falha que não é culpa da API (verificação humana, limite de ritmo, vazio, falta de memória). */
    fun countsAsBreak(out: String): Boolean = !out.contains("\"ok\":true") && !out.contains("\"needs_human\":true") &&
        !out.contains("\"retry_after_s\"") && !out.contains("faltam argumentos") && !out.contains("\"pending_verification\"")

    /** Estado depois de uma chamada real. */
    fun afterCall(a: WebApi, out: String): WebApi = when {
        out.contains("\"ok\":true") -> a.copy(failStreak = 0, state = if (state(a) == BROKEN || state(a) == TESTED) ACTIVE else a.state)
        countsAsBreak(out) -> (a.failStreak + 1).let { n -> a.copy(failStreak = n, state = if (n >= BROKEN_AFTER) BROKEN else a.state) }
        else -> a
    }

    /** Salvar/promover: o contrato precisa passar na saída do teste. null = pode; senão o motivo. */
    fun gate(contract: WebApiContract?, testOut: String?): String? {
        if (contract == null || testOut == null) return null
        return contract.verify(testOut).takeIf { it.isNotEmpty() }?.joinToString("; ")
    }
}
