package dev.fluwy.app.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Núcleo mínimo, cobertura dos grupos, tools_search (BM25) e autocorreção de chamadas (ToolArgRepair). */
class ToolSearchAndRepairTest {
    /** Índice logo depois do ')' que fecha o '(' em [open] (ignora strings e templates). */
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

    private val sources: List<Pair<File, Regex>> =
        File("src/main/java/dev/fluwy/app/agent").listFiles()!!.filter { it.name.endsWith(".kt") }.sortedBy { it.name }
            .map { it to Regex("(?<![A-Za-z_.])tool\\(\\s*\"([a-z0-9_]+)\"") } +
            (File("src/main/java/dev/fluwy/app/evolution/AgentEvolveTool.kt") to Regex("llm\\.tool\\(\\s*\"([a-z0-9_]+)\""))

    /** Catálogo a partir do código: nome, descrição (texto da declaração com Prompts.render resolvido) e parâmetros. */
    private val catalog: JsonArray by lazy {
        val seen = LinkedHashMap<String, JsonObject>()
        for ((f, rx) in sources) {
            val t = f.readText()
            rx.findAll(t).forEach { m ->
                val start = t.indexOf('(', m.range.first)
                val call = t.substring(start, close(t, start))
                val desc = Regex("Prompts\\.render\\(\"([a-z0-9_.]+)\"").replace(call) { r ->
                    runCatching { dev.fluwy.app.prompts.Prompts.render(r.groupValues[1]) }.getOrDefault("")
                }
                val props = Regex("put\\(\"([A-Za-z0-9_]+)\"").findAll(call).map { it.groupValues[1] }.toSet()
                val name = m.groupValues[1]
                if (name !in seen) seen[name] = buildJsonObject {
                    put("type", "function")
                    put("function", buildJsonObject {
                        put("name", name); put("description", desc)
                        put("parameters", buildJsonObject {
                            put("type", "object")
                            put("properties", JsonObject(props.associateWith { buildJsonObject { put("type", "string") } }))
                        })
                    })
                }
            }
        }
        JsonArray(seen.values.toList())
    }
    private val declared by lazy { catalog.map { it.jsonObject["function"]!!.jsonObject["name"].toString().trim('"') }.toSet() }

    @Test fun nucleoMinimo() {
        val core = ToolContextPlanner.GROUPS.getValue("core")
        assertTrue("core tem ${core.size}", core.size <= 12)
        assertTrue(core.containsAll(listOf("shell", "file_read", "file_write", "file_edit", "web_search", "web_fetch", "ask_user", "finish",
            "skill_load", "update_plan", "tools_search", "tools_load")))
    }

    @Test fun todaFerramentaTemGrupoETodoNomeDeGrupoExiste() {
        val grouped = ToolContextPlanner.GROUPS.values.flatten().toSet()
        assertTrue("registro pequeno: ${declared.size}", declared.size > 100)
        assertEquals("ferramentas sem grupo", emptySet<String>(), declared - grouped)
        assertEquals("nomes em GROUPS que não existem", emptySet<String>(), grouped - declared)
    }

    @Test fun pedidosComunsPreCarregamGrupos() {
        fun groups(q: String) = ToolContextPlanner.plan(ToolContextPlanner.Input("ts-" + System.nanoTime(), q, emptySet(), false)).groups
        assertTrue("browser" in groups("navegue no site da receita e clique em consultar"))
        assertTrue("memory" in groups("lembra que meu nome é Ana"))
        assertTrue("connectors" in groups("use o conector para ler email"))
        assertTrue("plan" in ToolContextPlanner.plan(ToolContextPlanner.Input("ts-p", "ok", setOf("update_plan"), false)).groups)
        assertTrue("team" in ToolContextPlanner.modeGroups(section = true))
        assertTrue("ui" in ToolContextPlanner.modeGroups(voice = true))
    }

    private fun top(q: String, n: Int = 6) = ToolSearch.search(q, ToolSearch.docs(catalog, ToolContextPlanner::groupOf), n).map { it.name }

