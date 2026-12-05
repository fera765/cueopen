package dev.fluwy.app.evolution

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoProposalTest {
    private fun metric(type: String, repeats: Int = 0) = EvoMetric(
        ts = 1L,
        success = false,
        tokens = 0,
        ms = 0,
        toolFails = mapOf("web_search" to 1),
        type = type,
        repeats = if (repeats > 0) mapOf("web_search" to repeats) else emptyMap(),
    )

    private fun condition(proposal: AutoProposal.Proposal): JsonObject =
        (Json.parseToJsonElement(proposal.change.content!!).jsonObject["rules"]!!.jsonArray.last().jsonObject["when"]!!).jsonObject

    @Test fun `three similar failures produce a type-scoped proposal`() {
        val proposal = AutoProposal.propose(
            listOf(metric("pesquisa"), metric("pesquisa"), metric("pesquisa")),
            EvoState(enabled = true), AutoProposal.DAY_MS,
        )
        assertNotNull(proposal)
        val whenRule = condition(proposal!!)
        assertEquals("pesquisa", whenRule["type"]!!.toString().trim('"'))
        assertEquals("0.3", whenRule["failRateByTypeAbove"].toString())
        assertNull(whenRule["failRateAbove"])
    }

    @Test fun `mixed failure categories do not create a broad proposal`() {
        val proposal = AutoProposal.propose(
            listOf(metric("pesquisa"), metric("codigo"), metric("compras")),
            EvoState(enabled = true), AutoProposal.DAY_MS,
        )
        assertNull(proposal)
    }

    @Test fun `legacy metrics without task type retain global compatibility`() {
        val proposal = AutoProposal.propose(
            listOf(metric(""), metric(""), metric("")),
            EvoState(enabled = true), AutoProposal.DAY_MS,
        )
        assertNotNull(proposal)
        val whenRule = condition(proposal!!)
        assertTrue(whenRule["failRateAbove"] != null)
        assertNull(whenRule["failRateByTypeAbove"])
    }

    @Test fun `severe repeated failure remains limited to its one observed type`() {
        val now = AutoProposal.DAY_MS
        val proposal = AutoProposal.propose(
            listOf(metric("codigo", repeats = AutoProposal.MIN_REPEATS * 2)),
            EvoState(enabled = true, lastAuto = now - AutoProposal.SEVERE_COOLDOWN_MS), now,
        )
        assertNotNull(proposal)
        val whenRule = condition(proposal!!)
        assertEquals("codigo", whenRule["type"]!!.toString().trim('"'))
        assertTrue(whenRule["failRateByTypeAbove"] != null)
    }
}
