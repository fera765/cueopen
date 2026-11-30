package dev.fluwy.app.agent

import dev.fluwy.app.browser.WebApiSchema
import dev.fluwy.app.connectors.ConnectorSchema
import dev.fluwy.app.data.WebApi
import dev.fluwy.app.data.WebApiParam
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolArgsSchemaTest {
    private fun o(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private val schema = ToolSchemaDoc.schema(listOf(
        ToolSchemaDoc.Field("query", "string", required = true),
        ToolSchemaDoc.Field("limit", "integer"),
        ToolSchemaDoc.Field("unread", "boolean"),
        ToolSchemaDoc.Field("filter", "string", enum = listOf("all", "unread", "groups")),
        ToolSchemaDoc.Field("tags", "array")))
    private fun coerce(a: String, strict: Boolean = true) =
        JsonArgsCoercer.coerce(ToolSchemaDoc.props(schema), ToolSchemaDoc.required(schema), o(a), strict)

    @Test fun coercaoSegura() {
        val r = coerce("""{"query":"x","limit":"20","unread":"sim","filter":"ALL","tags":"a"}""")
        assertTrue(r.errors.toString(), r.errors.isEmpty())
        assertEquals("20", r.args["limit"].toString())
        assertEquals("true", r.args["unread"].toString())
        assertEquals("\"all\"", r.args["filter"].toString())
        assertEquals("[\"a\"]", r.args["tags"].toString())
    }

    @Test fun nomesParecidosESinonimos() {
        val r = coerce("""{"q":"x","limt":5}""")
        assertTrue(r.errors.toString(), r.errors.isEmpty())
        assertEquals(setOf("query", "limit"), r.args.keys)
    }

    @Test fun invalidoDevolveErroComSchemaEExemplo() {
        val r = coerce("""{"limit":"muitos","filter":"xyz","zzz":1}""")
        assertTrue(r.errors.any { it.contains("query") })
        assertTrue(r.errors.any { it.contains("limit") })
        assertTrue(r.errors.any { it.contains("filter") })
        assertTrue(r.errors.any { it.contains("zzz") })
        val msg = ToolSchemaDoc.error("teste", r.errors, schema)
        assertTrue(msg.contains("schema=") && msg.contains("exemplo={\"query\":\"<query>\""))
    }

    @Test fun modoLeveNaoQuebraFerramentasDoApp() {
        val r = coerce("""{"query":{"a":1},"tags":"a,b","limit":"x"}""", strict = false)
        assertTrue(r.errors.isEmpty())
        assertTrue(r.args["query"] is JsonObject)
        assertEquals("\"a,b\"", r.args["tags"].toString())
    }

    @Test fun validadorDoAppCorrigeTipo() {
        val tool = JsonObject(mapOf("function" to JsonObject(mapOf("parameters" to schema))))
        val r = ToolArgsValidator.validate("t", tool, """{"query":"x","limit":"3"}""")
        assertNull(r.error)
        assertEquals("3", o(r.argsJson)["limit"].toString())
        assertNotNull(ToolArgsValidator.validate("t", tool, """{"limit":3}""").error)
    }

    @Test fun webApiSchemaDoRegistro() {
        val api = WebApi(slug = "duck_image", name = "Imagem", urlTemplate = "", code = "", params = listOf(
            WebApiParam("prompt", "string", "descrição", required = true), WebApiParam("count", "int", "quantas"),
            WebApiParam("size", "string", "opções: small|medium|large")))
        val sc = WebApiSchema.schema(api)
        assertEquals("integer", ((ToolSchemaDoc.props(sc)["count"] as JsonObject)["type"] as JsonPrimitive).content)
        assertTrue(ToolSchemaDoc.compact(sc).contains("\"enum\":[\"small\",\"medium\",\"large\"]"))
        val (fixed, err) = WebApiSchema.check(api, o("""{"promt":"gato","count":"2","confirmed":"true"}"""))
        assertNull(err); assertEquals(setOf("prompt", "count", "confirmed"), fixed.keys)
        assertNotNull(WebApiSchema.check(api, o("""{"count":2}""")).second)
    }

    @Test fun conectorSchemaECache() {
        val props = o("""{"to":{"type":"SHORT_TEXT","required":true},"max":{"type":"NUMBER","required":false},
            "fmt":{"type":"STATIC_DROPDOWN","required":true,"defaultValue":"html","options":{"options":[{"label":"HTML","value":"html"},{"label":"Texto","value":"text"}]}},
            "nota":{"type":"MARKDOWN"}}""")
        val sc = ConnectorSchema.fromProps(props)
        assertEquals(listOf("to"), ToolSchemaDoc.required(sc))
        assertFalse("nota" in ToolSchemaDoc.props(sc))
        ConnectorSchema.put("@p/gmail", "send", sc)
        assertEquals(sc, ConnectorSchema.cached("@p/gmail", "send"))
        assertFalse(ConnectorSchema.alreadySeen("s", "@p/gmail", "send"))
        assertTrue(ConnectorSchema.alreadySeen("s", "@p/gmail", "send"))
        val (f, err) = ConnectorSchema.check("@p/gmail", "send", sc, o("""{"To":"a@b.c","max":"3","fmt":"TEXT"}"""))
        assertNull(err); assertEquals("\"text\"", f["fmt"].toString()); assertEquals("3", f["max"].toString())
        assertNotNull(ConnectorSchema.check("@p/gmail", "send", sc, o("""{"fmt":"pdf"}""")).second)
    }
}
