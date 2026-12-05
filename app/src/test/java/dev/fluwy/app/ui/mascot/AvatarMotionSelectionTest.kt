package dev.fluwy.app.ui.mascot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AvatarMotionSelectionTest {
    @Test fun detectsPortugueseAndEnglishMovementRequests() {
        assertEquals(MascotMotion.BOUNCE, AvatarMotionSelection.detect("Quero o avatar pulando"))
        assertEquals(MascotMotion.FLOAT, AvatarMotionSelection.detect("make the mascot hover"))
        assertEquals(MascotMotion.SPIN, AvatarMotionSelection.detect("O personagem deve girar"))
        assertEquals(MascotMotion.NONE, AvatarMotionSelection.detect("deixe o avatar sem animação"))
        assertEquals(MascotMotion.NONE, AvatarMotionSelection.detect("não pule, fique parado"))
    }

    @Test fun ignoresAppearanceWordsThatDoNotSpecifyJellyMotion() {
        assertEquals(MascotMotion.BOUNCE, AvatarMotionSelection.detect("uma gelatina azul pulando"))
        assertNull(AvatarMotionSelection.detect("um robô azul sorridente"))
    }

    @Test fun explicitPromptMotionWinsOnlyInAutomaticMode() {
        assertEquals(
            MascotMotion.BOUNCE,
            AvatarMotionSelection.resolve("mascote pulando", MascotMotion.FLOAT, usePromptMotion = true),
        )
        assertEquals(
            MascotMotion.FLOAT,
            AvatarMotionSelection.resolve("mascote pulando", MascotMotion.FLOAT, usePromptMotion = false),
        )
        assertEquals(
            MascotMotion.SWAY,
            AvatarMotionSelection.resolve("mascote simpático", MascotMotion.SWAY, usePromptMotion = true),
        )
    }
}
