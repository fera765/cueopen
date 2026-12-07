package dev.fluwy.app.uikit

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * UI Kit do chat (ferramenta show_ui) e das páginas: blocos tipados que o app desenha nativamente.
 * Parsing tolerante: campo ausente vira padrão, tipo desconhecido vira aviso, nada lança exceção.
 * O JSON normalizado (com id e tipo canônico em cada bloco) é o que se salva no chat e na página.
 */
sealed class UiBlock {
    abstract val id: String

    data class Heading(override val id: String, val text: String, val level: Int) : UiBlock()
    data class Text(override val id: String, val markdown: String) : UiBlock()
    data class Divider(override val id: String, val label: String) : UiBlock()
    data class Progress(override val id: String, val label: String, val percent: Double, val tone: String, val note: String) : UiBlock()
    data class Steps(override val id: String, val title: String, val items: List<StepItem>) : UiBlock()
    data class StepItem(val label: String, val state: String, val note: String)
    data class Checklist(override val id: String, val title: String, val items: List<CheckItem>, val submit: String) : UiBlock()
    data class CheckItem(val id: String, val label: String, val checked: Boolean)
    data class Stat(override val id: String, val label: String, val value: String, val delta: String, val trend: String, val note: String) : UiBlock()
    data class StatsGrid(override val id: String, val title: String, val items: List<Stat>) : UiBlock()
    data class Table(override val id: String, val title: String, val columns: List<String>, val rows: List<List<String>>) : UiBlock()
    data class KeyValue(override val id: String, val title: String, val pairs: List<Pair<String, String>>) : UiBlock()
    data class Callout(override val id: String, val tone: String, val title: String, val text: String) : UiBlock()
    data class Quote(override val id: String, val text: String, val author: String) : UiBlock()
    data class Code(override val id: String, val title: String, val language: String, val code: String) : UiBlock()
    data class Diff(override val id: String, val title: String, val lines: List<DiffLine>) : UiBlock()
    data class DiffLine(val kind: Char, val text: String)
    data class Chart(override val id: String, val kind: String, val title: String, val labels: List<String>, val series: List<Series>, val unit: String) : UiBlock()
    data class Series(val name: String, val values: List<Double>)
    data class Rating(override val id: String, val label: String, val value: Double, val max: Int) : UiBlock()
    data class Tags(override val id: String, val title: String, val items: List<String>, val tone: String) : UiBlock()
    data class Gallery(override val id: String, val title: String, val images: List<Image>) : UiBlock()
    data class Image(val url: String, val caption: String)
    data class LinkPreview(override val id: String, val url: String, val title: String, val description: String, val image: String, val site: String) : UiBlock()
    data class FileCard(override val id: String, val path: String, val title: String, val note: String) : UiBlock()
    data class MapPoint(override val id: String, val label: String, val lat: Double?, val lng: Double?, val address: String) : UiBlock()
    data class Countdown(override val id: String, val label: String, val targetMs: Long) : UiBlock()
    data class Poll(override val id: String, val question: String, val options: List<String>, val multi: Boolean) : UiBlock()
    data class Comparison(override val id: String, val title: String, val columns: List<CompareCol>) : UiBlock()
    data class CompareCol(val name: String, val items: List<String>, val highlight: Boolean, val note: String)
    data class Accordion(override val id: String, val title: String, val sections: List<Pair<String, String>>) : UiBlock()
    data class Buttons(override val id: String, val items: List<Button>) : UiBlock()
    data class Button(val label: String, val send: String, val url: String, val tone: String)
    data class PageIndex(override val id: String, val title: String) : UiBlock()
}

object UiKit {
    const val MAX_BLOCKS = 40
    const val MAX_JSON = 80_000
    const val MAX_TEXT = 4_000
    const val MAX_ITEMS = 50
    const val MAX_ROWS = 200
    const val MAX_COLS = 12
    const val MAX_POINTS = 60

