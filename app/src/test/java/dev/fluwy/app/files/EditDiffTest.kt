package dev.fluwy.app.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditDiffTest {
    @Test fun showsChangedRegion() {
        val d = EditDiff.brief("a\nb\nc\n", "a\nB\nc\n")
        assertEquals("@@ linha 2 @@\n- b\n+ B", d)
    }

    @Test fun identicalIsEmpty() { assertEquals("", EditDiff.brief("x", "x")) }

    @Test fun whitespaceTolerantEditKeepsIndentAndShowsDiff() {
        val src = "fun x() {\n    val a  =  1\n}\n"
        val r = TextReplace.apply(src, "val a = 1", "val a = 2")
        assertTrue(r.success)
        assertEquals("whitespace", r.strategy)
        assertTrue(EditDiff.brief(src, r.updatedText!!).contains("+     val a = 2"))
    }
}