    @Test fun toolsSearchAchaAFerramentaCerta() {
        assertTrue(top("enviar arquivo whatsapp").toString(), "send_file" in top("enviar arquivo whatsapp"))
        assertTrue(top("clicar no botão da página").toString(), "browser_click" in top("clicar no botão da página", 3))
        assertTrue(top("agendar todo dia").toString(), "cron_add" in top("agendar todo dia"))
        assertTrue(top("qualquer coisa xyzzy").isEmpty())
    }

    @Test fun toolsSearchIncluiConectoresEMcp() {
        val extra = JsonArray(catalog + listOf(
            buildJsonObject { put("type", "function"); put("function", buildJsonObject { put("name", "uic_eduzz_vendas"); put("description", "Lista as vendas da Eduzz") }) },
            buildJsonObject { put("type", "function"); put("function", buildJsonObject { put("name", "mcp_github__create_issue"); put("description", "Create a GitHub issue") }) },
        ))
        val hits = ToolSearch.search("vendas eduzz", ToolSearch.docs(extra, { loadNameOf(it, setOf("eduzz")) }), 3)
        assertEquals("uic_eduzz_vendas", hits.first().name)
        assertEquals("connector:eduzz", hits.first().group)
        assertEquals("mcp:github", loadNameOf("mcp_github__create_issue", emptySet()))
    }

    private val schema = buildJsonObject {
        put("type", "function")
        put("function", buildJsonObject {
            put("name", "demo")
            put("parameters", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("limit", buildJsonObject { put("type", "integer") })
                    put("submit", buildJsonObject { put("type", "boolean") })
                    put("names", buildJsonObject { put("type", "array") })
                    put("options", buildJsonObject { put("type", "object") })
                    put("file_path", buildJsonObject { put("type", "string") })
                    put("descricao", buildJsonObject { put("type", "string") })
                })
                put("required", JsonArray(listOf(JsonPrimitive("file_path"))))
            })
        })
    }

    @Test fun repairConverteTipos() {
        val r = ToolArgRepair.repair("demo", schema, """{"limit":"5","submit":"true","names":"web_dev","options":"{\"a\":1}","file_path":"x"}""")
        val o = kotlinx.serialization.json.Json.parseToJsonElement(r.argsJson).jsonObject
        assertEquals("5", o["limit"].toString())
        assertEquals("true", o["submit"].toString())
        assertEquals("[\"web_dev\"]", o["names"].toString())
        assertEquals("{\"a\":1}", o["options"].toString())
    }

    @Test fun repairMapeiaAliases() {
        val r = ToolArgRepair.repair("demo", schema, """{"filePath":"a.txt","descrição":"oi","limt":2}""")
        val o = kotlinx.serialization.json.Json.parseToJsonElement(r.argsJson).jsonObject
        assertEquals(setOf("file_path", "descricao", "limit"), o.keys)
        // Conector: só tipos, nunca renomeia.
        val c = ToolArgRepair.repair("uic_x_y", schema, """{"filePath":"a","limit":"3"}""")
        val co = kotlinx.serialization.json.Json.parseToJsonElement(c.argsJson).jsonObject
        assertTrue("filePath" in co.keys); assertEquals("3", co["limit"].toString())
    }

    @Test fun nomeErradoOuOcultoSugereECarrega() {
        val exposed = setOf("shell", "file_read", "tools_search")
        val hidden = ToolArgRepair.unexposed("browser_click", exposed, catalog)
        assertNotNull(hidden); assertEquals("browser", hidden!!.loadGroup)
        assertTrue(hidden.message, hidden.message.contains("browser_click") && hidden.message.contains("\"arguments\""))
        val renamed = ToolArgRepair.unexposed("browserClick", exposed, catalog)
        assertEquals("browser", renamed!!.loadGroup)
        assertTrue(renamed.message, renamed.message.contains("browser_click"))
        val typo = ToolArgRepair.unexposed("file_raed", exposed, catalog)
        assertNull(typo!!.loadGroup)
        assertTrue(typo.message, typo.message.contains("file_read"))
    }
}
