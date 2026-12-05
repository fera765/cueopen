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
}
