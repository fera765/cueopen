package dev.fluwy.app.connectors

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NpmHealthTest {
    @Test fun `detects npm corrupted inside its own lib`() {
        val err = """falha ao instalar @activepieces/piece-gmail@0.19.1:     at module.exports (/usr/lib/node_modules/npm/lib/cli/entry.js:15:3)
  code: 'MODULE_NOT_FOUND',"""
        assertTrue(NpmHealth.isBroken(err))
        assertFalse(NpmHealth.isBroken("falha ao instalar x: 404 Not Found - GET https://registry.npmjs.org/x"))
        assertFalse(NpmHealth.isBroken("Cannot find module 'lodash' from /opt/fluwy-minihub/pkgs"))
    }
}
