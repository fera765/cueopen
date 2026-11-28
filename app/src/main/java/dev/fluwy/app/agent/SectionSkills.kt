package dev.fluwy.app.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Lê o skills_json do create_section: `["roteirista", ...]`, `[{"skill":"roteirista"}]` ou nomes separados por vírgula. */
object SectionSkills {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(raw: String): List<String> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyList()
        val arr = runCatching { json.parseToJsonElement(text) as? JsonArray }.getOrNull()
            ?: return text.split(',', '\n').map { it.trim().trim('"') }.filter { it.isNotEmpty() }
        return arr.mapNotNull { el ->
            when (el) {
                is JsonPrimitive -> el.contentOrNull
                is JsonObject -> listOf("skill", "name", "existing").firstNotNullOfOrNull { k ->
                    runCatching { el[k]?.jsonPrimitive?.contentOrNull }.getOrNull()?.takeIf { it.isNotBlank() }
                }
                else -> null
            }?.trim()?.removePrefix("@")?.takeIf { it.isNotEmpty() }
        }.distinct()
    }
}
