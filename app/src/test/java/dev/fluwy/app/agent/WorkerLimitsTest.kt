package dev.fluwy.app.agent

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkerLimitsTest {
    @Test fun unlimitedByDefaultAndNeverBelowModelFloor() {
        assertNull(WorkerLimits.budget(2000, 0, 128_000, 16_000))           // diag11: 2000 pedido pelo modelo → ilimitado
        assertEquals(128_000L, WorkerLimits.budget(2000, 500_000, 128_000, 16_000))
        assertEquals(500_000L, WorkerLimits.budget(null, 500_000, 128_000, 16_000))
        assertEquals("sem limite de tokens", WorkerLimits.label(null))
    }

    @Test fun idleWatchOnlyFiresWithoutProgress() {
        val w = IdleWatch(1000, 0)
        assertFalse(w.observe(1, 0)); assertFalse(w.observe(1, 900)); assertFalse(w.observe(2, 1500))
        assertFalse(w.observe(2, 2400, waitingUser = true)); assertTrue(w.observe(2, 3500))
    }

    @Test fun adaptiveConcurrencyBacksOffAndRecovers() {
        val c = AdaptiveConcurrency(4)
        c.onRateLimit(); assertEquals(2, c.limit); c.onRateLimit(); c.onRateLimit(); assertEquals(1, c.limit)
        repeat(3) { c.onSuccess() }; assertEquals(2, c.limit)
        assertTrue(c.tryAcquire()); assertTrue(c.tryAcquire()); assertFalse(c.tryAcquire()); c.release(); assertTrue(c.tryAcquire())
        assertEquals(30_000, c.backoffMs(1, 30_000)); assertEquals(2_000, c.backoffMs(1, null)); assertEquals(120_000, c.backoffMs(9, null))
    }

    @Test fun workerSeesExactlyTheGeneralToolSet() {
        val all = listOf("file_read", "shell", "browser_navigate", "webapi_call", "conector_acoes", "skill_run", "memory_save", "device_accessibility_tap", "multi_agents", "build_team")
        val general = WorkerToolAccess.visible(all, WorkerToolAccess.flags(worker = false, limitedFlow = false))
        val worker = WorkerToolAccess.visible(all, WorkerToolAccess.flags(worker = true, limitedFlow = false))
        assertEquals(general.toSet(), worker.toSet())
        assertEquals(WorkerToolAccess.flags(false, false).allowDeviceTools, WorkerToolAccess.flags(true, false).allowDeviceTools)
        assertTrue(WorkerToolAccess.recursiveRefusal("multi_agents", worker = true)!!.startsWith("RECUSADO"))
        assertNull(WorkerToolAccess.recursiveRefusal("multi_agents", worker = false))
    }

    @Test fun workerApprovalGoesToOrchestratorAndBack() = runBlocking {
        WorkerApprovals.resetForTests()
        WorkerApprovals.register("w1", "parent")
        val r = WorkerApprovals.relay("w1", "ap1")!!
        assertEquals("parent", r.parentId); assertEquals(r, WorkerApprovals.pendingFor("w1"))
        assertNull(WorkerApprovals.relay("nao-worker", "x"))
        assertEquals("w1", WorkerApprovals.decide("ap1", true)!!.workerId)
        assertTrue(WorkerApprovals.await("ap1")); assertNull(WorkerApprovals.pendingFor("w1"))
    }
}
