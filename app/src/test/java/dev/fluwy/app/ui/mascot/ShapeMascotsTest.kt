package dev.fluwy.app.ui.mascot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShapeMascotsTest {
    @Test fun idsUniqueAndRegistered() {
        assertTrue(ShapeMascots.all.size >= 20)
        assertEquals(ShapeMascots.ids.size, ShapeMascots.ids.toSet().size)
        ShapeMascots.ids.forEach { id ->
            assertTrue(id.startsWith(ShapeMascots.PREFIX))
            assertEquals(id, ShapeMascots.find(id)?.id)
            assertTrue(id !in Mascots.builtinIds)
        }
        val required = listOf("circle", "egg", "squircle", "pill", "triangle", "drop", "cloud", "hexagon", "pentagon",
            "diamond", "trapezoid", "blob", "heart", "clover", "flower", "star4")
        required.forEach { k -> assertTrue(k, ShapeMascots.all.any { it.key == k }) }
    }

    @Test fun motionEncoding() {
        assertEquals("shape:heart", ShapeMascots.face("heart", MascotMotion.FLOAT))
        val f = ShapeMascots.face("heart", MascotMotion.BOUNCE)
        assertEquals("heart", ShapeMascots.find(f)?.key)
        assertEquals(MascotMotion.BOUNCE, ShapeMascots.motion(f))
        assertEquals(MascotMotion.NONE, ShapeMascots.motion("shape:moon@NONE"))
        assertNull(ShapeMascots.find("shape:nope"))
        assertNull(ShapeMascots.find("heart"))
        assertEquals("Coração", Mascots.name(f))
    }

    @Test fun legacyCatalogIntact() {
        assertEquals(listOf("jelly", "bot", "ghost", "cat", "owl", "octo", "sprout", "cloud", "star", "bee", "flame", "orbit"), Mascots.builtinIds)
        assertEquals("orbit", Mascots.resolveBuiltin("moon"))
        assertEquals("jelly", Mascots.resolveBuiltin("heart"))
        assertEquals("Nimbo", Mascots.name("cloud"))
    }
}
