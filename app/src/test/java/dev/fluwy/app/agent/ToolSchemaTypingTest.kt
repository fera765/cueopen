package dev.fluwy.app.agent

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Schemas tipados: enum nos parâmetros fechados e objeto de parâmetros fechado (additionalProperties=false). */
class ToolSchemaTypingTest {

    @Test fun enumStrDeclaresTypeEnumAndDescription() {
        val p = enumStr("Direção", "up", "down")
        assertEquals("string", p["type"]!!.jsonPrimitive.content)
        assertEquals(listOf("up", "down"), p["enum"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("Direção", p["description"]!!.jsonPrimitive.content)
    }

    @Test fun enumStrFromListAndBlankDescription() {
        val p = enumStr("", listOf("a", "b"))
        assertEquals(listOf("a", "b"), p["enum"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertFalse(p.containsKey("description"))
    }

    @Test fun closeToolSchemasClosesParametersOnly() {
        val tools = buildJsonArray {
            add(buildJsonObject {
                put("type", "function")
                put("function", buildJsonObject {
                    put("name", "x")
                    put("parameters", buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject { put("a", enumStr("A", "1", "2")) })
                    })
                })
            })
            add(JsonPrimitive("não é ferramenta"))
        }
        val closed = closeToolSchemas(tools)
        val params = closed[0].jsonObject["function"]!!.jsonObject["parameters"]!!.jsonObject
        assertEquals(false, params["additionalProperties"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("não é ferramenta", closed[1].jsonPrimitive.content)
        // Idempotente: fechar de novo não muda nada.
        assertEquals(closed.toString(), closeToolSchemas(closed).toString())
    }

    @Test fun nativeSchemasUseEnumForClosedParameters() {
        val src = File("src/main/java/dev/fluwy/app/agent/AgentToolSchemas.kt").readText()
        val enums = Regex("""enumStr\(""").findAll(src).count()
        assertTrue("conversões enum de alto valor sumiram: $enums", enums >= 18)
        assertTrue(src.contains("closeToolSchemas(buildJsonArray"))
    }

    @Test fun workflowManageDescriptionStaysLean() {
        val src = File("src/main/java/dev/fluwy/app/agent/AgentToolSchemas.kt").readText()
        val start = src.indexOf("tool(\"workflow_manage\"")
        val end = src.indexOf("put(\"action\", enumStr(\"Ação sobre o fluxo\"", start)
        assertTrue(start >= 0 && end > start)
        val chars = end - start
        assertTrue("descrição do workflow_manage voltou a inchar: $chars chars", chars < 6_000)
    }
}
