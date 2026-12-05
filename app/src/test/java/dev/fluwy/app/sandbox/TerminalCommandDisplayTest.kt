package dev.fluwy.app.sandbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalCommandDisplayTest {
    @Test fun promptMatchesTheFluwySandboxStyleAndTracksWorkingDirectory() {
        val prompt = TerminalCommandDisplay.promptFunction()

        assertTrue(prompt.contains("fluwy\\033[39m@sandbox"))
        assertTrue(prompt.contains("\\033[36m%s \\033[0m%s"))
        assertTrue(prompt.contains("local p=\"\$PWD\" home=\"\$HOME\""))
        assertTrue(prompt.contains("p=\"~\${p#\$home}\""))
    }

    @Test fun aliasReadsThePerSessionCommandScriptInTheCurrentShell() {
        assertEquals(
            "alias __fluwy_agent_run='eval \"$(cat /root/.fluwy/agent_current.sh)\"'",
            TerminalCommandDisplay.aliasLine(),
        )
    }

    @Test fun showsTheOriginalCommandAndKeepsTheExecutionInvocationVerbatim() {
        val command = "cd app && echo 'olá'"
        val invocation = "{ export CI=1; $command ; } > /root/.fluwy/out.log 2>&1 < /dev/null"
        val script = TerminalCommandDisplay.script(command, invocation)

        assertTrue(script.startsWith("printf '\\033[1A\\r\\033[2K'\n__fluwy_print_agent_prompt\n"))
        assertTrue(script.contains("printf '%s\\r\\n' "))
        assertTrue(script.contains("'cd app && echo '\\''olá'\\'''"))
        assertTrue(script.endsWith("\n$invocation\n"))
    }

    @Test fun escapesTerminalControlsInDisplayWithoutTouchingTheInvocation() {
        val command = "echo ok\u001b[2J\r"
        val invocation = "run-the-original-wrapper"
        val script = TerminalCommandDisplay.script(command, invocation)

        assertTrue(script.contains("echo ok\\x1b[2J\\r"))
        assertTrue(script.endsWith("\n$invocation\n"))
    }
}
