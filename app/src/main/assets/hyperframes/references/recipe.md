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

## 3. Subir o servidor local
```
cd /root/workspace/video && (python3 /root/hyperframes/scripts/serve.py 8787 &)
```

## 4. Capturar os quadros pelo browser do app
`browser_navigate` → `http://127.0.0.1:8787/template.html?w=1920&h=1080&fps=30&dur=12`

Depois, com `browser_js`, capture em lotes pequenos (memória do aparelho) e **grave cada PNG** em `frames/` via a ponte de arquivos do browser. Nomeie `f_%05d.png` (f_00000.png, f_00001.png, …) para o ffmpeg ler em ordem:
```js
const info = await window.__renderInfo();   // {W,H,FPS,DUR,frames}
// capture, por ex., 20 quadros por vez e salve cada dataURL em frames/f_00000.png ...
```
Proporções: 16:9 → 1920x1080 · 9:16 (Reels) → 1080x1920 · 1:1 → 1080x1080.

## 5. Montar o MP4 com ffmpeg (já instalado)
```
cd /root/workspace/video
ffmpeg -y -framerate 30 -i frames/f_%05d.png -c:v libx264 -pix_fmt yuv420p -crf 18 out.mp4
```
Com locução/música: `ffmpeg -y -framerate 30 -i frames/f_%05d.png -i audio.mp3 -c:v libx264 -pix_fmt yuv420p -crf 18 -c:a aac -shortest out.mp4`.

## 6. Conferir e entregar
Abra 2–3 quadros-chave para conferência visual antes de montar. Entregue `out.mp4` com pico-fim: resultado primeiro, próximo passo concreto no fim.

## Proibido (já resolvido, não refaça)
- `git clone` do hyperframes, `npx hyperframes …`, `hyperframes doctor/init/render`.
- Procurar/instalar Chrome/Chromium/puppeteer/playwright — não existem no sandbox.
- Render em nuvem da HeyGen / `HEYGEN_API_KEY`.
Tudo isso já foi avaliado; o caminho acima é o que funciona com zero configuração.
