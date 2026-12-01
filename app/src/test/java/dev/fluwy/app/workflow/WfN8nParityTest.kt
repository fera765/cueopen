package dev.fluwy.app.workflow

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WfN8nParityTest {
    private val registry: Map<String, WfNodeExec> = listOf(
        WfItemNode("trigger_manual") { NodeResult("""{"list":[{"id":1,"s":"pago"},{"id":2,"s":"aberto"},{"id":3,"s":"x"}]}""") },
        WfSplitNode(), WfItemNode("set", fn = ::nodeSet), WfSwitchNode(), WfMergeNode(), WfBatchesNode(), WfCodeNode(), WfAggregateNode(),
        WfWaitNode(sleep = {}),
    ).associateBy { it.type }

    private fun n(id: String, type: String, vararg cfg: Pair<String, String>, x: Float = 0f) = WfNode(id = id, type = type, label = id, x = x, config = mapOf(*cfg))
    private fun e(a: String, b: String, port: String = "main") = WfEdge(from = a, to = b, port = port)
    private fun exec(w: Workflow) = runBlocking { WfExecutor(w, WfRun(id = "r", workflowId = w.id, trigger = "manual"), { registry[it] }, sleep = {}).run("t") }
    private fun f(i: WfItem, k: String) = i.json[k]?.jsonPrimitive?.content
    private val base = listOf(n("t", "trigger_manual"), n("sp", "split_out", "field" to "{{ \$json.list }}", x = 1f))

    @Test fun switchPorRegraEFallback() {
        val w = Workflow(nodes = base + listOf(n("sw", "switch", "value" to "{{ \$json.s }}", "rule0" to "pago", "rule1" to "aberto", x = 2f),
            n("a", "set", "values" to "r = 0", x = 3f), n("b", "set", "values" to "r = 1", x = 3f), n("c", "set", "values" to "r = fb", x = 3f)),
            edges = listOf(e("t", "sp"), e("sp", "sw"), e("sw", "a", "0"), e("sw", "b", "1"), e("sw", "c", "fallback")))
        val r = exec(w)
        assertTrue(r.error, r.ok)
        assertEquals(1, r.outputs["a"]!!.size); assertEquals(1, r.outputs["b"]!!.size); assertEquals("fb", f(r.outputs["c"]!![0], "r"))
    }

    @Test fun mergeModos() {
        val a = listOf(WfItem(JsonObject(mapOf("id" to JsonPrimitive(1), "n" to JsonPrimitive("a")))), WfItem(JsonObject(mapOf("id" to JsonPrimitive(2)))))
        val b = listOf(WfItem(JsonObject(mapOf("id" to JsonPrimitive(2), "preco" to JsonPrimitive(9)))))
        assertEquals(3, WfMerge.merge("append", a, b).size)
        assertEquals("a", f(WfMerge.merge("combine_index", a, b)[0], "n")); assertEquals("9", f(WfMerge.merge("combine_index", a, b)[0], "preco"))
        val byKey = WfMerge.merge("combine_key", a, b, key = "id")
        assertEquals(1, byKey.size); assertEquals("9", f(byKey[0], "preco"))
        assertEquals(a, WfMerge.merge("input1", a, b))
        // No executor: entradas separadas por origem.
        val w = Workflow(nodes = base + listOf(n("x", "set", "values" to "id = {{ \$json.id }}\nlado = x", x = 2f), n("y", "set", "values" to "id = {{ \$json.id }}\nok = sim", x = 2f),
            n("m", "merge", "mode" to "combine_index", x = 3f)), edges = listOf(e("t", "sp"), e("sp", "x"), e("sp", "y"), e("x", "m"), e("y", "m")))
        val r = exec(w)
        assertTrue(r.error, r.ok)
        assertEquals(3, r.outputs["m"]!!.size); assertEquals("sim", f(r.outputs["m"]!![0], "ok")); assertEquals("x", f(r.outputs["m"]!![0], "lado"))
    }

    @Test fun loopEmLotesECodeEItems() {
        val w = Workflow(nodes = base + listOf(n("lb", "split_batches", "size" to "2", x = 2f),
            n("c", "code", "code" to """{"lote": "{{ ${'$'}json.batch }}", "qtd": "{{ ${'$'}json.count }}", "todos": "{{ ${'$'}items('sp').length }}"}""", x = 3f),
            n("fim", "aggregate", x = 3f)),
            edges = listOf(e("t", "sp"), e("sp", "lb"), e("lb", "c", "loop"), e("lb", "fim", "done")))
        val r = exec(w)
        assertTrue(r.error, r.ok)
        assertEquals(listOf("1", "2"), r.outputs["c"]!!.map { f(it, "lote") })
        assertEquals(listOf("2", "1"), r.outputs["c"]!!.map { f(it, "qtd") })
        assertEquals("3", f(r.outputs["c"]!![0], "todos"))
        assertEquals("3", f(r.outputs["fim"]!![0], "count"))
    }

    @Test fun codeTodosDevolveListaEBinary() {
        val ctx = WfExprCtx(item = WfItem(JsonObject(mapOf("l" to kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(1), JsonPrimitive(2))))),
            binary = JsonObject(mapOf("data" to JsonObject(mapOf("fileName" to JsonPrimitive("a.pdf")))))))
        assertEquals(2, WfCode.toItems(WfCode.eval("{{ \$json.l }}", ctx).getOrThrow()).size)
        assertEquals("a.pdf", WfExpr.render("{{ \$binary.data.fileName }}", ctx))
        assertTrue(WfCode.eval("não é json", ctx).isFailure)
        val pinned = WfItems.parsePinned("""[{"json":{"a":1},"binary":{"f":{"fileName":"x"}}}]""")!!
        assertEquals("x", (pinned[0].binary!!["f"] as JsonObject)["fileName"]!!.jsonPrimitive.content)
        assertTrue(WfItems.pinText(pinned).contains("binary"))
    }

    @Test fun waitCalculaEspera() {
        assertEquals(120_000L, WfWait.millis("time", "2", "minutes", "", 0))
        val now = java.util.Calendar.getInstance().apply { set(2026, 0, 1, 10, 0, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis
        assertEquals(30 * 60_000L, WfWait.millis("until", "", "", "10:30", now))
        assertEquals(null, WfWait.millis("time", "abc", "seconds", "", 0))
    }
}
