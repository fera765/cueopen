package dev.fluwy.app.browser

import dev.fluwy.app.agent.JsonArgsCoercer
import dev.fluwy.app.agent.ToolSchemaDoc
import dev.fluwy.app.data.WebApi
import kotlinx.serialization.json.JsonObject

/** Schema JSON de uma Web API do Hub, gerado dos parâmetros registrados, e validação dos args antes de rodar. Puro. */
object WebApiSchema {
    /** Argumentos aceitos por toda Web API além dos parâmetros dela. */
    val EXTRA = setOf("confirmed", "file_path", "path", "save_as", "timeout", "page", "attach", "as")

    fun type(t: String): String = when (t.trim().lowercase()) {
        "int", "integer", "inteiro" -> "integer"
        "number", "float", "double", "numero", "número" -> "number"
        "bool", "boolean", "booleano" -> "boolean"
        "array", "list", "lista" -> "array"
        "object", "json", "objeto" -> "object"
        else -> "string"
    }

    /** Enum declarado na descrição como "opções: a|b|c" ou "a | b | c". */
    private fun enumOf(desc: String): List<String> =
        Regex("(?:op[çc][õo]es|valores|enum)\\s*:?\\s*([\\w.-]+(?:\\s*\\|\\s*[\\w.-]+)+)", RegexOption.IGNORE_CASE).find(desc)
            ?.groupValues?.get(1)?.split('|')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

    /**
     * Schema ABERTO de propósito (sem additionalProperties:false): toda Web API aceita, além dos
     * parâmetros dela, os campos de [EXTRA] (confirmed, file_path, page, attach…). O validador roda com
     * ignore = EXTRA, então fechar o objeto reprovaria esses campos legítimos. Mantenha aberto.
     */
    fun schema(a: WebApi): JsonObject = ToolSchemaDoc.schema(a.params.filter { it.name != "confirmed" }.map { p ->
        ToolSchemaDoc.Field(p.name, type(p.type), p.required, enumOf(p.description), p.default, p.description)
    })

    /** Args corrigidos ou erro curto com schema e exemplo (nada é executado). */
    fun check(a: WebApi, args: JsonObject): Pair<JsonObject, String?> {
        if (a.params.isEmpty()) return args to null
        val sc = schema(a)
        val c = JsonArgsCoercer.coerce(ToolSchemaDoc.props(sc), ToolSchemaDoc.required(sc), args, strict = true, ignore = EXTRA)
        return if (c.errors.isEmpty()) c.args to null else args to ToolSchemaDoc.error("webapi_call ${a.slug}", c.errors, sc)
    }
}
