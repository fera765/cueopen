package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApiHttpSpec
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException

/**
 * Regras de segurança do modo "http" das Web APIs (puro, testável na JVM):
 *  - só https; a única exceção é http://127.0.0.1 nas portas do servidor local do app;
 *  - nada de localhost/IPs privados/link-local/ULA de terceiros (SSRF), conferido no texto da URL E no DNS
 *    (cada IP resolvido, o que também barra DNS rebinding) — ver [SafeDns];
 *  - cabeçalhos proibidos (Host, Cookie, Content-Length, Proxy-*, Sec-*…) e sem CR/LF;
 *  - métodos limitados e limites de tamanho.
 */
object WebApiHttpGuard {
    val LOCAL_PORTS = 8787..8797
    val METHODS = setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")
    /** Métodos que alteram estado: a API vira sensível (confirmed=true) e o teste não envia. */
    val MUTATING = setOf("PUT", "PATCH", "DELETE")
    val FORBIDDEN_HEADERS = setOf("host", "content-length", "transfer-encoding", "connection", "keep-alive", "upgrade", "te",
        "trailer", "expect", "cookie", "cookie2", "accept-encoding", "origin-agent-cluster", "via", "forwarded", "x-forwarded-for", "x-real-ip")
    private val FORBIDDEN_PREFIX = listOf("proxy-", "sec-")
    private val HEADER_NAME = Regex("^[A-Za-z0-9!#$%&'*+.^_`|~-]{1,64}$")
    private val BLOCKED_HOST = Regex("(?i)^(localhost|.*\\.localhost|.*\\.local|.*\\.internal|.*\\.lan|.*\\.home\\.arpa|metadata\\.google\\.internal)$")

    /** Erro (texto) ou null se a URL pode ser chamada. */
    fun checkUrl(url: String): String? {
        val u = runCatching { URI(url.trim()) }.getOrElse { return "URL inválida" }
        val scheme = u.scheme?.lowercase() ?: return "URL sem esquema"
        val host = u.host?.lowercase()?.removePrefix("[")?.removeSuffix("]") ?: return "URL sem host"
        if (u.rawUserInfo != null) return "URL com usuário/senha não é permitida"
        if (scheme == "http") {
            return if (host == "127.0.0.1" && u.port in LOCAL_PORTS) null
            else "só https é permitido (exceção: http://127.0.0.1 nas portas ${LOCAL_PORTS.first}–${LOCAL_PORTS.last} do app)"
        }
        if (scheme != "https") return "só https é permitido"
        if (BLOCKED_HOST.matches(host)) return "host local/interno bloqueado ($host)"
        literalIp(host)?.let { if (isBlockedAddress(it)) return "IP privado/local bloqueado ($host)" }
        return null
    }

    /** IP literal (v4 ou v6) sem consultar DNS; null se for nome. */
    fun literalIp(host: String): InetAddress? {
        val h = host.removePrefix("[").removeSuffix("]")
        val v4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(h)
        if (!v4 && !h.contains(':')) return null
        return runCatching { InetAddress.getByName(h) }.getOrNull()
    }

    fun isBlockedAddress(a: InetAddress): Boolean {
        if (a.isLoopbackAddress || a.isAnyLocalAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return true
        val b = a.address
        if (a is Inet4Address) {
            val b0 = b[0].toInt() and 0xff; val b1 = b[1].toInt() and 0xff
            return b0 == 0 || (b0 == 100 && b1 in 64..127) || (b0 == 192 && b1 == 0 && (b[2].toInt() and 0xff) == 0) ||
                (b0 == 198 && b1 in 18..19) || b0 >= 224
        }
        if (a is Inet6Address) {
            val b0 = b[0].toInt() and 0xff
            if ((b0 and 0xfe) == 0xfc) return true  // ULA fc00::/7
            // IPv4 mapeado (::ffff:a.b.c.d) ou compatível: confere o IPv4 embutido
            val mapped = (0..9).all { b[it].toInt() == 0 } && ((b[10].toInt() and 0xff) == 0xff && (b[11].toInt() and 0xff) == 0xff || (b[10].toInt() == 0 && b[11].toInt() == 0))
            if (mapped) return isBlockedAddress(InetAddress.getByAddress(b.copyOfRange(12, 16)))
        }
        return false
    }

    /** Erro do cabeçalho ou null. */
    fun checkHeader(name: String, value: String): String? {
        val n = name.trim().lowercase()
        if (!HEADER_NAME.matches(name.trim())) return "nome de cabeçalho inválido: $name"
        if (n in FORBIDDEN_HEADERS || FORBIDDEN_PREFIX.any { n.startsWith(it) }) return "cabeçalho proibido: $name"
        if (value.contains('\r') || value.contains('\n')) return "cabeçalho $name com quebra de linha"
        if (value.length > 8_000) return "cabeçalho $name grande demais"
        return null
    }

    /** Validação estática da especificação (antes de qualquer envio). */
    fun checkSpec(spec: WebApiHttpSpec): List<String> {
        val r = ArrayList<String>()
        val m = spec.method.uppercase()
        if (m !in METHODS) r += "method inválido: ${spec.method} (use ${METHODS.joinToString()})"
        // Template: confere o esquema/host com os marcadores trocados por um valor neutro.
        val probe = spec.url.trim().replace(Regex("\\{\\{[^}]*\\}\\}"), "x")
        if (!Regex("^https?://[^/{}]+", RegexOption.IGNORE_CASE).containsMatchIn(spec.url.trim())) r += "url precisa ter esquema e host fixos (o host não pode vir de argumento)"
        checkUrl(probe)?.let { r += it }
        spec.headers.forEach { (k, v) -> checkHeader(k, v)?.let { r += it } }
        if (spec.bodyType !in setOf("json", "form", "text")) r += "body_type inválido: ${spec.bodyType} (json, form ou text)"
        if (spec.body.isNotBlank() && m in setOf("GET", "HEAD")) r += "body não é permitido com $m"
        if (spec.body.length > 100_000) r += "body grande demais"
        if (spec.timeoutS !in 3..90) r += "timeout_s fora de 3..90"
        if (!spec.resultsPath.startsWith("$")) r += "results_path precisa começar com \$"
        r += WebApiTokenRefresh.check(spec)
        return r
    }
}

/** DNS que recusa IPs privados/locais de terceiros (SSRF e DNS rebinding). 127.0.0.1 literal só chega aqui já validado. */
class SafeDns(private val delegate: okhttp3.Dns = okhttp3.Dns.SYSTEM) : okhttp3.Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        if (hostname == "127.0.0.1") return listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        val all = delegate.lookup(hostname)
        val ok = all.filterNot { WebApiHttpGuard.isBlockedAddress(it) }
        if (ok.isEmpty()) throw UnknownHostException("$hostname resolve para endereço privado/local (bloqueado)")
        return ok
    }
}
