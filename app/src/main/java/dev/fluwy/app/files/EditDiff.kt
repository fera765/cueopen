package dev.fluwy.app.files

/** Diff curto (região alterada, com prefixos -/+) para confirmar uma edição tolerante a espaços. Puro, testado na JVM. */
object EditDiff {
    fun brief(before: String, after: String, maxLines: Int = 12): String {
        val a = before.replace("\r\n", "\n").lines()
        val b = after.replace("\r\n", "\n").lines()
        var start = 0
        while (start < a.size && start < b.size && a[start] == b[start]) start++
        var endA = a.size - 1; var endB = b.size - 1
        while (endA >= start && endB >= start && a[endA] == b[endB]) { endA--; endB-- }
        if (start > endA && start > endB) return ""
        val out = ArrayList<String>()
        out += "@@ linha ${start + 1} @@"
        for (i in start..endA) out += "- " + a[i].take(200)
        for (i in start..endB) out += "+ " + b[i].take(200)
        return if (out.size > maxLines + 1) (out.take(maxLines + 1) + "… (${out.size - maxLines - 1} linha(s) a mais)").joinToString("\n") else out.joinToString("\n")
    }
}
