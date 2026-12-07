package dev.fluwy.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.ui.theme.Fluwy
import dev.fluwy.app.uikit.UiBlock
import kotlinx.coroutines.delay
import java.io.File

private fun openUrl(ctx: android.content.Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private fun workspaceFile(spaceId: String?, path: String): File? {
    val root = spaceId?.let { runCatching { FluwyApp.instance.sandbox.workspaceFor(it) }.getOrNull() } ?: return null
    val rel = path.removePrefix("/root/workspace/").removePrefix("/")
    val f = File(root, rel).canonicalFile
    return f.takeIf { it.path.startsWith(root.canonicalPath) }
}

@Composable
internal fun CodeBlockView(b: UiBlock.Code) {
    val c = Fluwy.c
    val clip = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.surface2)) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(listOf(b.title, b.language).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "código" }, Modifier.weight(1f), fontSize = 12.sp, color = c.ink3)
            IconButton({ clip.setText(AnnotatedString(b.code)); copied = true }) { Icon(if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy, if (copied) "Copiado" else "Copiar código", tint = c.ink2) }
        }
        Text(b.code, Modifier.horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 12.dp), fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = c.ink, softWrap = false)
    }
}

@Composable
internal fun DiffView(b: UiBlock.Diff) {
    val c = Fluwy.c
    val add = b.lines.count { it.kind == '+' }; val del = b.lines.count { it.kind == '-' }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.surface2)) {
        Row(Modifier.padding(12.dp, 8.dp)) {
            Text(b.title.ifBlank { "Alterações" }, Modifier.weight(1f), fontSize = 12.sp, color = c.ink2, fontWeight = FontWeight.SemiBold)
            Text("+$add", fontSize = 12.sp, color = c.ok); Spacer(Modifier.width(6.dp)); Text("−$del", fontSize = 12.sp, color = c.err)
        }
        Column(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
            b.lines.forEach { l ->
                val (bg, fg, mark) = when (l.kind) { '+' -> Triple(c.ok.copy(alpha = 0.14f), c.ink, "+"); '-' -> Triple(c.err.copy(alpha = 0.14f), c.ink, "−"); '@' -> Triple(c.accent.copy(alpha = 0.08f), c.ink3, ""); else -> Triple(androidx.compose.ui.graphics.Color.Transparent, c.ink2, " ") }
                Text(if (l.kind == '@') l.text else "$mark ${l.text}", Modifier.background(bg).padding(horizontal = 12.dp, vertical = 1.dp).widthIn(min = 300.dp),
                    fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = fg, softWrap = false)
            }
        }
    }
}

@Composable
internal fun TableView(b: UiBlock.Table) {
    val c = Fluwy.c
    Column {
        if (b.title.isNotBlank()) Text(b.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.ink)
        Column(Modifier.clip(RoundedCornerShape(10.dp)).border(1.dp, c.line, RoundedCornerShape(10.dp)).horizontalScroll(rememberScrollState())) {
            val w = 130.dp
            if (b.columns.any { it.isNotBlank() }) Row(Modifier.background(c.surface2)) { b.columns.forEach { Text(it, Modifier.width(w).padding(8.dp), fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = c.ink) } }
            b.rows.forEachIndexed { i, r ->
                Row(Modifier.background(if (i % 2 == 1) c.surface2.copy(alpha = 0.4f) else androidx.compose.ui.graphics.Color.Transparent)) { r.forEach { Text(it, Modifier.width(w).padding(8.dp), fontSize = 12.sp, color = c.ink2) } }
            }
        }
    }
}

