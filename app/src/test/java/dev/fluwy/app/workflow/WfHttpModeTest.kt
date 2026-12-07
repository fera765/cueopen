package dev.fluwy.app.workflow

import dev.fluwy.app.workflow.WfHttpMode.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WfHttpModeTest {
    @Test fun explicitModesWin() {
        assertEquals(Route.SITE, WfHttpMode.decide("site", "POST", "Authorization: x", "https://api.x.com"))
        assertEquals(Route.API, WfHttpMode.decide("api", "GET", "", "https://example.com"))
    }

    @Test fun autoPicksApiForWritesAuthAndJson() {
        assertEquals(Route.API, WfHttpMode.decide("auto", "POST", "", "https://example.com/x"))
        assertEquals(Route.API, WfHttpMode.decide("", "GET", "Authorization: Bearer t", "https://example.com"))
        assertEquals(Route.API, WfHttpMode.decide("auto", "GET", "Accept: application/json", "https://example.com"))
        assertEquals(Route.API, WfHttpMode.decide("auto", "GET", "", "https://api.github.com/repos"))
        assertEquals(Route.API, WfHttpMode.decide("auto", "GET", "", "https://site.com/data.json"))
    }

    @Test fun autoSiteOrProbe() {
        assertEquals(Route.SITE, WfHttpMode.decide("auto", "GET", "Accept: text/html", "https://example.com"))
        assertEquals(Route.PROBE, WfHttpMode.decide("auto", "GET", "", "https://g1.globo.com/economia/"))
    }

    @Test fun htmlDetection() {
        assertTrue(WfHttpMode.isHtml("text/html; charset=utf-8", ""))
        assertTrue(WfHttpMode.isHtml("", "<!DOCTYPE html><html>"))
        assertFalse(WfHttpMode.isHtml("application/json", "{}"))
    }

    @Test fun curlConfigKeepsSecretsInFileAndQuotes() {
        val cfg = WfHttpMode.curlConfig("post", "https://a.com/x?q=\"1\"", "Authorization: Bearer s3cr3t\nlixo", true, true, "/tmp/b", "/tmp/o", 999)
        assertTrue(cfg.contains("header = \"Authorization: Bearer s3cr3t\""))
        assertTrue(cfg.contains("url = \"https://a.com/x?q=\\\"1\\\"\""))
        assertTrue(cfg.contains("request = \"POST\""))
        assertTrue(cfg.contains("Content-Type: application/json"))
        assertTrue(cfg.contains("data-binary = \"@/tmp/b\""))
        assertTrue(cfg.contains("max-time = 300"))
        assertFalse(cfg.contains("lixo"))
    }

    @Test fun parsesWriteOut() {
        assertEquals(200 to "application/json", WfHttpMode.parseWriteOut("\n200 application/json\n"))
        assertEquals(404 to "", WfHttpMode.parseWriteOut("404"))
        assertEquals(null, WfHttpMode.parseWriteOut("curl: (6) Could not resolve host"))
    }
}
