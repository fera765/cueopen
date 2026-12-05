package dev.fluwy.app.ui.kit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fluwy.app.ui.theme.Fluwy

/**
 * Fluwy Kit — o sistema visual das telas de lista (configurações, conectores, cofre, skills, memória…).
 * Regras em docs/design-system.md. Resumo:
 *  - Toda entrada de navegação é um [KitRow] dentro de um [KitGroup] (cartão único, linhas separadas por 2 dp).
 *  - Ícone sempre num [KitTile] "pixel": gradiente da cor + textura xadrez, a assinatura do Fluwy (mesmo DNA do mascote).
 *  - Cada grupo tem um [KitHeader] curto, em frase normal (não CAIXA ALTA).
 *  - Subtítulo mostra o ESTADO (o que está ligado, quantos itens), não a descrição genérica.
 *  - No máximo ~10 linhas por grupo; o que for raro vai para uma subtela.
 */
object KitHue {
    val Blue = Color(0xFF2F7CF6)
    val Indigo = Color(0xFF5B5BF0)
    val Violet = Color(0xFF8B5CF6)
    val Pink = Color(0xFFE0457B)
    val Red = Color(0xFFE5484D)
    val Orange = Color(0xFFFF6B3D)
    val Amber = Color(0xFFE9A23B)
    val Green = Color(0xFF2FA866)
    val Teal = Color(0xFF14A894)
    val Brown = Color(0xFFA8784E)
    val Slate = Color(0xFF6B6B70)
    val all = listOf(Blue, Indigo, Violet, Pink, Red, Orange, Amber, Green, Teal, Brown, Slate)

    /** Cor estável a partir de um texto (para itens dinâmicos: conectores, skills…). */
    fun of(key: String): Color = all[(key.hashCode() and 0x7fffffff) % all.size]
}

object KitSpace {
    val screen = 16.dp      // margem lateral das telas
    val groupGap = 2.dp     // espaço entre linhas de um grupo
    val groupRadius = 22.dp
    val rowPadH = 14.dp
    val rowPadV = 12.dp
    val tile = 40.dp
}

/** Ícone em azulejo pixel: gradiente vertical + xadrez sutil nas bordas. */
@Composable
fun KitTile(icon: ImageVector, hue: Color, size: Dp = KitSpace.tile, modifier: Modifier = Modifier) {
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val r = this.size.minDimension * 0.30f
            drawRoundRect(Brush.verticalGradient(listOf(lerp(hue, Color.White, 0.18f), hue, lerp(hue, Color.Black, 0.12f))),
                cornerRadius = CornerRadius(r, r))
            val cell = this.size.minDimension / 14f
            val n = (this.size.width / cell).toInt()
            for (x in 0 until n) for (y in 0 until n) {
                val edge = minOf(x, y, n - 1 - x, n - 1 - y)
                if (edge > 1 || (x + y) % 2 != 0) continue
                val tl = Offset(x * cell, y * cell)
                // não pinta fora do arredondado
                val cx = tl.x + cell / 2; val cy = tl.y + cell / 2
                val inCorner = listOf(r to r, this.size.width - r to r, r to this.size.height - r, this.size.width - r to this.size.height - r)
                    .any { (ox, oy) -> (cx < r || cx > this.size.width - r) && (cy < r || cy > this.size.height - r) &&
                        (cx - ox) * (cx - ox) + (cy - oy) * (cy - oy) > (r - cell * .6f) * (r - cell * .6f) }
                if (inCorner) continue
                drawRect(if (y > n / 2) Color.Black.copy(alpha = .16f) else Color.White.copy(alpha = .16f), tl, Size(cell, cell))
            }
        }
        Icon(icon, null, Modifier.size(size * 0.5f), tint = Color.White)
    }
}

/** Título de grupo: frase curta, opcional contador e ação à direita ("Ver todos"). */
@Composable
fun KitHeader(text: String, count: Int? = null, action: String? = null, onAction: (() -> Unit)? = null) {
    val c = Fluwy.c
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 4.dp, top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text + (count?.let { " · $it" } ?: ""), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.ink2, modifier = Modifier.weight(1f))
        if (action != null && onAction != null)
            Text(action, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.ink, modifier = Modifier.clip(CircleShape).clickable(onClick = onAction).padding(horizontal = 8.dp, vertical = 4.dp))
    }
}

/** Cartão que agrupa linhas. As linhas pintam o próprio fundo; o gap de 2 dp vira o divisor. */
@Composable
fun KitGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(KitSpace.groupRadius)), verticalArrangement = Arrangement.spacedBy(KitSpace.groupGap), content = content)
}

