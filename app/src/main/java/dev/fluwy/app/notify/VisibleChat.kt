package dev.fluwy.app.notify

/**
 * Chat que o usuário está vendo agora (tela da conversa resumida). Com o app em primeiro plano, avisos desse chat
 * não vão para a bandeja — ele já vê tudo na tela. Outros chats/tipos e app em segundo plano/tela bloqueada notificam.
 */
object VisibleChat {
    @Volatile var sessionId: String? = null; private set

    fun shown(id: String) { sessionId = id; NotificationCenter.markRead(id) }
    fun hidden(id: String) { if (sessionId == id) sessionId = null }

    /** Regra pura: suprimir o aviso do sistema? */
    fun suppress(foreground: Boolean, visible: String?, sessionId: String?, route: String?): Boolean =
        foreground && visible != null && (sessionId == visible || route == "chat/$visible")
}
