package dev.fluwy.app.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.ln

/**
 * Busca BM25 (Kotlin puro) sobre o catálogo de ferramentas: nome, descrição e nomes/descrições dos parâmetros.
 * Normalização pt-BR: minúsculas, sem acento, stem leve e alguns sinônimos pt→en para casar com nomes como send_file.
 */
object ToolSearch {
    data class Doc(val name: String, val description: String, val group: String?, val category: String?, val tokens: List<String>)
    data class Hit(val name: String, val description: String, val group: String?, val category: String?, val score: Double)

    private val STOP = setOf("qualquer", "coisa", "coisas", "algo", "isso", "aquilo", "favor", "preciso", "quero", "de", "da", "do", "das", "dos", "o", "a", "os", "as", "no", "na", "nos", "nas", "um", "uma", "uns", "umas",
        "para", "pra", "com", "e", "em", "que", "por", "ao", "aos", "se", "ou", "meu", "minha", "the", "to", "of", "and", "in", "on", "for", "is")
    private val SUFFIXES = listOf("amente", "mente", "coes", "cao", "soes", "sao", "oes", "ando", "endo", "indo", "ados", "adas", "idos", "idas",
        "ado", "ada", "ido", "ida", "ar", "er", "ir", "as", "es", "os", "is", "a", "e", "o", "s")
    /** Sinônimos (após stem) acrescentados ao texto: pedido em pt casa com nomes/descrições em en e vice-versa. */
    private val SYN = mapOf(
        "envi" to listOf("send"), "mand" to listOf("send", "envi"), "send" to listOf("envi"),
        "arquiv" to listOf("file"), "file" to listOf("arquiv"), "document" to listOf("file", "arquiv"),
        "clic" to listOf("click"), "click" to listOf("clic"), "toc" to listOf("tap", "click"), "bota" to listOf("button", "element"),
        "agend" to listOf("cron", "schedul"), "cron" to listOf("agend"), "schedul" to listOf("agend"), "lembret" to listOf("cron", "agend"),
        "pagin" to listOf("page", "browser"), "sit" to listOf("browser", "page"), "naveg" to listOf("browser"), "browser" to listOf("naveg"),
        "digit" to listOf("type"), "escrev" to listOf("write"), "le" to listOf("read"), "ler" to listOf("read"), "lei" to listOf("read"),
        "busc" to listOf("search"), "procur" to listOf("search"), "pesquis" to listOf("search"), "search" to listOf("busc"),
        "imag" to listOf("image"), "foto" to listOf("image"), "memori" to listOf("memory"), "lembr" to listOf("memory"),
        "notific" to listOf("notify"), "avis" to listOf("notify"), "pergunt" to listOf("ask"), "carteir" to listOf("wallet"),
        "contat" to listOf("contact"), "tela" to listOf("screen"), "ligu" to listOf("dial", "call"), "lig" to listOf("dial", "call"),
    )

    fun norm(s: String): String = ToolContextPlanner.norm(s)

    private fun stem(w: String): String {
        if (w.length <= 4) return w
        for (suf in SUFFIXES) if (w.endsWith(suf) && w.length - suf.length >= 3) return w.dropLast(suf.length)
        return w
    }

    /** Tokens normalizados (camelCase e snake_case viram palavras), com sinônimos. */
    fun tokens(s: String): List<String> {
        val spaced = s.replace(Regex("([a-z])([A-Z])"), "\$1 \$2")
        val base = norm(spaced).split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() && it !in STOP }.map(::stem)
        return base + base.flatMap { SYN[it].orEmpty() }
    }

    private fun str(o: JsonObject?, k: String) = (o?.get(k) as? JsonPrimitive)?.contentOrNull.orEmpty()

    /** Documentos a partir de esquemas no formato OpenAI ({type, function:{name, description, parameters}}). */
    fun docs(catalog: JsonArray, groupOf: (String) -> String?, categoryOf: (String) -> String? = { null }): List<Doc> = catalog.mapNotNull { t ->
        val f = (t as? JsonObject)?.get("function") as? JsonObject ?: return@mapNotNull null
        val name = str(f, "name").ifBlank { return@mapNotNull null }
        val desc = str(f, "description")
        val props = ((f["parameters"] as? JsonObject)?.get("properties") as? JsonObject).orEmpty()
        val params = props.entries.joinToString(" ") { (k, v) -> k + " " + str(v as? JsonObject, "description") }
        val nameToks = tokens(name.replace('_', ' '))
        Doc(name, desc, groupOf(name), categoryOf(name), nameToks + nameToks + nameToks + tokens(desc) + tokens(params))
    }

    fun search(query: String, docs: List<Doc>, limit: Int = 6, k1: Double = 1.2, b: Double = 0.75): List<Hit> {
        val q = tokens(query).distinct()
        if (q.isEmpty() || docs.isEmpty()) return emptyList()
        val avg = docs.sumOf { it.tokens.size }.toDouble() / docs.size
        val df = HashMap<String, Int>()
        docs.forEach { d -> d.tokens.toSet().forEach { df[it] = (df[it] ?: 0) + 1 } }
        val n = docs.size
        return docs.map { d ->
            val tf = d.tokens.groupingBy { it }.eachCount()
            val score = q.sumOf { term ->
                val f = tf[term] ?: return@sumOf 0.0
                val idf = ln(1.0 + (n - (df[term] ?: 0) + 0.5) / ((df[term] ?: 0) + 0.5))
                idf * f * (k1 + 1) / (f + k1 * (1 - b + b * d.tokens.size / avg))
            }
            Hit(d.name, d.description, d.group, d.category, score)
        }.filter { it.score > 0 }.sortedByDescending { it.score }.take(limit.coerceIn(1, 20))
    }

    /** Primeira frase da descrição, curta. */
    fun oneLine(desc: String, max: Int = 140): String {
        val first = desc.substringBefore(". ").substringBefore("\n").trim()
        return if (first.length <= max) first else first.take(max - 1) + "…"
    }
}
