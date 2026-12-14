// HyperFrames recorder — captura determinística de quadros pelo browser do app.
// Avança a timeline GSAP quadro a quadro, rasteriza o palco e devolve cada quadro como PNG (dataURL).
// O agente salva os dataURLs em /root/workspace/video/frames/f_%05d.png e monta com ffmpeg.
//
// Uso (via browser_js):
//   const n = await window.__frameCount();            // total de quadros
//   const png = await window.__frameAt(i);            // dataURL PNG do quadro i (0..n-1)
//   // ou, em lote menor para não estourar memória:
//   const list = await window.__frames(from, to);     // [{i, png}]
//
// Rasterização: usa html2canvas se disténivel; senão, SVG <foreignObject> → canvas (sem dependência externa).
(function () {
  const meta = () => window.__meta || { W: 1920, H: 1080, FPS: 30, DUR: 10 };
  const tl = () => window.__tl;

  function seek(i) {
    const m = meta();
    const t = Math.min(m.DUR, i / m.FPS);
    if (tl()) tl().time(t, false);
  }

  // Rasteriza #stage para um canvas no tamanho exato do vídeo.
  async function rasterize() {
    const m = meta();
    const stage = document.getElementById('stage');
    // Caminho 1: html2canvas (se o agente o incluir para cenas complexas).
    if (window.html2canvas) {
      const c = await window.html2canvas(stage, { width: m.W, height: m.H, backgroundColor: null, scale: 1 });
      return c;
    }
    // Caminho 2: SVG foreignObject (nativo, sem libs). Serializa o DOM do palco.
    const xml = new XMLSerializer().serializeToString(stage);
    const svg =
      '<svg xmlns="http://www.w3.org/2000/svg" width="' + m.W + '" height="' + m.H + '">' +
      '<foreignObject width="100%" height="100%">' +
      '<div xmlns="http://www.w3.org/1999/xhtml">' + xml + '</div>' +
      '</foreignObject></svg>';
    const img = new Image();
    const url = 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svg);
    await new Promise((res, rej) => { img.onload = res; img.onerror = rej; img.src = url; });
    const canvas = document.createElement('canvas');
    canvas.width = m.W; canvas.height = m.H;
    const ctx = canvas.getContext('2d');
    ctx.drawImage(img, 0, 0, m.W, m.H);
    return canvas;
  }

  window.__frameCount = async function () {
    const m = meta();
    return Math.max(1, Math.round(m.DUR * m.FPS));
  };

  // Captura UM quadro. Padrão JPEG (bem mais leve que PNG — evita OutOfMemory ao montar vídeos longos).
  // Use PNG só se precisar de transparência. Sempre capture 1 por chamada e grave o arquivo logo em seguida.
  window.__frameAt = async function (i, mime, quality) {
    seek(i);
    await new Promise(requestAnimationFrame);
    const canvas = await rasterize();
    const url = canvas.toDataURL(mime || 'image/jpeg', quality || 0.92);
    // Libera o canvas imediatamente para não acumular memória entre os quadros.
    canvas.width = 0; canvas.height = 0;
    return url;
  };

  // NÃO use para muitos quadros: acumula tudo em memória (risco de OutOfMemory). Prefira __frameAt um a um,
  // gravando cada arquivo antes do próximo. Mantido só para lotes pequenos (<= 8 quadros).
  window.__frames = async function (from, to) {
    const out = [];
    const end = Math.min(to, from + 8);
    for (let i = from; i < end; i++) out.push({ i, png: await window.__frameAt(i) });
    return out;
  };

  // Conveniência: metadados para o agente dimensionar o lote.
  window.__renderInfo = async function () {
    const m = meta();
    return { W: m.W, H: m.H, FPS: m.FPS, DUR: m.DUR, frames: await window.__frameCount() };
  };
})();
