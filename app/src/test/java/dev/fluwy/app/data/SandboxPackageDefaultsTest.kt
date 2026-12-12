package dev.fluwy.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SandboxPackageDefaultsTest {
    @Test fun `new default includes ffmpeg and yt-dlp preinstalled`() {
        assertEquals("bash curl wget git grep ripgrep python3 py3-pip py3-yaml nodejs npm ffmpeg yt-dlp", SandboxPackageDefaults.DEFAULT)
    }

    @Test fun `previous unmodified defaults migrate to the new default`() {
        assertEquals(SandboxPackageDefaults.DEFAULT, SandboxPackageDefaults.migrate("bash curl wget git python3 py3-pip nodejs npm"))
        assertEquals(SandboxPackageDefaults.DEFAULT, SandboxPackageDefaults.migrate(" bash   curl wget git python3 py3-pip nodejs npm "))
        // Default anterior (com py3-yaml, sem ffmpeg/yt-dlp) também migra.
        assertEquals(SandboxPackageDefaults.DEFAULT, SandboxPackageDefaults.migrate("bash curl wget git grep ripgrep python3 py3-pip py3-yaml nodejs npm"))
    }

    @Test fun `custom sandbox package list is preserved`() {
        val custom = "bash python3 nodejs jq"
        assertEquals(custom, SandboxPackageDefaults.migrate(custom))
    }
}
