package dev.fluwy.app.ui
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.text.BasicTextField
import androidx.navigation.NavController
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.*
import dev.fluwy.app.scheduler.Scheduler
import kotlinx.coroutines.launch
import dev.fluwy.app.ui.theme.Fluwy
import dev.fluwy.app.wallet.WalletAgentPolicyStore
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Gatilhos: acordam uma conversa quando chega algo novo numa fonte (conector do hub ou página web). */
@Composable
internal fun TriggersSection(nav: NavController) {
    val ctx = LocalContext.current
    val c = Fluwy.c
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { dev.fluwy.app.triggers.TriggerStore.load(ctx) }
    val list by dev.fluwy.app.triggers.TriggerStore.all.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    if (creating) NewTriggerDialog { creating = false }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Gatilhos"); Spacer(Modifier.weight(1f))
            TextButton({ creating = true }) { Text("+ Novo gatilho", color = c.accent) }
        }
        ChatWebhookTriggersSection(nav)
        if (list.isEmpty()) Text("Nenhum gatilho. Peça a um agente, por exemplo: \"quando chegar e-mail de cliente, resuma e prepare a resposta\".", fontSize = 12.sp, color = c.ink3)
        list.forEach { t ->
            var menu by remember(t.id) { mutableStateOf(false) }
            FluwyCard(onClick = { nav.navigate("chat/${t.sessionId}") }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("⚡", fontSize = 18.sp); Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.name, fontWeight = FontWeight.SemiBold)
                        Text((if (t.source == "site") t.url else dev.fluwy.app.connectors.HubConnectors.appName(dev.fluwy.app.connectors.HubApi.pieceName(t.piece)) + " · " + t.action) +
                            " · a cada ${t.intervalMinutes} min", fontSize = 12.sp, color = c.ink2, maxLines = 1)
                        Text(when {
                            t.lastError != null -> "Erro: ${t.lastError.take(80)}"
                            t.lastRunAt == null -> "Aguardando a 1ª verificação"
                            else -> "Verificado ${dateFmt.format(Date(t.lastRunAt))} · ${t.history.sumOf { it.count }} evento(s)"
                        }, fontSize = 11.sp, color = if (t.lastError != null) c.err else c.ink3)
                    }
                    Switch(t.enabled, { on -> val n = t.copy(enabled = on); dev.fluwy.app.triggers.TriggerStore.upsert(ctx, n); dev.fluwy.app.triggers.TriggerEngine.schedule(ctx, n) },
                        colors = SwitchDefaults.colors(checkedTrackColor = c.ink, checkedThumbColor = c.bg))
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "Opções") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text("Verificar agora") }, onClick = { menu = false
                                scope.launch {
                                    val r = dev.fluwy.app.triggers.TriggerEngine.check(ctx.applicationContext as FluwyApp, t.id)
                                    android.widget.Toast.makeText(ctx, r, android.widget.Toast.LENGTH_LONG).show()
                                } })
                            DropdownMenuItem(text = { Text("Remover", color = c.err) }, onClick = { menu = false
                                dev.fluwy.app.triggers.TriggerEngine.cancel(ctx, t.id); dev.fluwy.app.triggers.TriggerStore.remove(ctx, t.id) })
                        }
                    }
                }
            }
        }
    }
}
