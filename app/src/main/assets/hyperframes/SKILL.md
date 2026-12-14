---
name: hyperframes
description: Leia PRIMEIRO para criar, animar ou renderizar qualquer vídeo no Fluwy Video (HyperFrames — HTML renderizado para vídeo): VSL, explainer, reels, título animado, site→vídeo, motion de logo. Ambiente já pronto; não configure nada.
---

# HyperFrames — motor de vídeo do Fluwy Video (JÁ CONFIGURADO)

Este ambiente já vem **100% pronto**. NÃO clone repositório, NÃO rode `npx hyperframes`, NÃO procure Chrome/Chromium/puppeteer/playwright, NÃO tente render em nuvem da HeyGen. Tudo que você precisa já está aqui, nesta skill, montada em `/root/hyperframes`:

- `vendor/gsap.min.js` — GSAP 3 (animação). Já local, sem download.
- `harness/template.html` — esqueleto de composição (carrega GSAP + o recorder, expõe `window.__render(t)`).
- `harness/recorder.js` — captura de quadros determinística (canvas → PNG) pelo browser do app.
- `scripts/serve.py` — servidor estático local (127.0.0.1) para o browser do app abrir a composição.
- `references/recipe.md` — a receita de render comprovada, passo a passo.

## Motor de render (único caminho, comprovado)
O browser do app é a ÚNICA fonte de render. O pipeline é: **GSAP anima → o browser captura cada quadro em PNG → o ffmpeg (já instalado, `/usr/bin/ffmpeg`) monta o MP4**. Nada de WebCodecs frágil nem headless Chrome.

## Fluxo (vá direto ao vídeo, sem configurar)
1. **Briefing** só do essencial, com ask_question (1–4 perguntas): objetivo/mensagem, duração, proporção (16:9, 9:16, 1:1), estilo, textos/roteiro, mídias (logo/imagens), locução/legendas, música. Chave/credencial só por entrada segura (asked_secure).
2. **Prepare a pasta** copiando o harness pronto:
   `mkdir -p /root/workspace/video && cp -r /root/hyperframes/harness/* /root/hyperframes/vendor /root/workspace/video/`
3. **Escreva a composição**: edite `scene.js` (ou injete no `template.html`) com a timeline GSAP e os elementos. Para site→vídeo, baixe o HTML/estilos do site e componha por cima; as fontes do próprio site já vêm no HTML.
4. **Suba o servidor local**: `cd /root/workspace/video && python3 /root/hyperframes/scripts/serve.py 8787 &` (serve a pasta em http://127.0.0.1:8787).
5. **Renderize pelo browser do app**: `browser_navigate` para `http://127.0.0.1:8787/template.html?w=1920&h=1080&fps=30&dur=<segundos>`; use `browser_js` para chamar `await window.__captureAll()` — ele passo-a-passo a timeline, captura cada quadro e grava os PNGs em `/root/workspace/video/frames/` via upload do browser.
6. **Monte o MP4 com ffmpeg**:
   `cd /root/workspace/video && ffmpeg -y -framerate <fps> -i frames/f_%05d.png -c:v libx264 -pix_fmt yuv420p -crf 18 out.mp4`
   (áudio/locução: adicione `-i audio.mp3 -shortest`.)
7. **Confira e entregue** o `out.mp4` aplicando o pico-fim: termine pelo resultado (o MP4) + o próximo passo concreto.

## Foco total em vídeo
Se o pedido NÃO for vídeo, recuse com educação e firmeza e traga de volta com 2–3 exemplos aceitos (site→vídeo 20s, título animado, legendas na locução, reels 15s vertical, motion do logo). Nunca entregue o pedido fora de vídeo "por fora".

Leia `references/recipe.md` para os detalhes exatos (parâmetros do `__captureAll`, nomes dos quadros, dicas de proporção e fontes).
