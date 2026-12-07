package dev.fluwy.app.browser

/**
 * Scripts de interação do agente (clicar, digitar, rolar) — puros e testáveis na JVM.
 *
 * - Busca profunda do elemento [data-fluwy=n]: documento, iframes same-origin e shadow roots abertos.
 * - Clique: rola até o centro, confere visibilidade, verifica cobertura com elementFromPoint; se coberto ou
 *   inerte, despacha a sequência completa pointer/mouse e cai para click() no ancestral clicável.
 * - Digitação: eventos reais (focus, keydown, beforeinput, input, keyup, change) com o setter nativo de
 *   value (React/Vue), contenteditable, select nativo (por texto ou valor) e checkbox/radio ("true"/"false").
 * - Rolagem: window ou o maior contêiner rolável interno visível.
 * Respostas começam com "ok" ou "erro:" (e "notfound" quando a referência sumiu).
 */
object BrowserInteractJs {
    /** Prelúdio: F(i) acha o elemento em qualquer documento/shadow root acessível. */
    private val FIND = """
        function F(i){var sel='[data-fluwy="'+i+'"]';
          function q(root,d){if(!root||d>6)return null;var e=null;try{e=root.querySelector(sel);}catch(x){}if(e)return e;
            var all;try{all=root.querySelectorAll('*');}catch(x){return null;}
            for(var k=0;k<all.length;k++){var n=all[k];
              if(n.shadowRoot){e=q(n.shadowRoot,d+1);if(e)return e;}
              if(n.tagName=='IFRAME'||n.tagName=='FRAME'){var cd=null;try{cd=n.contentDocument;}catch(x){}if(cd){e=q(cd,d+1);if(e)return e;}}}
            return null;}
          return q(document,0);}
        function LBL(e){return ((e.innerText||e.value||e.getAttribute('aria-label')||e.title||e.tagName)+'').trim().replace(/\s+/g,' ').slice(0,60);}
    """.trimIndent()

    private const val CLICKABLE = "a[href],button,input,select,textarea,label,summary,[role=button],[role=link],[role=checkbox],[role=tab],[role=menuitem],[role=option],[onclick],[tabindex]"

    fun click(index: Int): String = "(function(){$FIND\n" + """
        var e=F($index); if(!e) return 'notfound';
        try{e.scrollIntoView({block:'center',inline:'center',behavior:'instant'});}catch(x){e.scrollIntoView();}
        var r=e.getBoundingClientRect(); var st=e.ownerDocument.defaultView.getComputedStyle(e);
        if(r.width<1||r.height<1||st.visibility=='hidden'||st.display=='none'){
          var a=e.closest&&e.closest('$CLICKABLE'); if(a&&a!==e){a.click();return 'ok: clicou no ancestral clicável de '+LBL(e);}
          e.click(); return 'ok: elemento invisível; click() direto em '+LBL(e);}
        if(e.disabled||e.getAttribute('aria-disabled')=='true') return 'erro: o elemento '+LBL(e)+' está desabilitado; preencha os campos obrigatórios ou aguarde (browser_wait_for)';
        var cx=r.left+r.width/2, cy=r.top+r.height/2, doc=e.ownerDocument, hit=null;
        try{hit=doc.elementFromPoint(cx,cy);}catch(x){}
        while(hit&&hit.shadowRoot){var h2=hit.shadowRoot.elementFromPoint(cx,cy);if(!h2||h2===hit)break;hit=h2;}
        var covered=hit&&hit!==e&&!e.contains(hit)&&!(hit.contains&&hit.contains(e)&&hit.closest&&!hit.closest('$CLICKABLE'));
        var target=covered?e:(hit||e);
        if(e.tagName=='SELECT'){e.focus();return 'ok: select em foco ('+LBL(e)+'); para escolher uma opção use browser_type com o texto da opção';}
        var o={bubbles:true,cancelable:true,composed:true,clientX:cx,clientY:cy,button:0,buttons:1,view:doc.defaultView};
        function P(t,ctor){try{target.dispatchEvent(new (doc.defaultView[ctor]||MouseEvent)(t,o));}catch(x){}}
        P('pointerover','PointerEvent');P('pointerenter','PointerEvent');P('mouseover','MouseEvent');
        P('pointerdown','PointerEvent');P('mousedown','MouseEvent');
        try{if(e.focus)e.focus({preventScroll:true});}catch(x){}
        o.buttons=0; P('pointerup','PointerEvent');P('mouseup','MouseEvent');
        var c=(target.closest&&target.closest('$CLICKABLE'))||e;
        if(!e.contains(c)&&!c.contains(e)) c=e;
        c.click();
        return 'ok: clicou em '+LBL(e)+(covered?' (estava coberto por '+(hit.tagName||'').toLowerCase()+(hit.id?'#'+hit.id:'')+'; se nada mudou, feche o diálogo/sobreposição e tente de novo)':'');
        })()""".trimIndent()

