package dev.fluwy.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.fluwy.app.agent.cards.CardsView
import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.ui.theme.Fluwy

/** Tela cheia dos cards (muitos itens): grade com busca e filtro por fonte; tocar num selecionável escolhe e volta ao chat. */
@Composable
fun ResultCardsFull(item: ChatItem.Cards, selectable: Boolean, onDismiss: () -> Unit, onSelect: (Int) -> Unit, onOpen: (String) -> Unit) {
    val c = Fluwy.c
    var query by remember { mutableStateOf("") }
    var source by remember { mutableStateOf<String?>(null) }
    val sources = remember(item.id) { CardsView.sources(item.items) }
    val shown = remember(item.items, query, source) { CardsView.filter(item.items, query, source) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(c.bg).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.title.ifBlank { "Resultados" } + " (${shown.size}/${item.items.size})", fontSize = 16.sp, color = c.ink, modifier = Modifier.weight(1f))
                IconButton(onDismiss) { Icon(Icons.Rounded.Close, "Fechar", tint = c.ink2) }
            }
            FluwyField(query, { query = it }, "Buscar nos resultados", Modifier.fillMaxWidth())
            if (sources.size > 1) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(listOf<String?>(null) + sources) { s ->
                    val on = source == s
                    Text(s ?: "Todos", fontSize = 12.sp, color = if (on) c.accent else c.ink2,
                        modifier = Modifier.clip(CircleShape).background(if (on) c.accentSoft else c.surface2).clickable { source = s }.padding(horizontal = 10.dp, vertical = 6.dp))
                }
            }
            if (shown.isEmpty()) Text("Nada encontrado.", color = c.ink3, fontSize = 13.sp)
            var detail by remember { mutableStateOf<Int?>(null) }
            LazyVerticalGrid(GridCells.Adaptive(160.dp), Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(shown, key = { it.index }) { (n, e) ->
                    ResultCardTile(item, n, e, Modifier.fillMaxWidth(), selectable,
                        onClick = { detail = n }, onOpen = { onOpen(e.url) }, onSelect = { onSelect(n) })
                }
            }
            detail?.let { n -> item.items.getOrNull(n)?.let { e ->
                CardDetailDialog(item, n, e, selectable, onDismiss = { detail = null }, onOpen = { onOpen(e.url) }, onSelect = { detail = null; onSelect(n) })
            } }
        }
    }
}
