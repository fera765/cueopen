package dev.fluwy.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fluwy.app.ui.theme.Fluwy

/** "Criar com IA": pede a descrição da skill; [onCreate] recebe o texto (o chamador inicia o skill-creator). */
@Composable
fun SkillCreatorDialog(initial: String = "", onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Criar skill com IA") },
        text = {
            Column {
                Text("O skill-creator segue o processo da Anthropic: entende o pedido (pergunta só o essencial), escreve os testes primeiro, gera a skill mínima, compara com e sem a skill em contexto separado e só instala se passar em todos.",
                    fontSize = 13.sp, color = Fluwy.c.ink2)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(text, { text = it }, placeholder = { Text("O que a skill deve fazer e quando usar") }, minLines = 3, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onCreate(text.trim()) }) { Text("Criar") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancelar") } })
}
