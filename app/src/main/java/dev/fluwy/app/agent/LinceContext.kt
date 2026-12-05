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
}
