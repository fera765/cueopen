package dev.fluwy.app.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ElementTrackerTest {

    private val sample = """
    {"viewport":{"w":1920,"h":1080,"scrollW":2100,"scrollH":3400},
     "overflowX":true,"count":3,
     "issues":[
       {"type":"overflow-x","sel":"","detail":"a página ultrapassa a largura (2100px > 1920px)"},
       {"type":"overlap","sel":".hero","detail":".hero sobrepõe .cta (40x18px)"}
     ],
     "elements":[
       {"sel":".hero","tag":"div","text":"Título","x":0,"y":0,"w":1920,"h":600,"z":"","pos":"relative"},
       {"sel":".cta","tag":"a","text":"Comprar","x":1800,"y":560,"w":300,"h":60,"z":"2","pos":"absolute"}
     ]}
    """.trimIndent()

    @Test fun summariza_problemas_e_viewport() {
        val out = ElementTracker.summarize(sample, "file:///root/workspace/video/index.html")
        assertTrue(out.contains("1920x1080"))
        assertTrue(out.contains("overflow horizontal: SIM"))
        assertTrue(out.contains("overflow-x"))
        assertTrue(out.contains("sobrepõe"))
        assertTrue(out.contains(".hero"))
    }

    @Test fun aceita_json_entre_aspas_como_o_browser_js_devolve() {
        // browser_js às vezes devolve o resultado como string JSON (com aspas escapadas).
        val quoted = "\"" + sample.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "") + "\""
        val out = ElementTracker.summarize(quoted, "x")
        assertTrue(out.contains("Viewport"))
        assertTrue(out.contains("overflow-x"))
    }

    @Test fun sem_problemas_reporta_ok() {
        val clean = """{"viewport":{"w":1080,"h":1920,"scrollW":1080,"scrollH":1920},"overflowX":false,"count":1,"issues":[],"elements":[{"sel":"#t","tag":"div","text":"Oi","x":40,"y":40,"w":1000,"h":200,"z":"","pos":"relative"}]}"""
        val out = ElementTracker.summarize(clean, "x")
        assertTrue(out.contains("nenhum detectado"))
        assertFalse(out.contains("SIM ⚠"))
    }

    @Test fun resposta_vazia_ou_invalida_vira_erro() {
        assertTrue(ElementTracker.summarize("", "x").startsWith("ERROR"))
        assertTrue(ElementTracker.summarize("isto não é json", "x").startsWith("ERROR"))
    }
}
