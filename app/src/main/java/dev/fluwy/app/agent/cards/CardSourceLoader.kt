package dev.fluwy.app.agent.cards

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/**
 * Lê as linhas de uma fonte de cards (arquivo do workspace: JSON, JSONL ou CSV; ou texto já em memória, como a
 * saída de uma Web API/ferramenta). Puro e testável: [workspace] limita o caminho (sem escapar com `..`).
 */
object CardSourceLoader {
    const val MAX_BYTES = 8L * 1024 * 1024
    const val MAX_ROWS = 1000

    /** Resolve [path] dentro do workspace; null se sair dele. */
    fun resolve(workspace: File, path: String): File? {
        val p = path.trim().removePrefix("./")
        if (p.isBlank()) return null
        val f = (if (File(p).isAbsolute) File(p) else File(workspace, p)).canonicalFile
        val root = workspace.canonicalFile
        return f.takeIf { it.path == root.path || it.path.startsWith(root.path + File.separator) }
    }

    fun loadFile(workspace: File, path: String, itemsPath: String = ""): Result<List<JsonObject>> = runCatching {
        val f = resolve(workspace, path) ?: error("fonte fora do workspace: $path")
        if (!f.isFile) error("arquivo não encontrado: $path")
        if (f.length() > MAX_BYTES) error("arquivo grande demais (${f.length() / 1024} KB; máx. ${MAX_BYTES / 1024 / 1024} MB)")
        parseText(f.readText(), itemsPath, csvHint = f.name.endsWith(".csv", true) || f.name.endsWith(".tsv", true)).getOrThrow()
    }

    /** Texto (JSON array/objeto, JSONL ou CSV) → linhas. [itemsPath] = caminho até a lista (ex.: `data.results`). */
    fun parseText(text: String, itemsPath: String = "", csvHint: Boolean = false): Result<List<JsonObject>> = runCatching {
        val t = unwrap(text)
        if (t.isEmpty()) error("fonte vazia")
        val rows: List<JsonElement> = when {
            !csvHint && (t.startsWith("[") || t.startsWith("{")) -> {
                val jsonl = t.startsWith("{") && runCatching { LENIENT.parseToJsonElement(t) }.isFailure &&
                    t.lines().count { it.isNotBlank() } > 1 && runCatching { Json.parseToJsonElement(t.lineSequence().first()) }.isSuccess
                val parsed = if (jsonl) null else lenient(t)
                val el = parsed?.getOrNull()
                if (jsonl) jsonLines(t) else {
                    if (el == null) error(invalidJson(t, parsed?.exceptionOrNull()))
                    when (val at = walk(el, itemsPath)) {
                        is JsonArray -> at.toList()
                        is JsonObject -> firstArray(at)?.toList() ?: listOf(at)
                        null -> error("items_path '$itemsPath' não existe no JSON" + ((el as? JsonObject)?.keys?.take(12)?.let { "; chaves no topo: " + it.joinToString() } ?: ""))
                        else -> error("o caminho '$itemsPath' não aponta para uma lista")
                    }
                }
            }
            else -> CsvRows.parse(t)
        }
        val objs = rows.mapNotNull { it as? JsonObject }
        if (objs.isEmpty()) error("nenhuma linha de objeto na fonte")
        objs.take(MAX_ROWS)
    }

    private val LENIENT = Json { isLenient = true; allowTrailingComma = true }
    private val FENCE = Regex("^```[a-zA-Z]*\\s*|\\s*```$")

    /** Tira BOM, cercas ```json``` e texto antes do 1º `[`/`{` (ex.: "<untrusted_data …>" ou "Resultado:"). */
    internal fun unwrap(text: String): String {
        val t = FENCE.replace(text.trim().removePrefix("\uFEFF"), "").trim()
        if (t.startsWith("[") || t.startsWith("{") || t.lineSequence().first().count { it == ',' || it == ';' || it == '\t' } > 0) return t
        val i = t.indexOfFirst { it == '[' || it == '{' }
        return if (i > 0) t.substring(i).trim() else t
    }

    /** JSON tolerante (vírgula final, aspas simples) e, se sobrar lixo depois (ex.: "[exit 0]"), o maior trecho fechado. */
    internal fun lenient(t: String): Result<JsonElement> = runCatching { LENIENT.parseToJsonElement(t) }.recoverCatching { e ->
        val close = if (t.startsWith("[")) ']' else '}'
        var end = t.lastIndexOf(close, t.length - 2)
        repeat(20) {
            if (end < 1) throw e
            runCatching { return@recoverCatching LENIENT.parseToJsonElement(t.substring(0, end + 1)) }
            end = t.lastIndexOf(close, end - 1)
        }
        throw e
    }

    private fun invalidJson(t: String, e: Throwable?): String =
        "JSON inválido na fonte (" + (e?.message?.lineSequence()?.firstOrNull()?.take(120) ?: "erro de leitura") + ")" +
            (if (t.contains("caracteres omitidos")) ". Este texto é uma saída CORTADA: use o arquivo completo citado no aviso" else ". Salve a lista com json.dump num arquivo .json e mande esse caminho em 'source'")

    private fun jsonLines(t: String): List<JsonElement> = t.lines().filter { it.isNotBlank() }.map { line ->
        runCatching { Json.parseToJsonElement(line) }.getOrElse { error("JSONL inválido: ${line.take(60)}") }
    }

    private fun walk(el: JsonElement, path: String): JsonElement? {
        var cur: JsonElement? = el
        path.split('.').filter { it.isNotBlank() }.forEach { k ->
            cur = when (val c = cur) {
                is JsonObject -> c[k]
                is JsonArray -> k.toIntOrNull()?.let { c.getOrNull(it) }
                else -> null
            }
        }
        return cur
    }

    /** Objeto sem caminho explícito: usa a primeira lista de objetos (ex.: `{results: [...]}`). */
    private fun firstArray(o: JsonObject): JsonArray? =
        o.values.firstOrNull { it is JsonArray && it.isNotEmpty() && it.first() is JsonObject } as? JsonArray

    internal fun prim(s: String) = JsonPrimitive(s)
}

/** CSV mínimo (aspas, vírgula/ponto e vírgula/tab detectados pelo cabeçalho). */
object CsvRows {
    fun parse(text: String): List<JsonObject> {
        val lines = records(text)
        if (lines.size < 2) error("CSV precisa de cabeçalho e ao menos uma linha")
        val header = lines.first().map { it.trim() }
        return lines.drop(1).filter { r -> r.any { it.isNotBlank() } }.map { r ->
            JsonObject(header.mapIndexed { i, h -> h to JsonPrimitive(r.getOrElse(i) { "" }) }.toMap())
        }
    }

    private fun records(text: String): List<List<String>> {
        val first = text.lineSequence().first()
        val sep = listOf('\t', ';', ',').maxBy { c -> first.count { it == c } }
        val out = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                quoted && ch == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                ch == '"' -> quoted = !quoted
                !quoted && ch == sep -> { row += cell.toString(); cell.clear() }
                !quoted && (ch == '\n' || ch == '\r') -> {
                    if (ch == '\r' && text.getOrNull(i + 1) == '\n') i++
                    row += cell.toString(); cell.clear(); out += row; row = mutableListOf()
                }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); out += row }
        return out
    }
}
