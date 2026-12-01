package dev.fluwy.app.workflow

import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Família Fluxo (paridade com o n8n, sem Android): Switch, Merge (modos), Split in Batches/Loop, Wait, Code (expressões).

/** Switch: até 4 regras "valor op comparação"; o item sai pela porta da 1ª regra que casar ("0".."3") ou "fallback". */
internal class WfSwitchNode : WfNodeExec("switch") {
    override suspend fun executeItem(item: WfItem, index: Int, ctx: WfNodeCtx): WfNodeOutput {
        val c = ctx.call(item, index)
        val value = c.r("value")
        val all = ctx.cfg("mode") == "all"
        val hits = (0 until 4).filter { n ->
            val right = ctx.node.config["rule$n"] ?: return@filter false
            if (right.isBlank()) return@filter false
            WfLogic.condition(value, ctx.node.config["op$n"] ?: "equals", WfExpr.render(right, c.expr))
        }
        val ports = if (hits.isEmpty()) listOf("fallback") else if (all) hits.map { "$it" } else listOf("${hits.first()}")
        return WfNodeOutput(ports.associateWith { listOf(item) })
    }
}

/** Merge: junta as entradas. Modos: append, combine_index (por posição), combine_key (por campo igual), input1/input2 (escolhe uma). */
internal class WfMergeNode : WfNodeExec("merge", perItem = false) {
    override suspend fun execute(items: List<WfItem>, ctx: WfNodeCtx): WfNodeOutput {
        val ins = ctx.inputs.ifEmpty { listOf(items) }
        val a = ins.getOrElse(0) { emptyList() }; val b = ins.getOrElse(1) { emptyList() }
        return WfNodeOutput.main(WfMerge.merge(ctx.cfg("mode"), a, b, ins, ctx.cfg("key").trim()))
    }
}

object WfMerge {
    fun merge(mode: String, a: List<WfItem>, b: List<WfItem>, all: List<List<WfItem>> = listOf(a, b), key: String = ""): List<WfItem> = when (mode) {
        "combine_index" -> (0 until maxOf(a.size, b.size)).map { i -> join(a.getOrNull(i), b.getOrNull(i)) }
        "combine_key" -> {
            if (key.isBlank()) a + b else {
                val byKey = b.groupBy { (it.json[key] as? JsonPrimitive)?.content }
                a.flatMap { x -> byKey[(x.json[key] as? JsonPrimitive)?.content].orEmpty().map { y -> join(x, y) } }
            }
        }
        "input1" -> a
        "input2" -> b
        else -> all.flatten()
    }

    private fun join(x: WfItem?, y: WfItem?): WfItem {
        val m = LinkedHashMap<String, JsonElement>()
        x?.json?.let { m.putAll(it) }; y?.json?.let { m.putAll(it) }
        val bin = listOfNotNull(x?.binary, y?.binary).takeIf { it.isNotEmpty() }?.let { l -> JsonObject(l.flatMap { it.entries }.associate { it.key to it.value }) }
        return WfItem(JsonObject(m), binary = bin)
    }
}

/**
 * Split in Batches / Loop Over Items: divide os itens em lotes de [size]. Porta "loop": um item por lote
 * (`{items:[…], batch, batches}`) — os nós seguintes rodam uma vez por lote, como as voltas do loop do n8n;
 * porta "done": todos os itens originais, depois do último lote.
 */
internal class WfBatchesNode : WfNodeExec("split_batches", perItem = false) {
    override suspend fun execute(items: List<WfItem>, ctx: WfNodeCtx): WfNodeOutput {
        val size = (ctx.cfg("size").toIntOrNull() ?: 10).coerceIn(1, 1_000)
        return WfNodeOutput(mapOf("loop" to WfBatches.batches(items, size), "done" to items))
    }
}

object WfBatches {
    fun batches(items: List<WfItem>, size: Int): List<WfItem> {
        val chunks = items.chunked(size)
        return chunks.mapIndexed { i, ch -> WfItem(JsonObject(mapOf("items" to JsonArray(ch.map { it.json }), "batch" to JsonPrimitive(i + 1),
            "batches" to JsonPrimitive(chunks.size), "count" to JsonPrimitive(ch.size)))) }
    }
}