/** Linha padrão: azulejo + título + estado + (valor | controle | seta). */
@Composable
fun KitRow(
    title: String,
    icon: ImageVector? = null,
    hue: Color = KitHue.Slate,
    sub: String? = null,
    value: String? = null,
    danger: Boolean = false,
    chevron: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val c = Fluwy.c
    Row(
        Modifier.fillMaxWidth().background(c.surface)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 60.dp).padding(horizontal = KitSpace.rowPadH, vertical = KitSpace.rowPadV),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            leading != null -> { leading(); Spacer(Modifier.width(14.dp)) }
            icon != null -> { KitTile(icon, if (danger) KitHue.Red else hue); Spacer(Modifier.width(14.dp)) }
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = if (danger) c.err else c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!sub.isNullOrBlank()) Text(sub, fontSize = 13.sp, color = c.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp)
        }
        if (value != null) { Spacer(Modifier.width(8.dp)); Text(value, fontSize = 14.sp, color = c.ink3, maxLines = 1) }
        if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
        else if (chevron) { Spacer(Modifier.width(4.dp)); Icon(Icons.Rounded.ChevronRight, null, Modifier.size(20.dp), tint = c.ink3) }
    }
}

@Composable
fun KitToggle(title: String, checked: Boolean, icon: ImageVector? = null, hue: Color = KitHue.Slate, sub: String? = null, onChange: (Boolean) -> Unit) {
    val c = Fluwy.c
    KitRow(title, icon, hue, sub, trailing = {
        Switch(checked, onChange, colors = SwitchDefaults.colors(checkedTrackColor = c.ink, checkedThumbColor = c.bg, uncheckedTrackColor = c.surface2))
    }) { onChange(!checked) }
}

/** Bloco livre dentro de um grupo (slider, campo, texto explicativo). */
@Composable
fun KitBlock(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(Fluwy.c.surface).padding(horizontal = 16.dp, vertical = 14.dp), content = content)
}

/** Nota curta abaixo de um grupo. */
@Composable
fun KitNote(text: String) {
    Text(text, fontSize = 12.sp, color = Fluwy.c.ink3, lineHeight = 16.sp, modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 8.dp))
}

