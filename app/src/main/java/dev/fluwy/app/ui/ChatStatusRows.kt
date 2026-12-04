package dev.fluwy.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fluwy.app.data.StepStatus
import dev.fluwy.app.ui.theme.Fluwy

/** Cabeçalho de um bloco de passos agrupados: status, contagem e seta para abrir/fechar (48 dp de alvo, TalkBack). */
@Composable
internal fun StepGroupHeader(g: StepGrouping.Group, open: Boolean, onToggle: () -> Unit) {
    val c = Fluwy.c
    val rot by animateFloatAsState(if (open) 180f else 0f, label = "grp")
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(bottom = 4.dp).clip(RoundedCornerShape(14.dp)).background(c.surface2)
        .clickable(role = Role.Button, onClickLabel = if (open) "Recolher passos" else "Mostrar passos", onClick = onToggle)
        .semantics { stateDescription = if (open) "aberto" else "recolhido" }
        .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        when (g.status) {
            StepStatus.RUNNING -> PulsingDot(c.accent)
            StepStatus.ERROR -> Icon(Icons.Rounded.ErrorOutline, null, Modifier.size(18.dp), tint = c.err)
            StepStatus.OK -> Icon(Icons.Rounded.CheckCircle, null, Modifier.size(18.dp), tint = c.ok)
        }
        Spacer(Modifier.width(8.dp))
        Text(g.label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Icon(Icons.Rounded.ExpandMore, null, Modifier.size(20.dp).rotate(rot), tint = c.ink3)
    }
}

/** Estado "Parado" com ação clara: continuar de onde parou. */
@Composable
internal fun StoppedRow(onContinue: () -> Unit) {
    val c = Fluwy.c
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(14.dp)).background(c.surface2).padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Rounded.StopCircle, null, Modifier.size(18.dp), tint = c.ink2)
        Text("Parado. Envie uma mensagem ou continue.", fontSize = 14.sp, color = c.ink2, modifier = Modifier.weight(1f))
        TextButton(onClick = onContinue, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Continuar")
        }
    }
}
