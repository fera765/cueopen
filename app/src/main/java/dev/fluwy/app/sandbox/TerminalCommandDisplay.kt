package dev.fluwy.app.sandbox

/** Presentation-only wrapper for agent commands echoed by the interactive PTY. */
internal object TerminalCommandDisplay {
    const val ALIAS = "__fluwy_agent_run"
    private const val COMMAND_FILE = "/root/.fluwy/agent_current.sh"

    /** Mirrors init-alpine.sh's colored fluwy@sandbox prompt and Bash's ~/path abbreviation. */
    fun promptFunction(): String = listOf(
        "__fluwy_print_agent_prompt() {",
        "  local p=\"\$PWD\" home=\"\$HOME\" marker='\$'",
        "  case \"\$p\" in",
        "    \"\$home\") p='~' ;;",
        "    \"\$home\"/*) p=\"~\${p#\$home}\" ;;",
        "  esac",
        "  [ \"\$(id -u 2>/dev/null)\" = 0 ] && marker='#'",
        "  printf '\\033[38;5;209mfluwy\\033[39m@sandbox \\033[36m%s \\033[0m%s ' \"\$p\" \"\$marker\"",
        "}",
    ).joinToString("\n")

    fun aliasLine(): String {
        val expansion = "eval \"\$(cat $COMMAND_FILE)\""
        return "alias $ALIAS=${shellQuote(expansion)}"
    }

    /** Prints only the original command under the normal prompt; [invocation] is appended verbatim. */
    fun script(command: String, invocation: String): String =
        "printf '\\033[1A\\r\\033[2K'\n" +
            "__fluwy_print_agent_prompt\n" +
            "printf '%s\\r\\n' ${shellQuote(visibleText(command))}\n" +
            invocation + "\n"

    private fun visibleText(command: String): String = buildString {
        command.forEach { ch ->
            when {
                ch == '\n' -> append('\n')
                ch == '\t' -> append("\\t")
                ch == '\r' -> append("\\r")
                ch.code < 0x20 || ch.code in 0x7f..0x9f ->
                    append("\\x").append(ch.code.toString(16).padStart(2, '0'))
                else -> append(ch)
            }
        }
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
