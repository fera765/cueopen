package dev.fluwy.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.agent.AgentConfigRules
import dev.fluwy.app.ui.theme.Fluwy
import dev.fluwy.app.wallet.WalletAgentPolicyStore

/**
 * Configurações > Agente: tudo o que era por agente agora vale para o agente geral único (nome/persona,
 * instruções globais, modelo, ferramentas e permissões, Android, carteira, autonomia/agenda e confirmações).
 * Autonomia e acessos ao Android gravam na hora (não se perdem no diálogo do sistema); o resto, em Salvar.
 */
@Composable
fun GeneralAgentScreen(nav: NavController) {
    val app = FluwyApp.instance
    val original = remember { app.store.generalAgent() }
    var a by remember { mutableStateOf(original) }
    val c = Fluwy.c
    val ctx = LocalContext.current
    var resumeTick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumeTick++ }
        lifecycleOwner.lifecycle.addObserver(obs); onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    val walletPolicies = remember { WalletAgentPolicyStore(app.applicationContext) }
    val wallet = remember(a.id) { AgentWalletDraft(walletPolicies, a.id) }
    var open by remember { mutableStateOf(emptySet<String>()) }
    fun toggle(k: String) { open = if (k in open) open - k else open + k }
    val errors = AgentConfigRules.validate(a)

    Scaffold(containerColor = c.bg, topBar = { FluwyTopBar("Agente", { nav.popBackStack() }) }) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("O Fluwy tem um único agente geral. As especialidades vêm das Skills.", fontSize = 13.sp, color = c.ink2)
            AgentEditSection("Nome e persona", Icons.Rounded.Face, AgentConfigRules.identity(a), "id" in open, { toggle("id") }) {
                AgentIdentityPanel(a) { a = it }
            }
            AgentEditSection("Instruções globais", Icons.Rounded.Psychology, AgentConfigRules.behavior(a), "behavior" in open, { toggle("behavior") }) {
                Text("Valem em todos os chats. No chat de uma seção, o agente geral combina estas instruções com o objetivo e as regras da seção e se molda a ela (a seção vence no que for específico dela; segurança e permissões nunca mudam).",
                    fontSize = 12.sp, color = c.ink3)
                FluwyField(a.instructions, { a = a.copy(instructions = it) }, "Instruções (como agir, tom, objetivos)", modifier = Modifier.height(200.dp), minLines = 5)
            }
            AgentEditSection("Modelo", Icons.Rounded.Memory, AgentConfigRules.model(a), "model" in open, { toggle("model") }) {
                ModelPicker(a.model ?: "", { a = a.copy(model = it.ifBlank { null }) }, "Modelo (vazio = padrão do app)", allowEmpty = true,
                    baseUrl = app.store.settings.baseUrl, apiKey = app.store.settings.apiKey)
            }
            AgentEditSection("Ferramentas, permissões, carteira e confirmações", Icons.Rounded.Build,
                AgentConfigRules.tools(a) + if (wallet.access) " · carteira" else "", "tools" in open, { toggle("tools") }) {
                AgentToolsPanel(a, wallet, { a = it }) { upd ->
                    a = upd
                    app.store.editGeneralAgent { cur -> cur.copy(deviceCaps = upd.deviceCaps, browserAutonomy = upd.browserAutonomy,
                        browserAutonomyGrantedBackground = upd.browserAutonomyGrantedBackground) }
                }
            }
            AgentEditSection("Autonomia e agenda", Icons.Rounded.Schedule, AgentConfigRules.autonomy(a), "auto" in open, { toggle("auto") }) {
                AgentAutonomyPanel(a, resumeTick, onToggle = { on ->
                    a = dev.fluwy.app.device.AgentAutonomyPolicy.setAutonomous(a, on)
                    app.store.editGeneralAgent { cur -> dev.fluwy.app.device.AgentAutonomyPolicy.setAutonomous(cur, on) }
                    dev.fluwy.app.scheduler.Heartbeat.sync(ctx, app.store.generalAgent())
                    if (on) dev.fluwy.app.device.DeviceCaps.requestBatteryUnrestricted(ctx)
                }) { a = it }
            }
            AgentEditSection("Avançado", Icons.Rounded.Tune, "${a.beats} ciclos · ${a.actions} ações", "adv" in open, { toggle("adv") }) {
                AgentAdvancedPanel(a) { a = it }
            }
            errors.forEach { Text("• $it", fontSize = 12.sp, color = c.err) }
            PillButton("Salvar", Icons.Rounded.Check, modifier = Modifier.fillMaxWidth(), enabled = errors.isEmpty()) {
                val saved = dev.fluwy.app.device.AgentAutonomyPolicy.mergeForSave(a.copy(name = a.name.trim()), original, app.store.generalAgent())
                app.store.editGeneralAgent { saved }
                dev.fluwy.app.scheduler.Heartbeat.sync(ctx, app.store.generalAgent())
                wallet.save(walletPolicies, a.id)
                if (saved.autonomous) app.agent.startAutonomy()
                nav.popBackStack()
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
