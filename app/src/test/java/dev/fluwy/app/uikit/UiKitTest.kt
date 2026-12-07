package dev.fluwy.app.uikit

import dev.fluwy.app.pages.FluwyPage
import dev.fluwy.app.pages.PageOps
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiKitTest {
    private fun parse(s: String, now: Long = 1_000L) = UiKit.parse(Json.parseToJsonElement(s), now)

    @Test fun parsesAllCanonicalTypes() {
        val p = parse("""[
          {"type":"heading","text":"Relatório"},{"type":"text","text":"**ok**"},{"type":"divider"},
          {"type":"progress","label":"Upload","value":0.5},{"type":"steps","items":[{"label":"A","state":"done"},"B"]},
          {"type":"checklist","items":["x","y"]},{"type":"stat","label":"Vendas","value":"R$ 10","delta":"-3%"},
          {"type":"stats_grid","items":[{"label":"a","value":"1"}]},{"type":"table","columns":["a"],"rows":[["1","2"]]},
          {"type":"key_value","items":{"k":"v"}},{"type":"callout","tone":"warn","text":"cuidado"},{"type":"quote","text":"q"},
          {"type":"code","code":"val x = 1"},{"type":"diff","text":"--- a\n+++ b\n-old\n+new"},
          {"type":"chart_bar","labels":["a","b"],"values":[1,"2,5"]},{"type":"chart_line","series":[{"name":"s","values":[1,2]}]},
          {"type":"chart_pie","values":[{"label":"x","value":3}]},{"type":"donut","values":[1,-2]},{"type":"rating","value":"4.5"},
          {"type":"tags","items":["a","a","b"]},{"type":"image_gallery","images":["https://x/y.png","../etc"]},
          {"type":"link_preview","url":"https://ex.com/a"},{"type":"file_card","path":"out/r.pdf"},{"type":"map_point","lat":-23.5,"lng":-46.6},
          {"type":"countdown","seconds":60},{"type":"poll","question":"Q?","options":["a","b"]},
          {"type":"comparison","columns":[{"name":"A","items":["1"]},{"name":"B","highlight":true}]},
          {"type":"accordion","sections":[{"title":"t","text":"x"}]},{"type":"buttons","items":[{"label":"Sim"},{"label":"Site","url":"https://a.b"}]},
          {"type":"page_index"}]""")
        assertEquals(p.warnings.toString(), 30, p.blocks.size)
        assertEquals(50.0, (p.blocks[3] as UiBlock.Progress).percent, 0.01)
        assertEquals("down", (p.blocks[6] as UiBlock.Stat).trend)
        assertEquals("warning", (p.blocks[10] as UiBlock.Callout).tone)
        assertEquals(listOf('-', '+'), (p.blocks[13] as UiBlock.Diff).lines.map { it.kind })
        assertEquals(2.5, (p.blocks[14] as UiBlock.Chart).series[0].values[1], 0.0)
        assertEquals(listOf(1.0, 0.0), (p.blocks[17] as UiBlock.Chart).series[0].values)
        assertEquals(2, (p.blocks[19] as UiBlock.Tags).items.size)
        assertEquals(1, (p.blocks[20] as UiBlock.Gallery).images.size)
        assertEquals(61_000L, (p.blocks[24] as UiBlock.Countdown).targetMs)
        assertEquals("Sim", (p.blocks[28] as UiBlock.Buttons).items[0].send)
        assertEquals(p.blocks.map { it.id }.toSet().size, 30)
    }

    @Test fun tolerantNeverThrows() {
        val p = parse("""[1, null, {"type":"nope"}, {"type":"table"}, {"type":"poll","question":"q","options":["a"]}, {"type":"map_point","lat":999}, {}, "texto solto"]""")
        assertEquals(1, p.blocks.size) // só o texto solto
        assertTrue(p.warnings.any { it.contains("nope") })
        assertTrue(UiKit.parseJson("{quebrado").blocks.isEmpty())
        assertTrue(UiKit.parseJson("").blocks.isEmpty())
    }

    @Test fun capsSizesAndDedupesIds() {
        val many = (1..60).joinToString(",") { """{"type":"text","id":"a","text":"t$it"}""" }
        val p = parse("[$many]")
        assertEquals(UiKit.MAX_BLOCKS, p.blocks.size)
        assertEquals(UiKit.MAX_BLOCKS, p.blocks.map { it.id }.toSet().size)
        val long = parse("""[{"type":"heading","text":"${"x".repeat(500)}"}]""")
        assertTrue((long.blocks[0] as UiBlock.Heading).text.length <= 200)
    }

    @Test fun savedJsonRoundTripsAndExportsText() {
        val p = parse("""{"blocks":[{"type":"kpi","label":"Receita","value":"10","delta":"+5%"},{"type":"timer","target":"2030-01-01T00:00:00Z"}]}""")
        val again = UiKit.parseJson(p.json)
        assertEquals(p.blocks.map { it.id }, again.blocks.map { it.id })
        val text = UiKit.toText(again.blocks)
        assertTrue(text, text.contains("Receita: 10 (▲+5%)"))
    }

    private fun op(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject

    @Test fun partialPageBlockOps() {
        var json = UiBlockOps.apply("", "set_blocks", op("""{"blocks":[{"type":"heading","id":"h","text":"T"},{"type":"progress","id":"p","value":10}]}""")).getOrThrow()
        json = UiBlockOps.apply(json, "add_block", op("""{"after":"h","block":{"type":"text","id":"t","text":"oi"}}""")).getOrThrow()
        assertEquals(listOf("h", "t", "p"), UiKit.parseJson(json).blocks.map { it.id })
        json = UiBlockOps.apply(json, "update_block", op("""{"id":"p","set":{"value":80}}""")).getOrThrow()
        assertEquals(80.0, (UiKit.parseJson(json).blocks[2] as UiBlock.Progress).percent, 0.0)
        json = UiBlockOps.apply(json, "replace_block", op("""{"id":"t","block":{"type":"callout","text":"novo"}}""")).getOrThrow()
        assertTrue(UiKit.parseJson(json).blocks[1] is UiBlock.Callout)
        assertEquals("t", UiKit.parseJson(json).blocks[1].id)
        json = UiBlockOps.apply(json, "move_block", op("""{"id":"p","index":0}""")).getOrThrow()
        json = UiBlockOps.apply(json, "remove_block", op("""{"id":"h"}""")).getOrThrow()
        assertEquals(listOf("p", "t"), UiKit.parseJson(json).blocks.map { it.id })

        val missing = UiBlockOps.apply(json, "remove_block", op("""{"id":"zz"}"""))
        assertTrue(missing.exceptionOrNull()!!.message!!.contains("ids: p, t"))
        val dup = UiBlockOps.apply(json, "add_block", op("""{"block":{"type":"text","id":"p","text":"x"}}"""))
        assertTrue(dup.exceptionOrNull()!!.message!!.contains("já existe"))
        val bad = UiBlockOps.apply(json, "add_block", op("""{"block":{"type":"poll"}}"""))
        assertNotNull(bad.exceptionOrNull())
    }

    @Test fun pageOpsAreAtomicWithBlocks() {
        val page = FluwyPage(id = "pg", spaceId = "s", title = "P")
        val ok = PageOps.apply(page, listOf(op("""{"op":"add_block","block":{"type":"text","id":"a","text":"x"}}""")), "ag").getOrThrow()
        assertTrue(PageOps.render(ok).contains("[a] text"))
        val fail = PageOps.apply(ok, Json.parseToJsonElement("""[{"op":"remove_block","id":"a"},{"op":"remove_block","id":"a"}]""").jsonArray.map { it.jsonObject }, "ag")
        assertTrue(fail.exceptionOrNull()!!.message!!.contains("operação 2 (remove_block)"))
    }
}
