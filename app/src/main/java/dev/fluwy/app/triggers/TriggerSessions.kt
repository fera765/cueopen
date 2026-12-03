package dev.fluwy.app.triggers

/**
 * Vínculo gatilho ↔ conversa (Kotlin puro). Regras:
 * - o id gravado é sempre o id COMPLETO da conversa DONA (sobe pela cadeia de squadParentId: worker/membro → coordenador),
 *   porque workers são apagados ao fim da tarefa e isso levava o gatilho junto;
 * - ids curtos (ex.: "5137f098", como aparecem nos logs) resolvem para o id completo quando o prefixo é único;
 * - a busca "gatilhos desta conversa" casa pela conversa dona, não pelo id literal.
 */
object TriggerSessions {
    const val MIN_PREFIX = 6

    /** Id completo para [id] (exato, ou prefixo único com ≥ [MIN_PREFIX] caracteres); null se não existir. */
    fun resolve(id: String?, known: Collection<String>): String? {
        val k = id?.trim().orEmpty(); if (k.isEmpty()) return null
        if (k in known) return k
        if (k.length < MIN_PREFIX) return null
        return known.filter { it.startsWith(k, ignoreCase = true) }.singleOrNull()
    }

    /** Conversa dona: sobe por [parentOf] (squadParentId) até a raiz, com proteção contra ciclos. */
    fun owner(id: String, parentOf: (String) -> String?): String {
        var cur = id; val seen = HashSet<String>()
        while (seen.add(cur)) { val p = parentOf(cur)?.takeIf { it.isNotBlank() } ?: return cur; cur = p }
        return cur
    }

    /** Id canônico a gravar: resolve curto→completo e sobe até a dona. */
    fun canonical(id: String, known: Collection<String>, parentOf: (String) -> String?): String =
        owner(resolve(id, known) ?: id, parentOf)

    /** O gatilho gravado com [triggerSid] pertence à conversa [sessionId]? */
    fun sameScope(triggerSid: String?, sessionId: String, known: Collection<String>, parentOf: (String) -> String?): Boolean {
        if (triggerSid.isNullOrBlank()) return false
        if (triggerSid == sessionId) return true
        return canonical(triggerSid, known, parentOf) == canonical(sessionId, known, parentOf)
    }
}