    /** Tipos canônicos (o que o modelo deve mandar). */
    val TYPES = listOf("heading", "text", "divider", "progress", "steps", "checklist", "stat", "stats_grid", "table", "key_value",
        "callout", "quote", "code", "diff", "chart_bar", "chart_line", "chart_pie", "chart_donut", "rating", "tags", "image_gallery",
        "link_preview", "file_card", "map_point", "countdown", "poll", "comparison", "accordion", "buttons", "page_index")

    private val ALIASES = mapOf("title" to "heading", "h" to "heading", "markdown" to "text", "md" to "text", "paragraph" to "text",
        "separator" to "divider", "hr" to "divider", "bar" to "progress", "progress_bar" to "progress", "timeline" to "steps",
        "check" to "checklist", "todo" to "checklist", "kpi" to "stat", "metric" to "stat", "stats" to "stats_grid", "kpis" to "stats_grid",
        "grid" to "stats_grid", "kv" to "key_value", "keyvalue" to "key_value", "pairs" to "key_value", "note" to "callout", "alert" to "callout",
        "blockquote" to "quote", "snippet" to "code", "chart" to "chart_bar", "bar_chart" to "chart_bar", "line_chart" to "chart_line",
        "pie" to "chart_pie", "donut" to "chart_donut", "pie_chart" to "chart_pie", "stars" to "rating", "chips" to "tags", "badges" to "tags",
        "gallery" to "image_gallery", "images" to "image_gallery", "image" to "image_gallery", "link" to "link_preview", "file" to "file_card",
        "map" to "map_point", "location" to "map_point", "timer" to "countdown", "vote" to "poll", "compare" to "comparison",
        "collapse" to "accordion", "faq" to "accordion", "actions" to "buttons", "button" to "buttons", "pages" to "page_index")

    data class Parsed(val blocks: List<UiBlock>, val raw: JsonArray, val warnings: List<String>) {
        val json: String get() = raw.toString()
    }

    private val lenient = Json { isLenient = true; ignoreUnknownKeys = true }

    fun canonical(type: String): String = type.trim().lowercase().replace('-', '_').replace(' ', '_').let { ALIASES[it] ?: it }

