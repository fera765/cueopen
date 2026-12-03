package dev.fluwy.app.agent

import dev.fluwy.app.browser.WebApiSchema
import dev.fluwy.app.data.WebApi
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Registro INTEIRO: toda ferramenta nativa declarada com tool(...) em agent/ e toda Web API nativa (assets/webapi/builtins.json)
 * passa pela pré-validação de args — exemplo válido aceito, args sem obrigatórios recusados antes de executar.
 */
class ToolRegistryValidationTest {
    data class Decl(val name: String, val props: Set<String>, val required: List<String>, val file: String)

    /** Índice logo depois do ')' que fecha o '(' em [open] (ignora strings, inclusive templates ${'$'}{...} e """..."""). */
    private fun close(t: String, open: Int): Int {
        var i = open; var depth = 0
        fun skipBrace(start: Int): Int { var d = 0; var j = start; while (true) { if (t[j] == '{') d++ else if (t[j] == '}') { d--; if (d == 0) return j + 1 }; j++ } }
        while (i < t.length) {
            if (t.startsWith("\"\"\"", i)) { i = t.indexOf("\"\"\"", i + 3) + 3; continue }
            val c = t[i]
            if (c == '"') {
                i++
                while (t[i] != '"') {
                    if (t[i] == '\\') i++ else if (t[i] == '$' && t[i + 1] == '{') { i = skipBrace(i + 1) - 1 }
                    i++
                }
                i++; continue
            }
            if (c == '(') depth++ else if (c == ')') { depth--; if (depth == 0) return i + 1 }
            i++
        }
        error("parêntese sem fechamento")
    }

    private fun registry(): List<Decl> = File("src/main/java/dev/fluwy/app/agent").listFiles()!!.filter { it.name.endsWith(".kt") }.sortedBy { it.name }.flatMap { f ->
        val t = f.readText()
        Regex("(?<![A-Za-z_.])tool\\(\\s*\"([a-z0-9_]+)\"").findAll(t).map { m ->
            val call = t.substring(m.range.first, close(t, m.range.first + 4))
            val req = Regex("listOf\\(([^()]*)\\)\\s*\\)$").find(call)?.groupValues?.get(1)?.let { r -> Regex("\"([^\"]+)\"").findAll(r).map { it.groupValues[1] }.toList() }.orEmpty()
            Decl(m.groupValues[1], Regex("put\\(\"([A-Za-z0-9_]+)\"").findAll(call).map { it.groupValues[1] }.toSet(), req, f.name)
        }.toList()
    }

    private fun schemaOf(d: Decl) = JsonObject(mapOf("type" to JsonPrimitive("function"), "function" to JsonObject(mapOf(
        "name" to JsonPrimitive(d.name),
        "parameters" to JsonObject(mapOf(
            "type" to JsonPrimitive("object"),
            "properties" to JsonObject(d.props.associateWith { JsonObject(mapOf("type" to JsonPrimitive("string"), "description" to JsonPrimitive(it))) }),
            "required" to JsonArray(d.required.map { JsonPrimitive(it) }),
        ))))))

    @Test fun todaFerramentaNativaPassaPelaPreValidacao() {
        val all = registry()
        assertTrue("registro muito pequeno: ${all.size}", all.size > 100)
        val incoherent = all.filter { d -> d.required.any { it !in d.props } }.map { "${it.name}(${it.file}): ${it.required - it.props}" }
        assertTrue("obrigatórios que não existem no esquema: $incoherent", incoherent.isEmpty())
        for (d in all) {
            val schema = schemaOf(d)
            val tools = JsonArray(listOf(schema))
            assertNotNull("schemaOf não acha ${d.name}", ToolArgsValidator.schemaOf(tools, d.name))
            val ok = ToolArgsValidator.validate(d.name, schema, ToolSchemaDoc.example(schema["function"].let { (it as JsonObject)["parameters"] as JsonObject }).toString())
            assertNull("${d.name}: exemplo válido recusado: ${ok.error}", ok.error)
            assertNotNull("${d.name}: JSON inválido aceito", ToolArgsValidator.validate(d.name, schema, "{\"a\":").error)
            if (d.required.isNotEmpty()) assertNotNull("${d.name}: chamada sem obrigatórios aceita", ToolArgsValidator.validate(d.name, schema, "{}").error)
        }
    }

    @Test fun todaWebApiNativaPassaPelaPreValidacao() {
        val json = Json { ignoreUnknownKeys = true; isLenient = true }
        val apis = json.decodeFromString(ListSerializer(WebApi.serializer()), File("src/main/assets/webapi/builtins.json").readText())
        assertTrue(apis.size >= 5)
        for (api in apis) {
            val schema = WebApiSchema.schema(api)
            val (_, err) = WebApiSchema.check(api, ToolSchemaDoc.example(schema))
            assertNull("${api.slug}: exemplo válido recusado: $err", err)
            if (api.params.any { it.required }) assertNotNull("${api.slug}: sem obrigatórios aceito", WebApiSchema.check(api, JsonObject(emptyMap())).second)
        }
    }
}