@Composable
internal fun GalleryView(b: UiBlock.Gallery, host: UiKitHost) {
    val c = Fluwy.c
    var open by remember { mutableStateOf<Int?>(null) }
    fun model(u: String): Any = if (u.startsWith("http")) u else workspaceFile(host.spaceId, u) ?: u
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (b.title.isNotBlank()) Text(b.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.ink)
        b.images.chunked(if (b.images.size == 1) 1 else 3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { img ->
                    val n = b.images.indexOf(img)
                    AsyncImage(model(img.url), img.caption.ifBlank { "Imagem ${n + 1}" }, Modifier.weight(1f).aspectRatio(if (row.size == 1) 16f / 9 else 1f).clip(RoundedCornerShape(10.dp)).background(c.surface2).clickable { open = n },
                        contentScale = ContentScale.Crop)
                }
                repeat((if (b.images.size == 1) 1 else 3) - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    open?.let { n ->
        val img = b.images[n]
        Dialog({ open = null }, DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).clickable { open = null }) {
                AsyncImage(model(img.url), img.caption.ifBlank { "Imagem ${n + 1}" }, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                if (img.caption.isNotBlank()) Text(img.caption, Modifier.align(Alignment.BottomCenter).padding(24.dp), color = androidx.compose.ui.graphics.Color.White)
                IconButton({ open = null }, Modifier.align(Alignment.TopEnd).padding(8.dp)) { Icon(Icons.Rounded.Close, "Fechar", tint = androidx.compose.ui.graphics.Color.White) }
            }
        }
    }
}

@Composable
internal fun LinkPreviewView(b: UiBlock.LinkPreview) {
    val c = Fluwy.c; val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.surface2).clickable { openUrl(ctx, b.url) }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (b.image.isNotBlank()) { AsyncImage(b.image, null, Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop); Spacer(Modifier.width(10.dp)) }
        else { Icon(Icons.Rounded.Link, null, tint = c.accent); Spacer(Modifier.width(10.dp)) }
        Column(Modifier.weight(1f)) {
            Text(b.title.ifBlank { b.url }, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (b.description.isNotBlank()) Text(b.description, fontSize = 12.sp, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(b.site, fontSize = 11.sp, color = c.ink3)
        }
        Icon(Icons.Rounded.OpenInNew, "Abrir link", tint = c.ink3)
    }
}

@Composable
internal fun FileCardView(b: UiBlock.FileCard, host: UiKitHost) {
    val c = Fluwy.c; val ctx = LocalContext.current
    val f = remember(b.path, host.spaceId) { workspaceFile(host.spaceId, b.path)?.takeIf { it.isFile } }
    fun uri(file: File) = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.surface2).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Description, null, tint = c.accent); Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(b.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (f == null) "Arquivo não encontrado" else listOf(b.note, android.text.format.Formatter.formatShortFileSize(ctx, f.length())).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = if (f == null) c.warn else c.ink3)
        }
        if (f != null) {
            IconButton({ runCatching { val u = uri(f); ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, ctx.contentResolver.getType(u) ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)) } }) { Icon(Icons.Rounded.OpenInNew, "Abrir arquivo", tint = c.ink2) }
            IconButton({ runCatching { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("*/*").putExtra(Intent.EXTRA_STREAM, uri(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Compartilhar").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }) { Icon(Icons.Rounded.Share, "Compartilhar arquivo", tint = c.ink2) }
        }
    }
}

@Composable
internal fun MapPointView(b: UiBlock.MapPoint) {
    val c = Fluwy.c; val ctx = LocalContext.current
    val geo = if (b.lat != null && b.lng != null) "geo:${b.lat},${b.lng}?q=${b.lat},${b.lng}(${Uri.encode(b.label.ifBlank { "Local" })})" else "geo:0,0?q=${Uri.encode(b.address)}"
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.surface2).clickable { openUrl(ctx, geo) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Place, null, tint = c.err); Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(b.label.ifBlank { b.address.ifBlank { "Local" } }, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.ink)
            Text(if (b.address.isNotBlank()) b.address else "%.5f, %.5f".format(b.lat ?: 0.0, b.lng ?: 0.0), fontSize = 12.sp, color = c.ink3)
        }
        Text("Abrir no mapa", fontSize = 12.sp, color = c.accent)
    }
}

@Composable
internal fun CountdownView(b: UiBlock.Countdown) {
    val c = Fluwy.c
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(b.targetMs) { while (now < b.targetMs) { delay(1_000); now = System.currentTimeMillis() } }
    val left = ((b.targetMs - now) / 1000).coerceAtLeast(0)
    val txt = if (left == 0L) "Encerrado" else { val d = left / 86_400; val h = left % 86_400 / 3600; val m = left % 3600 / 60; val s = left % 60
        (if (d > 0) "${d}d " else "") + "%02d:%02d:%02d".format(h, m, s) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.surface2).padding(12.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Timer, null, tint = c.accent); Spacer(Modifier.width(10.dp))
        Text(b.label.ifBlank { "Tempo restante" }, Modifier.weight(1f), fontSize = 13.sp, color = c.ink2)
        Text(txt, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, color = if (left == 0L) c.ink3 else c.ink)
    }
}

@Composable
internal fun ChecklistView(b: UiBlock.Checklist, host: UiKitHost) {
    val c = Fluwy.c
    val answered = host.answers[b.id]
    val state = remember(b.id) { mutableStateMapOf<String, Boolean>().apply { b.items.forEach { put(it.id, it.checked) } } }
    Column {
        if (b.title.isNotBlank()) Text(b.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.ink)
        b.items.forEach { it ->
            val on = if (answered != null) it.label in answered.substringBefore(" (").split(", ") else state[it.id] == true
            Row(Modifier.fillMaxWidth().clickable(enabled = answered == null && host.onAnswer != null) { state[it.id] = !on }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(on, { v -> state[it.id] = v }, enabled = answered == null && host.onAnswer != null)
                Text(it.label, fontSize = 14.sp, color = if (on) c.ink else c.ink2)
            }
        }
        if (answered != null) Text("Enviado: $answered", fontSize = 12.sp, color = c.ok)
        else if (host.onAnswer != null) PillButton(b.submit) {
            val sel = b.items.filter { state[it.id] == true }.map { it.label }
            host.onAnswer.invoke(b.id, b.title, (sel.joinToString(", ").ifBlank { "nenhum" }) + " (${sel.size}/${b.items.size})")
        }
    }
}

