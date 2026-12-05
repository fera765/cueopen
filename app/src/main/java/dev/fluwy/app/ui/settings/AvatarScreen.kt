package dev.fluwy.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.ui.SettingsPage
import dev.fluwy.app.ui.kit.*
import dev.fluwy.app.ui.theme.Fluwy

/** Avatar do agente geral: mascote (embutido ou importado em SVG) e cor. Vale no chat, na sidebar e nas seções. */
@Composable
fun AvatarScreen(nav: NavController) = SettingsPage(nav, "Avatar do agente") {
    val app = FluwyApp.instance
    val c = Fluwy.c
    val st by app.store.state.collectAsStateWithLifecycle()
    val a = remember(st.agents) { app.store.generalAgent() }
    val color = Color(a.color)
    fun save(f: (dev.fluwy.app.data.AgentProfile) -> dev.fluwy.app.data.AgentProfile) = app.store.upsertAgent(f(app.store.generalAgent()))
    Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(140.dp).clip(CircleShape).background(color.copy(alpha = .16f)), contentAlignment = Alignment.Center) {
            dev.fluwy.app.ui.mascot.Mascot(a.face, color, 112.dp, Modifier, animated = true)
        }
        Spacer(Modifier.height(10.dp))
        Text(a.name, fontSize = 22.sp)
        Text("Aparece no chat, na sidebar e nas seções", fontSize = 13.sp, color = c.ink3)
    }
    KitHeader("Cor")
    KitGroup {
        KitBlock {
            val palette = KitHue.all + listOf(Color(0xFF2EC4C4), Color(0xFFFF5C8A), Color(0xFF151515))
            palette.chunked(7).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    row.forEach { h ->
                        val sel = h.toArgb() == color.toArgb()
                        Box(Modifier.size(36.dp).clip(CircleShape).background(h).border(if (sel) 3.dp else 0.dp, c.ink, CircleShape)
                            .clickable { save { it.copy(color = h.toArgb().toLong() and 0xFFFFFFFFL) } }, contentAlignment = Alignment.Center) {
                            if (sel) Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = Color.White)
                        }
                    }
                    repeat(7 - row.size) { Spacer(Modifier.size(36.dp)) }
                }
            }
        }
    }
    KitHeader("Mascote")
    KitGroup { KitBlock { dev.fluwy.app.ui.mascot.MascotPicker(a.face, color) { f -> save { it.copy(face = f) } } } }
    KitNote("Segure um mascote importado para removê-lo. Você também pode importar um SVG próprio.")
}
