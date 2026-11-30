package dev.fluwy.app.webhooks

import android.content.Context
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.browser.WaLocalServer
import dev.fluwy.app.diag.ErrorLog
import dev.fluwy.app.uiconnector.CredentialVault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Túnel opcional dos webhooks push (veja [WebhookTunnelPolicy]): roda cloudflared ou ngrok no Linux do app
 * (Alpine), apontando para o portão de [WaLocalServer.startGate]. O token do provedor fica no cofre cifrado
 * ([CredentialVault], chave no Android Keystore) e vai ao processo só por variável de ambiente (TUNNEL_TOKEN /
 * NGROK_AUTHTOKEN), nunca na linha de comando, em logs, no modelo ou em ferramentas.
 * Nunca liga sozinho: só [enable] (ação do usuário na tela) liga; [restore] religa após reinício apenas se o
 * próprio usuário o deixou ligado. Não há ferramenta do agente para isso.
 */
object WebhookTunnel {
    private const val DIR = "/opt/fluwy-hooks"
    private const val VAULT_ID = "webhook_tunnel"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    @Volatile private var proc: Process? = null

    data class Status(val running: Boolean = false, val baseUrl: String? = null, val note: String = "")
    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status

    private fun cfgFile(ctx: Context) = File(ctx.applicationContext.filesDir, "webhooks/tunnel.json")
    fun config(ctx: Context): WebhookTunnelConfig = runCatching { json.decodeFromString(WebhookTunnelConfig.serializer(), cfgFile(ctx).readText()) }.getOrDefault(WebhookTunnelConfig())
    fun saveConfig(ctx: Context, c: WebhookTunnelConfig) { cfgFile(ctx).apply { parentFile?.mkdirs(); writeText(json.encodeToString(WebhookTunnelConfig.serializer(), c)) } }

    private fun vault(ctx: Context) = CredentialVault(ctx)
    fun hasToken(ctx: Context) = runCatching { vault(ctx).has(VAULT_ID) }.getOrDefault(false)
    fun saveToken(ctx: Context, token: String) = vault(ctx).save(VAULT_ID, mapOf("token" to token.trim()))
    private fun token(ctx: Context) = runCatching { vault(ctx).load(VAULT_ID)?.get("token") }.getOrNull().orEmpty()

    /** URL pública de um webhook push (null se o túnel não está no ar). */
    fun publicUrl(h: HubWebhook): String? = status.value.baseUrl?.takeIf { status.value.running && h.origin == HubWebhook.ORIGIN_PUSH }?.let { WebhookTunnelPolicy.publicUrl(it, h) }

    /** Ação explícita do usuário: valida, grava e liga. Devolve problemas (vazio = ligando). */
    fun enable(ctx: Context, c: WebhookTunnelConfig): List<String> {
        val errs = WebhookTunnelPolicy.validate(c, token(ctx))
        if (errs.isNotEmpty()) return errs
        saveConfig(ctx, c.copy(enabled = true, hostname = WebhookTunnelPolicy.normalizeHost(c.hostname)))
        scope.launch { start(ctx.applicationContext as FluwyApp) }
        return emptyList()
    }

    fun disable(ctx: Context) {
        saveConfig(ctx, config(ctx).copy(enabled = false))
        scope.launch { mutex.withLock { kill(ctx.applicationContext as FluwyApp) }; _status.value = Status(note = "desligado") }
    }

    /** Após reinício: só religa se o usuário deixou ligado. */
    fun restore(ctx: Context) {
        val app = ctx.applicationContext as? FluwyApp ?: return
        if (config(app).enabled && proc?.isAlive != true) scope.launch { start(app) }
    }

    private fun hostDir(app: FluwyApp) = File(app.sandbox.alpineDir, DIR.trimStart('/')).apply { mkdirs() }

    private suspend fun kill(app: FluwyApp) {
        proc?.destroy(); proc = null
        runCatching { app.sandbox.exec("pkill -f 'fluwy-hooks-tunnel' >/dev/null 2>&1; true", cwd = "/tmp", timeoutSec = 20) }
        WaLocalServer.stopGate()
    }

