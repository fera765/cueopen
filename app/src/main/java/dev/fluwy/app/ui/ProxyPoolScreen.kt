package dev.fluwy.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.proxy.PoolProxy
import dev.fluwy.app.proxy.ProxyPool
import dev.fluwy.app.ui.kit.KitButton
import dev.fluwy.app.ui.kit.KitGroup
import dev.fluwy.app.ui.kit.KitNote
import dev.fluwy.app.ui.theme.Fluwy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Configurações > Proxy > Pool. Pool de proxies do Fluwy, abastecido por importação/colagem ou pela entrada
 * `proxy_pool` do API Hub (que o usuário edita para o seu provedor). Valida rápido (liveness + latência), ranqueia os
 * melhores no topo com scroll infinito, remove os mortos, e serve o API Hub/sistema em modo estático ou rotativo.
 * Não varre sites nem captura proxies de terceiros.
 */
@Composable
fun ProxyPoolScreen(nav: NavController) {
    val c = Fluwy.c
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf(ProxyPool.ranked()) }
    var settings by remember { mutableStateOf(ProxyPool.settings()) }
    var paste by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    var shown by remember { mutableStateOf(30) }
    val listState = rememberLazyListState()

    fun reload() { items = ProxyPool.ranked(); settings = ProxyPool.settings() }
    fun saveSettings(s: PoolSettingsEdit) { ProxyPool.saveSettings(settings.copy(enabled = s.enabled, mode = s.mode, rotateEveryN = s.n, staticKey = s.staticKey)); reload() }

    LaunchedEffect(listState, items.size) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last -> if (last >= shown - 4 && shown < items.size) shown = (shown + 30).coerceAtMost(items.size) }
    }

    Scaffold(containerColor = c.bg, topBar = { FluwyTopBar("Proxy · Pool", { nav.popBackStack() }) }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), state = listState, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                KitGroup {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Usar o pool", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = c.ink)
                            Text("API Hub, agente e browser usam o pool quando não há perfil escolhido para o escopo.", fontSize = 12.sp, color = c.ink2)
                        }
                        Switch(checked = settings.enabled, onCheckedChange = { saveSettings(editOf(settings).copy(enabled = it)) })
                    }
                    if (settings.enabled) {
                        Spacer(Modifier.height(10.dp))
                        Text("Modo", fontSize = 12.sp, color = c.ink3)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = settings.mode == "random", onClick = { saveSettings(editOf(settings).copy(mode = "random")) }, label = { Text("Rotativo") })
                            FilterChip(selected = settings.mode == "static", onClick = { saveSettings(editOf(settings).copy(mode = "static")) }, label = { Text("Estático") })
                        }
                        if (settings.mode == "random") {
                            Spacer(Modifier.height(6.dp))
                            OutlinedTextField(
                                value = settings.rotateEveryN.toString(),
                                onValueChange = { v -> v.toIntOrNull()?.let { saveSettings(editOf(settings).copy(n = it.coerceIn(1, 1000))) } },
                                label = { Text("Trocar a cada N requisições") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            Spacer(Modifier.height(4.dp))
                            Text(if (settings.staticKey.isBlank()) "Toque num proxy abaixo para fixá-lo." else "Fixo: ${settings.staticKey}", fontSize = 12.sp, color = c.ink2)
                        }
                    }
                }
            }
            item {
                KitGroup {
                    KitButton(text = if (busy == "api") "Buscando…" else "Atualizar do API Hub (proxy_pool)", modifier = Modifier.fillMaxWidth()) {
                        if (busy == null) scope.launch {
                            busy = "api"; msg = null
                            val added = runCatching { refreshFromApiHub(ctx) }.getOrElse { -1 }
                            busy = null
                            msg = if (added >= 0) "$added proxies novos da fonte do API Hub." else "Não consegui ler a fonte. Edite a entrada proxy_pool no API Hub com a URL do seu provedor."
                            reload()
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    KitButton(text = if (busy == "val") "Validando…" else "Validar agora (remove os mortos)", modifier = Modifier.fillMaxWidth()) {
                        if (busy == null) scope.launch { busy = "val"; msg = null; val r = runCatching { ProxyPool.validateAll() }.getOrNull(); busy = null; reload(); msg = "Vivos: ${r?.count { it.alive } ?: items.count { it.alive }}." }
                    }
                }
            }
            item {
                KitGroup {
                    Text("Colar lista (host:port por linha)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.ink)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = paste, onValueChange = { paste = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp), placeholder = { Text("1.2.3.4:8080\nsocks5://5.6.7.8:1080") })
                    Spacer(Modifier.height(8.dp))
                    KitButton(text = "Adicionar ao pool", modifier = Modifier.fillMaxWidth()) {
                        val added = ProxyPool.addAll(ProxyPool.parseList(paste)); paste = ""; reload(); msg = "$added adicionados."
                    }
                    msg?.let { Spacer(Modifier.height(8.dp)); KitNote(it) }
                }
            }
            item {
                Text("${items.size} no pool · ${items.count { it.alive }} vivos", fontSize = 12.sp, color = c.ink3, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
            }
            items(items.take(shown), key = { it.key }) { p -> PoolRow(p, settings, onPin = { saveSettings(editOf(settings).copy(staticKey = p.key, mode = "static", enabled = true)) }, onProfile = {
                runCatching { val st = FluwyApp.instance.proxyStore; st.saveProfiles(st.profiles() + p.toProfile()); msg = "Adicionado aos perfis: ${p.key}" }; reload()
            }, onDelete = { ProxyPool.save(ProxyPool.list().filterNot { it.key == p.key }); reload() }) }
            if (shown < items.size) item { Box(Modifier.fillMaxWidth().padding(12.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = c.accent) } }
        }
    }
}

@Composable
private fun PoolRow(p: PoolProxy, s: dev.fluwy.app.proxy.PoolSettings, onPin: () -> Unit, onProfile: () -> Unit, onDelete: () -> Unit) {
    val c = Fluwy.c
    val pinned = s.mode == "static" && s.staticKey == p.key
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPin() }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(if (p.alive) c.ok else c.err))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(p.key + if (pinned) "  ·  fixo" else "", fontSize = 13.sp, color = c.ink, fontFamily = FontFamily.Monospace)
            Text(buildString {
                append(if (p.latencyMs >= 0) "${p.latencyMs} ms" else "não testado")
                if (p.residential) append("  ·  residencial (não recomendado)")
                if (p.source.isNotBlank()) append("  ·  ${p.source}")
            }, fontSize = 11.sp, color = c.ink3)
        }
        if (p.residential) { Icon(Icons.Rounded.Home, "residencial", tint = c.warn, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
        IconButton(onClick = onProfile) { Icon(Icons.Rounded.Home, "usar como perfil", tint = c.ink3, modifier = Modifier.size(18.dp)) }
        IconButton(onClick = onDelete) { Icon(Icons.Rounded.Delete, "remover", tint = c.ink3, modifier = Modifier.size(18.dp)) }
    }
}

