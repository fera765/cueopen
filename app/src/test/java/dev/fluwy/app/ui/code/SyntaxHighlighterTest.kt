package dev.fluwy.app.ui.code

import dev.fluwy.app.ui.code.SyntaxHighlighter.Kind
import dev.fluwy.app.ui.code.SyntaxHighlighter.Lang
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyntaxHighlighterTest {
    private fun spans(text: String, lang: Lang) = SyntaxHighlighter.tokenize(text, lang).map { text.substring(it.start, it.end) to it.kind }

    @Test fun langByExtension() {
        assertEquals(Lang.MARKDOWN, SyntaxHighlighter.langFor("SKILL.md"))
        assertEquals(Lang.PYTHON, SyntaxHighlighter.langFor("scripts/a.py"))
        assertEquals(Lang.JS, SyntaxHighlighter.langFor("x.js"))
        assertEquals(Lang.SHELL, SyntaxHighlighter.langFor("run.sh"))
        assertEquals(Lang.JSON, SyntaxHighlighter.langFor("d.json"))
        assertEquals(Lang.YAML, SyntaxHighlighter.langFor("c.yaml"))
        assertEquals(Lang.PLAIN, SyntaxHighlighter.langFor("LICENSE"))
    }

    @Test fun python() {
        val s = spans("def f(x):\n    # nota\n    return \"oi\" + 42\n", Lang.PYTHON)
        assertTrue(("def" to Kind.KEYWORD) in s)
        assertTrue(("return" to Kind.KEYWORD) in s)
        assertTrue(("# nota" to Kind.COMMENT) in s)
        assertTrue(("\"oi\"" to Kind.STRING) in s)
        assertTrue(("42" to Kind.NUMBER) in s)
    }

    @Test fun javascript() {
        val s = spans("const a = `t`; // c\n/* b */ function g() { return null }", Lang.JS)
        assertTrue(("const" to Kind.KEYWORD) in s)
        assertTrue(("`t`" to Kind.STRING) in s)
        assertTrue(("// c" to Kind.COMMENT) in s)
        assertTrue(("/* b */" to Kind.COMMENT) in s)
        assertTrue(("null" to Kind.KEYWORD) in s)
    }

    @Test fun shell() {
        val s = spans("if [ -f \"\$F\" ]; then echo ok # fim\nfi", Lang.SHELL)
        assertTrue(("if" to Kind.KEYWORD) in s)
        assertTrue(("# fim" to Kind.COMMENT) in s)
        assertTrue(("fi" to Kind.KEYWORD) in s)
    }

    @Test fun json() {
        val s = spans("{\"nome\": \"x\", \"n\": -1.5, \"ok\": true}", Lang.JSON)
        assertTrue(("\"nome\"" to Kind.KEY) in s)
        assertTrue(("\"x\"" to Kind.STRING) in s)
        assertTrue(("-1.5" to Kind.NUMBER) in s)
        assertTrue(("true" to Kind.KEYWORD) in s)
    }

    @Test fun markdownWithFrontmatter() {
        val md = "---\nname: minha-skill\ndescription: \"faz x\"\n---\n# Título\nTexto com `code`.\n```\nbloco\n```\n"
        val s = spans(md, Lang.MARKDOWN)
        assertTrue(("name" to Kind.KEY) in s)
        assertTrue(("description" to Kind.KEY) in s)
        assertTrue(("\"faz x\"" to Kind.STRING) in s)
        assertTrue(("# Título" to Kind.HEADING) in s)
        assertTrue(("`code`" to Kind.CODE) in s)
        assertTrue(("bloco" to Kind.CODE) in s)
        assertTrue(s.count { it.second == Kind.PUNCT && it.first == "---" } == 2)
    }

    @Test fun tokensStayInBounds() {
        listOf("\"aberta", "/* sem fim", "'''x", "---\nname: a").forEach { t ->
            Lang.entries.forEach { l -> SyntaxHighlighter.tokenize(t, l).forEach { assertTrue(it.start in 0..t.length && it.end in it.start..t.length) } }
        }
    }
}