/** Wait: espera N segundos/minutos/horas ou até um horário (HH:mm), dentro do teto de 60 min por execução. */
internal class WfWaitNode(private val sleep: suspend (Long) -> Unit = { delay(it) }, private val now: () -> Long = System::currentTimeMillis) : WfNodeExec("wait", perItem = false) {
    override suspend fun execute(items: List<WfItem>, ctx: WfNodeCtx): WfNodeOutput {
        val c = ctx.call(items.firstOrNull() ?: WfItem.EMPTY, 0)
        val ms = WfWait.millis(ctx.cfg("mode"), c.r("amount"), ctx.cfg("unit"), c.r("until"), now())
            ?: return WfNodeOutput.fail("Tempo inválido: use um número (ex.: 5) ou um horário HH:mm.")
        if (ms > WfWait.MAX_MS) return WfNodeOutput.fail("Espera de ${ms / 60_000} min passa do limite de 60 min por execução. Use um gatilho agendado.")
        sleep(ms)
        return WfNodeOutput.main(items)
    }
}

object WfWait {
    const val MAX_MS = 60 * 60_000L
    fun millis(mode: String, amount: String, unit: String, until: String, now: Long): Long? {
        if (mode == "until") {
            val m = Regex("^(\\d{1,2}):(\\d{2})$").find(until.trim()) ?: return null
            val cal = java.util.Calendar.getInstance().apply { timeInMillis = now; set(java.util.Calendar.HOUR_OF_DAY, m.groupValues[1].toInt()); set(java.util.Calendar.MINUTE, m.groupValues[2].toInt()); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0) }
            if (cal.timeInMillis <= now) cal.add(java.util.Calendar.DAY_OF_MONTH, 1)
            return cal.timeInMillis - now
        }
        val n = amount.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0 } ?: return null
        return (n * when (unit) { "minutes" -> 60_000.0; "hours" -> 3_600_000.0; else -> 1_000.0 }).toLong()
    }
}

/**
 * Code (expressões): monta a saída com um modelo JSON cujos valores são expressões `{{ … }}` (sem JavaScript: o app não
 * executa código arbitrário). "Por item": um item por item recebido. "Todos": roda uma vez; se o resultado for lista, vira
 * vários itens (ex.: `{{ $items() }}` ou `{{ $json.lista }}`).
 */
internal class WfCodeNode : WfNodeExec("code", perItem = false) {
    override suspend fun execute(items: List<WfItem>, ctx: WfNodeCtx): WfNodeOutput {
        val tpl = ctx.cfg("code").trim().ifBlank { return WfNodeOutput.fail("Escreva o modelo de saída (JSON com {{ expressões }}).") }
        val once = ctx.cfg("mode") == "all"
        val src = if (once) listOf(items.firstOrNull() ?: WfItem.EMPTY) else items
        val out = mutableListOf<WfItem>()
        src.forEachIndexed { i, item ->
            val v = WfCode.eval(tpl, ctx.call(item, i).expr).getOrElse { return WfNodeOutput.fail(it.message ?: "modelo inválido") }
            out += WfCode.toItems(v)
        }
        return WfNodeOutput.main(out)
    }
}

object WfCode {
    /** Avalia o modelo: expressão única → valor; objeto/lista JSON → cada string avaliada (exata = mantém o tipo). */
    fun eval(tpl: String, ctx: WfExprCtx): Result<JsonElement> = runCatching {
        val t = tpl.trim()
        if (t.startsWith("{{") && t.endsWith("}}") && t.indexOf("{{", 2) < 0) return@runCatching WfExpr.value(t, ctx)
        val el = runCatching { Json.parseToJsonElement(t) }.getOrElse { error("O modelo precisa ser JSON (ex.: {\"total\": \"{{ \$json.a + \$json.b }}\"}) ou uma expressão {{ … }}.") }
        fill(el, ctx)
    }

    private fun fill(e: JsonElement, ctx: WfExprCtx): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.mapValues { fill(it.value, ctx) })
        is JsonArray -> JsonArray(e.map { fill(it, ctx) })
        is JsonPrimitive -> if (e.isString && e.content.contains("{{")) WfExpr.value(e.content, ctx) else e
        else -> e
    }

    fun toItems(v: JsonElement): List<WfItem> = when (v) {
        is JsonArray -> v.map { x -> (x as? JsonObject)?.let { o -> (o["json"] as? JsonObject)?.let { WfItem(it, binary = o["binary"] as? JsonObject) } ?: WfItem(o) } ?: WfItem(JsonObject(mapOf("value" to x))) }
        is JsonObject -> listOf(WfItem(v))
        else -> listOf(WfItem(JsonObject(mapOf("value" to v))))
    }
}
