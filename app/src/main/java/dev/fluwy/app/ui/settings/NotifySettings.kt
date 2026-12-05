package dev.fluwy.app.ui.settings

import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.agent.ActionGate
import dev.fluwy.app.notify.NotifyPrefs
import dev.fluwy.app.notify.NotifyRules
import dev.fluwy.app.ui.SettingsPage
import dev.fluwy.app.ui.kit.*
import dev.fluwy.app.ui.theme.Fluwy

private fun kindIcon(k: NotifyRules.Kind): Pair<ImageVector, Color> = when (k) {
    NotifyRules.Kind.APPROVAL -> Icons.Rounded.VerifiedUser to KitHue.Orange
    NotifyRules.Kind.QUESTION -> Icons.Rounded.HelpOutline to KitHue.Blue
    NotifyRules.Kind.SECURITY -> Icons.Rounded.Lock to KitHue.Slate
    NotifyRules.Kind.FAILURE -> Icons.Rounded.ErrorOutline to KitHue.Red
    NotifyRules.Kind.DONE -> Icons.Rounded.TaskAlt to KitHue.Green
    NotifyRules.Kind.MONITOR -> Icons.Rounded.Visibility to KitHue.Teal
    NotifyRules.Kind.TRIGGER -> Icons.Rounded.Bolt to KitHue.Amber
    NotifyRules.Kind.DOWNLOAD -> Icons.Rounded.Download to KitHue.Indigo
}

