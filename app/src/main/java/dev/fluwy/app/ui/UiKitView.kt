package dev.fluwy.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.StarHalf
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.agent.pageSpace
import dev.fluwy.app.data.ChatItem
import dev.fluwy.app.prompts.Prompts
import dev.fluwy.app.ui.theme.Fluwy
import dev.fluwy.app.uikit.UiBlock
import dev.fluwy.app.uikit.UiKit

/** Contexto dos blocos: de onde vêm os arquivos/páginas e para onde vai a resposta do usuário. */
class UiKitHost(
    val spaceId: String?,
    val nav: androidx.navigation.NavController?,
    val answers: Map<String, String>,
    /** blockId, título do bloco, valor escolhido. */
    val onAnswer: ((String, String, String) -> Unit)?,
)

/** Mensagem do chat criada pelo show_ui. */
@Composable
fun UiKitMessage(item: ChatItem.UiKit, sessionId: String?, nav: androidx.navigation.NavController?, onSend: ((String) -> Unit)?) {
    val c = Fluwy.c
    val app = FluwyApp.instance
    val space = remember(sessionId) { sessionId?.let { runCatching { app.agent.pageSpace(it) }.getOrDefault(it) } }
    val host = UiKitHost(space, nav, item.answers) { blockId, title, value ->
        if (sessionId != null && blockId !in item.answers) {
            app.store.replaceItem(sessionId, item.copy(answers = item.answers + (blockId to value)))
            val msg = Prompts.render("uikit.answer", mapOf("title" to title.ifBlank { item.title.ifBlank { "Painel" } }, "value" to value))
            onSend?.invoke(msg) ?: app.agent.sendOrQueue(sessionId, msg)
        }
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surface).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (item.title.isNotBlank()) Text(item.title, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = c.ink, modifier = Modifier.semantics { heading() })
        UiBlocksView(item.blocks, host)
    }
}

/** Renderização compartilhada (chat e Pages). */
@Composable
fun UiBlocksView(json: String, host: UiKitHost) {
    val parsed = remember(json) { UiKit.parseJson(json) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        parsed.blocks.forEach { b -> key(b.id) { UiBlockView(b, host) } }
        if (parsed.blocks.isEmpty()) Text("Painel vazio.", fontSize = 13.sp, color = Fluwy.c.ink3)
    }
}

@Composable
internal fun uiToneColor(tone: String): Color = Fluwy.c.let { c -> when (tone) { "success" -> c.ok; "warning" -> c.warn; "error" -> c.err; else -> c.accent } }

