package dev.fluwy.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.agent.SelectModel
import dev.fluwy.app.agent.answerSelect
import dev.fluwy.app.agent.dismissSelect
import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.ui.theme.Fluwy

/**
 * Lista dinâmica do `ask_select`: busca, "Selecionar todos" (sobre os itens filtrados), contador e Confirmar.
 * LazyColumn com altura limitada: centenas de contatos sem travar. Depois de confirmado vira o chip "Selecionados: N".
 */
@Composable
fun SelectCard(item: ChatItem.Select, sessionId: String?) {
    val c = Fluwy.c
    if (item.state != "pending" || sessionId == null) {
        val txt = if (item.state == "dismissed") "Seleção cancelada" else "Selecionados: ${item.selected.size}"
        Row(Modifier.clip(RoundedCornerShape(50)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CheckCircle, null, Modifier.size(16.dp), tint = if (item.state == "dismissed") c.ink3 else c.ok)
            Spacer(Modifier.width(6.dp)); Text("${item.title} · $txt", fontSize = 13.sp, color = c.ink2)
        }
        return
    }
    var query by remember(item.id) { mutableStateOf("") }
    var selected by remember(item.id) { mutableStateOf(emptySet<String>()) }
    val visible = remember(item.id, query) { SelectModel.filter(item.items, query) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(20.dp)).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(item.title, Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
            IconButton({ FluwyApp.instance.agent.dismissSelect(sessionId, item) }, Modifier.size(32.dp)) { Icon(Icons.Rounded.Close, "Fechar", tint = c.ink2) }
        }
        if (item.items.size > 8) FluwyField(query, { query = it }, "Buscar")
        if (item.multi) Row(Modifier.fillMaxWidth().clickable { selected = SelectModel.toggleAll(selected, visible) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(visible.isNotEmpty() && selected.containsAll(visible.map { it.id }), { selected = SelectModel.toggleAll(selected, visible) })
            Text("Selecionar todos (${visible.size})", fontSize = 14.sp, color = c.ink2)
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
            items(visible, key = { it.id }) { o ->
                val on = o.id in selected
                fun toggle() { selected = if (!item.multi) setOf(o.id) else if (on) selected - o.id else selected + o.id }
                Row(Modifier.fillMaxWidth().clickable { toggle() }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (item.multi) Checkbox(on, { toggle() }) else RadioButton(on, { toggle() })
                    Column(Modifier.weight(1f)) {
                        Text(o.label, fontSize = 15.sp, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (o.sub.isNotBlank()) Text(o.sub, fontSize = 12.sp, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${selected.size} selecionado(s)", Modifier.weight(1f), fontSize = 13.sp, color = c.ink3)
            Button({ FluwyApp.instance.agent.answerSelect(sessionId, item, selected) }, enabled = selected.isNotEmpty()) { Text("Confirmar") }
        }
    }
}
