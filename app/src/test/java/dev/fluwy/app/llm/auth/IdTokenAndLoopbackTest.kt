package dev.fluwy.app.llm.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import kotlin.concurrent.thread

class IdTokenAndLoopbackTest {
    private val enc = Base64.getUrlEncoder().withoutPadding()
    private val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private fun big(b: java.math.BigInteger) = enc.encodeToString(b.toByteArray().dropWhile { it == 0.toByte() }.toByteArray())
    private val jwks = (kp.public as RSAPublicKey).let { """{"keys":[{"kty":"RSA","kid":"k1","n":"${big(it.modulus)}","e":"${big(it.publicExponent)}"}]}""" }

    private fun jwt(claims: String, kid: String = "k1"): String {
        val h = enc.encodeToString("""{"alg":"RS256","kid":"$kid"}""".toByteArray()); val p = enc.encodeToString(claims.toByteArray())
        val sig = Signature.getInstance("SHA256withRSA").run { initSign(kp.private); update("$h.$p".toByteArray()); sign() }
        return "$h.$p.${enc.encodeToString(sig)}"
    }

    private val claims = """{"iss":"https://auth.openai.com","aud":"oaiapp_1","exp":2000,"nonce":"n1","sub":"user-1"}"""

    @Test fun `valid id token passes`() {
        IdTokenVerifier { jwks }.verify(jwt(claims), "https://auth.openai.com", "oaiapp_1", "n1", now = 1_000_000)
    }

    @Test fun `wrong nonce audience signature or expiry fail`() {
        val v = IdTokenVerifier { jwks }
        fun expect(code: String, block: () -> Unit) { try { block(); fail(code) } catch (e: OAuthError) { assertEquals(code, e.code) } }
        expect("id_token_nonce") { v.verify(jwt(claims), "https://auth.openai.com", "oaiapp_1", "other", 1_000_000) }
        expect("id_token_aud") { v.verify(jwt(claims), "https://auth.openai.com", "oaiapp_2", "n1", 1_000_000) }
        expect("id_token_expired") { v.verify(jwt(claims), "https://auth.openai.com", "oaiapp_1", "n1", 10_000_000) }
        expect("id_token_kid") { v.verify(jwt(claims, "k9"), "https://auth.openai.com", "oaiapp_1", "n1", 1_000_000) }
        val tampered = jwt(claims).split('.').let { it[0] + "." + enc.encodeToString(claims.replace("user-1", "user-2").toByteArray()) + "." + it[2] }
        expect("id_token_signature") { v.verify(tampered, "https://auth.openai.com", "oaiapp_1", "n1", 1_000_000) }
    }

    @Test fun `loopback parses only the callback path`() {
        assertEquals(mapOf("code" to "a b", "state" to "s"), LoopbackListener.parse("GET /auth/callback?code=a%20b&state=s HTTP/1.1", "/auth/callback"))
        assertNull(LoopbackListener.parse("GET /favicon.ico HTTP/1.1", "/auth/callback"))
        assertNull(LoopbackListener.parse("POST /auth/callback?code=a HTTP/1.1", "/auth/callback"))
    }

    @Test fun `loopback listener binds 127_0_0_1 and accepts only matching state once`() {
        val l = LoopbackListener(ttlMs = 10_000)
        assert(l.redirectUri.startsWith("http://127.0.0.1:") && l.redirectUri.endsWith("/auth/callback"))
        fun hit(q: String) = (URL(l.redirectUri + q).openConnection() as HttpURLConnection).run { val c = responseCode; disconnect(); c }
        var result: Map<String, String>? = null
        val t = thread { result = l.await("good") }
        Thread.sleep(100)
        assertEquals(404, hit("?code=x&state=bad"))
        assertEquals(200, hit("?code=c1&state=good"))
        t.join(5000)
        assertEquals("c1", result!!["code"])
    }
}
