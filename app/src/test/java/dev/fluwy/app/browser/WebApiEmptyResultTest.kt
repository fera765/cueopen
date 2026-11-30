package dev.fluwy.app.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebApiEmptyResultTest {
    @Test fun emptyResultsBecomeExplicit() {
        val out = WebApiEmptyResult.mark("""{"api":"x","ok":true,"results":[]}""", "dica")
        assertTrue(out.contains("\"empty\":true")); assertTrue(out.contains("\"hint\":\"dica\""))
        assertTrue(WebApiEmptyResult.mark("""{"ok":true,"count":0}""", "h").contains("\"empty\":true"))
        assertTrue(WebApiEmptyResult.mark("""{"ok":true,"data":null}""", "h").contains("\"empty\":true"))
    }

    @Test fun nonEmptyErrorsAndDryRunUntouched() {
        val full = """{"ok":true,"results":[{"a":1}]}"""
        assertEquals(full, WebApiEmptyResult.mark(full, "h"))
        val err = """{"ok":false,"error":"x"}"""
        assertEquals(err, WebApiEmptyResult.mark(err, "h"))
        assertFalse(WebApiEmptyResult.mark("""{"ok":true,"dry_run":true,"results":[]}""", "h").contains("empty"))
        assertEquals("texto", WebApiEmptyResult.mark("texto", "h"))
    }
}