    /** Aceita lista de blocos, objeto com "blocks", um bloco só ou o JSON em texto. Nunca lança. */
    fun parse(el: JsonElement?, now: Long = System.currentTimeMillis()): Parsed {
        val arr: List<JsonElement> = when (el) {
            null, JsonNull -> emptyList()
            is JsonArray -> el
            is JsonObject -> (el["blocks"] as? JsonArray) ?: listOf(el)
            is JsonPrimitive -> el.contentOrNull?.let { t -> if (t.length > MAX_JSON) null else runCatching { lenient.parseToJsonElement(t) }.getOrNull() }
                ?.let { return parse(it.takeIf { e -> e !is JsonPrimitive }, now) } ?: emptyList()
        }
        val warnings = mutableListOf<String>()
        val used = mutableSetOf<String>()
        val blocks = mutableListOf<UiBlock>()
        val raw = mutableListOf<JsonElement>()
        var size = 0
        arr.forEachIndexed { i, e ->
            if (blocks.size >= MAX_BLOCKS) { if (i == MAX_BLOCKS) warnings += "mais de $MAX_BLOCKS blocos: o resto foi ignorado"; return@forEachIndexed }
            val o = e as? JsonObject ?: (e as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.let { JsonObject(mapOf("type" to JsonPrimitive("text"), "text" to JsonPrimitive(it))) }
            if (o == null) { warnings += "bloco ${i + 1}: não é um objeto"; return@forEachIndexed }
            val r = block(o, i, used, now)
            if (r.error != null) { warnings += "bloco ${i + 1}: ${r.error}"; return@forEachIndexed }
            val len = r.raw!!.toString().length
            if (size + len > MAX_JSON) { warnings += "bloco ${i + 1}: conteúdo total grande demais (máx. $MAX_JSON caracteres)"; return@forEachIndexed }
            size += len; blocks += r.block!!; raw += r.raw; used += r.block.id
        }
        return Parsed(blocks, JsonArray(raw), warnings)
    }

    /** Lê o JSON salvo (chat/página). Texto inválido → nenhum bloco. */
    fun parseJson(json: String): Parsed =
        if (json.isBlank()) Parsed(emptyList(), JsonArray(emptyList()), emptyList()) else parse(JsonPrimitive(json))

    class One(val block: UiBlock?, val raw: JsonObject?, val error: String?)

    /** Valida e normaliza um bloco (id único, tipo canônico). */
    fun block(o: JsonObject, index: Int, used: Set<String>, now: Long = System.currentTimeMillis()): One {
        val type = canonical(o.s("type", "kind", "block"))
        if (type.isBlank()) return One(null, null, "faltou \"type\" (tipos: ${TYPES.joinToString()})")
        if (type !in TYPES) return One(null, null, "tipo \"$type\" desconhecido (tipos: ${TYPES.joinToString()})")
        var id = o.s("id").take(40).replace(Regex("[^A-Za-z0-9_\\-]"), "_")
        if (id.isBlank() || id in used) { var n = index + 1; while ("b$n" in used) n++; id = "b$n" }
        val extra = mutableMapOf<String, JsonElement>()
        val b: UiBlock = when (type) {
            "heading" -> UiBlock.Heading(id, o.s("text", "title", "label").cap(200).ifBlank { return err("heading sem text") }, (o.d("level") ?: 2.0).toInt().coerceIn(1, 3))
            "text" -> UiBlock.Text(id, o.s("text", "markdown", "content", "body").cap(MAX_TEXT).ifBlank { return err("text vazio") })
            "divider" -> UiBlock.Divider(id, o.s("label", "text").cap(60))
            "progress" -> {
                val v = o.d("percent", "value", "progress") ?: 0.0
                val max = o.d("max", "total")?.takeIf { it > 0 }
                val pct = (if (max != null) v / max * 100 else if (v in 0.0..1.0 && o.s("value").contains('.')) v * 100 else v).let { if (it.isFinite()) it else 0.0 }
                UiBlock.Progress(id, o.s("label", "title").cap(120), pct.coerceIn(0.0, 100.0), tone(o.s("tone", "color")), o.s("note", "subtitle").cap(200))
            }
            "steps" -> UiBlock.Steps(id, o.s("title").cap(120), o.list("items", "steps").take(MAX_ITEMS).mapNotNull { e ->
                when (e) {
                    is JsonObject -> e.s("label", "title", "text").cap(160).takeIf { it.isNotBlank() }?.let { UiBlock.StepItem(it, stepState(e.s("state", "status"), e.b("done")), e.s("note", "detail", "time").cap(200)) }
                    is JsonPrimitive -> e.contentOrNull?.cap(160)?.takeIf { it.isNotBlank() }?.let { UiBlock.StepItem(it, "pending", "") }
                    else -> null
                }
            }.ifEmpty { return err("steps sem items") })
            "checklist" -> {
                val seen = mutableSetOf<String>()
                UiBlock.Checklist(id, o.s("title").cap(120), o.list("items").take(MAX_ITEMS).mapIndexedNotNull { n, e ->
                    val label = (if (e is JsonObject) e.s("label", "title", "text") else (e as? JsonPrimitive)?.contentOrNull.orEmpty()).cap(160)
                    if (label.isBlank()) return@mapIndexedNotNull null
                    var cid = (e as? JsonObject)?.s("id").orEmpty().take(40).ifBlank { "i${n + 1}" }
                    if (!seen.add(cid)) { cid = "i${n + 1}_$n"; seen += cid }
                    UiBlock.CheckItem(cid, label, (e as? JsonObject)?.b("checked", "done") == true)
                }.ifEmpty { return err("checklist sem items") }, o.s("submit", "button").cap(40).ifBlank { "Enviar" })
            }
            "stat" -> stat(o, id) ?: return err("stat sem value")
            "stats_grid" -> UiBlock.StatsGrid(id, o.s("title").cap(120), o.list("items", "stats").take(12).mapIndexedNotNull { n, e -> (e as? JsonObject)?.let { stat(it, "$id.$n") } }.ifEmpty { return err("stats_grid sem items (cada um com label e value)") })
            "table" -> {
                var cols = o.list("columns", "headers").mapNotNull { it.str() }.take(MAX_COLS).map { it.cap(60) }
                val rows = o.list("rows").take(MAX_ROWS).mapNotNull { r ->
                    when (r) {
                        is JsonArray -> r.take(MAX_COLS).map { it.str().orEmpty().cap(300) }
                        is JsonObject -> { if (cols.isEmpty()) cols = r.keys.take(MAX_COLS).toList(); cols.map { k -> r[k]?.str().orEmpty().cap(300) } }
                        else -> null
                    }
                }
                if (rows.isEmpty()) return err("table sem rows")
                val n = maxOf(cols.size, rows.maxOf { it.size })
                UiBlock.Table(id, o.s("title").cap(120), (0 until n).map { cols.getOrNull(it).orEmpty() }, rows.map { r -> (0 until n).map { r.getOrNull(it).orEmpty() } })
            }
            "key_value" -> {
                val src = o["items"] ?: o["pairs"] ?: o["data"]
                val pairs = when (src) {
                    is JsonObject -> src.entries.map { (k, v) -> k to v.str().orEmpty() }
                    is JsonArray -> src.mapNotNull { e -> when (e) {
                        is JsonObject -> e.s("key", "label", "k").takeIf { it.isNotBlank() }?.let { it to e.s("value", "v") }
                        is JsonArray -> e.getOrNull(0)?.str()?.let { it to e.getOrNull(1)?.str().orEmpty() }
                        else -> null
                    } }
                    else -> emptyList()
                }.take(MAX_ITEMS).map { it.first.cap(80) to it.second.cap(400) }
                UiBlock.KeyValue(id, o.s("title").cap(120), pairs.ifEmpty { return err("key_value sem items") })
            }
            "callout" -> UiBlock.Callout(id, tone(o.s("tone", "level", "variant")).let { if (it == "accent") "info" else it }, o.s("title").cap(120),
                o.s("text", "body", "message").cap(MAX_TEXT).ifBlank { o.s("title").ifBlank { return err("callout sem text") } })
            "quote" -> UiBlock.Quote(id, o.s("text", "quote").cap(MAX_TEXT).ifBlank { return err("quote sem text") }, o.s("author", "source").cap(120))
            "code" -> UiBlock.Code(id, o.s("title", "filename").cap(120), o.s("language", "lang").cap(30), o.raw("code", "text").cap(20_000).ifBlank { return err("code vazio") })
            "diff" -> {
                val lines = o.list("lines").mapNotNull { it.str() }.ifEmpty { o.raw("diff", "text", "patch").lines() }
                    .filterNot { it.startsWith("+++") || it.startsWith("---") }.take(400)
                    .map { l -> when { l.startsWith("+") -> UiBlock.DiffLine('+', l.drop(1)); l.startsWith("-") -> UiBlock.DiffLine('-', l.drop(1)); l.startsWith("@@") -> UiBlock.DiffLine('@', l); else -> UiBlock.DiffLine(' ', l.removePrefix(" ")) } }
                    .map { it.copy(text = it.text.cap(300)) }
                UiBlock.Diff(id, o.s("title", "file").cap(120), lines.dropLastWhile { it.kind == ' ' && it.text.isBlank() }.ifEmpty { return err("diff vazio") })
            }
            "chart_bar", "chart_line", "chart_pie", "chart_donut" -> {
                var labels = o.list("labels", "categories", "x").mapNotNull { it.str() }.take(MAX_POINTS).map { it.cap(40) }
                val series = mutableListOf<UiBlock.Series>()
                o.list("series", "datasets").take(8).forEachIndexed { n, e -> (e as? JsonObject)?.let { s ->
                    series += UiBlock.Series(s.s("name", "label").cap(40).ifBlank { "Série ${n + 1}" }, s.list("values", "data").take(MAX_POINTS).map { it.num() ?: 0.0 }) } }
                if (series.isEmpty()) {
                    val vals = o.list("values", "data")
                    if (vals.firstOrNull() is JsonObject) {
                        labels = vals.take(MAX_POINTS).map { (it as? JsonObject)?.s("label", "name").orEmpty().cap(40) }
                        series += UiBlock.Series("", vals.take(MAX_POINTS).map { (it as? JsonObject)?.d("value", "v") ?: 0.0 })
                    } else series += UiBlock.Series("", vals.take(MAX_POINTS).map { it.num() ?: 0.0 })
                }
                val pie = type == "chart_pie" || type == "chart_donut"
                val ss = series.filter { it.values.isNotEmpty() }.let { if (pie) it.take(1).map { s -> s.copy(values = s.values.map { v -> v.coerceAtLeast(0.0) }) } else it }
                if (ss.isEmpty()) return err("$type sem values")
                val n = ss.maxOf { it.values.size }
                UiBlock.Chart(id, type.removePrefix("chart_"), o.s("title").cap(120), (0 until n).map { labels.getOrNull(it)?.ifBlank { null } ?: "Item ${it + 1}" },
                    ss.map { s -> s.copy(values = (0 until n).map { s.values.getOrNull(it) ?: 0.0 }) }, o.s("unit").cap(12))
            }
            "rating" -> {
                val max = (o.d("max", "out_of") ?: 5.0).toInt().coerceIn(1, 10)
                UiBlock.Rating(id, o.s("label", "title").cap(120), (o.d("value", "rating", "score") ?: return err("rating sem value")).coerceIn(0.0, max.toDouble()), max)
            }
            "tags" -> UiBlock.Tags(id, o.s("title").cap(120), o.list("items", "tags").mapNotNull { (if (it is JsonObject) it.s("label", "text") else it.str())?.cap(40)?.takeIf { s -> s.isNotBlank() } }
                .distinct().take(MAX_ITEMS).ifEmpty { return err("tags sem items") }, tone(o.s("tone")))
            "image_gallery" -> {
                val single = o.s("url", "src").takeIf { it.isNotBlank() }?.let { listOf(JsonObject(mapOf("url" to JsonPrimitive(it), "caption" to JsonPrimitive(o.s("caption"))))) }
                UiBlock.Gallery(id, o.s("title").cap(120), (single ?: o.list("images", "items")).take(24).mapNotNull { e ->
                    val url = (if (e is JsonObject) e.s("url", "src", "image") else e.str().orEmpty()).take(2_000)
                    if (!imageOk(url)) null else UiBlock.Image(url, (e as? JsonObject)?.s("caption", "title").orEmpty().cap(120))
                }.ifEmpty { return err("image_gallery sem imagens válidas (url http(s) ou caminho do workspace)") })
            }
            "link_preview" -> {
                val url = o.s("url", "href").take(2_000)
                if (!url.startsWith("http://") && !url.startsWith("https://")) return err("link_preview precisa de url http(s)")
                UiBlock.LinkPreview(id, url, o.s("title").cap(160), o.s("description", "text").cap(400), o.s("image").takeIf { it.startsWith("http") }.orEmpty(),
                    o.s("site", "source").cap(60).ifBlank { url.substringAfter("://").substringBefore('/').removePrefix("www.") })
            }
            "file_card" -> {
                val p = o.s("path", "file").take(500)
                if (p.isBlank() || p.split('/').any { it == ".." }) return err("file_card precisa de path do workspace (sem ..)")
                UiBlock.FileCard(id, p, o.s("title", "name").cap(120).ifBlank { p.substringAfterLast('/') }, o.s("note", "caption").cap(200))
            }
            "map_point" -> {
                val lat = o.d("lat", "latitude")?.takeIf { it in -90.0..90.0 }
                val lng = o.d("lng", "lon", "longitude")?.takeIf { it in -180.0..180.0 }
                val addr = o.s("address", "query").cap(200)
                if ((lat == null || lng == null) && addr.isBlank()) return err("map_point precisa de lat/lng ou address")
                UiBlock.MapPoint(id, o.s("label", "title", "name").cap(120), if (lng != null) lat else null, if (lat != null) lng else null, addr)
            }
            "countdown" -> {
                val target = o.d("target_ms")?.toLong() ?: o.s("target", "until", "at").takeIf { it.isNotBlank() }?.let { parseTime(it) }
                    ?: o.d("seconds", "duration")?.let { now + (it * 1000).toLong() } ?: return err("countdown precisa de target (ISO-8601) ou seconds")
                extra["target_ms"] = JsonPrimitive(target)
                UiBlock.Countdown(id, o.s("label", "title").cap(120), target)
            }
            "poll" -> UiBlock.Poll(id, o.s("question", "title").cap(200).ifBlank { return err("poll sem question") },
                o.list("options", "items").mapNotNull { (if (it is JsonObject) it.s("label", "text") else it.str())?.cap(100)?.takeIf { s -> s.isNotBlank() } }.distinct().take(12)
                    .takeIf { it.size >= 2 } ?: return err("poll precisa de 2+ options"), o.b("multi", "multiple") == true)
            "comparison" -> UiBlock.Comparison(id, o.s("title").cap(120), o.list("columns", "options", "items").take(3).mapNotNull { e ->
                (e as? JsonObject)?.let { c -> UiBlock.CompareCol(c.s("name", "title").cap(60).ifBlank { return@let null },
                    c.list("items", "points", "pros").mapNotNull { it.str()?.cap(160) }.take(20), c.b("highlight", "recommended") == true, c.s("note", "price").cap(80)) }
            }.takeIf { it.size >= 2 } ?: return err("comparison precisa de 2 ou 3 columns {name, items}"))
            "accordion" -> UiBlock.Accordion(id, o.s("title").cap(120), o.list("sections", "items").take(20).mapNotNull { e ->
                (e as? JsonObject)?.let { it.s("title", "label", "q").cap(160).takeIf { t -> t.isNotBlank() }?.let { t -> t to it.s("text", "markdown", "a", "body").cap(MAX_TEXT) } }
            }.ifEmpty { return err("accordion sem sections {title, text}") })
            "buttons" -> UiBlock.Buttons(id, o.list("items", "buttons").take(8).mapNotNull { e ->
                val label = (if (e is JsonObject) e.s("label", "text") else e.str()).orEmpty().cap(40)
                if (label.isBlank()) null else {
                    val url = (e as? JsonObject)?.s("url").orEmpty().takeIf { it.startsWith("https://") || it.startsWith("http://") }.orEmpty()
                    UiBlock.Button(label, (e as? JsonObject)?.s("send", "value").orEmpty().cap(300).ifBlank { if (url.isBlank()) label else "" }, url, tone((e as? JsonObject)?.s("tone").orEmpty()))
                }
            }.ifEmpty { return err("buttons sem items {label, send|url}") })
            "page_index" -> UiBlock.PageIndex(id, o.s("title").cap(120).ifBlank { "Páginas desta conversa" })
            else -> return err("tipo \"$type\" desconhecido")
        }
        val raw = JsonObject(o.filterKeys { it != "id" && it != "type" && it != "kind" } + extra + mapOf("type" to JsonPrimitive(type), "id" to JsonPrimitive(id)))
        return One(b, raw, null)
    }

    /** Texto do bloco para exportação, cópia e replay. */
    fun toText(blocks: List<UiBlock>, answers: Map<String, String> = emptyMap()): String = blocks.joinToString("\n") { b ->
        val ans = answers[b.id]?.let { " → $it" }.orEmpty()
        when (b) {
            is UiBlock.Heading -> "#".repeat(b.level + 1) + " " + b.text
            is UiBlock.Text -> b.markdown
            is UiBlock.Divider -> if (b.label.isBlank()) "———" else "— ${b.label} —"
            is UiBlock.Progress -> "${b.label.ifBlank { "Progresso" }}: ${b.percent.toInt()}%"
            is UiBlock.Steps -> (listOf(b.title).filter { it.isNotBlank() } + b.items.map { "${stepMark(it.state)} ${it.label}" }).joinToString("\n")
            is UiBlock.Checklist -> (listOf(b.title).filter { it.isNotBlank() } + b.items.map { "[${if (it.checked) "x" else " "}] ${it.label}" }).joinToString("\n") + ans
            is UiBlock.Stat -> statLine(b)
            is UiBlock.StatsGrid -> (listOf(b.title).filter { it.isNotBlank() } + b.items.map { statLine(it) }).joinToString("\n")
            is UiBlock.Table -> (listOf(b.title).filter { it.isNotBlank() } + ("| " + b.columns.joinToString(" | ") + " |") + b.rows.map { "| " + it.joinToString(" | ") + " |" }).joinToString("\n")
            is UiBlock.KeyValue -> b.pairs.joinToString("\n") { "${it.first}: ${it.second}" }
            is UiBlock.Callout -> "> ${b.tone.uppercase()}: ${listOf(b.title, b.text).filter { it.isNotBlank() }.joinToString(" — ")}"
            is UiBlock.Quote -> "> ${b.text}" + (if (b.author.isNotBlank()) " — ${b.author}" else "")
            is UiBlock.Code -> "```${b.language}\n${b.code}\n```"
            is UiBlock.Diff -> "```diff\n" + b.lines.joinToString("\n") { if (it.kind == '@') it.text else "${it.kind}${it.text}" } + "\n```"
            is UiBlock.Chart -> "📊 ${b.title.ifBlank { "Gráfico" }}: " + b.labels.indices.joinToString("; ") { i -> b.labels[i] + " " + b.series.joinToString("/") { fmt(it.values[i]) + b.unit } }
            is UiBlock.Rating -> "${b.label}: ${fmt(b.value)}/${b.max} ★"
            is UiBlock.Tags -> b.items.joinToString(" ") { "#$it" }
            is UiBlock.Gallery -> b.images.joinToString("\n") { "🖼 ${it.caption.ifBlank { it.url }}" }
            is UiBlock.LinkPreview -> "🔗 ${b.title.ifBlank { b.url }} — ${b.url}"
            is UiBlock.FileCard -> "📎 ${b.title} (${b.path})"
            is UiBlock.MapPoint -> "📍 ${b.label} " + (if (b.lat != null && b.lng != null) "(${b.lat}, ${b.lng})" else b.address)
            is UiBlock.Countdown -> "⏱ ${b.label} até ${java.time.Instant.ofEpochMilli(b.targetMs)}"
            is UiBlock.Poll -> "🗳 ${b.question}: ${b.options.joinToString(" / ")}$ans"
            is UiBlock.Comparison -> b.columns.joinToString("\n") { c -> "${if (c.highlight) "★ " else ""}${c.name}: ${c.items.joinToString("; ")}" }
            is UiBlock.Accordion -> b.sections.joinToString("\n") { "▸ ${it.first}\n${it.second}" }
            is UiBlock.Buttons -> b.items.joinToString(" ") { "[${it.label}]" } + ans
            is UiBlock.PageIndex -> "📄 ${b.title}"
        }
    }

    fun stepMark(state: String) = when (state) { "done" -> "✔"; "current" -> "▶"; "error" -> "✖"; else -> "○" }
    private fun statLine(s: UiBlock.Stat) = "${s.label}: ${s.value}" + (if (s.delta.isNotBlank()) " (${if (s.trend == "down") "▼" else if (s.trend == "up") "▲" else ""}${s.delta})" else "")
    fun fmt(v: Double): String = if (v == Math.floor(v) && kotlin.math.abs(v) < 1e15) v.toLong().toString() else "%.2f".format(java.util.Locale.ROOT, v).trimEnd('0').trimEnd('.')

    private fun stat(o: JsonObject, id: String): UiBlock.Stat? {
        val value = o.s("value", "number").cap(40).ifBlank { return null }
        val delta = o.s("delta", "change", "variation").cap(30)
        val trend = o.s("trend").lowercase().let { t -> when {
            t in setOf("up", "down", "flat") -> t
            delta.startsWith("-") || delta.startsWith("▼") || delta.startsWith("−") -> "down"
            delta.isNotBlank() && delta.trimStart('+', '▲').firstOrNull()?.let { it.isDigit() } == true -> if (delta.trimStart('+', '▲').trim('%', ' ').toDoubleOrNull() == 0.0) "flat" else "up"
            else -> ""
        } }
        return UiBlock.Stat(id, o.s("label", "title").cap(80), value, delta.trimStart('▲', '▼'), trend, o.s("note", "subtitle").cap(120))
    }

    private fun stepState(s: String, done: Boolean?): String = when (s.lowercase()) {
        "done", "ok", "complete", "completed", "feito", "concluido", "concluído", "success" -> "done"
        "current", "active", "running", "doing", "atual", "fazendo", "in_progress" -> "current"
        "error", "failed", "erro", "falhou" -> "error"
        else -> if (done == true) "done" else "pending"
    }

    fun tone(t: String): String = when (t.lowercase()) {
        "success", "ok", "good", "green", "sucesso" -> "success"
        "warning", "warn", "yellow", "aviso", "atencao", "atenção" -> "warning"
        "error", "danger", "bad", "red", "erro" -> "error"
        "info", "blue", "neutral", "" -> "info"
        else -> "accent"
    }

    fun imageOk(url: String) = url.startsWith("https://") || url.startsWith("http://") || (url.isNotBlank() && !url.contains("://") && url.split('/').none { it == ".." })

    private fun parseTime(t: String): Long? = runCatching { java.time.Instant.parse(t).toEpochMilli() }.getOrNull()
        ?: runCatching { java.time.OffsetDateTime.parse(t).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { java.time.LocalDateTime.parse(t).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
        ?: t.toLongOrNull()

    private fun err(m: String) = One(null, null, m)
    private fun String.cap(n: Int) = trim().let { if (it.length <= n) it else it.take(n - 1).trimEnd() + "…" }
    private fun JsonElement.str(): String? = when (this) { is JsonPrimitive -> contentOrNull; JsonNull -> null; else -> toString() }
    private fun JsonElement.num(): Double? = (this as? JsonPrimitive)?.contentOrNull?.let { numOf(it) }
    fun numOf(s: String): Double? {
        val t = s.trim().replace(Regex("[^0-9,.\\-+eE]"), "")
        val norm = if (t.contains(',') && t.contains('.')) (if (t.lastIndexOf(',') > t.lastIndexOf('.')) t.replace(".", "").replace(',', '.') else t.replace(",", ""))
            else t.replace(',', '.')
        return norm.toDoubleOrNull()?.takeIf { it.isFinite() }
    }
    private fun JsonObject.s(vararg k: String): String = k.firstNotNullOfOrNull { (this[it] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { v -> v.isNotEmpty() } }.orEmpty()
    private fun JsonObject.raw(vararg k: String): String = k.firstNotNullOfOrNull { (this[it] as? JsonPrimitive)?.contentOrNull?.takeIf { v -> v.isNotBlank() } }.orEmpty().trimEnd()
    private fun JsonObject.d(vararg k: String): Double? = k.firstNotNullOfOrNull { (this[it] as? JsonPrimitive)?.contentOrNull?.let { v -> numOf(v) } }
    private fun JsonObject.b(vararg k: String): Boolean? = k.firstNotNullOfOrNull { (this[it] as? JsonPrimitive)?.let { p -> p.booleanOrNull ?: p.contentOrNull?.lowercase()?.let { v -> v == "sim" || v == "1" || v == "yes" } } }
    private fun JsonObject.list(vararg k: String): List<JsonElement> = k.firstNotNullOfOrNull { this[it] as? JsonArray }.orEmpty()
}
