package dev.fluwy.app.agent

/**
 * Ordem de fontes do agente geral (pura, testada na JVM): Web APIs do Hub → conectores → web/browser.
 * Monta as linhas de <fontes_sugeridas> e decide o nudge (aviso, nunca bloqueio) quando o agente vai à web com
 * uma API do Hub relevante ainda não tentada no turno.
 */
object SourceOrder {
    /** Fonte sugerida: nome, o que faz e como chamar. */
    data class Src(val name: String, val what: String, val how: String) {
        fun line() = "- $name: ${what.replace(Regex("\\s+"), " ").trim().take(160)} → $how"
    }

    val WEB_TOOLS = setOf("web_search", "web_fetch", "web_map", "web_crawl", "browser_navigate")

    /** Camada da ferramenta na ordem de fontes: 0 API Hub, 1 conectores, 2 demais, 3 web/browser. */
    fun tier(tool: String): Int = when {
        tool.startsWith("webapi_") -> 0
        tool.startsWith("conector") || tool.startsWith("uic_") || tool.startsWith("mcp_") || tool.contains("__") -> 1
        tool in WEB_TOOLS || tool.startsWith("browser_") || tool.startsWith("web_") -> 3
        else -> 2
    }

    /** Ordena por camada; dentro da camada, o ajuste aprendido ([boost], limitado) e depois a ordem original. */
    fun <T> sortTools(items: List<T>, name: (T) -> String, boost: (String) -> Double = { 0.0 }): List<T> =
        items.withIndex().sortedWith(compareBy<IndexedValue<T>> { tier(name(it.value)) }
            .thenByDescending { boost(name(it.value)).coerceIn(-1.0, 1.0) }.thenBy { it.index }).map { it.value }

    /** Conectores cujas palavras-chave aparecem no pedido (≥ 1 palavra de 4+ letras em comum), mais aderentes primeiro. */
    fun relevantConnectors(query: String, conns: List<Pair<Src, Set<String>>>, max: Int = 4): List<Src> {
        val words = ToolContextPlanner.norm(query).split(Regex("[^a-z0-9]+")).filter { it.length >= 4 }.toSet()
        if (words.isEmpty()) return emptyList()
        return conns.map { (s, kw) -> s to words.count { w -> kw.any { k -> k == w || (k.length >= 5 && w.length >= 5 && (k.startsWith(w.take(5)) || w.startsWith(k.take(5)))) } } }
            .filter { it.second >= 1 }.sortedByDescending { it.second }.take(max).map { it.first }
    }

    /** Estado do turno: APIs relevantes (não sensíveis), as já tentadas e se o aviso já saiu. [image] = pedido de imagem. */
    data class Turn(val key: Int, val relevant: List<String>, val tried: Set<String> = emptySet(), val nudged: Boolean = false, val image: Boolean = false)

    /** Novo pedido do usuário (chave diferente) zera o turno; mesmo pedido preserva tentativas e o aviso. */
    fun nextTurn(prev: Turn?, key: Int, relevant: List<String>, image: Boolean = false): Turn =
        if (prev != null && prev.key == key) prev.copy(relevant = relevant, image = image) else Turn(key, relevant, image = image)

    /** Ferramentas de "desenhar por código": com pedido de imagem, avisam se há gerador do Hub não tentado. */
    val CODE_TOOLS = setOf("file_write", "shell", "page_create")

    private const val L = "(?<!\\p{L})"; private const val R = "(?!\\p{L})"
    private val IMAGE_WORDS = Regex(L + "(imagem|imagens|ilustra\\p{L}*|desenh\\p{L}*|logo|logotipo|logomarca|thumbnail|thumb|miniatura|banner|capa|[ií]cone|figurinha|sticker|wallpaper|papel de parede|arte|image|images|illustration|drawing|picture|draw)" + R)
    private val FORMAT_WORDS = Regex(L + "(svg|canvas|html|css|c[óo]digo|code|ascii|mermaid|plantuml|graphviz|matplotlib|python|gr[áa]fico)" + R)
    private val READ_WORDS = Regex(L + "((desta|dessa|nesta|nessa|na|da) (imagem|foto)|leia|ler|analis\\p{L}*|descrev\\p{L}*|ocr|extrai\\p{L}*)" + R)

    /** Pedido de criar imagem sem formato definido (formato pedido ou leitura de imagem não contam). */
    fun imageIntent(text: String): Boolean {
        val t = text.lowercase()
        return IMAGE_WORDS.containsMatchIn(t) && !FORMAT_WORDS.containsMatchIn(t) && !READ_WORDS.containsMatchIn(t)
    }

    private val GENERATOR = Regex("image|imagem|img|ilustra|draw|desenh|dall|flux|diffusion|midjourney|pollinations|picture|logo")

    /** API/conector que gera imagem (slug, nome ou descrição). */
    fun isImageGenerator(slug: String, name: String, description: String): Boolean =
        GENERATOR.containsMatchIn("$slug $name $description".lowercase())

    fun recordCall(t: Turn, tool: String, api: String?): Turn = if (tool == "webapi_call" && !api.isNullOrBlank()) t.copy(tried = t.tried + api.trim()) else t

    /** APIs a sugerir no aviso (null = sem aviso): ferramenta web, API relevante não tentada e aviso ainda não dado no turno. */
    fun nudge(t: Turn, tool: String): List<String>? {
        if (t.nudged || (tool !in WEB_TOOLS && !(t.image && tool in CODE_TOOLS))) return null
        val untried = t.relevant.filter { it !in t.tried }
        return untried.takeIf { it.isNotEmpty() }
    }
}