    private suspend fun ensureBinary(app: FluwyApp, provider: String): String? {
        val arch = "case $(uname -m) in aarch64|arm64) A=arm64;; x86_64) A=amd64;; armv7*|armv8l|arm*) A=arm;; i?86) A=386;; *) A=arm64;; esac; " +
            "command -v curl >/dev/null || apk add --no-cache curl >/dev/null 2>&1; "
        val cmd = if (provider == WebhookTunnelConfig.PROVIDER_NGROK)
            "mkdir -p $DIR/bin; if $DIR/bin/ngrok version >/dev/null 2>&1; then echo OK; exit 0; fi; $arch" +
                "curl -fsSL --retry 3 -o /tmp/ngrok.tgz https://bin.equinox.io/c/bNyj1mQVY4c/ngrok-v3-stable-linux-${'$'}A.tgz && tar -xzf /tmp/ngrok.tgz -C $DIR/bin && rm -f /tmp/ngrok.tgz && chmod +x $DIR/bin/ngrok && $DIR/bin/ngrok version && echo OK"
        else
            "mkdir -p $DIR/bin; if $DIR/bin/cloudflared --version >/dev/null 2>&1; then echo OK; exit 0; fi; " +
                "if command -v cloudflared >/dev/null || apk add --no-cache cloudflared >/dev/null 2>&1; then ln -sf \"$(command -v cloudflared)\" $DIR/bin/cloudflared; $DIR/bin/cloudflared --version >/dev/null 2>&1 && { echo OK; exit 0; }; fi; $arch" +
                "curl -fsSL --retry 3 -o $DIR/bin/cloudflared.tmp https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-${'$'}A && chmod +x $DIR/bin/cloudflared.tmp && mv $DIR/bin/cloudflared.tmp $DIR/bin/cloudflared && echo OK"
        val r = app.sandbox.exec(cmd, cwd = "/tmp", timeoutSec = 600, idleTimeoutSec = 240)
        if (r.output.contains("OK")) return "$DIR/bin/" + (if (provider == WebhookTunnelConfig.PROVIDER_NGROK) "ngrok" else "cloudflared")
        ErrorLog.log("webhooks", "binário do túnel ($provider) indisponível: ${r.output.takeLast(300)}")
        return null
    }

    private suspend fun start(app: FluwyApp) = mutex.withLock {
        val c = config(app)
        if (!c.enabled) return@withLock
        val tok = token(app)
        if (tok.isBlank()) { _status.value = Status(note = "sem token no cofre"); return@withLock }
        if (!runCatching { app.sandbox.isInstalled() }.getOrDefault(false)) { _status.value = Status(note = "instale o Linux do app (Configurações › Sandbox) para usar o túnel"); return@withLock }
        kill(app)
        _status.value = Status(note = "ligando…")
        val port = WaLocalServer.startGate(app) ?: run { _status.value = Status(note = "porta do portão ocupada"); return@withLock }
        val bin = ensureBinary(app, c.provider) ?: run { _status.value = Status(note = "não consegui instalar ${c.provider} no Linux do app"); return@withLock }
        val log = File(hostDir(app), "tunnel.log").apply { delete() }
        val ngrok = c.provider == WebhookTunnelConfig.PROVIDER_NGROK
        val run = if (ngrok) "$bin http 127.0.0.1:$port --log stdout --log-format json" + (if (c.hostname.isNotBlank()) " --url https://${c.hostname}" else "")
            else "$bin tunnel --no-autoupdate --protocol http2 run"
        val env = if (ngrok) mapOf("NGROK_AUTHTOKEN" to tok) else mapOf("TUNNEL_TOKEN" to tok)
        proc = app.sandbox.spawn(": fluwy-hooks-tunnel; while true; do $run; echo FLUWY_TUNNEL_RESTART; sleep 5; done", log, env)
        runCatching { dev.fluwy.app.sandbox.SandboxService.start(app, "Túnel de webhooks ativo") }
        val deadline = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < deadline) {
            val text = runCatching { log.readText() }.getOrDefault("")
            val base = WebhookTunnelPolicy.baseUrl(c, text)
            val up = if (ngrok) base != null else WebhookTunnelPolicy.cloudflareConnected(text)
            if (up && base != null) { _status.value = Status(true, base, "no ar · portão 127.0.0.1:$port"); WebhookHub.touch(); return@withLock }
            delay(800)
        }
        val tail = WebhookTunnelPolicy.redact(runCatching { log.readText().takeLast(400) }.getOrDefault(""), tok)
        ErrorLog.log("webhooks", "túnel (${c.provider}) não conectou: $tail")
        _status.value = Status(proc?.isAlive == true, null, "não conectou em 60 s; confira o token" + (if (!ngrok) " e se o hostname aponta para http://localhost:$port no painel da Cloudflare" else ""))
    }
}
