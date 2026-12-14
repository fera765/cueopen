package dev.fluwy.app.browser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Element Tracker AI — WebView URL First.
 *
 * Lê a página REAL renderizada no WebView (a URL/arquivo aberto é a fonte de verdade) e devolve o layout: viewport,
 * se há overflow horizontal, a posição/tamanho de cada elemento significativo e os PROBLEMAS detectados — elementos
 * cortados pela largura e sobreposições/colisões de texto. Serve para o agente (exército de agentes montando páginas,
 * ou o Fluwy Video/HyperFrames montando composições) posicionar e ajustar elementos sem quebrar a interface.
 *
 * [TRACK_JS] roda no WebView e devolve um JSON (string). [summarize] transforma esse JSON num relatório compacto para
 * o agente — problemas primeiro. O parser é puro (testável em JVM).
 */
object ElementTracker {

    /** JS auto-contido: inspeciona o DOM renderizado e devolve JSON com viewport, elementos e problemas. */
    val TRACK_JS: String = """
(function(){
  try{
    var vw=window.innerWidth, vh=window.innerHeight;
    var de=document.documentElement, bd=document.body;
    var scrollW=Math.max(de?de.scrollWidth:0, bd?bd.scrollWidth:0, vw);
    var scrollH=Math.max(de?de.scrollHeight:0, bd?bd.scrollHeight:0, vh);
    function sel(e){
      if(e.id) return '#'+e.id;
      var c=(e.className&&e.className.toString().trim().split(/\s+/)[0])||'';
      return e.tagName.toLowerCase()+(c?('.'+c):'');
    }
    function vis(e){
      var s=getComputedStyle(e);
      if(s.display==='none'||s.visibility==='hidden'||parseFloat(s.opacity||'1')===0) return false;
      var r=e.getBoundingClientRect();
      return r.width>1 && r.height>1;
    }
    var all=[].slice.call(document.querySelectorAll('body *'));
    var els=[]; var MAX=400;
    for(var i=0;i<all.length && els.length<MAX;i++){
      var e=all[i]; if(!vis(e)) continue;
      var tag=e.tagName.toLowerCase();
      var own=[].slice.call(e.childNodes).filter(function(n){return n.nodeType===3;})
        .map(function(n){return n.textContent.trim();}).join(' ').trim();
      var interactive=/^(a|button|input|select|textarea|img|video|canvas|svg)$/.test(tag);
      if(!own && !interactive){
        var cs=getComputedStyle(e);
        var hasBg = cs.backgroundImage!=='none' || (cs.backgroundColor!=='rgba(0, 0, 0, 0)' && cs.backgroundColor!=='transparent');
        if(!hasBg && cs.borderStyle==='none') continue;
      }
      var r=e.getBoundingClientRect(); var cs2=getComputedStyle(e);
      els.push({sel:sel(e), tag:tag, text:own.slice(0,60),
        x:Math.round(r.left), y:Math.round(r.top+window.scrollY),
        w:Math.round(r.width), h:Math.round(r.height),
        z:(cs2.zIndex==='auto'?'':cs2.zIndex), pos:cs2.position});
    }
    var issues=[];
    if(scrollW>vw+2) issues.push({type:'overflow-x', sel:'', detail:'a página ultrapassa a largura ('+scrollW+'px > '+vw+'px): há rolagem/corte horizontal'});
    for(var j=0;j<els.length;j++){ var a=els[j];
      if(a.x<-2 || a.x+a.w>scrollW+2) issues.push({type:'cutoff-x', sel:a.sel, detail:a.sel+' sai da largura ('+a.x+'..'+(a.x+a.w)+' / '+scrollW+')'});
    }
    function ov(a,b){ return a.x<b.x+b.w && a.x+a.w>b.x && a.y<b.y+b.h && a.y+a.h>b.y; }
    outer: for(var m=0;m<els.length;m++){
      for(var n=m+1;n<els.length;n++){
        var A=els[m],B=els[n]; if(!A.text||!B.text) continue;
        if(ov(A,B)){
          var oxv=Math.min(A.x+A.w,B.x+B.w)-Math.max(A.x,B.x);
          var oyv=Math.min(A.y+A.h,B.y+B.h)-Math.max(A.y,B.y);
          if(oxv>8 && oyv>8){
            issues.push({type:'overlap', sel:A.sel, detail:A.sel+' sobrepõe '+B.sel+' ('+oxv+'x'+oyv+'px)'});
            if(issues.length>80) break outer;
          }
        }
      }
    }
    return JSON.stringify({viewport:{w:vw,h:vh,scrollW:scrollW,scrollH:scrollH},
      overflowX:(scrollW>vw+2), count:els.length, issues:issues.slice(0,80), elements:els});
  }catch(err){ return JSON.stringify({error:String(err)}); }
})()
""".trim()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Transforma o JSON do [TRACK_JS] num relatório compacto para o agente (problemas primeiro). */
    fun summarize(rawResult: String, url: String): String {
        // browser_js pode devolver o JSON entre aspas (string JS). Desembrulha se vier assim.
        val raw = unwrap(rawResult).trim()
        if (raw.isBlank()) return "ERROR: Element Tracker não recebeu resposta da página (DOM pode não ter carregado)."
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: return "ERROR: Element Tracker não conseguiu ler o layout (resposta inválida). Página atual: ${url.take(120)}"
        root["error"]?.jsonPrimitive?.contentOrNull?.let { if (it.isNotBlank()) return "ERROR: Element Tracker falhou na página: $it" }

        val vp = root["viewport"]?.jsonObject
        val vw = vp?.get("w")?.intOr(0) ?: 0
        val vh = vp?.get("h")?.intOr(0) ?: 0
        val sw = vp?.get("scrollW")?.intOr(0) ?: 0
        val sh = vp?.get("scrollH")?.intOr(0) ?: 0
        val overflowX = (root["overflowX"]?.jsonPrimitive?.contentOrNull == "true")
        val count = root["count"]?.intOr(0) ?: 0
        val issues = root["issues"]?.jsonArrayOrNull().orEmpty()
        val elements = root["elements"]?.jsonArrayOrNull().orEmpty()

        val sb = StringBuilder()
        sb.append("Element Tracker — ").append(url.ifBlank { "página atual" }.take(120)).append('\n')
        sb.append("Viewport ").append(vw).append('x').append(vh)
            .append(" · página ").append(sw).append('x').append(sh)
            .append(" · overflow horizontal: ").append(if (overflowX) "SIM ⚠" else "não").append('\n')
        sb.append("Elementos rastreados: ").append(count).append('\n')

        if (issues.isEmpty()) {
            sb.append("\nProblemas de layout: nenhum detectado. Elementos dentro da largura e sem colisões de texto.\n")
        } else {
            sb.append("\nProblemas de layout (").append(issues.size).append("):\n")
            issues.take(25).forEach { el ->
                val o = el.jsonObjectOrNull() ?: return@forEach
                val type = o["type"]?.strOr("?")
                val detail = o["detail"]?.strOr("")
                sb.append("- [").append(type).append("] ").append(detail).append('\n')
            }
            if (issues.size > 25) sb.append("… e mais ").append(issues.size - 25).append(" problema(s).\n")
        }

        // Amostra dos elementos maiores/âncora, para o agente reposicionar com referência (x,y wxh).
        if (elements.isNotEmpty()) {
            val sample = elements.mapNotNull { it.jsonObjectOrNull() }
                .sortedByDescending { (it["w"]?.intOr(0) ?: 0) * (it["h"]?.intOr(0) ?: 0) }
                .take(20)
            sb.append("\nElementos (amostra, ").append(minOf(20, elements.size)).append(" de ").append(elements.size).append("):\n")
            sample.forEach { o ->
                val s = o["sel"]?.strOr("?") ?: "?"
                val t = o["text"]?.strOr("") ?: ""
                sb.append("- ").append(s)
                    .append(" @ ").append(o["x"]?.intOr(0) ?: 0).append(',').append(o["y"]?.intOr(0) ?: 0)
                    .append(' ').append(o["w"]?.intOr(0) ?: 0).append('x').append(o["h"]?.intOr(0) ?: 0)
                if (t.isNotBlank()) sb.append(" \"").append(t.take(40)).append('"')
                sb.append('\n')
            }
        }
        return sb.toString().trim()
    }

    private fun unwrap(s: String): String {
        val t = s.trim()
        if (t.length >= 2 && t.first() == '"' && t.last() == '"') {
            return runCatching { json.parseToJsonElement(t).jsonPrimitive.content }.getOrDefault(t)
        }
        return t
    }

    private fun kotlinx.serialization.json.JsonElement.intOr(d: Int): Int =
        runCatching { jsonPrimitive.int }.getOrElse { runCatching { jsonPrimitive.contentOrNull?.toDouble()?.toInt() }.getOrNull() ?: d }

    private fun kotlinx.serialization.json.JsonElement.strOr(d: String): String =
        runCatching { jsonPrimitive.contentOrNull }.getOrNull() ?: d

    private fun kotlinx.serialization.json.JsonElement.jsonArrayOrNull(): List<kotlinx.serialization.json.JsonElement>? =
        runCatching { jsonArray.toList() }.getOrNull()

    private fun kotlinx.serialization.json.JsonElement.jsonObjectOrNull(): JsonObject? =
        runCatching { jsonObject }.getOrNull()
}
