package dev.fluwy.app.webhooks

/**
 * Agrupamento do API Hub: cada webhook aparece DENTRO do grupo da sua API (whatsapp → WhatsApp; poll de Web API
 * gmail_x → Gmail; poll de conector gmail → Gmail). Sem grupo de APIs correspondente, o grupo vem da origem
 * (Web API/conector) ou do nome do webhook. Puro (JVM).
 */
object WebhookGrouping {
    /** Grupo de uma Web API: prefixo do slug antes do 1º "_" (whatsapp_send → whatsapp). */
    fun apiGroup(slug: String): String = slug.substringBefore('_').lowercase()

    fun hookGroup(h: HubWebhook): String = when {
        h.origin == HubWebhook.ORIGIN_WHATSAPP || h.slug == HubWebhook.WHATSAPP_SLUG -> "whatsapp"
        h.origin == HubWebhook.ORIGIN_POLL && h.pollKind == "webapi" && h.webApiSlug.isNotBlank() -> apiGroup(h.webApiSlug)
        h.origin == HubWebhook.ORIGIN_POLL && h.piece.isNotBlank() -> h.piece.substringAfterLast("piece-").substringAfterLast('/').lowercase()
        else -> apiGroup(h.slug)
    }

    fun label(key: String): String = when (key) {
        "whatsapp" -> "WhatsApp"; "gmail" -> "Gmail"; "github" -> "GitHub"; "youtube" -> "YouTube"
        else -> key.replace('-', ' ').replaceFirstChar { it.uppercase() }
    }

    data class Group(val key: String, val apis: List<String>, val hooks: List<HubWebhook>)

    /** Grupos na ordem: WhatsApp primeiro, depois por nome. Grupos com 1 API e sem webhook ficam soltos (key vazia). */
    fun groups(apiSlugs: List<String>, hooks: List<HubWebhook>): List<Group> {
        val byApi = apiSlugs.groupBy(::apiGroup)
        val byHook = hooks.groupBy(::hookGroup)
        val keys = (byApi.keys + byHook.keys).distinct()
        val grouped = keys.filter { k -> (byApi[k]?.size ?: 0) > 1 || byHook.containsKey(k) || k == "whatsapp" && byApi.containsKey(k) }
        val loose = keys.filterNot { it in grouped }.flatMap { byApi[it].orEmpty() }
        return grouped.sortedWith(compareBy({ it != "whatsapp" }, { label(it).lowercase() })).map { Group(it, byApi[it].orEmpty(), byHook[it].orEmpty()) } +
            listOfNotNull(loose.takeIf { it.isNotEmpty() }?.let { Group("", it, emptyList()) })
    }
}
