package dev.fluwy.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fluwy.app.data.ChatVisibility
import dev.fluwy.app.ui.theme.Fluwy

/** Seleção de card mostrada como chip (o texto completo vai só para o modelo). */
@Composable
internal fun SelectionChip(label: String) {
    val c = Fluwy.c
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.CenterEnd) {
        Text("✓ $label", fontSize = 12.sp, color = c.accent, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 300.dp).clip(CircleShape).background(c.accentSoft).padding(horizontal = 12.dp, vertical = 6.dp))
    }
}

/** Evento que acordou a conversa (webhook/WhatsApp/gatilho): só a origem, o remetente e a mensagem capturada. */
@Composable
internal fun EventCard(v: ChatVisibility.View.Event) {
    val c = Fluwy.c
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(12.dp)).background(c.surface2).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(v.source + if (v.sender.isNotBlank()) " · ${v.sender}" else "", fontSize = 11.sp, color = c.ink3, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (v.text.isNotBlank()) Text(v.text, fontSize = 13.sp, color = c.ink, maxLines = 6, overflow = TextOverflow.Ellipsis)
    }
}
