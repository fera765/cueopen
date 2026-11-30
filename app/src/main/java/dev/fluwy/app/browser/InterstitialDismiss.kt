package dev.fluwy.app.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Fecha intersticiais genéricos depois do carregamento (Web APIs e browser do agente): banner "use o app /
 * continuar na Web", consentimento de cookies (escolha mais restritiva) e login opcional ("não, obrigado").
 * A página só COLETA os botões visíveis; quem decide é o [InterstitialClassifier] (puro, testado na JVM).
 * Até 3 rodadas (um banner pode revelar outro). Devolve o que foi fechado, para o diag e o resultado da ferramenta.
 */
object InterstitialDismiss {
    private const val COLLECT = """(function(){try{var out=[];var els=document.querySelectorAll('button,[role=button],a,input[type=button],input[type=submit]');
var ov=/cookie|consent|gdpr|banner|modal|dialog|interstitial|overlay|popup|promo|app-?banner|smart-?banner|onetrust|cmp|didomi|qc-cmp/i;
window.__fluwyIx=[];for(var i=0;i<els.length&&out.length<120;i++){var e=els[i];var r=e.getBoundingClientRect();if(r.width<8||r.height<8)continue;
var cs=getComputedStyle(e);if(cs.visibility=='hidden'||cs.display=='none'||cs.opacity=='0')continue;
var t=(e.innerText||e.value||'').replace(/\s+/g,' ').trim().slice(0,80);var a=(e.getAttribute('aria-label')||e.getAttribute('title')||'').slice(0,80);
if(!t&&!a)continue;var o=false,p=e;for(var d=0;p&&d<12;d++,p=p.parentElement){if(p.getAttribute&&(p.getAttribute('role')=='dialog'||p.getAttribute('aria-modal')=='true')){o=true;break}
var ps=getComputedStyle(p);if(ps.position=='fixed'||ps.position=='sticky'){o=true;break}if(ov.test((p.id||'')+' '+(typeof p.className=='string'?p.className:''))){o=true;break}}
window.__fluwyIx.push(e);out.push({i:window.__fluwyIx.length-1,t:t,a:a,o:o})}return JSON.stringify(out)}catch(x){return '[]'}})()"""

    private fun parse(raw: String): List<InterstitialClassifier.Candidate> = runCatching {
        Json.parseToJsonElement(raw.trim()).jsonArray.map { e ->
            val o = e.jsonObject
            InterstitialClassifier.Candidate(o["i"]!!.jsonPrimitive.intOrNull ?: -1, o["t"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                o["a"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["o"]?.jsonPrimitive?.booleanOrNull == true)
        }
    }.getOrDefault(emptyList())

    /** Roda no host já carregado. Lista vazia = nada fechado. Nunca lança. */
    suspend fun run(h: BrowserHost, rounds: Int = 3): List<String> {
        val closed = ArrayList<String>()
        runCatching {
            val url = h.currentUrl()
            if (url.contains("web.whatsapp.com") || !url.startsWith("http")) return closed
            repeat(rounds) {
                val pick = InterstitialClassifier.pick(parse(h.runJsQuiet(COLLECT))) ?: return@runCatching
                h.runJsQuiet("(function(){var e=(window.__fluwyIx||[])[${pick.index}];if(e){e.click();return 1}return 0})()")
                closed += "${pick.kind.name.lowercase()}: \"${pick.label}\""
                kotlinx.coroutines.delay(900)
            }
        }
        if (closed.isNotEmpty()) runCatching { dev.fluwy.app.diag.ActivityLog.write("browser", "Intersticial fechado em ${h.currentUrl().take(120)} → ${closed.joinToString(" · ")}") }
        return closed
    }
}
