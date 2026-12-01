package dev.fluwy.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.data.ChatVisibility
import dev.fluwy.app.data.Session
import dev.fluwy.app.ui.theme.Fluwy

/** 👍/👎 na última resposta do agente: estado persistido por mensagem; 👎 pergunta (opcional) "o que faltou?". */
@Composable
internal fun FeedbackButtons(session: Session) {
    val c = Fluwy.c
    val msgIndex = session.items.indexOfLast { it is ChatItem.Assistant }
    val msg = session.items.getOrNull(msgIndex) as? ChatItem.Assistant ?: return
    val store = FluwyApp.instance.agent.feedback
    val all by store.all.collectAsState()
    val current = all[msg.id]?.rating ?: 0
    var asking by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val request = remember(session.id, msg.id) {
        session.items.take(msgIndex).lastOrNull { it is ChatItem.User }?.let { ChatVisibility.visibleText((it as ChatItem.User).text) }.orEmpty()
    }
    fun rate(r: Int, n: String = "") = store.rate(msg.id, session.id, r, n, request)
    listOf(1 to "👍", -1 to "👎").forEach { (r, emoji) ->
        Box(Modifier.size(30.dp).clip(CircleShape).clickable { if (r < 0 && current != -1) asking = true else rate(r) }, contentAlignment = Alignment.Center) {
            Text(emoji, fontSize = 15.sp, modifier = Modifier.alpha(if (current == r) 1f else 0.45f))
        }
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("O que faltou?") },
        text = { FluwyField(note, { note = it.take(240) }, "Opcional — não inclua senhas ou dados pessoais", minLines = 2) },
        confirmButton = { TextButton({ rate(-1, note); note = ""; asking = false }) { Text("Enviar", color = c.accent) } },
        dismissButton = { TextButton({ asking = false }) { Text("Cancelar") } },
    )
}
