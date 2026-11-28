package dev.fluwy.app.ui.code

import org.junit.Assert.assertEquals
import org.junit.Test

class IncrementalHighlightTest {
    private val lang = SyntaxHighlighter.Lang.PYTHON

    @Test fun `reaproveita trechos antes e depois da edicao`() {
        val old = "def a():\n    return 1\n# fim\n"
        val new = "def a():\n    x = 2\n    return 1\n# fim\n"
        val reused = IncrementalHighlight.reuse(old, SyntaxHighlighter.tokenize(old, lang), new)
        val fresh = SyntaxHighlighter.tokenize(new, lang)
        // Tudo o que foi reaproveitado coincide com a tokenização completa do texto novo.
        assertEquals(reused.toSet() - fresh.toSet(), emptySet<SyntaxHighlighter.Token>())
        assertEquals(reused.map { new.substring(it.start, it.end) }.filter { it == "def" || it == "return" || it == "# fim" }.size, 3)
    }

    @Test fun `mesmo texto devolve os mesmos trechos`() {
        val t = SyntaxHighlighter.tokenize("x = 1", lang)
        assertEquals(t, IncrementalHighlight.reuse("x = 1", t, "x = 1"))
    }

    @Test fun `debounce cresce com o tamanho`() {
        assertEquals(0L, IncrementalHighlight.debounceMs(100))
        assertEquals(400L, IncrementalHighlight.debounceMs(500_000))
    }
}