/** Helpers de edição das configurações do pool. */
private data class PoolSettingsEdit(val enabled: Boolean, val mode: String, val n: Int, val staticKey: String)
private fun editOf(s: dev.fluwy.app.proxy.PoolSettings) = PoolSettingsEdit(s.enabled, s.mode, s.rotateEveryN, s.staticKey)

private val poolJson = Json { ignoreUnknownKeys = true; isLenient = true }

/** Roda a entrada proxy_pool do API Hub, lê results[].proxy e adiciona ao pool. Devolve quantos novos. */
private suspend fun refreshFromApiHub(ctx: android.content.Context): Int = withContext(Dispatchers.IO) {
    val api = dev.fluwy.app.browser.WebApiHub.all(ctx).firstOrNull { it.slug == "proxy_pool" } ?: return@withContext -1
    val out = dev.fluwy.app.browser.WebApiHub.execute(ctx, api, kotlinx.serialization.json.JsonObject(emptyMap()))
    val results = runCatching { poolJson.parseToJsonElement(out).jsonObject["results"]?.jsonArray }.getOrNull() ?: return@withContext -1
    val lines = results.mapNotNull { runCatching { it.jsonObject["proxy"]?.jsonPrimitive?.content }.getOrNull() }
    ProxyPool.addAll(ProxyPool.parseList(lines.joinToString("\n"), source = "api_hub"))
}
