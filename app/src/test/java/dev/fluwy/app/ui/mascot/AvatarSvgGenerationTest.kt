package dev.fluwy.app.ui.mascot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AvatarSvgGenerationTest {
    @Test fun extractsSvgFromModelReply() {
        val svg = "<svg viewBox=\"0 0 1 1\"><circle cx=\".5\" cy=\".5\" r=\".5\"/></svg>"
        assertEquals(svg, AvatarSvgGeneration.extractSvg("Aqui está:\n```xml\n$svg\n```"))
    }

    @Test fun rejectsMissingOrOversizedSvg() {
        assertNull(AvatarSvgGeneration.extractSvg("Não consegui desenhar."))
        assertNull(AvatarSvgGeneration.extractSvg("<svg>" + "x".repeat(SvgMascotParser.MAX_BYTES) + "</svg>"))
    }

    @Test fun rejectsSvgTruncatedBeforeItsClosingTag() {
        assertNull(AvatarSvgGeneration.extractSvg("<svg viewBox=\"0 0 128 128\"><g id=\"body\"><path d=\"M0 0"))
        assertNull(AvatarSvgGeneration.extractSvg("</svg> sem abertura"))
    }

    @Test fun retryUsesAnIndependentRemoteConversation() {
        assertEquals("first", AvatarSvgGeneration.conversationId("first", "retry", 0))
        assertEquals("retry", AvatarSvgGeneration.conversationId("first", "retry", 1))
    }

    @Test fun truncationFromEitherAttemptIsPreserved() {
        assertEquals(true, AvatarSvgGeneration.wasTruncated(false, true))
        assertEquals(true, AvatarSvgGeneration.wasTruncated(true, false))
        assertEquals(false, AvatarSvgGeneration.wasTruncated(false, false))
    }

    @Test fun `repairs svg cut by provider closing open tags`() {
        val cut = "<svg viewBox=\"0 0 128 128\"><g id=\"body\"><circle cx=\"64\" cy=\"64\" r=\"40\"/><path d=\"M10 10 L"
        val fixed = AvatarSvgGeneration.repairTruncated(cut)
        org.junit.Assert.assertEquals("<svg viewBox=\"0 0 128 128\"><g id=\"body\"><circle cx=\"64\" cy=\"64\" r=\"40\"/></g></svg>", fixed)
    }

    @Test fun `repair refuses svg without any drawn shape`() {
        org.junit.Assert.assertNull(AvatarSvgGeneration.repairTruncated("<svg viewBox=\"0 0 128 128\"><g id=\"body\"><pa"))
        org.junit.Assert.assertNull(AvatarSvgGeneration.repairTruncated("sem svg aqui"))
    }

    @Test fun `output budget leaves room for reasoning models`() {
        org.junit.Assert.assertTrue(AvatarSvgGeneration.MAX_TOKENS.all { it >= 8_000 })
    }
}

