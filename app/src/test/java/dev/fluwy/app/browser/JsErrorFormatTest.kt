package dev.fluwy.app.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JsErrorFormatTest {
    @Test fun mapsLineAndColumn() {
        val code = "const a = 1;\nconst b = a.x.y;\nreturn b"
        val raw = "ERROR: exceção no script — Cannot read properties of undefined (reading 'y')" + JsErrorFormat.STACK_MARK +
            "TypeError: Cannot read...\n    at <anonymous>:3:15"
        val out = JsErrorFormat.format(raw, code)
        assertTrue(out, out.contains("Na linha 2, coluna 15"))
        assertTrue(out, out.contains(">   2 | const b = a.x.y;"))
        assertTrue(out, out.contains("^"))
    }

    @Test fun withoutPositionKeepsMessage() {
        val raw = "ERROR: exceção no script — boom" + JsErrorFormat.STACK_MARK + ""
        assertEquals("ERROR: exceção no script — boom", JsErrorFormat.format(raw, "x"))
    }

    @Test fun outOfRangeLineKeepsMessage() {
        val raw = "ERROR: x" + JsErrorFormat.STACK_MARK + "at <anonymous>:99:1"
        assertEquals("ERROR: x", JsErrorFormat.format(raw, "a"))
    }
}
