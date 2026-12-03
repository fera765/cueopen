package dev.fluwy.app.browser

import dev.fluwy.app.browser.WebApiTelemetry.Stage
import dev.fluwy.app.data.WebApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Núcleo ÚNICO de execução das Web APIs (agente, workers, fluxos, gatilhos, servidor local, webapi_test e Concluir da
 * verificação humana passam por aqui). Etapas explícitas, cada uma com telemetria:
 * resolver args → validar schema → cache → plano (http | browser) → executar → detectar bloqueio → extrair
 * (dry-run, vazio explícito, host final esperado) → validar saída → gravar cache.
 * Os motores (OkHttp / WebView) entram por [Engine]; aqui não há Android — testável na JVM.
 */
object WebApiExecutor {
    interface Engine {
        suspend fun http(a: WebApi, args: JsonObject, secrets: (String) -> String, dryRun: Boolean): String
        suspend fun browser(a: WebApi, args: JsonObject, workspace: java.io.File?, onChunk: ((String) -> Unit)?, forceKey: String?): String
        /** http falhou por motivo estrutural e caiu para o browser (só registro). */
        fun fellBack(a: WebApi, reason: String) {}
    }

    data class Opts(
        val workspace: java.io.File? = null,
        val onChunk: ((String) -> Unit)? = null,
        val secrets: (String) -> String = { it },
        /** Aba física exigida (Concluir da verificação humana refaz na MESMA aba). */
        val forceKey: String? = null,
        /** Rascunho (webapi_test/criação guiada): sem trava de site, sem cache, sem validação de schema de saída. */
        val draft: Boolean = false,
        /** Args fora do schema = erro (agente). Fluxos/HTTP local só recebem a coerção. */
        val strict: Boolean = false,
        /** Conferência pedida pelo usuário (Concluir): pode passar pela trava do site. */
        val userCheck: Boolean = false,
        val emptyHint: String = "",
        val clock: () -> Long = System::currentTimeMillis,
    )

    data class Result(val out: String, val trace: WebApiTelemetry.Trace) { val ok get() = out.contains("\"ok\":true") }

    private val json = Json { ignoreUnknownKeys = true }

    private fun fail(a: WebApi, msg: String, extra: Map<String, Any> = emptyMap()) = JsonObject(mapOf(
        "api" to JsonPrimitive(a.slug), "ok" to JsonPrimitive(false), "error" to JsonPrimitive(msg.take(500))) +
        extra.mapValues { (_, v) -> if (v is Boolean) JsonPrimitive(v) else JsonPrimitive(v.toString()) }).toString()

    /** Etapa 1: obrigatórios presentes + padrões aplicados. */
    fun resolveArgs(a: WebApi, args: JsonObject): Pair<JsonObject, String?> {
        val missing = a.params.filter { it.required && (args[it.name] as? JsonPrimitive)?.content.isNullOrBlank() && args[it.name] !is JsonArray && args[it.name] !is JsonObject }.map { it.name }
        if (missing.isNotEmpty()) return args to "faltam argumentos: ${missing.joinToString()}"
        val defaults = a.params.filter { it.default.isNotBlank() && it.name !in args }.associate { p ->
            p.name to (p.default.toLongOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(p.default)) }
        return JsonObject(defaults + args) to null
    }

    /** Etapa 2: tipos/nomes pelo schema (args internos `__*` não passam pela validação). */
    fun validateSchema(a: WebApi, args: JsonObject, strict: Boolean): Pair<JsonObject, String?> {
        val internal = args.filterKeys { it.startsWith("__") }
        val (fixed, err) = WebApiSchema.check(a, JsonObject(args.filterKeys { !it.startsWith("__") }))
        if (err != null) return if (strict) args to err else args to null
        return JsonObject(fixed + internal) to null
    }

    /** Etapa "extrair": host final precisa ser o esperado. */
    fun hostProblem(a: WebApi, out: String): String? {
        val o = runCatching { json.parseToJsonElement(out) as? JsonObject }.getOrNull() ?: return null
        if ((o["ok"] as? JsonPrimitive)?.content != "true") return null
        val final = (o["url"] as? JsonPrimitive)?.content ?: return null
        val tpl = if (WebApiModeAdvisor.effectiveMode(a) == "http") a.http?.url.orEmpty() else a.urlTemplate
        val expected = WebApiHostCheck.staticHost(tpl).ifBlank { WebApiHostCheck.hostOf((o["requested_url"] as? JsonPrimitive)?.content.orEmpty()) }
        return WebApiHostCheck.mismatch(expected, final)
    }

