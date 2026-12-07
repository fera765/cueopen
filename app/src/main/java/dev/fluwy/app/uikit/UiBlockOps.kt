package dev.fluwy.app.uikit

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Atualização parcial dos blocos de uma página, por id: set/add/replace/update/remove/move. Erros dizem os ids existentes. */
object UiBlockOps {
    const val MAX_PAGE_BLOCKS = 80
    val OPS = setOf("set_blocks", "add_block", "insert_block", "replace_block", "update_block", "remove_block", "move_block")

    fun apply(current: String, op: String, o: JsonObject, now: Long = System.currentTimeMillis()): Result<String> = runCatching {
        val list = UiKit.parseJson(current).raw.map { it as JsonObject }.toMutableList()
        fun ids() = list.map { (it["id"] as? JsonPrimitive)?.contentOrNull.orEmpty() }
        fun idsHint() = ids().joinToString().ifBlank { "nenhum bloco" }
        fun indexOf(key: String, label: String = "id"): Int {
            val id = (o[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (id.isBlank()) error("informe $label do bloco (ids: ${idsHint()})")
            return ids().indexOf(id).takeIf { it >= 0 } ?: error("bloco \"$id\" não existe (ids: ${idsHint()})")
        }
        fun position(): Int = when {
            o["after"] != null -> indexOf("after", "after") + 1
            o["before"] != null -> indexOf("before", "before")
            o["index"] != null -> ((o["index"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: error("index inválido")).coerceIn(0, list.size)
            else -> list.size
        }
        fun one(el: JsonElement?, keepId: String? = null): JsonObject {
            val obj = el as? JsonObject ?: error("informe block como objeto {\"type\":…} (tipos: ${UiKit.TYPES.joinToString()})")
            val used = ids().toSet() - setOfNotNull(keepId)
            val fixed = if (keepId != null) JsonObject(obj + ("id" to JsonPrimitive(keepId))) else obj
            val asked = (obj["id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (keepId == null && asked.isNotBlank() && asked in used) error("id \"$asked\" já existe; use replace_block ou outro id")
            val r = UiKit.block(fixed, list.size, used, now)
            return r.raw ?: error(r.error ?: "bloco inválido")
        }
        when (op) {
            "set_blocks" -> {
                val p = UiKit.parse(o["blocks"], now)
                if (p.warnings.isNotEmpty() && p.blocks.isEmpty()) error("nenhum bloco válido: ${p.warnings.joinToString("; ")}")
                if (p.warnings.isNotEmpty()) error(p.warnings.joinToString("; "))
                list.clear(); list += p.raw.map { it as JsonObject }
            }
            "add_block", "insert_block" -> {
                if (list.size >= MAX_PAGE_BLOCKS) error("limite de $MAX_PAGE_BLOCKS blocos")
                val pos = position(); list.add(pos, one(o["block"]))
            }
            "replace_block" -> { val i = indexOf("id"); list[i] = one(o["block"], ids()[i]) }
            "update_block" -> {
                val i = indexOf("id")
                val set = o["set"] as? JsonObject ?: o["fields"] as? JsonObject ?: error("informe set {campo: valor} com os campos a mudar")
                list[i] = one(JsonObject(list[i] + set.filterKeys { it != "id" }), ids()[i])
            }
            "remove_block" -> list.removeAt(indexOf("id"))
            "move_block" -> {
                val i = indexOf("id"); val b = list.removeAt(i)
                list.add(position().coerceIn(0, list.size), b)
            }
            else -> error("operação de bloco desconhecida")
        }
        val out = JsonArray(list).toString()
        if (out.length > UiKit.MAX_JSON * 2) error("blocos grandes demais")
        out
    }

    /** Resumo para page_read: um bloco por linha com id e tipo. */
    fun outline(json: String): String {
        val p = UiKit.parseJson(json)
        return p.blocks.joinToString("\n") { b ->
            val raw = p.raw.firstOrNull { (it as JsonObject)["id"]?.let { v -> (v as JsonPrimitive).contentOrNull } == b.id } as? JsonObject
            "- [${b.id}] ${(raw?.get("type") as? JsonPrimitive)?.contentOrNull.orEmpty()}: " + UiKit.toText(listOf(b)).replace('\n', ' ').take(140)
        }
    }
}
