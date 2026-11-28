package dev.fluwy.app.skills.creator

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** Leitura tolerante do JSON devolvido pelo modelo: cercas ```json, texto antes/depois, vírgula sobrando, tipos soltos. */
object CreatorJson {
    private val json = Json { isLenient = true; ignoreUnknownKeys = true; allowTrailingComma = true }
    private val FENCE = Regex("```(?:json|JSON)?\\s*\\n([\\s\\S]*?)```")

    /** Primeiro objeto JSON do texto, ou null. */
    fun obj(text: String): JsonObject? {
        val candidates = buildList {
            FENCE.findAll(text).forEach { add(it.groupValues[1]) }
            add(text)
        }
        for (c in candidates) {
            val start = c.indexOf('{')
            if (start < 0) continue
            val end = matchingBrace(c, start) ?: c.lastIndexOf('}')
            if (end <= start) continue
            runCatching { json.parseToJsonElement(c.substring(start, end + 1)) as? JsonObject }.getOrNull()?.let { return it }
        }
        return null
    }

    /** Índice da chave que fecha a aberta em [start], respeitando strings. */
    private fun matchingBrace(s: String, start: Int): Int? {
        var depth = 0; var inStr = false; var esc = false
        for (i in start until s.length) {
            val ch = s[i]
            if (inStr) { if (esc) esc = false else if (ch == '\\') esc = true else if (ch == '"') inStr = false; continue }
            when (ch) { '"' -> inStr = true; '{' -> depth++; '}' -> { depth--; if (depth == 0) return i } }
        }
        return null
    }

    fun str(o: JsonObject?, vararg keys: String): String =
        keys.firstNotNullOfOrNull { k -> (o?.get(k) as? JsonPrimitive)?.contentOrNull }.orEmpty().trim()

    fun list(o: JsonObject?, key: String): List<String> = when (val e = o?.get(key)) {
        is JsonArray -> e.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() ?: it.toString() }.filter { it.isNotBlank() }
        is JsonPrimitive -> listOfNotNull(e.contentOrNull?.trim()?.takeIf { it.isNotBlank() })
        else -> emptyList()
    }

    /** true/false, "true", "sim", "pass", "aprovado"... ; null se não der para decidir. */
    fun bool(e: JsonElement?): Boolean? {
        val p = e as? JsonPrimitive ?: return null
        p.booleanOrNull?.let { return it }
        return when (p.contentOrNull?.trim()?.lowercase()) {
            "true", "sim", "yes", "pass", "passed", "passou", "aprovado", "ok", "1" -> true
            "false", "nao", "não", "no", "fail", "failed", "falhou", "reprovado", "0" -> false
            else -> null
        }
    }

    /** Veredito do avaliador: {pass, motivo}. Sem JSON legível, procura "pass": true/false no texto; senão reprova. */
    fun verdict(text: String): Verdict {
        val o = obj(text)
        val pass = listOf("pass", "passed", "aprovado", "passou", "ok", "result").firstNotNullOfOrNull { bool(o?.get(it)) }
            ?: Regex("\"?pass(?:ed)?\"?\\s*[:=]\\s*\"?(true|false)", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.equals("true", true)
            ?: when {
                Regex("^\\s*(PASS|APROVADO)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) -> true
                else -> null
            }
        val reason = str(o, "motivo", "reason", "explicacao", "explanation").ifBlank { if (o == null) text.take(200) else "" }
        return if (pass == null) Verdict(false, "Avaliador sem veredito legível: ${text.take(160)}") else Verdict(pass, reason)
    }

    /** Arquivos gerados: {"files": {caminho: conteúdo}} ou {"files": [{path, content}]}. */
    fun files(text: String): Map<String, String> {
        val o = obj(text) ?: return emptyMap()
        return when (val f = o["files"]) {
            is JsonObject -> f.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k.trim() to it } }.toMap()
            is JsonArray -> f.mapNotNull { e ->
                val eo = e as? JsonObject ?: return@mapNotNull null
                val p = str(eo, "path", "name"); val c = (eo["content"] as? JsonPrimitive)?.contentOrNull
                if (p.isBlank() || c == null) null else p to c
            }.toMap()
            else -> emptyMap()
        }
    }

    fun encodeFiles(files: Map<String, String>): String =
        JsonObject(files.mapValues { JsonPrimitive(it.value) }).toString()
}

data class Verdict(val pass: Boolean, val reason: String)
