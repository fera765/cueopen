package dev.fluwy.app.llm.auth

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException

/**
 * Listener efêmero em http://127.0.0.1:<porta>/<path> para o retorno do OAuth. Só escuta na interface loopback,
 * aceita um único callback com o state esperado e fecha; expira após [ttlMs]. Pedidos de outros caminhos (favicon)
 * ou com state errado recebem 404 e não consomem o uso único.
 */
class LoopbackListener(private val path: String = "/auth/callback", private val ttlMs: Long = 5 * 60_000L) : Closeable {
    private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    val redirectUri: String = "http://127.0.0.1:${server.localPort}$path"
    @Volatile private var used = false

    /** Bloqueia até o callback com [state] chegar; devolve os parâmetros da query. Lança se expirar. */
    fun await(state: String): Map<String, String> {
        check(!used) { "Listener já usado" }
        val deadline = System.currentTimeMillis() + ttlMs
        try {
            while (true) {
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) throw SocketTimeoutException("expirou")
                server.soTimeout = left.toInt()
                server.accept().use { s ->
                    s.soTimeout = 10_000
                    val line = s.getInputStream().bufferedReader().readLine().orEmpty()
                    val params = parse(line, path)
                    val ok = params != null && params["state"] == state
                    val body = if (ok) "<h2>Pronto! Pode voltar ao Fluwy.</h2>" else "<h2>Não encontrado</h2>"
                    val head = if (ok) "200 OK" else "404 Not Found"
                    val bytes = "<html><head><meta charset=utf-8><meta name=viewport content='width=device-width'></head><body style='font-family:sans-serif;padding:24px'>$body</body></html>".toByteArray()
                    s.getOutputStream().apply {
                        write("HTTP/1.1 $head\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
                        write(bytes); flush()
                    }
                    if (ok) { used = true; return params!! }
                }
            }
        } finally { close() }
    }

    override fun close() { runCatching { server.close() } }

    companion object {
        /** "GET /auth/callback?code=a&state=b HTTP/1.1" → mapa de parâmetros; null se o caminho/método não conferir. */
        fun parse(requestLine: String, path: String): Map<String, String>? {
            val parts = requestLine.split(' ')
            if (parts.size < 2 || parts[0] != "GET") return null
            val target = parts[1]
            if (target.substringBefore('?') != path) return null
            return runCatching { OidcPkceStrategy.queryParams(target.substringAfter('?', "")) }.getOrNull()
        }
    }
}
