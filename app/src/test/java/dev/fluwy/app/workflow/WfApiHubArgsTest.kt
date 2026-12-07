package dev.fluwy.app.workflow

import dev.fluwy.app.data.WebApiParam
import org.junit.Assert.assertEquals
import org.junit.Test

class WfApiHubArgsTest {
    private val params = listOf(WebApiParam("to", required = true), WebApiParam("count", "number"), WebApiParam("raw", "boolean"))

    @Test fun buildsTypedArgsKeepingTemplatesAndExtras() {
        var a = "{\"extra\":1}"
        a = WfApiHubArgs.set(a, params, "to", "{{trigger.payload.chat}}")
        a = WfApiHubArgs.set(a, params, "count", "80")
        a = WfApiHubArgs.set(a, params, "raw", "sim")
        assertEquals("{\"extra\":1,\"to\":\"{{trigger.payload.chat}}\",\"count\":80,\"raw\":true}", a)
        assertEquals("80", WfApiHubArgs.fieldValue(WfApiHubArgs.parse(a), "count"))
        assertEquals("{{x}}", WfApiHubArgs.fieldValue(WfApiHubArgs.parse(WfApiHubArgs.set(a, params, "count", "{{x}}")), "count"))
    }

    @Test fun blankRemovesAndReportsMissing() {
        val a = WfApiHubArgs.set("{\"to\":\"x\"}", params, "to", "")
        assertEquals("{}", a)
        assertEquals(listOf("to"), WfApiHubArgs.missing(a, params))
        assertEquals("{}", WfApiHubArgs.parse("lixo").toString())
    }
}
