package dev.fluwy.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Api
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Webhook
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.connectors.HubApi
import dev.fluwy.app.connectors.HubConnectors
import dev.fluwy.app.triggers.NewTriggerLogic
import dev.fluwy.app.triggers.NewTriggerLogic.Source
import dev.fluwy.app.triggers.NewTriggerSave
import dev.fluwy.app.ui.theme.Fluwy
import dev.fluwy.app.webhooks.WebhookHub
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** Modal "Novo gatilho" em 5 etapas: nome, origem, condição, conversa/instrução e intervalo. */
@Composable
internal fun NewTriggerDialog(onDismiss: () -> Unit) {
    val app = FluwyApp.instance
    val ctx = LocalContext.current
    val c = Fluwy.c
    val scope = rememberCoroutineScope()
    val st by app.store.state.collectAsStateWithLifecycle()
    var d by remember { mutableStateOf(NewTriggerLogic.Draft(sessionId = st.sessions.maxByOrNull { it.updatedAt }?.id.orEmpty())) }
    var conns by remember { mutableStateOf<List<HubConnectors.Conn>>(emptyList()) }
    var actions by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var advanced by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(d.source) { if (d.source == Source.CONNECTOR && conns.isEmpty()) runCatching { HubConnectors.connections(app.store) }.onSuccess { conns = it }.onFailure { err = it.message } }
    val piece = d.target.substringBefore('|')
    LaunchedEffect(d.source, piece) {
        actions = emptyList()
        if (d.source != Source.CONNECTOR || piece.isBlank()) return@LaunchedEffect
        runCatching { HubApi.piece(piece) }.onSuccess { meta -> actions = (meta["actions"] as? JsonObject).orEmpty().values.mapNotNull { it as? JsonObject } }.onFailure { err = it.message }
    }
    fun JsonObject.s(k: String) = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()

    AlertDialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false), modifier = Modifier.fillMaxWidth(0.94f),
        title = { Text("Novo gatilho") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StepTitle(1, "Nome")
            FluwyField(d.name, { d = d.copy(name = it.take(60)) }, "Ex.: E-mails de clientes")

            StepTitle(2, "Origem")
            Segmented(listOf("Webhook do Hub", "Web API", "Conector", "Página web"), d.source.ordinal) { i ->
                val s = Source.entries[i]
                if (s != d.source) d = d.copy(source = s, target = "", action = "", fields = emptyList(), values = emptyMap(),
                    intervalS = NewTriggerLogic.intervals(s).first().first)
            }
            when (d.source) {
                Source.WEBHOOK -> PickList(WebhookHub.all(ctx).map { PickItem(it.slug, it.name, it.description.ifBlank { it.slug }) }, d.target, Icons.Rounded.Webhook,
                    "Nenhum webhook no API Hub.") { d = d.copy(target = it) }
                Source.WEBAPI -> PickList(dev.fluwy.app.browser.WebApiHub.all(ctx).filter { !it.sensitive }.map { PickItem(it.slug, it.name, it.description.ifBlank { it.slug }) },
                    d.target, Icons.Rounded.Api, "Nenhuma Web API de leitura no Hub.") { d = d.copy(target = it) }
                Source.CONNECTOR -> {
                    PickList(conns.map { PickItem(it.pieceName + "|" + it.externalId, HubConnectors.appName(it.pieceName), it.displayName) }, d.target, Icons.Rounded.Extension,
                        "Nenhum conector conectado no hub.") { d = d.copy(target = it, action = "", fields = emptyList(), values = emptyMap()) }
                    if (actions.isNotEmpty()) {
                        FluwyDropdown("Ação de leitura", d.action, actions.map { it.s("name") to it.s("displayName").ifBlank { it.s("name") } }) { n ->
                            d = d.copy(action = n, fields = NewTriggerLogic.fields(actions.firstOrNull { it.s("name") == n }), values = emptyMap())
                        }
                        d.fields.forEach { f ->
                            val label = f.label + if (f.required) " *" else ""
                            val v = d.values[f.key].orEmpty()
                            fun set(x: String) { d = d.copy(values = d.values + (f.key to x)) }
                            when {
                                f.options.isNotEmpty() -> FluwyDropdown(label, v, f.options.map { it.second to it.first }) { set(it) }
                                f.type == "CHECKBOX" -> Row { Switch(v == "true", { set(it.toString()) }); Spacer(Modifier.width(8.dp)); Text(label, fontSize = 13.sp, color = c.ink2) }
                                else -> FluwyField(v, { set(it.take(500)) }, label)
                            }
                        }
                        if (d.action.isNotBlank()) {
                            Text(if (advanced) "Ocultar avançado" else "Avançado (JSON)", fontSize = 12.sp, color = c.accent, modifier = Modifier.clickable { advanced = !advanced })
                            if (advanced) FluwyField(d.advanced, { d = d.copy(advanced = it) }, "JSON extra (ex.: {\"limit\":10})", minLines = 2)
                        }
                    }
                }
                Source.SITE -> FluwyField(d.url, { d = d.copy(url = it.trim()) }, "Endereço da página (https://…)")
            }

            StepTitle(3, "Condição")
            FluwyField(d.condition, { d = d.copy(condition = it.take(300)) }, "Ex.: só e-mails de fulano (opcional)")
            Text(remember(d.condition, d.target, d.source) { NewTriggerSave.preview(ctx, d) }, fontSize = 12.sp, color = c.ink3)

            StepTitle(4, "Conversa e tarefa")
            FluwyDropdown("Conversa a acordar", d.sessionId, st.sessions.sortedByDescending { it.updatedAt }.take(30).map { it.id to it.title.ifBlank { "Sem título" } }) { d = d.copy(sessionId = it) }
            FluwyField(d.instruction, { d = d.copy(instruction = it.take(800)) }, "O que o agente deve fazer", minLines = 2)

            if (d.source != Source.WEBHOOK) {
                StepTitle(5, "Verificar a cada")
                IntervalChips(NewTriggerLogic.intervals(d.source), d.intervalS) { d = d.copy(intervalS = it) }
                if (d.source == Source.SITE) Text("Páginas web usam o agendador do Android (mínimo 15 min).", fontSize = 11.sp, color = c.ink3)
            } else Text("Webhooks acordam a conversa assim que o evento chega.", fontSize = 11.sp, color = c.ink3)
            NewTriggerLogic.problem(d)?.let { Text(it, color = c.ink3, fontSize = 12.sp) }
            err?.let { Text(it, color = c.err, fontSize = 12.sp) }
        }
    }, confirmButton = {
        val problem = NewTriggerLogic.problem(d)
        if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = c.accent)
        else TextButton({
            busy = true; err = null
            scope.launch {
                runCatching { NewTriggerSave.save(ctx.applicationContext as FluwyApp, d) }
                    .onSuccess { android.widget.Toast.makeText(ctx, "Gatilho criado · $it", android.widget.Toast.LENGTH_LONG).show(); onDismiss() }
                    .onFailure { err = it.message; dev.fluwy.app.diag.ErrorLog.log("trigger", "criar gatilho: ${it.message}") }
                busy = false
            }
        }, enabled = problem == null) { Text("Criar") }
    }, dismissButton = { TextButton(onDismiss) { Text("Cancelar") } })
}
