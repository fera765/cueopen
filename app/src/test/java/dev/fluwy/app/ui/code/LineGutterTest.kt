package dev.fluwy.app.ui.code

import org.junit.Assert.assertEquals
import org.junit.Test

class LineGutterTest {
    @Test fun `sem quebra numera cada linha logica`() {
        val t = "a\nbb\nccc"
        val (count, map) = LineGutter.wrapByColumns(t, 80)
        assertEquals(listOf("1", "2", "3"), LineGutter.labels(t, count, map))
    }

    @Test fun `linha quebrada mostra o numero so na primeira linha visual`() {
        val t = "0123456789\nab\n" + "x".repeat(25)
        val (count, map) = LineGutter.wrapByColumns(t, 10)
        // linha 1 = 1 visual (10 cols), linha 2 = 1, linha 3 = 3 visuais (25 chars / 10)
        assertEquals(5, count)
        assertEquals(listOf("1", "2", "3", "", ""), LineGutter.labels(t, count, map))
    }

    @Test fun `linhas vazias e final com quebra contam`() {
        val t = "a\n\n" + "y".repeat(12) + "\n"
        val (count, map) = LineGutter.wrapByColumns(t, 5)
        assertEquals(listOf("1", "2", "3", "", "", "4"), LineGutter.labels(t, count, map))
    }

    @Test fun `linha logica de um offset`() {
        val t = "ab\ncd\nef"
        assertEquals(1, LineGutter.logicalLineAt(t, 0))
        assertEquals(2, LineGutter.logicalLineAt(t, 3))
        assertEquals(3, LineGutter.logicalLineAt(t, t.length))
        assertEquals(listOf(0, 3, 6), LineGutter.logicalLineStarts(t).toList())
    }

    @Test fun `mapeamento fora do layout nao quebra`() {
        val labels = LineGutter.labels("a\nb", 1) { 0 }
        assertEquals(listOf("1", ""), labels)
    }
}
