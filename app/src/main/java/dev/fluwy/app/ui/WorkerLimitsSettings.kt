package dev.fluwy.app.ui

import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.sp
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.Settings
import dev.fluwy.app.ui.theme.Fluwy

/** Workers (multi_agents/exército): orçamento por worker (0 = ilimitado) e minutos sem progresso até encerrar. */
@Composable
internal fun WorkerLimitsSettings(s: Settings) {
    val c = Fluwy.c
    val app = FluwyApp.instance
    val k = (s.workerTokenBudget / 100_000).toInt()
    Text("Orçamento por worker: " + if (k <= 0) "ilimitado" else "${k * 100}k tokens", fontSize = 14.sp)
    Slider(k.toFloat(), { v -> app.store.updateSettings { it.copy(workerTokenBudget = v.toLong() * 100_000) } }, valueRange = 0f..50f, steps = 49,
        colors = SliderDefaults.colors(thumbColor = c.ink, activeTrackColor = c.ink))
    Text("Encerrar worker sem progresso após: ${s.workerIdleMinutes} min (sem teto de tempo total)", fontSize = 14.sp)
    Slider(s.workerIdleMinutes.toFloat(), { v -> app.store.updateSettings { it.copy(workerIdleMinutes = v.toInt().coerceAtLeast(1)) } }, valueRange = 1f..120f,
        colors = SliderDefaults.colors(thumbColor = c.ink, activeTrackColor = c.ink))
}