/** Botão pílula (primário = tinta, secundário = superfície). */
@Composable
fun KitButton(text: String, primary: Boolean = true, modifier: Modifier = Modifier, icon: ImageVector? = null, onClick: () -> Unit) {
    val c = Fluwy.c
    Row(modifier.clip(CircleShape).background(if (primary) c.ink else c.surface2).clickable(onClick = onClick).padding(horizontal = 22.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (icon != null) { Icon(icon, null, Modifier.size(18.dp), tint = if (primary) c.bg else c.ink); Spacer(Modifier.width(8.dp)) }
        Text(text, color = if (primary) c.bg else c.ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}

/** Estado vazio com o mascote: título, explicação e ação. */
@Composable
fun KitEmpty(title: String, body: String, action: String? = null, onAction: (() -> Unit)? = null, art: (@Composable () -> Unit)? = null) {
    val c = Fluwy.c
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        (art ?: { dev.fluwy.app.ui.AgentFace(KitHue.Teal, "wink", 84.dp) })()
        Spacer(Modifier.height(16.dp))
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(body, fontSize = 15.sp, color = c.ink2, textAlign = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 21.sp)
        if (action != null && onAction != null) { Spacer(Modifier.height(20.dp)); KitButton(action, onClick = onAction) }
    }
}

/** Cartão de destaque (carrossel do topo): fundo em gradiente, ícone grande, título e linha. */
class KitFeature(val key: String, val title: String, val sub: String, val hue: Color, val icon: ImageVector?, val logoUrl: String? = null, val onClick: () -> Unit)

@Composable
fun KitHeroCarousel(items: List<KitFeature>) {
    if (items.isEmpty()) return
    val width = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp * 0.84f).dp
    LazyRow(contentPadding = PaddingValues(horizontal = KitSpace.screen), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(items, key = { it.key }) { f ->
            Box(Modifier.width(width).height(196.dp).clip(RoundedCornerShape(26.dp))
                .background(Brush.linearGradient(listOf(lerp(f.hue, Color.Black, 0.55f), lerp(f.hue, Color.Black, 0.15f), lerp(f.hue, Color.White, 0.15f))))
                .clickable(onClick = f.onClick)) {
                // marca d'água: o ícone gigante, cortado pela borda
                if (f.icon != null) Icon(f.icon, null, Modifier.size(210.dp).align(Alignment.TopEnd).offset(x = 50.dp, y = (-40).dp), tint = Color.White.copy(alpha = .10f))
                Column(Modifier.fillMaxSize().padding(18.dp)) {
                    Box(Modifier.size(58.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF151515)), contentAlignment = Alignment.Center) {
                        if (f.logoUrl != null) coil.compose.AsyncImage(f.logoUrl, null, Modifier.size(34.dp))
                        else if (f.icon != null) Icon(f.icon, null, Modifier.size(30.dp), tint = Color.White)
                    }
                    Spacer(Modifier.weight(1f))
                    Text(f.title, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(f.sub, color = Color.White.copy(alpha = .78f), fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 19.sp)
                }
            }
        }
    }
}

/** Linha do catálogo: logo quadrado + nome + descrição curta. Usada em colunas paginadas ([KitPagedList]). */
class KitCatalogItem(val key: String, val title: String, val sub: String, val hue: Color, val icon: ImageVector? = null, val logoUrl: String? = null, val badge: String? = null, val onClick: () -> Unit)

@Composable
fun KitCatalogRow(it: KitCatalogItem, modifier: Modifier = Modifier) {
    val c = Fluwy.c
    Row(modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = it.onClick).padding(vertical = 8.dp, horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(c.surface), contentAlignment = Alignment.Center) {
            when {
                it.logoUrl != null -> coil.compose.AsyncImage(it.logoUrl, null, Modifier.size(28.dp))
                it.icon != null -> Icon(it.icon, null, Modifier.size(24.dp), tint = it.hue)
                else -> Text(it.title.take(1), fontWeight = FontWeight.Bold, fontSize = 20.sp, color = it.hue)
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(it.title, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(it.badge ?: it.sub, fontSize = 13.sp, color = if (it.badge != null) c.ok else c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Lista em colunas de [perColumn] linhas que rolam na horizontal (como uma loja). */
@Composable
fun KitPagedList(items: List<KitCatalogItem>, perColumn: Int = 3) {
    if (items.isEmpty()) return
    val width = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp * 0.82f).dp
    LazyRow(contentPadding = PaddingValues(horizontal = KitSpace.screen), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(items.chunked(perColumn), key = { col -> col.first().key }) { col ->
            Column(Modifier.width(width)) {
                col.forEachIndexed { i, it ->
                    KitCatalogRow(it, Modifier.fillMaxWidth())
                    if (i < col.lastIndex) androidx.compose.material3.HorizontalDivider(Modifier.padding(start = 64.dp), color = Fluwy.c.line, thickness = 1.dp)
                }
            }
        }
    }
}

/** Abas em pílula com contador (ex.: Variáveis 3 · Pagamentos 2). */
@Composable
fun KitTabs(tabs: List<Pair<String, Int?>>, selected: Int, onSelect: (Int) -> Unit) {
    val c = Fluwy.c
    Row(Modifier.fillMaxWidth().horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        tabs.forEachIndexed { i, (label, n) ->
            val on = i == selected
            Row(Modifier.clip(CircleShape).background(if (on) c.ink else c.surface).clickable { onSelect(i) }.padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = if (on) c.bg else c.ink2, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                if (n != null) { Spacer(Modifier.width(8.dp)); Text("$n", color = if (on) c.bg.copy(alpha = .7f) else c.ink3, fontSize = 15.sp) }
            }
        }
    }
}

@Composable
private fun Modifier.horizontalScrollCompat(): Modifier = this.then(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()))

/** Cabeçalho de entidade (perfil, app): avatar grande, nome e linha de apoio. */
@Composable
fun KitProfileHeader(name: String, sub: String, avatar: @Composable () -> Unit, onClick: (() -> Unit)? = null) {
    val c = Fluwy.c
    Column(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clip(RoundedCornerShape(24.dp)).clickable(onClick = onClick) else Modifier).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        avatar()
        Spacer(Modifier.height(12.dp))
        Text(name, fontSize = 28.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(sub, fontSize = 15.sp, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KitScreenPadding(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(horizontal = KitSpace.screen), content = content)

/** Deixa um item (carrossel) ir até a borda da tela dentro de uma lista com margem lateral. */
fun Modifier.kitBleed(h: Dp = KitSpace.screen): Modifier = this.layout { m, cs ->
    val extra = h.roundToPx() * 2
    val p = m.measure(cs.copy(minWidth = cs.maxWidth + extra, maxWidth = cs.maxWidth + extra))
    layout(cs.maxWidth, p.height) { p.place(-extra / 2, 0) }
}
