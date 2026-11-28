package dev.fluwy.app.agent

import dev.fluwy.app.browser.BrowserSessionPicker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SectionSkillsTest {
    @Test fun parsesNamesAndObjects() {
        assertEquals(listOf("a", "b"), SectionSkills.parse("[\"a\", \"b\", \"a\"]"))
        assertEquals(listOf("a", "b"), SectionSkills.parse("[{\"skill\":\"a\"},{\"name\":\"@b\"}]"))
        assertEquals(listOf("a", "b"), SectionSkills.parse("a, b"))
        assertEquals(emptyList<String>(), SectionSkills.parse(""))
    }

    @Test fun browserPickerResolvesOnlyOpenOnes() {
        val e = listOf(BrowserSessionPicker.Entry("s1", "Compras", "https://a", "A"), BrowserSessionPicker.Entry("s2", "Compras extra", "", ""))
        assertEquals("s1", BrowserSessionPicker.resolve("s1", e)?.sessionId)
        assertNull(BrowserSessionPicker.resolve("compras", e))
        assertEquals("s2", BrowserSessionPicker.resolve("extra", e)?.sessionId)
        assertNull(BrowserSessionPicker.resolve("nada", e))
    }
}
