package dev.fluwy.app.browser

import dev.fluwy.app.browser.BrowserDownloadNaming.ChatRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BrowserDownloadNamingTest {
    @Test fun nameFromDispositionUrlAndMime() {
        assertEquals("relatório final.pdf", BrowserDownloadNaming.resolve("https://x.com/d?id=1", "attachment; filename*=UTF-8''relat%C3%B3rio%20final.pdf", "application/pdf"))
        assertEquals("a.csv", BrowserDownloadNaming.resolve("https://x.com/d", "attachment; filename=\"a.csv\"", null))
        assertEquals("nota fiscal.pdf", BrowserDownloadNaming.resolve("https://x.com/files/nota%20fiscal.pdf?x=1", null, null))
        assertEquals("export.xlsx", BrowserDownloadNaming.resolve("https://x.com/export", null, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        assertEquals("download.csv", BrowserDownloadNaming.resolve("data:text/csv;base64,YQ==", null, null))
        assertEquals("download.png", BrowserDownloadNaming.resolve("blob:https://x.com/abc", null, "image/png"))
        assertEquals("_etc_passwd", BrowserDownloadNaming.resolve("https://x.com/d", "attachment; filename=\"../etc/passwd\"", null))
        assertEquals(true, BrowserDownloadNaming.safe("a".repeat(300) + ".pdf").let { it.length <= 120 && it.endsWith(".pdf") })
    }

    @Test fun uniqueNames() {
        val dir = java.nio.file.Files.createTempDirectory("dl").toFile()
        java.io.File(dir, "x.pdf").writeText("1")
        assertEquals("x (2).pdf", BrowserDownloadNaming.uniqueFile(dir, "x.pdf").name)
        assertEquals("/root/workspace/downloads/x.pdf", BrowserDownloadNaming.guestPath("/root/workspace/", "x.pdf"))
    }

    @Test fun sessionChoice() {
        val chats = listOf(ChatRef("chatA", 10), ChatRef("chatB", 30), ChatRef("worker", 99, internal = true))
        assertEquals("chatA", BrowserDownloadNaming.targetSession("chatA", chats))
        assertEquals("worker", BrowserDownloadNaming.targetSession("worker", chats))
        assertEquals("chatA", BrowserDownloadNaming.targetSession("chatA#tab2", chats))
        assertEquals("chatB", BrowserDownloadNaming.targetSession("__browser_login__", chats))
        assertEquals("chatB", BrowserDownloadNaming.targetSession("chatAB", chats.filter { it.id != "chatB" } + ChatRef("chatB", 30)))
        assertNull(BrowserDownloadNaming.targetSession("x", emptyList()))
    }
}
