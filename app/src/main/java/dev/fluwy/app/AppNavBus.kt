package dev.fluwy.app

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/** Pedidos de navegação vindos de fora da UI (ex.: o agente Fluwy); a MainActivity observa e navega. */
object AppNavBus {
    private val _routes = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val routes: SharedFlow<String> = _routes
    fun go(route: String): Boolean = _routes.tryEmit(route)
}
