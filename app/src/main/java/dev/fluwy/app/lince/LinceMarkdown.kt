package dev.fluwy.app.lince

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Lince: HTML → Markdown limpo (JVM-testável). Mantém títulos, listas, links absolutos, tabelas, código e citações;
 * remove menus, rodapés, scripts e banners. É o formato que o agente lê (bem mais barato que um snapshot).
 */
object LinceMarkdown {
    data class Page(val title: String, val url: String, val description: String, val markdown: String)

    private const val JUNK = "script,style,noscript,svg,canvas,iframe,template,form,nav,footer,header,aside,button,select,input,textarea," +
        "[aria-hidden=true],[hidden],[role=navigation],[role=banner],[role=contentinfo],[role=dialog]," +
        ".cookie,.cookies,#cookie-banner,.cookie-banner,.newsletter,.advertisement,.ads,.ad-slot,.share,.social"

    fun convert(html: String, url: String, onlyMain: Boolean = true): Page {
        val doc = Jsoup.parse(html, url)
        val title = doc.title().trim().ifBlank { doc.selectFirst("h1")?.text().orEmpty() }
        val description = doc.selectFirst("meta[name=description],meta[property=og:description]")?.attr("content")?.trim().orEmpty()
        doc.select(JUNK).remove()
        val root = if (onlyMain) pickRoot(doc) else (doc.body() ?: doc)
        val sb = StringBuilder()
        block(root, sb)
        return Page(title, url, description, tidy(sb.toString()))
    }

    /** Raiz do conteúdo: <article>/<main> ou o bloco com mais texto em parágrafos. */
    internal fun pickRoot(doc: Document): Element {
        val main: Element? = doc.selectFirst("article, main, [role=main]")
        if (main != null && main.text().length > 200) return main
        val body: Element = doc.body() ?: return doc
        var best: Element? = null
        var bestScore = -1
        for (el: Element in body.select("div, section")) {
            val score = el.select("> p, > div > p").sumOf { p: Element -> p.text().length }
            if (score > bestScore) { bestScore = score; best = el }
        }
        val chosen: Element = best ?: return body
        val mainText = chosen.select("p").sumOf { p: Element -> p.text().length }
        return if (mainText > body.text().length * 0.4) chosen else body
    }

    private fun block(el: Element, sb: StringBuilder) {
        for (n in el.childNodes()) node(n, sb)
    }

    private fun node(n: Node, sb: StringBuilder) {
        if (n is TextNode) { sb.append(n.text().replace(Regex("\\s+"), " ")); return }
        val e = n as? Element ?: return
        when (e.tagName()) {
            "h1", "h2", "h3", "h4", "h5", "h6" -> {
                val lvl = e.tagName()[1].digitToInt()
                inline(e).takeIf { it.isNotBlank() }?.let { sb.append("\n\n").append("#".repeat(lvl)).append(' ').append(it).append("\n\n") }
            }
            "p" -> inline(e).takeIf { it.isNotBlank() }?.let { sb.append("\n\n").append(it).append("\n\n") }
            "br" -> sb.append("  \n")
            "hr" -> sb.append("\n\n---\n\n")
            "ul", "ol" -> { sb.append("\n\n"); list(e, sb, 0); sb.append('\n') }
            "pre" -> sb.append("\n\n```\n").append(e.wholeText().trimEnd()).append("\n```\n\n")
            "blockquote" -> inline(e).takeIf { it.isNotBlank() }?.let { sb.append("\n\n> ").append(it).append("\n\n") }
            "table" -> sb.append("\n\n").append(table(e)).append("\n\n")
            "img" -> image(e)?.let { sb.append(it) }
            "a" -> sb.append(link(e))
            "strong", "b" -> inline(e).takeIf { it.isNotBlank() }?.let { sb.append("**").append(it).append("**") }
            "em", "i" -> inline(e).takeIf { it.isNotBlank() }?.let { sb.append('*').append(it).append('*') }
            "code" -> sb.append('`').append(e.text()).append('`')
            "dt" -> sb.append("\n\n**").append(inline(e)).append("**\n")
            "dd" -> sb.append(": ").append(inline(e)).append('\n')
            "div", "section", "article", "main", "figure", "figcaption", "span", "dl", "details", "summary", "label", "small", "time" -> {
                val isBlock = e.tagName() !in setOf("span", "small", "time", "label")
                if (isBlock) sb.append('\n')
                block(e, sb)
                if (isBlock) sb.append('\n')
            }
            else -> block(e, sb)
        }
    }

    /** Texto em linha (com links, negrito e código), sem quebras. */
    internal fun inline(e: Element): String {
        val sb = StringBuilder()
        for (n in e.childNodes()) when {
            n is TextNode -> sb.append(n.text())
            n is Element && n.tagName() == "a" -> sb.append(link(n))
            n is Element && n.tagName() in setOf("strong", "b") -> inline(n).takeIf { it.isNotBlank() }?.let { sb.append("**").append(it.trim()).append("**") }
            n is Element && n.tagName() == "code" -> sb.append('`').append(n.text()).append('`')
            n is Element && n.tagName() == "img" -> image(n)?.let { sb.append(it) }
            n is Element && n.tagName() == "br" -> sb.append(' ')
            n is Element -> sb.append(inline(n))
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun link(a: Element): String {
        val text = inline(a).ifBlank { a.attr("title") }.trim()
        val href = a.absUrl("href").ifBlank { a.attr("href") }
        if (text.isBlank()) return ""
        if (href.isBlank() || href.startsWith("javascript:") || href.startsWith("#")) return text
        return "[$text]($href)"
    }

    private fun image(img: Element): String? {
        val src = img.absUrl("src").ifBlank { img.absUrl("data-src") }.takeIf { it.startsWith("http") } ?: return null
        val alt = img.attr("alt").trim()
        if (alt.isBlank()) return null // ícones/decoração: sem alt não ajudam o agente
        return "![$alt]($src)"
    }

    private fun list(e: Element, sb: StringBuilder, depth: Int) {
        var i = 1
        for (li in e.children().filter { it.tagName() == "li" }) {
            val nested = li.children().filter { it.tagName() == "ul" || it.tagName() == "ol" }
            nested.forEach { it.remove() }
            val text = inline(li)
            if (text.isNotBlank()) sb.append("  ".repeat(depth)).append(if (e.tagName() == "ol") "${i++}. " else "- ").append(text).append('\n')
            nested.forEach { list(it, sb, depth + 1) }
        }
    }

    internal fun table(t: Element): String {
        val rows = t.select("tr").map { tr -> tr.select("th,td").map { inline(it).replace("|", "\\|") } }.filter { r -> r.any { it.isNotBlank() } }
        if (rows.isEmpty()) return ""
        val cols = rows.maxOf { it.size }
        fun line(r: List<String>) = "| " + (0 until cols).joinToString(" | ") { r.getOrElse(it) { "" } } + " |"
        return buildString {
            append(line(rows[0])).append('\n')
            append("|").append(" --- |".repeat(cols)).append('\n')
            rows.drop(1).forEach { append(line(it)).append('\n') }
        }.trimEnd()
    }

    /** Linhas em branco repetidas e espaços sobrando. */
    internal fun tidy(s: String): String = s.lines().joinToString("\n") { it.trimEnd() }
        .replace(Regex("\n{3,}"), "\n\n").trim()
}
