package dev.fluwy.app.sandbox

import org.junit.Assert.assertEquals
import org.junit.Test

class SandboxBasePackagesTest {
    @Test fun `only valid apk names pass`() {
        assertEquals(listOf("bash", "python3", "py3-pip", "g++"), SandboxBasePackages.parse(" bash  python3 py3-pip g++ ;rm -rf / bash \$(x)"))
    }
}
