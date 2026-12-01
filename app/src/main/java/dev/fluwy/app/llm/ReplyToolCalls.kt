package dev.fluwy.app.llm

import dev.fluwy.app.agent.ToolCallHistoryNormalizer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Converte os tool_calls de uma resposta em chamadas executáveis SEM repetir o prompt:
 * - argumentos cortados/JSON inválido viram uma chamada com [INVALID_ARGS_PREFIX] (o executor devolve um tool_result
 *   de ERRO para aquele call_id) e, no histórico, arguments="{}" (o provedor rejeita JSON inválido);
 * - id ausente ganha um id sintético; id repetido na mesma resposta vira "id-2", "id-3"… (consistente com o resultado).
 */
object ReplyToolCalls {
    const val INVALID_ARGS_PREFIX = "\u0000invalid-args:"

    data class Parsed(val normalizedJson: JsonElement, val call: ToolCall)

    fun parse(elements: List<JsonElement>, idSeed: String = System.nanoTime().toString(36)): List<Parsed> {
        val seen = HashMap<String, Int>()
        return elements.mapIndexedNotNull { i, tc ->
            val obj = runCatching { tc.jsonObject }.getOrNull() ?: return@mapIndexedNotNull null
            val fn = runCatching { obj["function"]?.jsonObject }.getOrNull()
            val name = fn?.get("name")?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }?.takeIf { it.isNotBlank() }
                ?: return@mapIndexedNotNull null
            val rawId = obj["id"]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }?.takeIf { it.isNotBlank() }
                ?: "call_${idSeed}_$i"
            val n = (seen[rawId] ?: 0) + 1
            seen[rawId] = n
            val id = if (n == 1) rawId else "$rawId-$n"
            val withId = JsonObject(obj + ("id" to JsonPrimitive(id)))
            val canon = ToolCallHistoryNormalizer.canonicalizeToolCall(withId)
            if (canon != null) Parsed(canon.normalizedJson, ToolCall(canon.id, canon.name, canon.argsJson))
            else {
                val rawArgs = fn["arguments"]?.let { a -> if (a is JsonPrimitive) a.content else a.toString() }.orEmpty()
                val safeFn = JsonObject(fn + ("arguments" to JsonPrimitive("{}")))
                val safe = JsonObject(withId + ("function" to safeFn))
                Parsed(safe, ToolCall(id, name, INVALID_ARGS_PREFIX + rawArgs.takeLast(300)))
            }
        }
    }
}
