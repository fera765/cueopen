package dev.fluwy.app.workflow

/** Troca documentos HTML inteiros dentro do prompt de um nó de IA pelo texto visível deles. */
object WfHtmlText {
    private val doc = Regex("(?is)(<!doctype html[^>]*>\\s*)?<html[\\s>].*?(</html>|$)")
    private const val MAX = 12_000

    fun replaceHtml(prompt: String): String {
        if (!prompt.contains("<html", ignoreCase = true)) return prompt
        return doc.replace(prompt) { m -> textOf(m.value).ifBlank { m.value.take(4_000) } }
    }

    fun textOf(html: String): String = runCatching {
        val d = org.jsoup.Jsoup.parse(html)
        d.select("script, style, noscript, svg, iframe, template").remove()
        val title = d.title().trim()
        val body = d.body()?.text().orEmpty().replace(Regex("\\s+"), " ").trim()
        (if (title.isNotBlank()) "$title\n\n" else "") + body.take(MAX)
    }.getOrDefault("")
}
