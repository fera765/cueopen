package dev.fluwy.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartDataTest {
    @Test fun formatsValuesPtBr() {
        assertEquals("1.234,5", ValueFormat.format(1234.5))
        assertEquals("12,5%", ValueFormat.format(12.5, "%"))
        assertEquals("R$ 10", ValueFormat.format(10.0, "R$"))
        assertEquals("120 ms", ValueFormat.format(120.0, "ms"))
        assertEquals("-3", ValueFormat.format(-3.0))
        assertEquals("12,4 mil", ValueFormat.compact(12_400.0))
        assertEquals("1,3 mi", ValueFormat.compact(1_250_000.0))
        assertEquals("42%", ValueFormat.compact(42.0, "%"))
        assertEquals("Estados Un…", ValueFormat.ellipsize("Estados Unidos", 11))
    }

    @Test fun parsesDataObjectsWithLabelsAndUnit() {
        val w = FluwyUi.parse("""{"type":"chart","title":"Origem geográfica (top 5)","unit":"%","data":[{"label":"Brasil","value":60},{"label":"EUA","value":25},{"name":"Portugal","value":15}]}""", true) as FluwyWidget.Chart
        assertEquals(listOf("Brasil", "EUA", "Portugal"), w.labels)
        assertEquals(listOf(60.0, 25.0, 15.0), w.series[0].values)
        assertEquals("%", w.unit); assertEquals("", w.error)
        assertTrue(ChartValidation.describe(w).contains("Brasil: 60%"))
    }

    @Test fun missingLabelsGetCategoryNames() {
        val w = FluwyUi.parse("""{"type":"chart","series":[{"name":"A","values":[1,2]}]}""", true) as FluwyWidget.Chart
        assertEquals(listOf("Item 1", "Item 2"), w.labels)
    }

    @Test fun rejectsInconsistentData() {
        val w = FluwyUi.parse("""{"type":"chart","labels":["a","b","c"],"series":[{"name":"A","values":[1,2]}]}""", true) as FluwyWidget.Chart
        assertTrue(w.error.contains("labels tem 3"))
        val w2 = FluwyUi.parse("""{"type":"chart","labels":["a","b"],"series":[{"name":"A","values":[1,2]},{"name":"B","values":[1]}]}""", true) as FluwyWidget.Chart
        assertTrue(w2.error.contains("quantidades diferentes"))
        val w3 = FluwyUi.parse("""{"type":"chart","style":"pie","labels":["a","b"],"values":[1,-2]}""", true) as FluwyWidget.Chart
        assertTrue(w3.error.contains("negativos"))
        val probs = FluwyUi.problems("ok\n```fluwyui\n{\"type\":\"chart\",\"labels\":[\"a\"],\"values\":[1,2]}\n```\n")
        assertEquals(1, probs.size)
        assertTrue(FluwyUi.problems("```fluwyui\n{\"type\":\"chart\",\"labels\":[\"a\"],\"values\":[1]}\n```").isEmpty())
    }

    @Test fun styleAliasesAndTableNormalization() {
        assertEquals("pie", (FluwyUi.parse("""{"type":"chart","style":"donut","labels":["a"],"values":[1]}""", true) as FluwyWidget.Chart).style)
        val t = FluwyUi.parse("""{"type":"table","columns":["A"],"rows":[["1","2"],["3"]]}""", true) as FluwyWidget.Table
        assertEquals(listOf("A", "Coluna 2"), t.columns)
        assertEquals(listOf("3", "—"), t.rows[1])
        val s = FluwyUi.parse("""{"type":"stats","items":[{"label":"Taxa","value":12.5,"unit":"%","delta":"+2%"}]}""", true) as FluwyWidget.Stats
        assertEquals("12,5%", s.items[0].value); assertEquals("+2%", s.items[0].delta)
    }
}