@Composable
fun NotificationsScreen(nav: NavController) = SettingsPage(nav, "Notificações") {
    val ctx = nav.context
    val p by NotifyPrefs.state.collectAsStateWithLifecycle()
    val on = NotifyRules.Kind.entries.count { it.key !in p.disabled }
    KitNote("Tudo continua no histórico de notificações do app. Aqui você escolhe o que aparece no Android. $on de ${NotifyRules.Kind.entries.size} ativas.")
    KitHeader("Receber")
    KitGroup {
        NotifyRules.Kind.entries.forEach { k ->
            val (icon, hue) = kindIcon(k)
            KitToggle(k.label, k.key !in p.disabled, icon, hue, k.sub) { NotifyPrefs.setEnabled(k, it) }
        }
    }
    if (NotifyRules.Kind.APPROVAL.key in p.disabled)
        KitNote("Aprovações desligadas: o card ainda aparece no chat e pagamentos críticos continuam avisando.")
    KitHeader("Silêncio")
    KitGroup {
        KitToggle("Horário silencioso", p.quietEnabled, Icons.Rounded.Bedtime, KitHue.Indigo,
            if (p.quietEnabled) "Das %02d:00 às %02d:00 · só o crítico avisa".format(p.quietFrom, p.quietTo) else "Desligado") { v -> NotifyPrefs.update { it.copy(quietEnabled = v) } }
        if (p.quietEnabled) KitBlock {
            HourStepper("Começa", p.quietFrom) { h -> NotifyPrefs.update { it.copy(quietFrom = h) } }
            Spacer(Modifier.height(8.dp))
            HourStepper("Termina", p.quietTo) { h -> NotifyPrefs.update { it.copy(quietTo = h) } }
        }
        KitToggle("Aviso dentro do app", p.inAppBanner, Icons.Rounded.NotificationsActive, KitHue.Pink, "Faixa no topo quando chega algo com o app aberto") { v -> NotifyPrefs.update { it.copy(inAppBanner = v) } }
    }
    KitHeader("Sistema")
    KitGroup {
        KitRow("Som e vibração", Icons.Rounded.Tune, KitHue.Slate, "Ajuste por canal nas configurações do Android", chevron = true) {
            runCatching { ctx.startActivity(Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, ctx.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        KitRow("Aprovações", Icons.Rounded.VerifiedUser, KitHue.Orange, "O que o agente faz sozinho, pergunta ou nunca faz", chevron = true) { nav.navigate("settings/approvals") }
    }
}

@Composable
private fun HourStepper(label: String, hour: Int, onChange: (Int) -> Unit) {
    val c = Fluwy.c
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontWeight = FontWeight.Medium)
        IconButton({ onChange((hour + 23) % 24) }) { Icon(Icons.Rounded.Remove, "Menos") }
        Text("%02d:00".format(hour), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
        IconButton({ onChange((hour + 1) % 24) }) { Icon(Icons.Rounded.Add, "Mais") }
    }
}

private fun catIcon(cat: ActionGate.Category): Pair<ImageVector, Color> = when (cat) {
    ActionGate.Category.PURCHASE -> Icons.Rounded.ShoppingCart to KitHue.Orange
    ActionGate.Category.TRANSFER -> Icons.Rounded.SwapHoriz to KitHue.Violet
    ActionGate.Category.DELETE -> Icons.Rounded.DeleteOutline to KitHue.Red
    ActionGate.Category.SEND -> Icons.Rounded.Send to KitHue.Blue
    ActionGate.Category.ACCOUNT -> Icons.Rounded.Key to KitHue.Slate
}

/** Aprovações do agente geral: por categoria, Automático / Perguntar / Bloquear. Grava no perfil do agente (ActionGate lê). */
@Composable
fun ApprovalsScreen(nav: NavController) = SettingsPage(nav, "Aprovações") {
    val app = FluwyApp.instance
    val c = Fluwy.c
    val st by app.store.state.collectAsStateWithLifecycle()
    val a = remember(st.agents) { app.store.generalAgent() }
    fun save(f: (dev.fluwy.app.data.AgentProfile) -> dev.fluwy.app.data.AgentProfile) = app.store.upsertAgent(f(app.store.generalAgent()))
    KitNote("Vale para o agente geral e para os times de seções. Bloqueado nunca é executado, nem no modo autônomo.")
    KitHeader("Modo")
    KitGroup {
        KitToggle("100% autônomo", a.confirmMode == "auto", Icons.Rounded.AutoMode, KitHue.Amber,
            if (a.confirmMode == "auto") "Não pergunta nada; só respeita os bloqueios" else "Pergunta conforme as regras abaixo") { v ->
            save { it.copy(confirmMode = if (v) "auto" else "ask") }
        }
    }
    KitHeader("Por tipo de ação")
    KitGroup {
        ActionGate.Category.entries.forEach { cat ->
            val pol = ActionGate.policy(a.confirmMode, a.confirmCategories, a.blockCategories, cat)
            val (icon, hue) = catIcon(cat)
            KitBlock {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KitTile(icon, hue)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(cat.label, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Text(when (pol) { ActionGate.Policy.AUTO -> "Faz sozinho"; ActionGate.Policy.ASK -> "Pede sua aprovação"; ActionGate.Policy.BLOCK -> "Nunca faz" },
                            fontSize = 13.sp, color = if (pol == ActionGate.Policy.BLOCK) c.err else c.ink3)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth().clip(CircleShape).background(c.surface2).padding(3.dp)) {
                    listOf(ActionGate.Policy.AUTO to "Sempre", ActionGate.Policy.ASK to "Perguntar", ActionGate.Policy.BLOCK to "Nunca").forEach { (v, label) ->
                        val sel = pol == v
                        val enabled = !(a.confirmMode == "auto" && v == ActionGate.Policy.ASK)
                        Box(Modifier.weight(1f).clip(CircleShape).background(if (sel) c.ink else Color.Transparent)
                            .clickable(enabled = enabled) {
                                save { ag ->
                                    when (v) {
                                        ActionGate.Policy.BLOCK -> ag.copy(blockCategories = (ag.blockCategories + cat.id).distinct())
                                        ActionGate.Policy.ASK -> ag.copy(blockCategories = ag.blockCategories - cat.id, confirmCategories = (ag.confirmCategories + cat.id).distinct())
                                        ActionGate.Policy.AUTO -> ag.copy(blockCategories = ag.blockCategories - cat.id, confirmCategories = ag.confirmCategories - cat.id)
                                    }
                                }
                            }.padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
                            Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                                color = if (sel) c.bg else if (enabled) c.ink2 else c.ink3.copy(alpha = .5f))
                        }
                    }
                }
            }
        }
    }
    KitNote("Conectores têm permissões próprias por ferramenta (Conectores › ⋮ › Permissões). Uma aprovação vale uma única execução e expira em 30 min.")
}
