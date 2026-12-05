package dev.fluwy.app.agent

import dev.fluwy.app.data.KnowledgeItem
import dev.fluwy.app.data.MemoryItem
import dev.fluwy.app.data.Session
import dev.fluwy.app.agent.memfiles.SensitiveText
import java.security.MessageDigest

/**
 * Lince Context: uma camada de consulta e política sobre as fontes já existentes do app.
 * Não duplica memória: Notes continuam locais ao workspace; memórias estruturadas são a base durável;
 * Knowledge permanece documental. Compartilhamento entre chats só acontece por global aprovado ou
 * por um grupo determinístico de seção/projeto/time, nunca por semelhança de título ou conteúdo.
 */
internal object LinceContext {
    const val MAX_NOTES_CHARS = 64_000

    data class Snapshot(
        val memories: List<MemoryItem>,
        val knowledge: List<KnowledgeItem>,
        val notes: String,
        val sharedGroupId: String?,
    )

    /** Retorna uma chave compartilhada somente quando existe um vínculo explícito no modelo de sessão. */
    fun sharedGroupId(session: Session?, sessions: List<Session>): String? {
        if (session == null) return null
        var owner: Session = session
        val visited = HashSet<String>()
        visited += owner.id
        repeat(8) {
            val parent = owner.squadParentId?.let { id -> sessions.firstOrNull { it.id == id } } ?: return@repeat
            if (!visited.add(parent.id)) return@repeat
            owner = parent
        }
        val section = session.sectionId ?: owner.sectionId
        if (!section.isNullOrBlank()) return "section:$section"
        val project = owner.squadProject?.takeIf { it.isNotBlank() }
            ?: session.squadProject?.takeIf { it.isNotBlank() }
        if (project != null) return "project:${sha256(project.trimEnd('/').replace('\\', '/'))}"
        // Workers do share a team workspace even before the project path has been assigned.
        return if (session.squadParentId != null) "squad:${owner.id}" else null
    }

    /** Um escopo de grupo só é visível ao mesmo grupo; memórias privadas nunca viram globais por acidente. */
    fun visible(item: MemoryItem, agentId: String?, sharedGroupId: String?): Boolean = when {
        item.shareGroupId != null -> item.shareGroupId == sharedGroupId
        item.agentId == null -> true
        else -> item.agentId == agentId
    }

    /** Projeta dados legados para o contexto sem e-mails, telefones, documentos ou segredos conhecidos. */
    fun sanitizeMemory(item: MemoryItem): MemoryItem = item.copy(
        text = SensitiveText.scrub(item.text).take(500),
        title = SensitiveText.scrub(item.title).take(MemoryCurator.MAX_TITLE),
        tags = item.tags.map { SensitiveText.scrub(it).take(MemoryCurator.MAX_TAG_LEN) }.filter { it.isNotBlank() }.take(MemoryCurator.MAX_TAGS),
    )

    /** Valida Notes no momento da escrita; valores pessoais são mascarados e segredos recusados. */
    fun notesWriteError(text: String): String? = when {
        text.length > MAX_NOTES_CHARS -> "ERRO: NOTES.md pode ter no máximo $MAX_NOTES_CHARS caracteres. Resuma o estado e os próximos passos."
        SensitiveText.blockReason(text) != null -> "RECUSADO: NOTES.md parece conter ${SensitiveText.blockReason(text)}. Remova o dado sensível e tente novamente."
        else -> null
    }

    fun sanitizeNotes(text: String): String = SensitiveText.scrub(text).takeLast(MAX_NOTES_CHARS)

    /** Ao anexar, limpa também o conteúdo legado que já estava no arquivo antes de regravá-lo. */
    fun notesForWrite(existing: String, incoming: String, append: Boolean): String {
        val safeIncoming = sanitizeNotes(incoming)
        if (!append) return safeIncoming
        val safeExisting = sanitizeNotes(existing).trimEnd()
        return if (safeExisting.isBlank()) safeIncoming else "$safeExisting\n$safeIncoming"
    }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).take(12).joinToString("") { "%02x".format(it) }

    /**
     * Notes no prompt: preserva o começo (objetivo/estrutura) e o fim (estado mais recente). Cortar só o fim
     * fazia o agente perder o objetivo da tarefa quando o NOTES.md crescia.
     */
    fun notesForPrompt(notes: String, maxChars: Int): String {
        if (maxChars <= 0) return ""
        if (notes.length <= maxChars) return notes
        val marker = "\n…(trecho intermediário omitido; use notes_read para o texto completo)…\n"
        val room = (maxChars - marker.length).coerceAtLeast(0)
        val headLimit = room / 3
        val head = notes.take(headLimit).let { h -> h.lastIndexOf('\n').takeIf { it > headLimit / 2 }?.let { h.take(it) } ?: h }
        val tailLimit = room - head.length
        val tail = notes.takeLast(tailLimit).let { t -> t.indexOf('\n').takeIf { it in 0 until tailLimit / 2 }?.let { t.drop(it + 1) } ?: t }
        return head.trimEnd() + marker + tail.trimStart()
    }

    /**
     * Trecho de um documento do Knowledge mais ligado ao pedido. Antes entrava sempre o começo do documento,
     * mesmo quando a resposta estava no meio. Sem termos em comum, mantém o começo (introdução).
     */
    fun bestPassage(content: String, query: String, limit: Int): String {
        if (limit <= 0) return ""
        if (content.length <= limit) return content
        val terms = MemoryCurator.terms(query)
        if (terms.isEmpty()) return content.take(limit)
        val paragraphs = content.split(Regex("\n\\s*\n")).filter { it.isNotBlank() }
        if (paragraphs.size < 2) return content.take(limit)
        val scores = paragraphs.map { p -> MemoryCurator.terms(p).count { it in terms } }
        var best = -1; var bestScore = 0; var bestEnd = 0
        for (start in paragraphs.indices) {
            var len = 0; var score = 0; var end = start
            while (end < paragraphs.size && len + paragraphs[end].length + 2 <= limit) {
                len += paragraphs[end].length + 2; score += scores[end]; end++
            }
            if (end == start) { end = start + 1; score = scores[start] }
            if (score > bestScore) { best = start; bestScore = score; bestEnd = end }
        }
        if (best < 0) return content.take(limit)
        val body = paragraphs.subList(best, bestEnd).joinToString("\n\n").take(limit)
        return if (best == 0) body else "…\n$body".take(limit)
    }
}
