package dev.fluwy.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InternalStateAndShellTest {
    @Test fun internalFluwyFilesFlagged() {
        assertEquals(".fluwy/runs.json", InternalStatePolicy.internalRef("file_read", mapOf("path" to ".fluwy/runs.json")))
        assertEquals(".fluwy/compactions", InternalStatePolicy.internalRef("shell", mapOf("command" to "ls -la .fluwy/compactions/")))
        assertEquals(".fluwy/runs.json", InternalStatePolicy.internalRef("shell", mapOf("command" to "cat /root/workspace/.fluwy/runs.json | head")))
        assertEquals(".fluwy", InternalStatePolicy.internalRef("file_list", mapOf("path" to ".fluwy")))
    }

    @Test fun outputsAndLogsAllowed() {
        assertNull(InternalStatePolicy.internalRef("file_read", mapOf("path" to ".fluwy/out/cmd_12.txt")))
        assertNull(InternalStatePolicy.internalRef("shell", mapOf("command" to "tail .fluwy/logs/build.log")))
        assertNull(InternalStatePolicy.internalRef("file_read", mapOf("path" to "src/app.kt")))
        assertNull(InternalStatePolicy.internalRef("web_fetch", mapOf("url" to ".fluwy/runs.json")))
    }

    @Test fun shellSummaryKeepsCommandExitAndTail() {
        val out = (1..200).joinToString("\n") { "linha $it" } + "\nls: cannot access '*.csv': No such file or directory\n[exit 2]"
        val s = ShellErrorSummary.summarize("ls *.csv && cat big.txt", out)
        assertTrue(s.startsWith("comando: ls *.csv && cat big.txt"))
        assertTrue(s.contains("exit 2"))
        assertTrue(s.contains("cannot access"))
        assertTrue(!s.contains("linha 1\n") && s.length < 800)
    }
}
