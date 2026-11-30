package dev.fluwy.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fluwy.app.ui.theme.Fluwy

/** Peças visuais do modal "Novo gatilho": título de etapa, seletor segmentado, lista de opções, dropdown e chips. */

@Composable
internal fun StepTitle(n: Int, text: String) {
    val c = Fluwy.c
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
        Box(Modifier.size(20.dp).clip(RoundedCornerShape(10.dp)).background(c.accentSoft), contentAlignment = Alignment.Center) {
            Text("$n", fontSize = 11.sp, color = c.accent, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
    }
}

/** Seletor segmentado de largura total; rótulos curtos, sem cortes (quebram em 2 linhas se precisar). */
@Composable
internal fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val c = Fluwy.c
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).border(1.dp, c.line, RoundedCornerShape(10.dp)).background(c.surface2).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        options.forEachIndexed { i, o ->
            val on = i == selected
            Box(Modifier.weight(1f).heightIn(min = 36.dp).clip(RoundedCornerShape(8.dp)).background(if (on) c.surface else c.surface2)
                .clickable { onSelect(i) }.padding(horizontal = 4.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                Text(o, fontSize = 12.sp, textAlign = TextAlign.Center, maxLines = 2, lineHeight = 14.sp,
                    color = if (on) c.accent else c.ink2, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

data class PickItem(val key: String, val title: String, val subtitle: String)

/** Lista vertical alinhada (ícone + nome + descrição em 1 linha), item selecionado destacado; busca se houver muitos. */
@Composable
internal fun PickList(items: List<PickItem>, selected: String, icon: ImageVector, empty: String, onPick: (String) -> Unit) {
    val c = Fluwy.c
    var q by remember(items) { mutableStateOf("") }
    if (items.isEmpty()) { Text(empty, fontSize = 12.sp, color = c.ink3); return }
    if (items.size > 5) FluwyField(q, { q = it.take(40) }, "Buscar")
    val shown = dev.fluwy.app.triggers.NewTriggerLogic.search(items, q) { it.title + " " + it.subtitle }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).border(1.dp, c.line, RoundedCornerShape(10.dp))) {
        shown.take(30).forEachIndexed { i, it ->
            val on = it.key == selected
            if (i > 0) HorizontalDivider(color = c.line)
            Row(Modifier.fillMaxWidth().background(if (on) c.accentSoft else c.surface).clickable { onPick(it.key) }.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(18.dp), tint = if (on) c.accent else c.ink3)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(it.title, fontSize = 13.sp, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                    if (it.subtitle.isNotBlank()) Text(it.subtitle, fontSize = 11.sp, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (on) Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = c.accent)
            }
        }
        if (shown.isEmpty()) Text("Nada encontrado.", fontSize = 12.sp, color = c.ink3, modifier = Modifier.padding(12.dp))
    }
}

/** Dropdown com borda de campo. */
@Composable
internal fun FluwyDropdown(label: String, value: String, options: List<Pair<String, String>>, onPick: (String) -> Unit) {
    val c = Fluwy.c
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).border(1.dp, c.line, RoundedCornerShape(10.dp)).background(c.surface)
            .clickable { open = true }.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 11.sp, color = c.ink3)
                Text(options.firstOrNull { it.first == value }?.second ?: "Escolher…", fontSize = 13.sp, color = if (value.isBlank()) c.ink3 else c.ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Rounded.ExpandMore, null, tint = c.ink3)
        }
        DropdownMenu(open, { open = false }) {
            options.forEach { (k, l) -> DropdownMenuItem({ Text(l, maxLines = 1, overflow = TextOverflow.Ellipsis) }, { onPick(k); open = false }) }
        }
    }
}

@Composable
internal fun IntervalChips(options: List<Pair<Int, String>>, selected: Int, onPick: (Int) -> Unit) {
    val c = Fluwy.c
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (s, l) ->
            FilterChip(s == selected, { onPick(s) }, { Text(l, fontSize = 12.sp, maxLines = 1, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                modifier = Modifier.weight(1f), colors = FilterChipDefaults.filterChipColors(selectedContainerColor = c.accentSoft, selectedLabelColor = c.accent))
        }
    }
}
