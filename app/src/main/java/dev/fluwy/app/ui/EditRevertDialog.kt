package dev.fluwy.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.agent.RevertPreview
import dev.fluwy.app.agent.editAndResend
import dev.fluwy.app.agent.previewRevert
import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.ui.theme.Fluwy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Editar uma mensagem já enviada: mostra o texto para edição e, antes de confirmar, o que será desfeito
 * (mensagens, arquivos) e as ações externas que NÃO podem ser desfeitas. Confirmar reverte e reenvia.
 */
@Composable
internal fun EditRevertDialog(sessionId: String, item: ChatItem.User, onDismiss: () -> Unit) {
    val app = FluwyApp.instance
    val c = Fluwy.c
    var text by remember(item.id) { mutableStateOf(item.text) }
    var preview by remember(item.id) { mutableStateOf<RevertPreview?>(null) }
    var loaded by remember(item.id) { mutableStateOf(false) }
    var error by remember(item.id) { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(item.id) {
        preview = withContext(Dispatchers.IO) { runCatching { app.agent.previewRevert(sessionId, item.id) }.getOrNull() }
        loaded = true
    }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text("Editar mensagem") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FluwyField(text, { text = it }, "Mensagem", minLines = 3)
                val p = preview
                when {
                    !loaded -> Text("Verificando o que será desfeito…", fontSize = 12.sp, color = c.ink3)
                    p == null -> Text("Esta mensagem é anterior aos pontos de restauração: não dá para reverter.", fontSize = 13.sp, color = c.accent)
                    else -> {
                        Text("Ao reenviar, a conversa volta ao estado anterior a esta mensagem: ${p.itemsRemoved} item(ns) do chat saem; " +
                            "${p.filesRestored} arquivo(s) voltam à versão anterior e ${p.filesDeleted} criado(s) depois são apagados. " +
                            "Plano, notas, gatilhos/agendas/fluxos criados aqui e memórias gravadas depois também são desfeitos.",
                            fontSize = 13.sp, color = c.ink)
                        if (p.filesNotRestored.isNotEmpty()) Text("Sem cópia (grandes demais), ficam como estão: " +
                            p.filesNotRestored.take(8).joinToString() + if (p.filesNotRestored.size > 8) "…" else "", fontSize = 12.sp, color = c.ink2)
                        if (p.externalActions.isNotEmpty()) Text("Estas ações externas não serão desfeitas: " +
                            p.externalActions.joinToString("; "), fontSize = 13.sp, color = c.accent)
                    }
                }
                error?.let { Text(it, fontSize = 12.sp, color = c.accent) }
            }
        },
        confirmButton = {
            TextButton(enabled = loaded && preview != null && text.isNotBlank(), onClick = {
                val t = text.trim()
                scope.launch {
                    val err = withContext(Dispatchers.IO) { runCatching { app.agent.editAndResend(sessionId, item.id, t) }.getOrElse { it.message ?: "falha ao reverter" } }
                    if (err == null) onDismiss() else error = err
                }
            }) { Text("Reverter e reenviar") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } })
}
