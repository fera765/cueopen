package dev.fluwy.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fluwy.app.ui.theme.Fluwy
import dev.fluwy.app.voice.dictation.Dictation

/** Idiomas oferecidos no chip da caixa de ditado (tocar alterna). */
val DICTATION_LANGS = listOf("pt-BR", "pt-PT", "en-US", "es-ES")

/** Caixa de gravação do ditado: onda de nível, texto parcial ao vivo, X / Pausa / Enviar. */
@Composable
fun DictationBox(
    d: Dictation, levels: List<Float>, lang: String, message: String?, needsPermission: Boolean,
    onClose: () -> Unit, onPause: () -> Unit, onResume: () -> Unit, onSend: () -> Unit, onLang: () -> Unit, onGrant: () -> Unit,
) {
    val c = Fluwy.c
    val recording = d.state == Dictation.State.RECORDING
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface2).padding(horizontal = 10.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Mic, null, tint = if (recording) c.accent else c.ink2, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                when { needsPermission -> "Microfone"; recording -> "Ouvindo…"; else -> "Pausado — toque no microfone para continuar" },
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.ink2, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(lang, fontSize = 11.sp, color = c.ink2, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onLang).padding(horizontal = 6.dp, vertical = 2.dp))
            IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) { Icon(Icons.Rounded.Close, "Fechar e descartar", Modifier.size(18.dp)) }
        }
        if (needsPermission) {
            Text("O Fluwy usa o microfone só para transcrever o que você dita. O áudio não é gravado nem enviado ao agente.", fontSize = 12.sp, color = c.ink)
            Spacer(Modifier.height(6.dp))
            Text("Permitir microfone", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.accent,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onGrant).padding(6.dp))
            return@Column
        }
        if (recording) {
            Row(Modifier.fillMaxWidth().height(28.dp).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                levels.forEach { l ->
                    Box(Modifier.weight(1f).height((4 + 16 * l).dp).clip(RoundedCornerShape(2.dp)).background(c.accent))
                }
            }
        }
        val text = message ?: d.preview.ifBlank { if (recording) "Fale naturalmente; o texto aparece aqui." else "" }
        if (text.isNotBlank()) Text(text, fontSize = 13.sp, color = if (message != null) c.err else c.ink, maxLines = 4, overflow = TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (recording) IconButton(onClick = onPause) { Icon(Icons.Rounded.Pause, "Pausar e inserir texto") }
            else IconButton(onClick = onResume) { Icon(Icons.Rounded.Mic, "Continuar ditado") }
            IconButton(onClick = onSend, enabled = d.preview.isNotBlank() || !recording) { Icon(Icons.Rounded.ArrowUpward, "Enviar") }
        }
    }
}
