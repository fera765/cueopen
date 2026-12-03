package dev.fluwy.app.browser

import android.content.Context
import dev.fluwy.app.FluwyApp
import dev.fluwy.app.data.WebApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Web API Hub: APIs nativas (assets/webapi/builtins.json) + as do usuário/IA (mesmo slug sobrepõe a nativa). */
object WebApiHub {
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var cache: List<WebApi>? = null

    fun builtins(ctx: Context): List<WebApi> = cache ?: runCatching {
        json.decodeFromString<List<WebApi>>(ctx.assets.open("webapi/builtins.json").bufferedReader().readText())
            .map { it.copy(id = "builtin-" + it.slug, builtin = true) }
    }.getOrDefault(emptyList()).also { cache = it }

    /** Hub zerado a pedido do usuário (uma vez): apaga também as APIs salvas no aparelho. */
    private fun resetOnce(ctx: Context) {
        val p = ctx.getSharedPreferences("webapi_hub", Context.MODE_PRIVATE)
        if (p.getBoolean("reset_v1", false)) return
        val store = FluwyApp.instance.store
        store.state.value.webApis.map { it.slug }.forEach(store::deleteWebApi)
        p.edit().putBoolean("reset_v1", true).apply()
    }

    fun all(ctx: Context): List<WebApi> {
        resetOnce(ctx)
        val mine = FluwyApp.instance.store.state.value.webApis
        val bySlug = mine.associateBy { it.slug }
        // Cópia salva de uma nativa guarda só ligado/estatísticas; o código vem sempre da versão do app. Versão editada (builtin=false) vale inteira.
        return builtins(ctx).map { b -> bySlug[b.slug]?.let { m -> if (m.builtin || supersedes(b, m)) b.copy(enabled = m.enabled, runs = m.runs, errors = m.errors, lastError = m.lastError, lastRunAt = m.lastRunAt, state = m.state, failStreak = m.failStreak) else m } ?: b } + mine.filter { m -> builtins(ctx).none { it.slug == m.slug } }
    }
    /**
     * Builtin mais nova substitui a cópia instalada pelo usuário (ex.: mercadolivre_busca enviada como pacote e depois
     * incorporada ao app): mantém ligado/estatísticas. Cópia editada depois (versão ≥ a do app) continua valendo.
     */
    fun supersedes(b: WebApi, m: WebApi): Boolean = b.builtin && !m.builtin && b.version > m.version && m.source in setOf("upload", "manual", "ia")

    fun enabled(ctx: Context) = all(ctx).filter { it.enabled }
    fun find(ctx: Context, slug: String) = all(ctx).firstOrNull { it.slug == slug.trim() }

    fun validSlug(s: String) = Regex("^[a-z][a-z0-9_]{2,39}$").matches(s)

    /** Lista curta para a LLM: slug, descrição e parâmetros. */
    fun catalog(ctx: Context): String = enabled(ctx).joinToString("\n") { a ->
        doc(a)
    }.ifBlank { "(nenhuma API ativa no hub)" }

    /** Documentação de uma API para o modelo: o que faz, quando é ação externa e cada argumento com tipo e descrição. */
    fun doc(a: WebApi): String = "- ${a.slug}${if (WebApiLifecycle.state(a) == WebApiLifecycle.BROKEN) " [quebrada: falhou ${a.failStreak}x seguidas]" else ""}${if (a.sensitive) " [AÇÃO EXTERNA: só com pedido explícito do usuário, confirmed=true]" else ""}: ${a.description}\n" +
        a.params.filter { it.name != "confirmed" }.joinToString("\n") { p -> "    · " + p.name + " (" + p.type + (if (p.required) ", obrigatório" else "") + (if (p.default.isNotBlank()) ", padrão " + p.default else "") + "): " + p.description } +
        (if (a.params.any { it.name != "confirmed" }) "\n    · args " + dev.fluwy.app.agent.ToolSchemaDoc.compact(WebApiSchema.schema(a)) else "")

    private val STOP = setOf("para", "com", "uma", "que", "por", "dos", "das", "meu", "minha", "isso", "esse", "essa", "como", "mais", "the", "and")
    /** APIs do hub relacionadas ao pedido (palavras do pedido × nome, slug e descrição; WhatsApp por sinônimos). */
    fun relevant(ctx: Context, text: String, max: Int = 8): List<WebApi> {
        val t = text.lowercase()
        val wa = Regex("whats|zap\\b|zapzap|wpp|\\bwa\\b|mensage|grupo|contato|conversa").containsMatchIn(t)
        val words = Regex("[\\p{L}\\d]{3,}").findAll(t).map { it.value }.filter { it !in STOP }.toSet()
        return enabled(ctx).map { a ->
            val hay = (a.slug.replace('_', ' ') + " " + a.name + " " + a.description).lowercase()
            var score = words.count { w -> hay.contains(w.take(5)) }
            if (wa && a.slug.startsWith("whatsapp_")) score += 3
            a to score
        }.filter { it.second >= 2 }.sortedByDescending { it.second }.take(max).map { it.first }
    }

