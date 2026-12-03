package dev.fluwy.app.ui.settings

import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.sp
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.browser.BrowserDownloadPrefs
import dev.fluwy.app.ui.theme.Fluwy

/** Tamanho máximo de cada download do browser (vai para /root/workspace/downloads/ da conversa). */
@Composable
fun BrowserDownloadSettings() {
    val c = Fluwy.c
    val ctx = FluwyApp.instance
    var mb by remember { mutableIntStateOf(BrowserDownloadPrefs.maxMb(ctx)) }
    Text("Downloads do browser: até $mb MB por arquivo", fontSize = 14.sp)
    Slider(mb.toFloat(), { v -> mb = v.toInt().coerceAtLeast(1); BrowserDownloadPrefs.setMaxMb(ctx, mb) }, valueRange = 1f..BrowserDownloadPrefs.DEFAULT_MB.toFloat(),
        colors = SliderDefaults.colors(thumbColor = c.ink, activeTrackColor = c.ink))
}
