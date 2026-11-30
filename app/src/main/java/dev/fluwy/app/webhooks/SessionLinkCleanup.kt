package dev.fluwy.app.webhooks

/**
 * Gatilhos ligados a um chat (webhook de chat, gatilho por poll e agendamento com sessão de origem) somem junto com o
 * chat; os webhooks de poll `gat_<id>` criados só para eles também, quando nada mais os usa. Planejamento puro (JVM).
 */
object SessionLinkCleanup {
    data class Link(val id: String, val sessionId: String?, val slug: String = "")
    data class Plan(val chatTriggerIds: Set<String>, val pollTriggerIds: Set<String>, val scheduledIds: Set<String>, val hookSlugs: Set<String>) {
        val empty get() = chatTriggerIds.isEmpty() && pollTriggerIds.isEmpty() && scheduledIds.isEmpty() && hookSlugs.isEmpty()
    }

    const val POLL_PREFIX = "gat_"

    /**
     * [gone] diz se uma sessão não existe mais. [hooks] = slugs do Hub; [flowSlugs] = slugs usados por fluxos.
     * Sessão vazia/nula nunca conta como apagada (gatilho criado na tela sem conversa).
     */
    fun plan(gone: (String) -> Boolean, chatTriggers: List<Link>, pollTriggers: List<Link>, scheduled: List<Link>,
             hooks: List<String>, flowSlugs: Set<String>): Plan {
        fun dead(l: Link) = !l.sessionId.isNullOrBlank() && gone(l.sessionId)
        val chats = chatTriggers.filter(::dead).map { it.id }.toSet()
        val polls = pollTriggers.filter(::dead).map { it.id }.toSet()
        val sched = scheduled.filter(::dead).map { it.id }.toSet()
        val stillUsed = chatTriggers.filter { it.id !in chats }.map { it.slug }.toSet() + flowSlugs
        val slugs = hooks.filter { it.startsWith(POLL_PREFIX) && it !in stillUsed }.toSet()
        return Plan(chats, polls, sched, slugs)
    }
}
