package dev.fluwy.app.lince

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinceMarkdownTest {
    private val html = """
        <html><head><title>Loja X</title><meta name="description" content="Os melhores notebooks"></head><body>
        <header><nav><a href="/">Início</a><a href="/promo">Promo</a></nav></header>
        <main>
          <h1>Notebook Pro 14</h1>
          <p>Preço: <strong>R$ 4.999</strong>. Veja a <a href="/ficha?utm_source=x">ficha técnica</a>.</p>
          <ul><li>16 GB RAM<ul><li>DDR5</li></ul></li><li>SSD 512 GB</li></ul>
          <table><tr><th>Item</th><th>Valor</th></tr><tr><td>Peso</td><td>1,4 kg</td></tr></table>
          <pre>codigo   com   espaços</pre>
          <img src="/foto.jpg" alt="Foto do notebook"><img src="/icone.svg">
          <script>var x = 1</script>
        </main>
        <footer>© 2026 Loja X — política de cookies</footer>
        </body></html>
    """.trimIndent()

    @Test fun convertsMainContentToMarkdown() {
        val p = LinceMarkdown.convert(html, "https://loja.com/produto/1")
        assertEquals("Loja X", p.title)
        assertEquals("Os melhores notebooks", p.description)
        val md = p.markdown
        assertTrue(md, md.contains("# Notebook Pro 14"))
        assertTrue(md, md.contains("**R$ 4.999**"))
        assertTrue(md, md.contains("[ficha técnica](https://loja.com/ficha?utm_source=x)"))
        assertTrue(md, md.contains("- 16 GB RAM\n  - DDR5\n- SSD 512 GB"))
        assertTrue(md, md.contains("| Item | Valor |\n| --- | --- |\n| Peso | 1,4 kg |"))
        assertTrue(md, md.contains("```\ncodigo   com   espaços\n```"))
        assertTrue(md, md.contains("![Foto do notebook](https://loja.com/foto.jpg)"))
        assertFalse(md, md.contains("icone.svg"))
        assertFalse(md, md.contains("var x"))
        assertFalse(md, md.contains("política de cookies"))
        assertFalse(md, md.contains("Promo"))
        assertFalse(md, md.contains("\n\n\n"))
    }

    @Test fun fallsBackToBodyWithoutMain() {
        val p = LinceMarkdown.convert("<html><body><div><p>Texto solto da página.</p></div></body></html>", "https://a.com")
        assertTrue(p.markdown.contains("Texto solto da página."))
    }

    @Test fun orderedListsAndJsLinks() {
        val p = LinceMarkdown.convert("<body><ol><li>um</li><li>dois <a href='javascript:void(0)'>aqui</a></li></ol></body>", "https://a.com")
        assertTrue(p.markdown, p.markdown.contains("1. um\n2. dois aqui"))
    }
}