    /** Teste seguro (__dry_run): a API validou tudo e parou antes de agir — vira sucesso simulado. */
    fun dryOk(slug: String, out: String): String {
        if (!out.contains("__DRYRUN_OK__")) return out
        val note = Regex("__DRYRUN_OK__([^\"]*)").find(out)?.groupValues?.get(1)?.trim().orEmpty()
        return buildJsonObjectString(slug, note)
    }
    private fun buildJsonObjectString(slug: String, note: String) = kotlinx.serialization.json.buildJsonObject {
        put("api", JsonPrimitive(slug)); put("ok", JsonPrimitive(true)); put("dry_run", JsonPrimitive(true))
        put("results", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.buildJsonObject {
            put("ok", JsonPrimitive(true)); put("simulated", JsonPrimitive(true)); put("note", JsonPrimitive("teste seguro: " + note + " — nada foi enviado"))
        })))
    }.toString()

    /** Motores reais do [WebApiExecutor]: OkHttp (modo http) e WebView do pool (modo browser). */
    private class AppEngine(private val ctx: Context) : WebApiExecutor.Engine {
        override suspend fun http(a: WebApi, args: JsonObject, secrets: (String) -> String, dryRun: Boolean) = WebApiHttpRunner.run(a, args, secrets,
            cookies = { u -> runCatching { BrowserFeatures.sharedCookies().getCookie(u) }.getOrNull() },
            client = { FluwyApp.instance.proxyHttpClient(dev.fluwy.app.proxy.ProxyScope.BROWSER, it) }, dryRun = dryRun)
        override suspend fun browser(a: WebApi, args: JsonObject, workspace: java.io.File?, onChunk: ((String) -> Unit)?, forceKey: String?) =
            WebApiRunner.run(ctx, a, args, workspace = workspace, onChunk = onChunk, forceKey = forceKey)
        override fun fellBack(a: WebApi, reason: String) = dev.fluwy.app.diag.ActivityLog.write("webapi", "${a.slug}: http falhou ($reason); usado o browser")
    }

    /** Executa pelo núcleo único e registra a telemetria por etapa no diagnóstico. */
    suspend fun run(ctx: Context, a: WebApi, args: JsonObject, opts: WebApiExecutor.Opts): String {
        val r = WebApiExecutor.run(a, args, opts.copy(emptyHint = opts.emptyHint.ifBlank { runCatching { dev.fluwy.app.prompts.Prompts.render("webapi.empty_hint") }.getOrDefault("") }), AppEngine(ctx))
        if (!r.trace.ok) runCatching { dev.fluwy.app.diag.ActivityLog.write("webapi", "etapas: " + r.trace.line()) }
        return r.out
    }

    /** Execução crua (rascunhos, comparação, criação guiada): sem trava de site, cache nem estatísticas. */
    suspend fun execute(ctx: Context, a: WebApi, args: JsonObject, workspace: java.io.File? = null, onChunk: ((String) -> Unit)? = null,
                        secrets: (String) -> String = { it }, dryRun: Boolean = false, forceKey: String? = null): String =
        run(ctx, a, if (dryRun) JsonObject(args + ("__dry_run" to JsonPrimitive("true"))) else args,
            WebApiExecutor.Opts(workspace = workspace, onChunk = onChunk, secrets = secrets, draft = true, forceKey = forceKey))

    /** Chamada real (agente, fluxos, gatilhos, servidor local): núcleo único + estatísticas e estado da API. */
    suspend fun call(ctx: Context, a: WebApi, args0: JsonObject, workspace: java.io.File? = null, secrets: (String) -> String = { it },
                     forceKey: String? = null, strict: Boolean = false, onChunk: ((String) -> Unit)? = null): String {
        // Regras do usuário para o WhatsApp (bloqueados / só permitidos / sem grupos): sempre do app, nunca do modelo.
        val userCheck = (args0[HostVerificationGate.CHECK_ARG] as? JsonPrimitive)?.content == "true"
        val args = (if (a.slug.startsWith("whatsapp_")) JsonObject(args0 - "__wa_policy" + ("__wa_policy" to WhatsAppHub.policyJson(ctx))) else args0)
            .let { if (userCheck) JsonObject(it - HostVerificationGate.CHECK_ARG) else it }
        val dry = (args["__dry_run"] as? JsonPrimitive)?.content == "true"
        val out = run(ctx, a, args, WebApiExecutor.Opts(workspace = workspace, onChunk = onChunk, secrets = secrets, forceKey = forceKey, strict = strict, userCheck = userCheck))
            .also { if (a.slug.startsWith("whatsapp_send")) WaSelfChat.rememberFromResult(it) }
        if (out.contains("\"pending_verification\"") || out.contains("faltam argumentos")) return out
        val ok = out.contains("\"ok\":true")
        if (!dry && !out.contains("\"cached\":true")) runCatching { WebApiAutoHttp.maybeMigrate(ctx, a, args, out) }
        val store = FluwyApp.instance.store
        val err = if (ok) "" else Regex("\"error\":\"([^\"]*)").find(out)?.groupValues?.get(1).orEmpty()
        val base = store.state.value.webApis.firstOrNull { it.slug == a.slug } ?: a
        store.upsertWebApi(WebApiLifecycle.afterCall(base, out).copy(runs = base.runs + 1, errors = base.errors + if (ok) 0 else 1, lastError = err, lastRunAt = System.currentTimeMillis()))
        return out
    }
}