@Composable
internal fun PollView(b: UiBlock.Poll, host: UiKitHost) {
    val c = Fluwy.c
    val answered = host.answers[b.id]
    val picked = remember(b.id) { mutableStateListOf<String>() }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(b.question, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.ink)
        b.options.forEach { o ->
            val mine = answered?.split(", ")?.contains(o) ?: (o in picked)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).border(1.dp, if (mine) c.accent else c.line, RoundedCornerShape(10.dp))
                .background(if (mine) c.accentSoft else androidx.compose.ui.graphics.Color.Transparent)
                .clickable(enabled = answered == null && host.onAnswer != null) {
                    if (b.multi) { if (o in picked) picked.remove(o) else picked.add(o) } else host.onAnswer?.invoke(b.id, b.question, o)
                }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(o, Modifier.weight(1f), fontSize = 14.sp, color = c.ink)
                if (mine) Icon(Icons.Rounded.CheckCircle, "Escolhido", tint = c.accent, modifier = Modifier.size(18.dp))
            }
        }
        if (answered != null) Text("Seu voto foi enviado.", fontSize = 12.sp, color = c.ok)
        else if (b.multi && host.onAnswer != null) PillButton("Votar", enabled = picked.isNotEmpty()) { host.onAnswer.invoke(b.id, b.question, picked.joinToString(", ")) }
    }
}

@Composable
internal fun ComparisonView(b: UiBlock.Comparison) {
    val c = Fluwy.c
    Column {
        if (b.title.isNotBlank()) Text(b.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.ink)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            b.columns.forEach { col ->
                Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp)).background(if (col.highlight) c.accentSoft else c.surface2)
                    .border(if (col.highlight) 1.5.dp else 0.dp, if (col.highlight) c.accent else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(12.dp)).padding(10.dp)) {
                    if (col.highlight) Text("Recomendado", fontSize = 10.sp, color = c.accent, fontWeight = FontWeight.Bold)
                    Text(col.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = c.ink)
                    if (col.note.isNotBlank()) Text(col.note, fontSize = 12.sp, color = c.ink2)
                    Spacer(Modifier.height(4.dp))
                    col.items.forEach { Text("• $it", fontSize = 12.sp, color = c.ink2) }
                }
            }
        }
    }
}

@Composable
internal fun AccordionView(b: UiBlock.Accordion) {
    val c = Fluwy.c
    var open by remember(b.id) { mutableStateOf(setOf<Int>()) }
    Column {
        if (b.title.isNotBlank()) Text(b.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.ink)
        b.sections.forEachIndexed { i, (t, body) ->
            val on = i in open
            Row(Modifier.fillMaxWidth().clickable { open = if (on) open - i else open + i }.padding(vertical = 10.dp)
                .semantics { contentDescription = t + if (on) ", aberto" else ", fechado" }, verticalAlignment = Alignment.CenterVertically) {
                Text(t, Modifier.weight(1f), fontWeight = FontWeight.Medium, fontSize = 14.sp, color = c.ink)
                Icon(if (on) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = c.ink3)
            }
            if (on && body.isNotBlank()) Box(Modifier.padding(bottom = 8.dp)) { FluwyMarkdown(body) }
            HorizontalDivider(color = c.line)
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ButtonsView(b: UiBlock.Buttons, host: UiKitHost) {
    val c = Fluwy.c; val ctx = LocalContext.current
    val answered = host.answers[b.id]
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        b.items.forEach { btn ->
            val chosen = answered == btn.label
            val enabled = btn.url.isNotBlank() || (answered == null && host.onAnswer != null)
            PillButton(btn.label, icon = if (btn.url.isNotBlank()) Icons.Rounded.OpenInNew else if (chosen) Icons.Rounded.Check else null,
                primary = chosen || (answered == null && btn.tone != "info"), enabled = enabled) {
                if (btn.url.isNotBlank()) openUrl(ctx, btn.url) else host.onAnswer?.invoke(b.id, btn.label, btn.send.ifBlank { btn.label })
            }
        }
    }
    if (answered != null) Text("Escolhido: $answered", fontSize = 12.sp, color = c.ink3)
}

@Composable
internal fun PageIndexView(b: UiBlock.PageIndex, host: UiKitHost) {
    val c = Fluwy.c
    val st by FluwyApp.instance.store.state.collectAsState()
    val pages = st.pages.filter { it.spaceId == host.spaceId }.sortedByDescending { it.updatedAt }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(b.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.ink)
        if (pages.isEmpty()) Text("Nenhuma página nesta conversa ainda.", fontSize = 12.sp, color = c.ink3)
        pages.forEach { p ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(c.surface2).clickable(enabled = host.nav != null) { host.nav?.navigate("page/${p.id}") }.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Article, null, tint = c.accent); Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${p.kind} · versão ${p.version}" + (if (p.blocks.isNotBlank()) " · painel" else ""), fontSize = 11.sp, color = c.ink3)
                }
                Icon(Icons.Rounded.ChevronRight, "Abrir página", tint = c.ink3)
            }
        }
    }
}
