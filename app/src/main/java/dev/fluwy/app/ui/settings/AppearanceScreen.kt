package dev.fluwy.app.ui.settings

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.R
import dev.fluwy.app.data.ThemeMode
import dev.fluwy.app.ui.SettingsPage
import dev.fluwy.app.ui.kit.*
import dev.fluwy.app.ui.theme.Fluwy
import kotlinx.coroutines.flow.map

/** Ícones alternativos do launcher: cada um é um activity-alias do AndroidManifest (só um ativo por vez). */
object AppIcons {
    class Variant(val id: String, val label: String, val bg: Color, val fg: Int)
    val all = listOf(
        Variant("Classic", "Clássico", Color(0xFFF4F1EA), R.drawable.ic_launcher_fg),
        Variant("Night", "Noite", Color(0xFF141414), R.drawable.ic_launcher_fg_night),
        Variant("Mint", "Menta", Color(0xFF14A894), R.drawable.ic_launcher_fg_mint),
        Variant("Grape", "Uva", Color(0xFF7C5CFF), R.drawable.ic_launcher_fg_grape),
        Variant("Ocean", "Oceano", Color(0xFF2F7CF6), R.drawable.ic_launcher_fg_ocean),
        Variant("Mono", "Mono", Color(0xFF151515), R.drawable.ic_launcher_fg_mono),
    )
    private fun component(ctx: Context, id: String) = ComponentName(ctx.packageName, "dev.fluwy.app.icon.$id")

    fun current(ctx: Context): String = all.firstOrNull { v ->
        when (ctx.packageManager.getComponentEnabledSetting(component(ctx, v.id))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> v.id == "Classic"
            else -> false
        }
    }?.id ?: "Classic"

    /** Liga o novo antes de desligar os outros, para o app nunca ficar sem ícone. */
    fun set(ctx: Context, id: String) {
        val pm = ctx.packageManager
        pm.setComponentEnabledSetting(component(ctx, id), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        all.filter { it.id != id }.forEach {
            pm.setComponentEnabledSetting(component(ctx, it.id), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        }
    }
}

@Composable
fun AppearanceScreen(nav: NavController) = SettingsPage(nav, "Aparência") {
    val app = FluwyApp.instance
    val c = Fluwy.c
    val ctx = LocalContext.current
    val s by app.store.state.map { it.settings }.collectAsStateWithLifecycle(app.store.state.value.settings)
    KitHeader("Tema")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(ThemeMode.SYSTEM to "Sistema", ThemeMode.LIGHT to "Claro", ThemeMode.DARK to "Escuro").forEach { (m, label) ->
            val on = s.theme == m
            Column(Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(c.surface)
                .border(2.dp, if (on) c.ink else Color.Transparent, RoundedCornerShape(20.dp))
                .clickable { app.store.updateSettings { it.copy(theme = m) } }.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                ThemePreview(m)
                Spacer(Modifier.height(10.dp))
                Text(label, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, fontSize = 14.sp)
            }
        }
    }
    KitHeader("Ícone do app")
    var current by remember { mutableStateOf(AppIcons.current(ctx)) }
    var pending by remember { mutableStateOf<String?>(null) }
    KitGroup {
        KitBlock {
            AppIcons.all.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    row.forEach { v ->
                        Column(Modifier.clip(RoundedCornerShape(16.dp)).clickable { if (v.id != current) pending = v.id }.padding(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(contentAlignment = Alignment.Center) {
                                Box(Modifier.size(64.dp).clip(RoundedCornerShape(18.dp)).background(v.bg)
                                    .border(2.dp, if (v.id == current) c.ink else c.line, RoundedCornerShape(18.dp))) {
                                    Image(painterResource(v.fg), null, Modifier.fillMaxSize())
                                }
                                if (v.id == current) Box(Modifier.align(Alignment.BottomEnd).offset(4.dp, 4.dp).size(22.dp).clip(CircleShape).background(c.ink),
                                    contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Check, null, Modifier.size(14.dp), tint = c.bg) }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(v.label, fontSize = 13.sp, color = if (v.id == current) c.ink else c.ink2)
                        }
                    }
                }
            }
        }
    }
    KitNote("O launcher pode levar alguns segundos para trocar o ícone. Atalhos fixados na tela inicial podem precisar ser recriados.")
    pending?.let { id ->
        AlertDialog(onDismissRequest = { pending = null }, title = { Text("Trocar o ícone?") },
            text = { Text("Alguns launchers fecham o app ao trocar o ícone. Tarefas em andamento continuam no serviço em segundo plano.") },
            confirmButton = { TextButton({ runCatching { AppIcons.set(ctx, id) }; current = AppIcons.current(ctx); pending = null }) { Text("Trocar") } },
            dismissButton = { TextButton({ pending = null }) { Text("Cancelar") } })
    }
}

@Composable
private fun ThemePreview(m: ThemeMode) {
    val dark = when (m) { ThemeMode.DARK -> true; ThemeMode.LIGHT -> false; ThemeMode.SYSTEM -> null }
    val bgA = if (dark == true) Color(0xFF111111) else Color(0xFFFBFAF7)
    val bgB = if (dark == false) Color(0xFFFBFAF7) else Color(0xFF111111)
    Box(Modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(12.dp))) {
        Row(Modifier.fillMaxSize()) { Box(Modifier.weight(1f).fillMaxHeight().background(bgA)); Box(Modifier.weight(1f).fillMaxHeight().background(bgB)) }
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(KitHue.Blue, KitHue.Teal, KitHue.Pink).forEach { h ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(h)); Spacer(Modifier.width(4.dp))
                    Box(Modifier.width(36.dp).height(5.dp).clip(CircleShape).background(Color(0xFF8A8A8A).copy(alpha = .5f)))
                }
            }
        }
    }
}
