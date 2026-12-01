package dev.fluwy.app.pages

/**
 * replace_section em página HTML: acha o título <h1>…<h6> cujo texto bate com [heading] e troca o conteúdo até o
 * próximo título de nível igual ou maior pelo markdown convertido em HTML. Puro, testável na JVM.
 */
object HtmlSection {
    private val H = Regex("<h([1-6])\\b[^>]*>(.*?)</h\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val TAGS = Regex("<[^>]+>")
    private val STYLE = Regex("\\s+style=\"[^\"]*\"")

    private fun text(s: String) = s.replace(TAGS, "").replace("&amp;", "&").replace(Regex("\\s+"), " ").trim().trimStart('#').trim()

    fun replace(html: String, heading: String, markdown: String): Result<String> {
        val want = text(heading).lowercase()
        if (want.isEmpty()) return Result.failure(IllegalArgumentException("heading vazio"))
        val all = H.findAll(html).toList()
        val hit = all.firstOrNull { text(it.groupValues[2]).lowercase() == want }
            ?: all.firstOrNull { text(it.groupValues[2]).lowercase().contains(want) }
            ?: return Result.failure(IllegalArgumentException("título \"$heading\" não encontrado no HTML. Títulos existentes: " +
                all.take(12).joinToString(" | ") { text(it.groupValues[2]) }.ifBlank { "(nenhum <h1>–<h6>)" } + ". Use replace_text{find,replace} copiando o trecho do page_read."))
        val level = hit.groupValues[1].toInt()
        val next = all.firstOrNull { it.range.first > hit.range.last && it.groupValues[1].toInt() <= level }
        val end = next?.range?.first ?: html.lastIndexOf("</body>", ignoreCase = true).takeIf { it > hit.range.last } ?: html.length
        val body = dev.fluwy.app.workflow.WfEmail.toHtml(markdown).replace(STYLE, "")
        return Result.success(html.substring(0, hit.range.last + 1) + "\n" + body + "\n" + html.substring(end))
    }
}
