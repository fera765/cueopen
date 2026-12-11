package dev.fluwy.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.agent.clearFluwyChat
import dev.fluwy.app.data.FluwyChat
import dev.fluwy.app.ui.theme.Fluwy
import kotlinx.coroutines.launch

/** Confirmação de "Limpar conversa" do chat do Fluwy (aberta por toque longo no cartão do topo da barra lateral). */
@Composable
internal fun ClearFluwyChatDialog(onDismiss: () -> Unit) {
    val c = Fluwy.c
    val app = FluwyApp.instance
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Limpar conversa do Fluwy?") },
        text = { Text("Apaga as mensagens, o contexto, as notas e o plano deste chat. Memórias gerais e outros chats continuam.") },
        confirmButton = { TextButton({
            onDismiss()
            app.applicationScope.launch(kotlinx.coroutines.Dispatchers.Main) { app.agent.clearFluwyChat() }
        }) { Text("Limpar", color = c.err) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } },
    )
}

/** Abre o chat do Fluwy (garante que ele existe). */
internal fun openFluwyChat(nav: androidx.navigation.NavController) {
    FluwyApp.instance.store.update { FluwyChat.ensure(it) }
    // Sem launchSingleTop: vindo de outro chat a rota "chat/{id}" seria reaproveitada e o chat do Fluwy não abria.
    if (nav.currentBackStackEntry?.arguments?.getString("id") == FluwyChat.ID) return
    nav.navigate("chat/${FluwyChat.ID}")
}

/** Abre o estúdio de vídeo HyperFrames (garante que o chat fixo existe). */
internal fun openVideoChat(nav: androidx.navigation.NavController) {
    FluwyApp.instance.store.update { dev.fluwy.app.data.VideoChat.ensure(it) }
    if (nav.currentBackStackEntry?.arguments?.getString("id") == dev.fluwy.app.data.VideoChat.ID) return
    nav.navigate("chat/${dev.fluwy.app.data.VideoChat.ID}")
}
