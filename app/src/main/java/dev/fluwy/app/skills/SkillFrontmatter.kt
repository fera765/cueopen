package dev.fluwy.app.skills

/**
 * Frontmatter YAML do SKILL.md no padrão Anthropic Agent Skills.
 *
 * Aceita o subconjunto de YAML que as skills usam: `chave: valor` (com ou sem aspas), blocos `|`/`>`,
 * listas (`- item` ou `[a, b]`) e um nível de mapa (para `metadata`). Regras de validação:
 * - `name`: obrigatório, minúsculas, números e hífens, até 64 caracteres, sem "anthropic"/"claude";
 * - `description`: obrigatória, até 1024 caracteres, sem `<` nem `>` (regra do quick_validate.py da Anthropic);
 * - `compatibility` (opcional): texto até 500 caracteres;
 * - opcionais: `license`, `allowed-tools`, `metadata`, `compatibility`; outras chaves são erro.
 */
object SkillFrontmatter {
    const val NAME_MAX = 64
    const val DESCRIPTION_MAX = 1024
    const val COMPATIBILITY_MAX = 500
    val ALLOWED_KEYS = setOf("name", "description", "license", "allowed-tools", "metadata", "compatibility", "session")
    private val NAME_RX = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")
    private val XML_RX = Regex("<[A-Za-z/!?][^>]*>")
    private val FM_RX = Regex("^\\uFEFF?---[ \\t]*\\r?\\n([\\s\\S]*?)\\r?\\n---[ \\t]*(?:\\r?\\n|$)")
    private val KEY_RX = Regex("^([A-Za-z0-9_-]+):[ \\t]*(.*)$")

    data class Parsed(
        val name: String,
        val description: String,
        val license: String?,
        val allowedTools: List<String>,
        val metadata: Map<String, String>,
        val body: String,
        val errors: List<String>,
        val sessionId: String? = null,
    ) {
        val ok get() = errors.isEmpty()
    }

    fun isValidName(name: String): Boolean =
        name.length in 1..NAME_MAX && NAME_RX.matches(name) && "anthropic" !in name && "claude" !in name

    /** Lê e valida um SKILL.md inteiro. Nunca lança: problemas vão em [Parsed.errors]. */
    fun parse(markdown: String): Parsed {
        val m = FM_RX.find(markdown)
            ?: return Parsed("", "", null, emptyList(), emptyMap(), markdown.trim(),
                listOf("O SKILL.md precisa começar com um frontmatter YAML entre linhas '---' (com name e description)."))
        val errors = mutableListOf<String>()
        val raw = readYaml(m.groupValues[1], errors)
        val body = markdown.substring(m.range.last + 1).trim()
        val unknown = raw.keys - ALLOWED_KEYS
        if (unknown.isNotEmpty()) errors += "Chave(s) não permitida(s) no frontmatter: ${unknown.joinToString()}. Permitidas: ${ALLOWED_KEYS.joinToString()}."
        val name = (raw["name"] as? String).orEmpty().trim()
        val description = (raw["description"] as? String).orEmpty().trim()
        when {
            name.isEmpty() -> errors += "Falta o campo 'name'."
            name.length > NAME_MAX -> errors += "'name' tem ${name.length} caracteres (máximo $NAME_MAX)."
            !NAME_RX.matches(name) -> errors += "'name' inválido (\"$name\"): use só minúsculas, números e hífens (ex.: meu-relatorio)."
            "anthropic" in name || "claude" in name -> errors += "'name' não pode conter as palavras reservadas \"anthropic\" ou \"claude\"."
        }
        when {
            description.isEmpty() -> errors += "Falta o campo 'description' (diga o que a skill faz e quando usar)."
            description.length > DESCRIPTION_MAX -> errors += "'description' tem ${description.length} caracteres (máximo $DESCRIPTION_MAX)."
            '<' in description || '>' in description -> errors += "'description' não pode ter os caracteres < ou > (tags XML/HTML)."
        }
        when (val comp = raw["compatibility"]) {
            null -> Unit
            is String -> if (comp.trim().length > COMPATIBILITY_MAX) errors += "'compatibility' tem ${comp.trim().length} caracteres (máximo $COMPATIBILITY_MAX)."
            else -> errors += "'compatibility' deve ser um texto."
        }
        if (XML_RX.containsMatchIn(name)) errors += "'name' não pode ter tags XML/HTML."
        if (body.isBlank()) errors += "O corpo do SKILL.md (instruções depois do frontmatter) está vazio."
        val tools = when (val t = raw["allowed-tools"]) {
            is String -> t.split(Regex("[,\\s]+")).filter { it.isNotBlank() }
            is List<*> -> t.map { it.toString() }
            else -> emptyList()
        }
        val metadata = when (val md = raw["metadata"]) {
            null -> emptyMap()
            is Map<*, *> -> md.entries.associate { it.key.toString() to it.value.toString() }
            else -> { errors += "'metadata' deve ser um mapa (chave: valor)."; emptyMap() }
        }
        val license = (raw["license"] as? String)?.trim()?.ifBlank { null }
        val sessionId = (raw["session"] as? String)?.trim()?.ifBlank { null }
        return Parsed(name, description, license, tools, metadata, body, errors, sessionId)
    }

    /** Valores: String, List<String> ou Map<String,String>. */
    private fun readYaml(text: String, errors: MutableList<String>): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        val lines = text.lines()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.isBlank() || line.trimStart().startsWith("#")) { i++; continue }
            if (line.first().isWhitespace()) { errors += "Linha indentada fora de uma chave no frontmatter: \"${line.trim().take(60)}\"."; i++; continue }
            val kv = KEY_RX.find(line)
            if (kv == null) { errors += "Linha inválida no frontmatter: \"${line.trim().take(60)}\"."; i++; continue }
            val key = kv.groupValues[1]
            val v = kv.groupValues[2].trim()
            if (key in out) errors += "Chave repetida no frontmatter: $key."
            i++
            val child = mutableListOf<String>()
            while (i < lines.size && (lines[i].isBlank() || lines[i].first().isWhitespace())) { child += lines[i]; i++ }
            while (child.isNotEmpty() && child.last().isBlank()) child.removeAt(child.lastIndex)
            out[key] = when {
                v.startsWith("|") || v.startsWith(">") -> {
                    val parts = child.map { it.trim() }
                    if (v.startsWith("|")) parts.joinToString("\n") else parts.joinToString(" ").replace(Regex(" {2,}"), " ")
                }
                v.startsWith("[") && v.endsWith("]") -> v.substring(1, v.length - 1).split(',').map { unquote(it.trim()) }.filter { it.isNotEmpty() }
                v.isEmpty() && child.any { it.trim().startsWith("- ") } -> child.filter { it.isNotBlank() }.map { unquote(it.trim().removePrefix("-").trim()) }
                v.isEmpty() && child.isNotEmpty() -> child.filter { it.isNotBlank() }.associate { c ->
                    val ckv = KEY_RX.find(c.trim())
                    if (ckv == null) { errors += "Item inválido em '$key': \"${c.trim().take(60)}\"."; "" to "" }
                    else ckv.groupValues[1] to unquote(ckv.groupValues[2].trim())
                }.filterKeys { it.isNotEmpty() }
                else -> unquote((listOf(v) + child.map { it.trim() }).joinToString(" ").trim())
            }
        }
        return out
    }

    private fun unquote(s: String): String =
        if (s.length >= 2 && ((s.startsWith('"') && s.endsWith('"')) || (s.startsWith('\'') && s.endsWith('\''))))
            s.substring(1, s.length - 1).replace("\\\"", "\"").replace("''", "'")
        else s
}
