package dev.fluwy.app.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Confere os argumentos de uma chamada contra o esquema da ferramenta ANTES de executar (Kotlin puro).
 *
 * Erros de argumento eram o principal motivo de loops: a ferramenta respondia um erro genérico e o modelo
 * repetia a mesma chamada. Aqui o modelo recebe o que mandou, o que falta e o nome certo de cada campo,
 * e nomes quase certos (codeFile, code-file, CODE_FILE) são corrigidos sozinhos.
 */
object ToolArgsValidator {
    data class Result(val argsJson: String, val error: String? = null, val fixes: List<String> = emptyList())

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** [schema] é o objeto da ferramenta ({type, function:{name, parameters}}) ou o próprio `parameters`. */
    fun validate(tool: String, schema: JsonObject?, argsJson: String): Result {
        val params = (schema?.get("function") as? JsonObject)?.get("parameters") as? JsonObject ?: schema ?: return Result(argsJson)
        val props = (params["properties"] as? JsonObject) ?: JsonObject(emptyMap())
        val required = (params["required"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
        val raw = argsJson.ifBlank { "{}" }
        if (raw.startsWith(dev.fluwy.app.llm.ReplyToolCalls.INVALID_ARGS_PREFIX))
            return Result(argsJson, dev.fluwy.app.prompts.Prompts.render("tool_fail.truncated_args", mapOf("tool" to tool)))
        // Imagem/arquivo em base64 dentro dos argumentos estoura a resposta do modelo e corta o JSON.
        Regex("data:[a-z]+/[a-z0-9.+-]+;base64,[A-Za-z0-9+/=]{20000,}").find(raw)?.let {
            return Result(argsJson, "ERRO: $tool não foi executada — os argumentos trazem um arquivo inteiro em base64 (${it.value.length / 1024} KB). " +
                "Salve o arquivo na área de trabalho e passe o CAMINHO (ex.: image_path=\"img/foto.png\" ou file_path), nunca o conteúdo em data:…;base64.")
        }
        val parsed: JsonObject = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrElse {
            return Result(argsJson, "ERRO: os argumentos de $tool não são um JSON válido (provavelmente a resposta foi cortada). " +
                "Envie um objeto JSON com: ${describe(props, required)}. Para conteúdo grande, divida em partes menores.")
        }
        // Nomes quase certos viram o nome do esquema; tipos são convertidos com segurança ("5"→5, "sim"→true).
        val c = JsonArgsCoercer.coerce(props, required, parsed, strict = false)
        val fixed = c.args
        val missing = required.filter { r -> fixed[r].let { it == null || it is JsonNull || (it is JsonPrimitive && it.isString && it.content.isBlank()) } }
        if (missing.isNotEmpty()) {
            val got = if (fixed.isEmpty()) "nenhum argumento" else fixed.keys.joinToString()
            val unknown = fixed.keys.filter { it !in props }
            return Result(argsJson, "ERRO: $tool não foi executada — faltou ${missing.joinToString { "`$it`" }} (obrigatório). " +
                "Você enviou: $got." + (if (unknown.isNotEmpty()) " Campos que $tool não conhece: ${unknown.joinToString()}." else "") +
                " Campos aceitos: ${describe(props, required)}. Exemplo correto: ${ToolSchemaDoc.example(params)}. Corrija os argumentos antes de chamar de novo.")
        }
        val out = if (c.fixes.isEmpty()) argsJson else fixed.toString()
        return Result(out, null, c.fixes)
    }

    private fun norm(k: String) = k.lowercase().replace("_", "").replace("-", "")

    private fun describe(props: JsonObject, required: List<String>): String =
        props.keys.joinToString { k -> (if (k in required) "$k*" else k) + ((props[k] as? JsonObject)?.get("type")?.jsonPrimitive?.contentOrNull?.let { " ($it)" } ?: "") }
            .ifBlank { "nenhum" } + if (required.isNotEmpty()) " (* = obrigatório)" else ""

    /** Esquema da ferramenta [name] dentro da lista enviada ao modelo. */
    fun schemaOf(tools: JsonArray?, name: String): JsonObject? = tools?.firstOrNull { t ->
        ((t as? JsonObject)?.get("function") as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull == name
    }?.jsonObject
}