    fun type(index: Int, text: String, submit: Boolean): String {
        val t = jsQuote(text)
        val sub = if (submit) """
            var f=e.form||(e.closest&&e.closest('form'));
            K('keydown','Enter');K('keypress','Enter');
            if(f){var b=f.querySelector('button[type=submit],input[type=submit],button:not([type])');if(b)b.click();else if(f.requestSubmit)f.requestSubmit();else f.submit();}
            K('keyup','Enter');""" else ""
        return "(function(){$FIND\n" + """
        var e=F($index); if(!e) return 'notfound';
        var v=$t, w=e.ownerDocument.defaultView;
        try{e.scrollIntoView({block:'center',behavior:'instant'});}catch(x){}
        function K(t,k){try{e.dispatchEvent(new w.KeyboardEvent(t,{key:k,code:k=='Enter'?'Enter':'',keyCode:k=='Enter'?13:0,which:k=='Enter'?13:0,bubbles:true,cancelable:true,composed:true}));}catch(x){}}
        function EV(t){try{e.dispatchEvent(new w.Event(t,{bubbles:true,composed:true}));}catch(x){}}
        function IE(t,d){try{e.dispatchEvent(new w.InputEvent(t,{bubbles:true,cancelable:t=='beforeinput',composed:true,inputType:'insertText',data:d}));}catch(x){EV(t);}}
        if(e.disabled||e.readOnly) return 'erro: o campo '+LBL(e)+' está desabilitado/somente leitura';
        try{e.focus({preventScroll:true});}catch(x){} EV('focus'); EV('focusin');
        var tag=e.tagName, ty=(e.type||'').toLowerCase();
        if(tag=='SELECT'){var want=(v+'').trim().toLowerCase(), hitO=null;
          for(var i=0;i<e.options.length;i++){var op=e.options[i];if(op.value.toLowerCase()==want||op.text.trim().toLowerCase()==want){hitO=op;break;}}
          if(!hitO)for(var j=0;j<e.options.length;j++){if(e.options[j].text.toLowerCase().indexOf(want)>=0){hitO=e.options[j];break;}}
          if(!hitO)return 'erro: opção "'+v+'" não existe; opções: '+Array.prototype.map.call(e.options,function(o){return o.text.trim();}).slice(0,15).join(' | ');
          var ds=Object.getOwnPropertyDescriptor(w.HTMLSelectElement.prototype,'value');if(ds&&ds.set)ds.set.call(e,hitO.value);else e.value=hitO.value;
          EV('input');EV('change');return 'ok: selecionou '+hitO.text.trim().slice(0,60);}
        if(tag=='INPUT'&&(ty=='checkbox'||ty=='radio')){var on=!/^(false|0|n[aã]o|off|desmarcar)$/i.test((v+'').trim());
          if(e.checked!==on)e.click(); return 'ok: '+(e.checked?'marcado':'desmarcado');}
        if(e.isContentEditable&&tag!='INPUT'&&tag!='TEXTAREA'){
          var sel=w.getSelection(),rg=e.ownerDocument.createRange();rg.selectNodeContents(e);sel.removeAllRanges();sel.addRange(rg);
          IE('beforeinput',v); var ok=false;try{ok=e.ownerDocument.execCommand('insertText',false,v);}catch(x){}
          if(!ok){e.textContent=v;IE('input',v);} K('keyup',v.slice(-1)); EV('change');
          ${sub.ifBlank { "" }}
          return 'ok: digitou em '+LBL(e);}
        if(!('value' in e)){var inner=e.querySelector&&e.querySelector('input,textarea,[contenteditable=""],[contenteditable=true]');
          if(!inner) return 'erro: o elemento '+LBL(e)+' não é um campo de texto; clique nele primeiro ou escolha o campo correto em browser_read';
          e=inner;try{e.focus();}catch(x){}}
        var proto=tag=='TEXTAREA'?w.HTMLTextAreaElement.prototype:(tag=='INPUT'?w.HTMLInputElement.prototype:Object.getPrototypeOf(e));
        var d=Object.getOwnPropertyDescriptor(proto,'value');
        function SET(x){if(d&&d.set)d.set.call(e,x);else e.value=x;}
        K('keydown',v.slice(0,1)||'a'); IE('beforeinput',v); SET(''); SET(v);
        if(e._valueTracker){try{e._valueTracker.setValue('');}catch(x){}}
        IE('input',v); K('keyup',v.slice(-1)||'a'); EV('change');
        $sub
        if(e.value!==v&&ty!='file') return 'ok (aviso): o campo mostra "'+(e.value+'').slice(0,40)+'" — máscara/limite do site; confira com browser_read';
        return 'ok';})()""".trimIndent()
    }

    /** Literal JS entre aspas duplas (sem org.json: testável na JVM). */
    fun jsQuote(s: String): String = buildString {
        append('"')
        s.forEach { c ->
            when (c) {
                '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\r' -> append("\\r")
                '\u2028' -> append("\\u2028"); '\u2029' -> append("\\u2029")
                '<' -> append("\\u003c")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
        }
        append('"')
    }

    /** Rola window ou, se ela não rola, o maior contêiner rolável visível. */
    fun scroll(down: Boolean, fraction: Double = 0.8): String {
        val sign = if (down) 1 else -1
        return """(function(){var dy=$sign*Math.round(window.innerHeight*$fraction);
          var se=document.scrollingElement||document.documentElement, y0=se.scrollTop;
          window.scrollBy(0,dy); if(Math.abs(se.scrollTop-y0)>2) return 'ok:window';
          var best=null,area=0,all=document.querySelectorAll('*');
          for(var i=0;i<all.length;i++){var n=all[i];if(n.scrollHeight<=n.clientHeight+20)continue;
            var s=getComputedStyle(n);if(!/(auto|scroll|overlay)/.test(s.overflowY))continue;
            var r=n.getBoundingClientRect();if(r.width<50||r.height<50||r.bottom<0||r.top>innerHeight)continue;
            if(dy>0?n.scrollTop+n.clientHeight>=n.scrollHeight-2:n.scrollTop<=0)continue;
            var a=r.width*r.height;if(a>area){area=a;best=n;}}
          if(!best) return 'ok:none';
          var t0=best.scrollTop; best.scrollBy(0,$sign*Math.round(best.clientHeight*$fraction));
          return Math.abs(best.scrollTop-t0)>2?'ok:container':'ok:none';})()"""
    }
}
