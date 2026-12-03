package dev.fluwy.app.agent.selfimprove

import dev.fluwy.app.sandbox.Sandbox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Git no Linux do app e API do GitHub para a autoevolução. O token só sai do app como cabeçalho HTTP
 * (arquivo de config temporário apagado após cada comando git); nunca entra na URL do remoto nem em saídas.
 */
class SelfImproveGit(private val sandbox: Sandbox, private val sessionId: String, private val owner: String, private val repo: String, private val token: String) {
    val guestDir = "/root/workspace/fluwy-self"
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }

    data class Out(val code: Int, val text: String)

    /** Roda no repositório; com [auth], usa o cabeçalho do token por um arquivo temporário. */
    suspend fun sh(cmd: String, auth: Boolean = false, cwd: String = guestDir, timeoutSec: Long = 600): Out {
        val authGuest = "/root/workspace/.fluwy-self-auth"
        val authFile = sandbox.hostFile(authGuest, sessionId)
        return try {
            val prefix = if (auth) {
                val basic = android.util.Base64.encodeToString("x-access-token:$token".toByteArray(), android.util.Base64.NO_WRAP)
                authFile.writeText("[http]\n\textraheader = Authorization: Basic $basic\n")
                "export GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=include.path GIT_CONFIG_VALUE_0=$authGuest; "
            } else ""
            val r = sandbox.exec("export GIT_TERMINAL_PROMPT=0; $prefix$cmd", cwd = cwd, timeoutSec = timeoutSec, sessionId = sessionId)
            Out(r.exitCode, r.output.replace(token, "***"))
        } finally { runCatching { authFile.delete() } }
    }

    fun remoteUrl() = "https://github.com/$owner/$repo.git"

    private fun req(path: String) = Request.Builder().url("https://api.github.com/repos/$owner/$repo$path")
        .header("Authorization", "Bearer $token").header("Accept", "application/vnd.github+json").header("User-Agent", "Fluwy-self-improve")

    suspend fun defaultBranch(): String = withContext(Dispatchers.IO) {
        http.newCall(req("").build()).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("GitHub ${r.code} ao ler o repositório")
            json.parseToJsonElement(r.body!!.string()).jsonObject["default_branch"]?.jsonPrimitive?.contentOrNull ?: "main"
        }
    }

    /** Abre o PR (head = branch fluwy-self/…, base = principal). Devolve (número, url). */
    suspend fun openPr(branch: String, base: String, title: String, body: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        require(SelfImprovePolicy.safePushBranch(branch, base)) { "branch inválida" }
        val payload = buildJsonObject { put("title", title); put("head", branch); put("base", base); put("body", body); put("draft", false) }.toString()
        http.newCall(req("/pulls").post(payload.toRequestBody("application/json".toMediaType())).build()).execute().use { r ->
            val o = runCatching { json.parseToJsonElement(r.body!!.string()).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
            if (!r.isSuccessful) throw IllegalStateException("GitHub ${r.code}: ${o["message"]?.jsonPrimitive?.contentOrNull.orEmpty().take(200)}")
            (o["number"]?.jsonPrimitive?.intOrNull ?: 0) to o["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
        }
    }

    /** true se o PR ainda está aberto (falha de rede = assume aberto, para manter o limite). */
    suspend fun prOpen(number: Int): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(req("/pulls/$number").build()).execute().use { r ->
                if (r.code == 404) return@use false
                json.parseToJsonElement(r.body!!.string()).jsonObject["state"]?.jsonPrimitive?.contentOrNull != "closed"
            }
        }.getOrDefault(true)
    }
}
