package dev.fluwy.app.notify

import dev.fluwy.app.SessionNotificationRouting
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Destino de toque de toda notificação (lógica pura, testável na JVM). Deep links:
 * `fluwy://chat/<id>?focus=<itemId>`, `fluwy://flow/<id>/run/<runId>`, `fluwy://task/<id>`, `fluwy://screen/<rota>`.
 */
object NotificationRouter {
    sealed interface Target {
        data class Chat(val id: String, val focus: String? = null) : Target
        data class Flow(val id: String, val runId: String? = null) : Target
        data class Task(val id: String) : Target
        data class Screen(val route: String) : Target
    }

    const val SCHEME = "fluwy"
    const val ACTION_OPEN = "dev.fluwy.OPEN_TARGET"

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun dec(s: String) = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)
    private fun clean(s: String?) = s?.trim()?.takeIf { it.isNotEmpty() }

    fun uri(t: Target): String = when (t) {
        is Target.Chat -> "$SCHEME://chat/${enc(t.id)}" + (clean(t.focus)?.let { "?focus=${enc(it)}" } ?: "")
        is Target.Flow -> "$SCHEME://flow/${enc(t.id)}" + (clean(t.runId)?.let { "/run/${enc(it)}" } ?: "")
        is Target.Task -> "$SCHEME://task/${enc(t.id)}"
        is Target.Screen -> "$SCHEME://screen/${t.route.split('/').joinToString("/") { enc(it) }}"
    }

    fun parse(uri: String?): Target? {
        val u = clean(uri) ?: return null
        val prefix = "$SCHEME://"
        if (!u.startsWith(prefix)) return null
        val rest = u.removePrefix(prefix)
        val pathPart = rest.substringBefore('?')
        val query = rest.substringAfter('?', "").split('&').filter { '=' in it }
            .associate { it.substringBefore('=') to dec(it.substringAfter('=')) }
        val seg = pathPart.split('/').filter { it.isNotEmpty() }.map(::dec)
        if (seg.size < 2) return null
        return when (seg[0]) {
            "chat" -> clean(seg[1])?.let { Target.Chat(it, clean(query["focus"])) }
            "flow" -> clean(seg[1])?.let { Target.Flow(it, if (seg.getOrNull(2) == "run") clean(seg.getOrNull(3)) else null) }
            "task" -> clean(seg[1])?.let { Target.Task(it) }
            "screen" -> Target.Screen(seg.drop(1).joinToString("/"))
            else -> null
        }
    }

    /** Destino padrão de uma notificação pela categoria/dados que ela carrega. */
    fun forPost(category: NotificationCenter.Category, sessionId: String?, route: String? = null, focus: String? = null,
                flowId: String? = null, runId: String? = null, taskId: String? = null): Target? {
        clean(flowId)?.let { return Target.Flow(it, runId) }
        clean(sessionId)?.let { return Target.Chat(it, if (category == NotificationCenter.Category.APPROVAL || category == NotificationCenter.Category.QUESTION) focus else null) }
        clean(taskId)?.let { return Target.Task(it) }
        clean(route)?.let { r -> return fromRoute(r) }
        return when (category) {
            NotificationCenter.Category.TRIGGER -> Target.Screen("scheduled")
            NotificationCenter.Category.FAILURE -> Target.Screen("error_logs")
            else -> null
        }
    }

    /** Converte rotas antigas do app ("chat/x", "workflow/x") no destino equivalente. */
    fun fromRoute(route: String): Target = when {
        route.startsWith("chat/") -> Target.Chat(route.removePrefix("chat/").substringBefore('?'))
        route.startsWith("workflow/") -> route.removePrefix("workflow/").let { Target.Flow(it.substringBefore('?'), it.substringAfter("run=", "").ifBlank { null }) }
        else -> Target.Screen(route)
    }

    /** Resultado da navegação: rota Compose, item a focar e aviso quando o destino não existe mais. */
    data class Nav(val route: String, val focus: String? = null, val warning: String? = null)

    fun resolve(t: Target, exists: (Target) -> Boolean): Nav {
        val ok = exists(t)
        return when (t) {
            is Target.Chat -> if (ok) Nav("chat/${enc(t.id)}", clean(t.focus)) else Nav("home", warning = "Esta conversa não existe mais.")
            is Target.Flow -> if (ok) Nav("workflow/${enc(t.id)}" + (clean(t.runId)?.let { "?run=${enc(it)}" } ?: "")) else Nav("workflows", warning = "Este fluxo não existe mais.")
            is Target.Task -> if (ok) Nav("scheduled/${enc(t.id)}") else Nav("scheduled", warning = "Esta tarefa não existe mais.")
            is Target.Screen -> Nav(t.route.ifBlank { "home" })
        }
    }

    /** requestCode/ID estável por destino (um PendingIntent por destino; sem hashCode()). */
    fun requestCode(t: Target): Int = SessionNotificationRouting.stableId(uri(t))
}

/** Item do chat a rolar/destacar ao abrir pela notificação (consumido uma vez pelo ChatScreen). */
object ChatFocus {
    val pending = kotlinx.coroutines.flow.MutableStateFlow<Pair<String, String>?>(null)
}