@Composable
private fun BlockTitle(t: String) { if (t.isNotBlank()) Text(t, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Fluwy.c.ink, modifier = Modifier.semantics { heading() }) }

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun UiBlockView(b: UiBlock, host: UiKitHost) {
    val c = Fluwy.c
    when (b) {
        is UiBlock.Heading -> Text(b.text, fontWeight = FontWeight.Bold, fontSize = when (b.level) { 1 -> 20.sp; 2 -> 17.sp; else -> 15.sp }, color = c.ink, modifier = Modifier.semantics { heading() })
        is UiBlock.Text -> FluwyMarkdown(b.markdown)
        is UiBlock.Divider -> if (b.label.isBlank()) HorizontalDivider(color = c.line) else Row(verticalAlignment = Alignment.CenterVertically) {
            HorizontalDivider(Modifier.weight(1f), color = c.line); Text("  ${b.label}  ", fontSize = 12.sp, color = c.ink3); HorizontalDivider(Modifier.weight(1f), color = c.line)
        }
        is UiBlock.Progress -> Column(Modifier.semantics { contentDescription = "${b.label} ${b.percent.toInt()} por cento" }) {
            Row { Text(b.label, Modifier.weight(1f), fontSize = 13.sp, color = c.ink2); Text("${b.percent.toInt()}%", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.ink) }
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(progress = { (b.percent / 100).toFloat() }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)), color = uiToneColor(b.tone), trackColor = c.surface2)
            if (b.note.isNotBlank()) Text(b.note, fontSize = 12.sp, color = c.ink3)
        }
        is UiBlock.Steps -> Column {
            BlockTitle(b.title)
            b.items.forEachIndexed { i, s ->
                val col = when (s.state) { "done" -> c.ok; "current" -> c.accent; "error" -> c.err; else -> c.ink3 }
                Row(Modifier.semantics(mergeDescendants = true) {}.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                    Icon(when (s.state) { "done" -> Icons.Rounded.CheckCircle; "current" -> Icons.Rounded.PlayCircle; "error" -> Icons.Rounded.Cancel; else -> Icons.Rounded.RadioButtonUnchecked },
                        when (s.state) { "done" -> "Feito"; "current" -> "Em andamento"; "error" -> "Falhou"; else -> "Pendente" }, tint = col, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.label, fontSize = 14.sp, fontWeight = if (s.state == "current") FontWeight.SemiBold else FontWeight.Normal, color = if (s.state == "pending") c.ink2 else c.ink)
                        if (s.note.isNotBlank()) Text(s.note, fontSize = 12.sp, color = c.ink3)
                    }
                }
            }
        }
        is UiBlock.Stat -> StatTile(b, Modifier.fillMaxWidth())
        is UiBlock.StatsGrid -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BlockTitle(b.title)
            b.items.chunked(2).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { row.forEach { StatTile(it, Modifier.weight(1f)) }; if (row.size == 1) Spacer(Modifier.weight(1f)) } }
        }
        is UiBlock.Callout -> {
            val col = uiToneColor(b.tone)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(col.copy(alpha = if (c.dark) 0.18f else 0.10f)).padding(12.dp)) {
                Icon(when (b.tone) { "success" -> Icons.Rounded.CheckCircle; "warning" -> Icons.Rounded.Warning; "error" -> Icons.Rounded.Error; else -> Icons.Rounded.Info },
                    when (b.tone) { "success" -> "Sucesso"; "warning" -> "Aviso"; "error" -> "Erro"; else -> "Informação" }, tint = col)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    if (b.title.isNotBlank()) Text(b.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.ink)
                    if (b.text != b.title) Text(b.text, fontSize = 13.sp, color = c.ink2)
                }
            }
        }
        is UiBlock.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(c.accent)); Spacer(Modifier.width(10.dp))
            Column { Text("“${b.text}”", fontSize = 14.sp, color = c.ink, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic); if (b.author.isNotBlank()) Text("— ${b.author}", fontSize = 12.sp, color = c.ink3) }
        }
        is UiBlock.Code -> CodeBlockView(b)
        is UiBlock.Diff -> DiffView(b)
        is UiBlock.Table -> TableView(b)
        is UiBlock.KeyValue -> Column {
            BlockTitle(b.title)
            b.pairs.forEach { (k, v) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp).semantics(mergeDescendants = true) {}) {
                    Text(k, Modifier.weight(0.42f), fontSize = 13.sp, color = c.ink3); Text(v, Modifier.weight(0.58f), fontSize = 13.sp, color = c.ink, fontWeight = FontWeight.Medium)
                }
                HorizontalDivider(color = c.line.copy(alpha = 0.5f))
            }
        }
        is UiBlock.Chart -> {
            val norm = remember(b) { ChartValidation.normalize(b.kind, b.labels, b.series.map { FluwyWidget.Ser(it.name, it.values, "") }) }
            ChartView(FluwyWidget.Chart(b.title, norm.style, norm.series, norm.labels, unit = b.unit, error = norm.error))
        }
        is UiBlock.Rating -> Row(Modifier.semantics(mergeDescendants = true) { contentDescription = "${b.label}: ${UiKit.fmt(b.value)} de ${b.max}" }, verticalAlignment = Alignment.CenterVertically) {
            if (b.label.isNotBlank()) { Text(b.label, fontSize = 13.sp, color = c.ink2); Spacer(Modifier.width(8.dp)) }
            (1..b.max).forEach { i ->
                Icon(when { b.value >= i -> Icons.Rounded.Star; b.value >= i - 0.5 -> Icons.AutoMirrored.Rounded.StarHalf; else -> Icons.Rounded.StarBorder }, null, tint = c.warn, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(6.dp)); Text(UiKit.fmt(b.value), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
        }
        is UiBlock.Tags -> Column { BlockTitle(b.title); FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val col = uiToneColor(b.tone)
            b.items.forEach { Text(it, fontSize = 12.sp, color = col, modifier = Modifier.clip(RoundedCornerShape(50)).background(col.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 4.dp)) }
        } }
        is UiBlock.Gallery -> GalleryView(b, host)
        is UiBlock.LinkPreview -> LinkPreviewView(b)
        is UiBlock.FileCard -> FileCardView(b, host)
        is UiBlock.MapPoint -> MapPointView(b)
        is UiBlock.Countdown -> CountdownView(b)
        is UiBlock.Checklist -> ChecklistView(b, host)
        is UiBlock.Poll -> PollView(b, host)
        is UiBlock.Comparison -> ComparisonView(b)
        is UiBlock.Accordion -> AccordionView(b)
        is UiBlock.Buttons -> ButtonsView(b, host)
        is UiBlock.PageIndex -> PageIndexView(b, host)
    }
}

@Composable
private fun StatTile(s: UiBlock.Stat, modifier: Modifier) {
    val c = Fluwy.c
    val col = when (s.trend) { "up" -> c.ok; "down" -> c.err; else -> c.ink3 }
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(c.surface2).padding(12.dp).semantics(mergeDescendants = true) {}) {
        Text(s.label, fontSize = 12.sp, color = c.ink3, maxLines = 2)
        Text(s.value, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = c.ink, maxLines = 1)
        if (s.delta.isNotBlank()) Text((when (s.trend) { "up" -> "▲ "; "down" -> "▼ "; else -> "" }) + s.delta, fontSize = 12.sp, color = col, fontWeight = FontWeight.SemiBold)
        if (s.note.isNotBlank()) Text(s.note, fontSize = 11.sp, color = c.ink3)
    }
}
