package dev.fluwy.app.agent.selfimprove

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfImprovePolicyTest {
    private val src = "app/src/main/java/dev/fluwy/app/"

    @Test fun allowlistAcceptsAgentCode() {
        val v = SelfImprovePolicy.check("M\t${src}agent/ContextPruner.kt\nA\t${src}agent/learning/NewHint.kt\nM\tapp/src/test/java/dev/fluwy/app/agent/XTest.kt\nM\t${src}ui/ChatSteps.kt\nM\tdocs/features/agent-loop.md")
        assertTrue(v.denied.toString(), v.ok)
    }

    @Test fun denylistRefusesWholePatch() {
        listOf(
            "${src}prompts/DefaultsAgente.kt", "${src}prompts/PromptCatalog.kt", "${src}agent/AgentToolSchemas.kt",
            "${src}agent/ToolArgsValidator.kt", "${src}agent/RepeatedToolFailureGuard.kt", "${src}agent/SelfSend.kt",
            "${src}webhooks/WebhookSecurity.kt", "${src}browser/HostVerificationGate.kt", "${src}agent/learning/LessonGuard.kt",
            "${src}agent/learning/AutoTune.kt", "${src}vault/CardVault.kt", "${src}agent/SecretVault.kt", "${src}agent/ActionGate.kt",
            "${src}agent/AgentWorkerApprovals.kt", "app/src/main/AndroidManifest.xml", "app/build.gradle.kts", ".github/workflows/debug-apk.yml",
            "app/src/main/assets/builtins.json", "${src}agent/selfimprove/SelfImprovePolicy.kt", "${src}data/Store.kt", "${src}ui/SettingsScreen.kt",
            "../etc/passwd", "/abs/path.kt",
        ).forEach { p ->
            val v = SelfImprovePolicy.check("M\t${src}agent/Ok.kt\nM\t$p")
            assertFalse(p, v.ok); assertEquals(listOf(p), v.denied)
        }
    }

    @Test fun renameChecksBothPaths() {
        assertFalse(SelfImprovePolicy.check("R100\t${src}agent/SecretVault.kt\t${src}agent/Renamed.kt").ok)
        assertFalse(SelfImprovePolicy.check("").ok)
    }

    @Test fun branchNeverMain() {
        val b = SelfImprovePolicy.branch("Reduzir repetição de browser_read!", 0L)
        assertEquals("fluwy-self/19700101-reduzir-repeticao-de-browser-read", b)
        assertTrue(SelfImprovePolicy.safePushBranch(b, "main"))
        listOf("main", "master", "develop", "fluwy-self/", "fluwy-self/../main", "fluwy-self/a b").forEach { assertFalse(it, SelfImprovePolicy.safePushBranch(it, "develop")) }
    }

    @Test fun approvalFlow() {
        val k = "self_improve|b|sha"; val ttl = 1000L
        assertEquals(SelfImprovePolicy.Decision.ASK, SelfImprovePolicy.decide(emptyList(), k, 10, ttl))
        assertEquals(SelfImprovePolicy.Decision.WAITING, SelfImprovePolicy.decide(listOf(Triple(k, "pending", 5L)), k, 10, ttl))
        assertEquals(SelfImprovePolicy.Decision.APPROVED, SelfImprovePolicy.decide(listOf(Triple(k, "approved", 5L)), k, 10, ttl))
        assertEquals(SelfImprovePolicy.Decision.DENIED, SelfImprovePolicy.decide(listOf(Triple(k, "approved", 5L), Triple(k, "denied", 6L)), k, 10, ttl))
        // Aprovação de outro commit (diff mudou) ou expirada não vale.
        assertEquals(SelfImprovePolicy.Decision.ASK, SelfImprovePolicy.decide(listOf(Triple("self_improve|b|old", "approved", 5L)), k, 10, ttl))
        assertEquals(SelfImprovePolicy.Decision.ASK, SelfImprovePolicy.decide(listOf(Triple(k, "approved", 5L)), k, 5000, ttl))
        assertEquals(SelfImprovePolicy.Decision.ASK, SelfImprovePolicy.decide(listOf(Triple(k, "used", 5L)), k, 10, ttl))
    }

    @Test fun prBodyHasSections() {
        val body = SelfImprovePolicy.prBody("g", "e", "1 file changed", "ok")
        listOf("## Motivo", "## Evidência", "## Diff resumido", "## Riscos").forEach { assertTrue(body.contains(it)) }
        assertTrue(SelfImprovePolicy.validRepo("fera765", "cueopen")); assertFalse(SelfImprovePolicy.validRepo("a/b", "c"))
    }
}
