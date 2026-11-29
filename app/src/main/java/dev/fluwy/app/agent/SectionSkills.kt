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

    /** new_skills_json: `[{"name":"roteirista","description":"o que faz"}]` ou nomes → (papel, tarefa). */
    fun parseNew(raw: String): List<Pair<String, String>> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyList()
        val arr = runCatching { json.parseToJsonElement(text) as? JsonArray }.getOrNull() ?: return parse(text).map { it to it }
        return arr.mapNotNull { el ->
            when (el) {
                is JsonPrimitive -> el.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { it to it }
                is JsonObject -> {
                    fun str(k: String) = runCatching { el[k]?.jsonPrimitive?.contentOrNull }.getOrNull()?.trim().orEmpty()
                    val n = str("name").ifBlank { str("role") }
                    n.takeIf { it.isNotEmpty() }?.let { it to str("description").ifBlank { str("task") }.ifBlank { it } }
                }
                else -> null
            }
        }.take(8)
    }

    /** avatars_json: `{"roteirista":"owl|#4D8DFF"}` ou `{"roteirista":{"mascote":"coruja","cor":"azul"}}`. */
    fun parseAvatars(raw: String): Map<String, SkillAvatar.Avatar> {
        val obj = runCatching { json.parseToJsonElement(raw.trim()) as? JsonObject }.getOrNull() ?: return emptyMap()
        return obj.mapNotNull { (k, v) ->
            val av = when (v) {
                is JsonPrimitive -> v.contentOrNull?.let { t -> SkillAvatar.decode(t) ?: t.split('|', ',').let { p ->
                    SkillAvatar.parseFace(p[0])?.let { f -> SkillAvatar.Avatar(f, p.getOrNull(1)?.let(SkillAvatar::parseColor) ?: SkillAvatar.preferred(k).color) } } }
                is JsonObject -> {
                    fun str(vararg ks: String) = ks.firstNotNullOfOrNull { kk -> runCatching { v[kk]?.jsonPrimitive?.contentOrNull }.getOrNull() }.orEmpty()
                    val face = SkillAvatar.parseFace(str("face", "mascote", "mascot"))
                    val color = SkillAvatar.parseColor(str("color", "cor"))
                    if (face == null && color == null) null else SkillAvatar.preferred(k).let { d -> SkillAvatar.Avatar(face ?: d.face, color ?: d.color) }
                }
                else -> null
            }
            av?.let { k.trim() to it }
        }.toMap()
    }
}
