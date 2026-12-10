package dev.fluwy.app.proxy

import dev.fluwy.app.FluwyApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Um proxy do pool, com resultado da última validação. `residential` só marca o que o provedor/import informou. */
@Serializable
data class PoolProxy(
    val host: String,
    val port: Int,
    val scheme: ProxyScheme = ProxyScheme.HTTP,
    val latencyMs: Int = -1,
    val alive: Boolean = false,
    val lastCheckedMs: Long = 0L,
    val source: String = "import",
    val residential: Boolean = false,
) {
    val key: String get() = "${scheme.name.lowercase()}://$host:$port"
    fun toProfile() = ProxyProfile(id = key, name = key, scheme = scheme, host = host, port = port)
}

/** Como o API Hub usa o pool: desligado, estático (um fixo) ou rotativo (troca a cada N requisições). */
@Serializable
data class PoolSettings(
    val enabled: Boolean = false,
    val mode: String = "random",   // "random" | "static"
    val rotateEveryN: Int = 5,
    val staticKey: String = "",
)

/**
 * Pool de proxies do Fluwy. É abastecido por importação/colagem ou pela entrada `proxy_pool` do API Hub (que o usuário
 * edita para apontar o seu provedor). NÃO varre sites nem captura proxies de terceiros. A validação é rápida e paralela
 * (liveness + latência); mortos são removidos. Dá para o API Hub um proxy por requisição em modo estático ou rotativo.
 */
object ProxyPool {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val prefs by lazy { FluwyApp.instance.getSharedPreferences("proxy_pool", android.content.Context.MODE_PRIVATE) }
    private val base by lazy { OkHttpClient.Builder().retryOnConnectionFailure(false).build() }
    private const val TEST_URL = "https://www.gstatic.com/generate_204"

    fun list(): List<PoolProxy> = runCatching { json.decodeFromString<List<PoolProxy>>(prefs.getString("items", "[]")!!) }.getOrDefault(emptyList())
    fun save(items: List<PoolProxy>) { prefs.edit().putString("items", json.encodeToString(items.distinctBy { it.key })).apply() }
    fun settings(): PoolSettings = runCatching { json.decodeFromString<PoolSettings>(prefs.getString("settings", "")!!) }.getOrDefault(PoolSettings())
    fun saveSettings(s: PoolSettings) { prefs.edit().putString("settings", json.encodeToString(s)).apply() }

    /** Ranking: vivos primeiro, menor latência no topo; nunca-checados e mortos no fim. */
    fun ranked(items: List<PoolProxy> = list()): List<PoolProxy> = items.sortedWith(
        compareByDescending<PoolProxy> { it.alive }.thenBy { if (it.latencyMs < 0) Int.MAX_VALUE else it.latencyMs })

    /** Adiciona proxies (mescla por chave, mantém o status já conhecido do que já existe). */
    fun addAll(newOnes: List<PoolProxy>): Int {
        val cur = list().associateBy { it.key }.toMutableMap()
        var added = 0
        newOnes.forEach { p -> if (p.key !in cur) { cur[p.key] = p; added++ } }
        save(cur.values.toList()); return added
    }

    /** Parseia linhas "host:port", "scheme://host:port" ou "host:port:user:pass" (credenciais são ignoradas). */
    fun parseList(text: String, source: String = "import", residential: Boolean = false): List<PoolProxy> =
        text.lines().mapNotNull { raw ->
            val line = raw.trim(); if (line.isEmpty() || line.startsWith("#")) return@mapNotNull null
            var scheme = ProxyScheme.HTTP
            var rest = line
            Regex("^(https?|socks5?)://", RegexOption.IGNORE_CASE).find(line)?.let {
                scheme = when (it.groupValues[1].lowercase()) { "socks", "socks5" -> ProxyScheme.SOCKS; "https" -> ProxyScheme.HTTPS; else -> ProxyScheme.HTTP }
                rest = line.substring(it.range.last + 1)
            }
            val parts = rest.split(':'); if (parts.size < 2) return@mapNotNull null
            val host = parts[0].trim(); val port = parts[1].trim().toIntOrNull() ?: return@mapNotNull null
            if (host.isEmpty() || port !in 1..65535) return@mapNotNull null
            PoolProxy(host = host, port = port, scheme = scheme, source = source, residential = residential)
        }

    /**
     * Valida todos em paralelo (rápido, estilo scanner): conecta POR cada proxy a um endpoint leve, mede latência e
     * marca vivo/morto. [removeDead]=true tira os mortos do pool (auto-remoção pedida). Devolve a lista resultante.
     */
    suspend fun validateAll(timeoutMs: Int = 4000, concurrency: Int = 24, removeDead: Boolean = true): List<PoolProxy> = withContext(Dispatchers.IO) {
        val items = list()
        val checked = items.chunked(concurrency).flatMap { chunk ->
            coroutineScope { chunk.map { p -> async { check(p, timeoutMs) } }.awaitAll() }
        }
        val result = if (removeDead) checked.filter { it.alive } else checked
        save(result)
        ranked(result)
    }

    private fun check(p: PoolProxy, timeoutMs: Int): PoolProxy {
        val proxy = runCatching { ProxyValidator.okHttpProxy(p.toProfile()) }.getOrNull()
            ?: return p.copy(alive = false, lastCheckedMs = System.currentTimeMillis())
        val cli = base.newBuilder().proxy(proxy)
            .connectTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS).build()
        val t0 = System.currentTimeMillis()
        return runCatching {
            cli.newCall(Request.Builder().url(TEST_URL).head().build()).execute().use { r ->
                val ok = r.code in 200..399
                p.copy(alive = ok, latencyMs = (System.currentTimeMillis() - t0).toInt(), lastCheckedMs = System.currentTimeMillis())
            }
        }.getOrDefault(p.copy(alive = false, latencyMs = -1, lastCheckedMs = System.currentTimeMillis()))
    }

    // ---- seleção para o API Hub ----
    private val reqCount = AtomicInteger(0)

    /** Próximo proxy do pool conforme o modo, ou null se desligado/sem vivos. Rotativo troca a cada N requisições. */
    fun next(): PoolProxy? {
        val s = settings(); if (!s.enabled) return null
        val alive = ranked().filter { it.alive }
        return pick(alive, s.mode, s.rotateEveryN, s.staticKey, reqCount.getAndIncrement())
    }

    /** Seleção pura (testável): estático devolve o fixado (ou o melhor); rotativo escolhe por bloco de N requisições. */
    fun pick(alive: List<PoolProxy>, mode: String, n: Int, staticKey: String, counter: Int): PoolProxy? {
        if (alive.isEmpty()) return null
        if (mode == "static") return alive.firstOrNull { it.key == staticKey } ?: alive.first()
        val step = n.coerceAtLeast(1)
        return alive[Math.floorMod(counter / step, alive.size)]
    }

    /** Aplica o proxy do pool a um OkHttpClient, se o pool estiver ligado e tiver proxy vivo; senão devolve igual. */
    fun applyIfEnabled(client: OkHttpClient): OkHttpClient =
        next()?.let { runCatching { client.newBuilder().proxy(ProxyValidator.okHttpProxy(it.toProfile())).build() }.getOrDefault(client) } ?: client
}