    /** Etapa "validar saída": com schema de saída declarado, o 1º resultado precisa ter ao menos um dos campos. */
    fun outputProblem(a: WebApi, out: String): String? {
        if (a.outputSchema.isEmpty() || !out.contains("\"ok\":true")) return null
        val first = WebApiContract.results(out).firstOrNull() as? JsonObject ?: return null
        return if (a.outputSchema.keys.none { it in first }) "saída fora do schema: nenhum dos campos ${a.outputSchema.keys.take(6).joinToString()} no 1º resultado" else null
    }

    suspend fun run(a: WebApi, args0: JsonObject, o: Opts, engine: Engine): Result {
        val rec = WebApiTelemetry.Recorder(a.slug, o.clock)
        fun done(out: String) = Result(out, rec.trace()).also { WebApiTelemetry.record(it.trace) }
        val (resolved, missing) = resolveArgs(a, args0)
        rec.mark(Stage.RESOLVE_ARGS, missing == null, missing.orEmpty())
        if (missing != null) return done(fail(a, missing))
        val (args, schemaErr) = validateSchema(a, resolved, o.strict)
        rec.mark(Stage.VALIDATE_SCHEMA, schemaErr == null, schemaErr.orEmpty().take(80))
        if (schemaErr != null) return done(fail(a, schemaErr))
        val dry = (args["__dry_run"] as? JsonPrimitive)?.content == "true"
        // Verificação humana pendente no site: nenhum caminho bate de novo nele (só o Concluir do usuário, com intervalo).
        val tplUrl = if (WebApiModeAdvisor.effectiveMode(a) == "http") a.http?.url.orEmpty() else a.urlTemplate
        if (!o.draft && !HostVerificationGate.allow(tplUrl, o.userCheck, o.clock())) {
            rec.mark(Stage.DETECT_BLOCK, false, "verificação pendente")
            return done(HostVerificationGate.blockedJson(a.slug, tplUrl))
        }
        val cacheable = !o.draft && !dry && o.onChunk == null && !o.userCheck && WebApiRetryPolicy.idempotent(a.slug, a.sensitive) && !a.slug.startsWith("whatsapp_")
        val ck = WebApiResponseCache.key(a.slug, args)
        if (cacheable) WebApiResponseCache.get(ck, o.clock())?.let { rec.mark(Stage.CACHE_GET, true, "hit"); return done(WebApiResponseCache.markCached(it)) }
        val mode = WebApiModeAdvisor.effectiveMode(a)
        rec.mark(Stage.PLAN, true, mode)
        var out = if (mode == "http") engine.http(a, args, o.secrets, dry).let { h ->
            // http primeiro; browser só quando o http falhou por motivo estrutural e a API tem code de browser.
            if (dry || !WebApiHttpFallback.structural(h) || a.code.isBlank()) h
            else { engine.fellBack(a, WebApiHttpFallback.reason(h)); engine.browser(a.copy(mode = "browser"), args, o.workspace, o.onChunk, o.forceKey) }
        } else engine.browser(a, args, o.workspace, o.onChunk, o.forceKey)
        rec.mark(Stage.EXECUTE, out.contains("\"ok\":true") || out.contains("__DRYRUN_OK__") || out.contains("\"needs_human\":true"), if (out.contains("\"ok\":true")) "" else WebApiHttpFallback.reason(out))
        val human = dev.fluwy.app.agent.HumanVerifications.needsHuman(out)
        if (human) HostVerificationGate.hold(tplUrl, o.clock())
        rec.mark(Stage.DETECT_BLOCK, !human, if (human) "needs_human" else "")
        if (human) return done(out)
        out = WebApiHub.dryOk(a.slug, out).let { if (o.emptyHint.isNotBlank()) WebApiEmptyResult.mark(it, o.emptyHint) else it }
        val host = hostProblem(a, out)
        rec.mark(Stage.EXTRACT, host == null, host.orEmpty())
        if (host != null) return done(fail(a, host, mapOf("unexpected_host" to true, "url" to (Regex("\"url\":\"([^\"]*)\"").find(out)?.groupValues?.get(1) ?: ""))))
        if (out.contains("\"ok\":true") && !o.draft) HostVerificationGate.release(tplUrl)
        val schema = if (o.draft) null else outputProblem(a, out)
        rec.mark(Stage.VALIDATE_OUTPUT, schema == null, schema.orEmpty())
        if (schema != null) return done(fail(a, schema, mapOf("schema_mismatch" to true)))
        if (cacheable && !out.contains("\"empty\":true")) { WebApiResponseCache.put(ck, out, a.cacheTtlS, o.clock()); rec.mark(Stage.CACHE_PUT, true) }
        return done(out)
    }
}
