package dev.fluwy.app.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.fluwy.app.ui.theme.Fluwy

/**
 * Ações da mensagem do usuário: Copiar e Editar. Botões de 40 dp (alvo de toque acessível) com descrição para o TalkBack.
 * Editar só aparece quando a tela fornece o callback (a lógica de edição/revert fica no agente).
 */
@Composable
internal fun UserMessageActions(text: String, onEdit: (() -> Unit)?) {
    val ctx = LocalContext.current
    val tint = Fluwy.c.ink3
    Row {
        IconButton(onClick = { copyText(ctx, text) }, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copiar mensagem", tint = tint, modifier = Modifier.size(16.dp))
        }
        if (onEdit != null) IconButton(onClick = onEdit, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Rounded.Edit, contentDescription = "Editar mensagem", tint = tint, modifier = Modifier.size(16.dp))
        }
    }
}
