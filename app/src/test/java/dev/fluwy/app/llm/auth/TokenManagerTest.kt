package dev.fluwy.app.llm.auth

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class TokenManagerTest {
    private val now = 10_000_000L
    private fun cred(exp: Long) = Credential.OAuth("oaiapp_1", "old", "r0", exp, setOf("openid"))

    private class FakeStrategy(val outcome: (Credential.OAuth) -> RefreshOutcome) : AuthStrategy {
        override val kind = AuthKind.OIDC_PKCE
        val calls = AtomicInteger()
        override suspend fun refresh(c: Credential.OAuth): RefreshOutcome { calls.incrementAndGet(); delay(20); return outcome(c) }
    }

    private fun setup(c: Credential?, s: FakeStrategy): Pair<InMemoryCredentialStore, TokenManager> {
        val store = InMemoryCredentialStore(); store.write("p", c); store.setMeta(TokenManager.clientKey("p"), "oaiapp_1")
        return store to TokenManager(store, { s }, { now })
    }

    @Test fun `fresh token is returned without refresh`() = runBlocking {
        val s = FakeStrategy { error("não deveria") }
        val (_, m) = setup(cred(now + 3_600_000), s)
        assertEquals("old", m.secret("p")); assertEquals(0, s.calls.get())
    }

    @Test fun `refreshes proactively, rotates and persists once under concurrency`() = runBlocking {
        val s = FakeStrategy { RefreshOutcome.Refreshed(it.copy(access = "new", refresh = "r1", expiresAt = now + 3_600_000)) }
        val (store, m) = setup(cred(now + 60_000), s)
        val got = (1..5).map { async { m.secret("p") } }.awaitAll()
        assertTrue(got.all { it == "new" }); assertEquals(1, s.calls.get())
        assertEquals("r1", (store.read("p") as Credential.OAuth).refresh)
        assertEquals(CredentialStatus.SAVED, store.status("p", now))
    }

    @Test fun `classify rotates refresh token and keeps old when absent`() {
        val c = cred(0)
        val r = TokenResponses.classify(200, """{"access_token":"a2","refresh_token":"r2","expires_in":3600}""", c, now) as RefreshOutcome.Refreshed
        assertEquals("r2", r.credential.refresh); assertEquals(now + 3_600_000, r.credential.expiresAt)
        val keep = TokenResponses.classify(200, """{"access_token":"a3"}""", c, now) as RefreshOutcome.Refreshed
        assertEquals("r0", keep.credential.refresh)
        assertEquals(RefreshOutcome.NeedsLogin, TokenResponses.classify(400, """{"error":"invalid_grant"}""", c, now))
        assertEquals(RefreshOutcome.NeedsLogin, TokenResponses.classify(401, """{"error":{"code":"refresh_token_reused"}}""", c, now))
        assertEquals(RefreshOutcome.DiscardClient, TokenResponses.classify(401, """{"error":"invalid_client"}""", c, now))
        assertTrue(TokenResponses.classify(503, "", c, now) is RefreshOutcome.Transient)
    }

    @Test fun `invalid_grant keeps registration and asks for login`() = runBlocking {
        val (store, m) = setup(cred(now - 1), FakeStrategy { RefreshOutcome.NeedsLogin })
        try { m.secret("p"); fail() } catch (_: NeedsLoginException) {}
        assertEquals(CredentialStatus.NEEDS_LOGIN, store.status("p", now))
        assertEquals("oaiapp_1", store.meta(TokenManager.clientKey("p")))
    }

    @Test fun `invalid_client discards registration and credential`() = runBlocking {
        val (store, m) = setup(cred(now - 1), FakeStrategy { RefreshOutcome.DiscardClient })
        try { m.secret("p"); fail() } catch (_: NeedsLoginException) {}
        assertNull(store.read("p")); assertNull(store.meta(TokenManager.clientKey("p")))
        assertEquals(CredentialStatus.MISSING, store.status("p", now))
    }

    @Test fun `network error never erases credential`() = runBlocking {
        val (store, m) = setup(cred(now + 60_000), FakeStrategy { RefreshOutcome.Transient("rede") })
        assertEquals("old", m.secret("p")) // ainda válido: usa o atual
        store.write("p", cred(now - 1))
        try { m.secret("p"); fail() } catch (e: IOException) { assertTrue(e !is NeedsLoginException) }
        assertEquals(CredentialStatus.EXPIRED, store.status("p", now))
    }

    @Test fun `401 forces one refresh unless another request already rotated`() = runBlocking {
        val s = FakeStrategy { RefreshOutcome.Refreshed(it.copy(access = "new", expiresAt = now + 3_600_000)) }
        val (_, m) = setup(cred(now + 3_600_000), s)
        assertEquals("new", m.secret("p", failedAccess = "old"))
        assertEquals("new", m.secret("p", failedAccess = "old")) // já renovado: não renova de novo
        assertEquals(1, s.calls.get())
    }

    @Test fun `disconnect deletes locally and revokes`() = runBlocking {
        var revoked: Credential? = null
        val s = object : AuthStrategy { override val kind = AuthKind.OIDC_PKCE; override suspend fun revoke(c: Credential) { revoked = c; throw IOException("offline") } }
        val store = InMemoryCredentialStore(); store.write("p", cred(0))
        TokenManager(store, { s }, { now }).disconnect("p")
        assertNull(store.read("p")); assertTrue(revoked != null)
    }

    @Test fun `status mapping and api key passthrough`() = runBlocking {
        assertEquals(CredentialStatus.MISSING, CredentialStatus.of(null, now))
        assertEquals(CredentialStatus.SAVED, CredentialStatus.of(Credential.ApiKey("k"), now))
        assertEquals(CredentialStatus.NEEDS_LOGIN, CredentialStatus.of(Credential.OAuth("c", "a", "", now - 1, emptySet()), now))
        val store = InMemoryCredentialStore(); store.write("k", ApiKeyStrategy.begin("  sk-x  "))
        assertEquals("sk-x", TokenManager(store, { null }).secret("k"))
        assertEquals(Credential.OAuth("c", "a", "r", 5, setOf("x"), "i", true), CredentialCodec.decode(CredentialCodec.encode(Credential.OAuth("c", "a", "r", 5, setOf("x"), "i", true))))
    }
}
