package dev.fluwy.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import dev.fluwy.app.data.Session
import dev.fluwy.app.ui.theme.Fluwy
import kotlinx.coroutines.launch

/** Item fixo do Fluwy no topo da barra lateral: não entra na seleção em lote e não pode ser excluído. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FluwyChatRow(s: Session?, onOpen: () -> Unit) {
    val c = Fluwy.c
    val app = FluwyApp.instance
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.accentSoft.copy(alpha = if (c.dark) 0.18f else 0.6f))
            .combinedClickable(onClick = onOpen, onLongClick = { menu = true })
            .padding(horizontal = 8.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(22.dp), tint = c.accent)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(FluwyChat.TITLE, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                val last = s?.items?.lastOrNull()?.let { previewOf(it) }.orEmpty().ifBlank { "Assistente do app" }
                Text(last, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = c.ink3)
            }
            if (s != null) StatusDot(s.status)
            IconButton({ menu = true }, Modifier.size(32.dp)) { Icon(Icons.Rounded.MoreVert, "Opções", Modifier.size(18.dp), tint = c.ink3) }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Limpar conversa", color = c.err) }, leadingIcon = { Icon(Icons.Rounded.DeleteSweep, null, tint = c.err) }, onClick = {
                menu = false; confirm = true
            })
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Limpar conversa do Fluwy?") },
        text = { Text("Apaga as mensagens, o contexto, as notas e o plano deste chat. Memórias gerais e outros chats continuam.") },
        confirmButton = { TextButton({
            confirm = false
            app.applicationScope.launch(kotlinx.coroutines.Dispatchers.Main) { app.agent.clearFluwyChat() }
        }) { Text("Limpar", color = c.err) } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancelar") } },
    )
}

/** Abre o chat do Fluwy (garante que ele existe). */
internal fun openFluwyChat(nav: androidx.navigation.NavController) {
    FluwyApp.instance.store.update { FluwyChat.ensure(it) }
    nav.navigate("chat/${FluwyChat.ID}") { launchSingleTop = true }
}
