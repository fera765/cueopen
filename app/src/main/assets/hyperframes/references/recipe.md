# Receita de render comprovada (HyperFrames no Fluwy Video)

Ambiente já pronto. Caminho único: **GSAP anima → browser do app captura quadros PNG → ffmpeg monta o MP4**.

## 1. Preparar a pasta (copiar o harness pronto)
```
mkdir -p /root/workspace/video/frames
cp /root/hyperframes/harness/template.html \
   /root/hyperframes/harness/recorder.js \
   /root/hyperframes/vendor/gsap.min.js \
   /root/workspace/video/
```

## 2. Escrever a cena (`scene.js`)
Crie `/root/workspace/video/scene.js` definindo `window.buildScene`, que monta os elementos dentro de `#stage` e preenche `window.__tl` (timeline GSAP pausada). Tamanho do palco e `DUR` já vêm da query string. Exemplo mínimo:
```js
window.buildScene = function () {
  const stage = document.getElementById('stage');
  const { W, H, DUR } = window.__meta;
  const h1 = document.createElement('div');
  h1.textContent = 'Seu título';
  h1.style.cssText = 'position:absolute;left:8%;top:40%;font-weight:800;font-size:'+Math.round(H*0.09)+'px;opacity:0';
  stage.appendChild(h1);
  window.__tl.to(h1,{opacity:1,y:-20,duration:0.8,ease:'power3.out'})
            .to(h1,{opacity:0,duration:0.4},DUR-0.4);
};
```
Para **site→vídeo**: baixe o HTML do site (`curl -sL <url> -o site.html`), extraia o que for útil (textos, cores, logo) e recomponha dentro do `#stage`. As fontes do site vêm nos próprios estilos; para texto novo use Inter/`system-ui`.

## 3. Subir o servidor local (porta FIXA 8787) e confirmar que respondeu
```
cd /root/workspace/video && HF_DIR=/root/workspace/video setsid nohup python3 /root/hyperframes/scripts/serve.py 8787 >/tmp/hf-serve.log 2>&1 < /dev/null &
sleep 2; curl -s -m 4 -o /dev/null -w "%{http_code}\n" http://127.0.0.1:8787/template.html
```
Só navegue depois de receber `200`. Use SEMPRE a porta 8787 (não invente 8765). Se vier CONNECTION_REFUSED no browser, o servidor caiu/está em outra porta — suba de novo e confira o health acima antes de tentar outra vez.

## 4. Capturar os quadros pelo browser do app
`browser_navigate` → `http://127.0.0.1:8787/template.html?w=1920&h=1080&fps=30&dur=12`

Depois, com `browser_js`, capture **UM quadro por chamada** e **grave o arquivo logo em seguida**, antes do próximo. NUNCA acumule muitos dataURLs em memória — é a causa de OutOfMemory/crash ao montar vídeos longos. Use JPEG (bem mais leve); PNG só se precisar de transparência. Nomeie `f_%05d.jpg` (f_00000.jpg, f_00001.jpg, …) para o ffmpeg ler em ordem:
```js
const info = await window.__renderInfo();   // {W,H,FPS,DUR,frames}
const png = await window.__frameAt(0);      // UM quadro (JPEG por padrão) → grave em frames/f_00000.jpg e siga
```
Dicas de memória: capture 1 quadro por vez; para rascunho use 720p (1280x720) e suba para 1080p só no final; evite `__frames` com muitos quadros.
Proporções: 16:9 → 1920x1080 · 9:16 (Reels) → 1080x1920 · 1:1 → 1080x1080.

## 5. Montar o MP4 com ffmpeg (já instalado)
```
cd /root/workspace/video
ffmpeg -y -framerate 30 -i frames/f_%05d.jpg -c:v libx264 -pix_fmt yuv420p -crf 18 out.mp4
```
Com locução/música: `ffmpeg -y -framerate 30 -i frames/f_%05d.jpg -i audio.mp3 -c:v libx264 -pix_fmt yuv420p -crf 18 -c:a aac -shortest out.mp4`.

## 6. Conferir e entregar
Abra 2–3 quadros-chave para conferência visual antes de montar. Entregue `out.mp4` com pico-fim: resultado primeiro, próximo passo concreto no fim.

## Proibido (já resolvido, não refaça)
- `git clone` do hyperframes, `npx hyperframes …`, `hyperframes doctor/init/render`.
- Procurar/instalar Chrome/Chromium/puppeteer/playwright — não existem no sandbox.
- Render em nuvem da HeyGen / `HEYGEN_API_KEY`.
Tudo isso já foi avaliado; o caminho acima é o que funciona com zero configuração.
