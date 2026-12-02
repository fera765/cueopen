package dev.fluwy.app.llm.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.URI

class SiwcAuthTest {
    private fun query(url: String) = OidcPkceStrategy.queryParams(URI(url).rawQuery)
    private val ok = """{"access_token":"at1","refresh_token":"rt1","expires_in":3600,"scope":"openid profile email offline_access resource.invoke chatgpt.tokens.use.direct","id_token":"x"}"""

    @Test fun `pkce matches RFC 7636 vector and attempts are unique`() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", Pkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        val a = Pkce.attempt(); val b = Pkce.attempt()
        assertTrue(a.verifier.length in 43..128)
        assertTrue(a.state != b.state && a.nonce != b.nonce && a.verifier != b.verifier)
    }

    @Test fun `first sign-in registers dynamically with agent hint and host id`() {
        val s = OidcPkceStrategy(Siwc.config, { _, _ -> 500 to "" }, null)
        val p = s.pending("http://127.0.0.1:5555/auth/callback", null)
        val url = s.authorizeUrl(p, "urn:uuid:abc", idTokenHint = "old")
        assertTrue(url.startsWith("https://auth.openai.com/api/accounts/authorize?"))
        val q = query(url)
        assertEquals("dynamic_agent_client", q["client_id"])
        assertEquals("Fluwy", q["agent_name_hint"])
        assertEquals("urn:uuid:abc", q["ext_agent_host_id"])
        assertEquals("openid profile email offline_access resource.invoke chatgpt.tokens.use.direct", q["scope"])
        assertEquals("https://api.openai.com/v1", q["resource"])
        assertEquals("S256", q["code_challenge_method"])
        assertEquals(Pkce.challenge(p.attempt.verifier), q["code_challenge"])
        assertEquals("code", q["response_type"])
        assertEquals("http://127.0.0.1:5555/auth/callback", q["redirect_uri"])
        assertEquals(p.attempt.state, q["state"]); assertEquals(p.attempt.nonce, q["nonce"])
        assertNull(q["id_token_hint"])
        assertFalse(url.contains("+"))
    }

    @Test fun `reauth uses issued client id without agent hint`() {
        val s = OidcPkceStrategy(Siwc.config, { _, _ -> 500 to "" }, null)
        val p = s.pending("http://127.0.0.1:1/auth/callback", "oaiapp_123")
        val q = query(s.authorizeUrl(p, "urn:uuid:abc", "idt"))
        assertEquals("oaiapp_123", q["client_id"]); assertNull(q["agent_name_hint"]); assertEquals("idt", q["id_token_hint"])
    }

    @Test fun `callback validation`() {
        val s = OidcPkceStrategy(Siwc.config, { _, _ -> 500 to "" }, null)
        val reg = s.pending("r", null)
        val st = reg.attempt.state
        assertEquals(OidcPkceStrategy.Callback.Code("c", "oaiapp_1"), s.parseCallback(mapOf("state" to st, "code" to "c", "client_id" to "oaiapp_1"), reg))
        assertTrue(s.parseCallback(mapOf("state" to st, "code" to "c"), reg) is OidcPkceStrategy.Callback.Invalid)
        assertTrue(s.parseCallback(mapOf("state" to "x", "code" to "c", "client_id" to "o"), reg) is OidcPkceStrategy.Callback.Invalid)
        assertEquals(OidcPkceStrategy.Callback.Denied, s.parseCallback(mapOf("state" to st, "error" to "access_denied"), reg))
        val re = s.pending("r", "oaiapp_1")
        assertEquals(OidcPkceStrategy.Callback.Code("c", "oaiapp_1"), s.parseCallback(mapOf("state" to re.attempt.state, "code" to "c"), re))
        assertTrue(s.parseCallback(mapOf("state" to re.attempt.state, "code" to "c", "client_id" to "other"), re) is OidcPkceStrategy.Callback.Invalid)
    }

    @Test fun `exchange posts verifier redirect and resource with issued client`() {
        var sent: Map<String, String> = emptyMap(); var to = ""
        val s = OidcPkceStrategy(Siwc.config, { u, f -> to = u; sent = f; 200 to ok }, null)
        val p = s.pending("http://127.0.0.1:9/auth/callback", null)
        val c = s.exchange("code1", "oaiapp_9", p, now = 1000)
        assertEquals("https://auth.openai.com/api/accounts/oauth/token", to)
        assertEquals(mapOf("grant_type" to "authorization_code", "client_id" to "oaiapp_9", "code" to "code1", "code_verifier" to p.attempt.verifier,
            "redirect_uri" to "http://127.0.0.1:9/auth/callback", "resource" to "https://api.openai.com/v1"), sent)
        assertEquals("oaiapp_9", c.clientId); assertEquals(1000 + 3_600_000L, c.expiresAt); assertEquals("rt1", c.refresh)
    }

    @Test fun `exchange rejects missing direct scope and surfaces oauth errors`() {
        val noScope = OidcPkceStrategy(Siwc.config, { _, _ -> 200 to """{"access_token":"a","scope":"openid"}""" }, null)
        try { noScope.exchange("c", "o", noScope.pending("r", "o"), 0); fail() } catch (e: OAuthError) { assertTrue(e.code.startsWith("scope_missing")) }
        val bad = OidcPkceStrategy(Siwc.config, { _, _ -> 400 to """{"error":"invalid_grant"}""" }, null)
        try { bad.exchange("c", "o", bad.pending("r", "o"), 0); fail() } catch (e: OAuthError) { assertEquals("invalid_grant", e.code) }
    }

    @Test fun `issued client id and host id persist in store meta`() {
        val store = InMemoryCredentialStore()
        store.setMeta(TokenManager.clientKey("chatgpt"), "oaiapp_7")
        val s = OidcPkceStrategy(Siwc.config, { _, _ -> 500 to "" }, null)
        val p = s.pending("r", store.meta(TokenManager.clientKey("chatgpt")))
        assertEquals("oaiapp_7", p.clientId); assertFalse(p.registering)
    }

    @Test fun `redact masks tokens`() {
        val t = Redact.text("""{"access_token":"abcdefghijkl","x":1} Authorization: Bearer sk-1234567890""")
        assertFalse(t.contains("abcdefghijkl")); assertFalse(t.contains("sk-1234567890"))
        assertFalse(Credential.OAuth("c", "secretaccess123", "secretrefresh123", 0, emptySet()).toString().contains("secretaccess123"))
    }
}
