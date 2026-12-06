package dev.fluwy.app.workflow

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Formato do texto conforme o destino, aplicado ao ENVIAR (puro, testável na JVM):
 *  - e-mail → HTML estilizado e responsivo ([WfEmail.prepare], que também marca body_type=html);
 *  - WhatsApp → *negrito*, _itálico_, listas com •, sem títulos Markdown nem HTML;
 *  - blog/página → artigo em Markdown ou HTML.
 * Conteúdo que já é HTML não é reescrito para e-mail/artigo HTML.
 */
object WfOutputFormat {
    enum class Target { EMAIL, WHATSAPP, ARTICLE, OTHER }

    private val BLOG = Regex("wordpress|blogger|medium|ghost|webflow|notion|wix|tumblr|hashnode|devto|dev-to", RegexOption.IGNORE_CASE)
    private val WRITE = Regex("send|create|post|publish|update|reply|message", RegexOption.IGNORE_CASE)

    fun targetOf(config: Map<String, String>): Target {
        val c = config["conector"].orEmpty(); val a = config["acao"].orEmpty()
        return when {
            WfQuality.isEmailSend(WfNode(type = "connector", config = config)) -> Target.EMAIL
            !WRITE.containsMatchIn(a) -> Target.OTHER
            c.contains("whatsapp", true) || a.contains("whatsapp", true) -> Target.WHATSAPP
            BLOG.containsMatchIn(c) -> Target.ARTICLE
            else -> Target.OTHER
        }
    }

    private val TEXT_KEYS = listOf("text", "message", "body", "content", "caption", "mensagem", "corpo")

    /** Ajusta os campos de um nó conector (não-e-mail; o e-mail passa por [WfEmail.prepare]). */
    fun forConnector(config: Map<String, String>, campos: JsonObject, keys: Set<String> = emptySet()): JsonObject = when (targetOf(config)) {
        Target.EMAIL -> WfEmail.prepare(campos, keys)
        Target.WHATSAPP -> map(campos) { whatsapp(it) }
        Target.ARTICLE -> map(campos) { article(it, html = true) }
        Target.OTHER -> campos
    }

    private fun map(campos: JsonObject, f: (String) -> String): JsonObject =
        JsonObject(campos.mapValues { (k, v) -> if (k in TEXT_KEYS && v is JsonPrimitive && v.isString && v.content.isNotBlank()) JsonPrimitive(f(v.content)) else v })

    private fun htmlToText(s: String): String = s
        .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), "")
        .replace(Regex("(?i)<(strong|b)>(.*?)</(strong|b)>"), "**$2**")
        .replace(Regex("(?i)<(em|i)>(.*?)</(em|i)>"), "*$2*")
        .replace(Regex("(?i)<li[^>]*>"), "\n- ")
        .replace(Regex("(?i)<h[1-6][^>]*>"), "\n# ")
        .replace(Regex("(?i)<a [^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>"), "[$2]($1)")
        .replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</tr>|</h[1-6]>|</li>"), "\n")
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace(Regex("\n{3,}"), "\n\n").trim()

    /** Markdown/HTML → texto de WhatsApp. */
    fun whatsapp(src: String): String {
        val md = if (WfEmail.looksHtml(src)) htmlToText(src) else src
        val out = md.replace("\r\n", "\n").lines().mapNotNull { l0 ->
            var l = l0.trimEnd()
            val t = l.trim()
            if (Regex("^(-{3,}|\\*{3,}|_{3,})$").matches(t)) return@mapNotNull ""
            if (t.startsWith("```")) return@mapNotNull null
            if (Regex("^\\|?\\s*:?-{2,}").containsMatchIn(t) && t.contains("-") && t.replace(Regex("[|:\\-\\s]"), "").isEmpty()) return@mapNotNull null
            val heading = Regex("^#{1,6}\\s+(.*)$").find(t)?.groupValues?.get(1)
            if (heading != null) l = heading
            Regex("^(\\s*)[-*+]\\s+(.*)$").find(l)?.let { l = it.groupValues[1] + "• " + it.groupValues[2] }
            if (t.startsWith("|")) l = t.trim('|').split("|").joinToString(" · ") { it.trim() }
            if (t.startsWith(">")) l = "> " + t.removePrefix(">").trim()
            l = Regex("!\\[[^\\]]*\\]\\(([^)\\s]+)\\)").replace(l) { it.groupValues[1] }
            l = Regex("\\[([^\\]]+)\\]\\(([^)\\s]+)\\)").replace(l) { if (it.groupValues[1] == it.groupValues[2]) it.groupValues[2] else "${it.groupValues[1]}: ${it.groupValues[2]}" }
            // Itálico Markdown (*x*) → _x_ antes do negrito, para não confundir com o *negrito* do WhatsApp.
            l = Regex("(?<![*\\w])\\*([^*\\s][^*]*?)\\*(?![*\\w])").replace(l) { "_${it.groupValues[1]}_" }
            l = Regex("\\*\\*([^*]+)\\*\\*|__([^_]+)__").replace(l) { "*${it.groupValues[1].ifEmpty { it.groupValues[2] }}*" }
            l = Regex("~~([^~]+)~~").replace(l) { "~${it.groupValues[1]}~" }
            if (heading != null) "*" + l.replace("*", "").trim() + "*" else l
        }.joinToString("\n")
        return out.replace(Regex("\n{3,}"), "\n\n").trim()
    }

    /** Artigo de blog/página: HTML (Markdown convertido; HTML pronto fica como está) ou Markdown limpo. */
    fun article(src: String, html: Boolean): String = when {
        WfEmail.looksHtml(src) -> if (html) src else htmlToText(src)
        html -> WfEmail.toHtml(src)
        else -> src.replace("\r\n", "\n").trim()
    }
}
