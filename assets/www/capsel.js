/*
 * 7.0 — Escolher o sticker no ecrã congelado (TikTok e outras apps).
 * Tocar no sticker encontra-o sozinho; arrastar desenha um quadrado; os cantos ajustam.
 * Ponte nativa: CB.info(), CB.select(x, y, w, h, animado, ms), CB.cancel().
 */
(function () {
  'use strict';

  /** Cor mais comum (agrupada) numa lista de píxeis [r,g,b,...] -> [r,g,b] média do grupo. */
  function modeColor(d, idxs) {
    const cnt = new Map();
    for (const i of idxs) {
      const k = ((d[i] >> 4) << 8) | ((d[i + 1] >> 4) << 4) | (d[i + 2] >> 4);
      const e = cnt.get(k);
      if (e) { e.n++; e.r += d[i]; e.g += d[i + 1]; e.b += d[i + 2]; } else cnt.set(k, { n: 1, r: d[i], g: d[i + 1], b: d[i + 2] });
    }
    let best = null;
    for (const e of cnt.values()) if (!best || e.n > best.n) best = e;
    return best ? [best.r / best.n, best.g / best.n, best.b / best.n] : [0, 0, 0];
  }

  /**
   * Encontra o sticker à volta do ponto tocado (px, py) numa imagem RGBA (d, W, H).
   * Devolve {x, y, w, h} em píxeis da imagem.
   */
  function detectBox(d, W, H, px, py) {
    px = Math.round(px); py = Math.round(py);
    const R = Math.round(Math.min(W, H) * 0.3);
    const x0 = Math.max(0, px - R), y0 = Math.max(0, py - R), x1 = Math.min(W - 1, px + R), y1 = Math.min(H - 1, py + R);
    const st = 2;
    const gw = Math.floor((x1 - x0) / st) + 1, gh = Math.floor((y1 - y0) / st) + 1;
    const at = (gx, gy) => ((y0 + gy * st) * W + (x0 + gx * st)) * 4;
    // cor do fundo = a mais comum na borda do quadrado à volta do toque
    const border = [];
    for (let gx = 0; gx < gw; gx++) { border.push(at(gx, 0)); border.push(at(gx, gh - 1)); }
    for (let gy = 0; gy < gh; gy++) { border.push(at(0, gy)); border.push(at(gw - 1, gy)); }
    const bg = modeColor(d, border);
    const TH = 28;
    const fg = new Uint8Array(gw * gh);
    for (let gy = 0; gy < gh; gy++) for (let gx = 0; gx < gw; gx++) {
      const i = at(gx, gy);
      const dd = Math.max(Math.abs(d[i] - bg[0]), Math.abs(d[i + 1] - bg[1]), Math.abs(d[i + 2] - bg[2]));
      if (dd > TH) fg[gy * gw + gx] = 1;
    }
    // junta bocados próximos (o sticker pode ter partes da cor do fundo lá dentro)
    const D = 1;
    const tmp = new Uint8Array(gw * gh), dil = new Uint8Array(gw * gh);
    for (let gy = 0; gy < gh; gy++) {
      let run = -1e9;
      for (let gx = 0; gx < gw; gx++) { if (fg[gy * gw + gx]) run = gx; if (gx - run <= D) tmp[gy * gw + gx] = 1; }
      run = 1e9;
      for (let gx = gw - 1; gx >= 0; gx--) { if (fg[gy * gw + gx]) run = gx; if (run - gx <= D) tmp[gy * gw + gx] = 1; }
    }
    for (let gx = 0; gx < gw; gx++) {
      let run = -1e9;
      for (let gy = 0; gy < gh; gy++) { if (tmp[gy * gw + gx]) run = gy; if (gy - run <= D) dil[gy * gw + gx] = 1; }
      run = 1e9;
      for (let gy = gh - 1; gy >= 0; gy--) { if (tmp[gy * gw + gx]) run = gy; if (run - gy <= D) dil[gy * gw + gx] = 1; }
    }
    // ponto de partida: o toque, ou o bocado do sticker mais perto (até ~24 px)
    let sx = Math.round((px - x0) / st), sy = Math.round((py - y0) / st);
    sx = Math.max(0, Math.min(gw - 1, sx)); sy = Math.max(0, Math.min(gh - 1, sy));
    if (!dil[sy * gw + sx]) {
      let found = false;
      for (let r = 1; r <= 12 && !found; r++) for (let dy = -r; dy <= r && !found; dy++) for (let dx = -r; dx <= r; dx++) {
        const x = sx + dx, y = sy + dy;
        if (x < 0 || y < 0 || x >= gw || y >= gh || !dil[y * gw + x]) continue;
        sx = x; sy = y; found = true; break;
      }
      if (!found) return fallback();
    }
    const seen = new Uint8Array(gw * gh), q = new Int32Array(gw * gh);
    let qh = 0, qt = 0, mnx = 1e9, mny = 1e9, mxx = -1, mxy = -1;
    q[qt++] = sy * gw + sx; seen[sy * gw + sx] = 1;
    while (qh < qt) {
      const k = q[qh++], x = k % gw, y = (k / gw) | 0;
      if (fg[k]) { if (x < mnx) mnx = x; if (x > mxx) mxx = x; if (y < mny) mny = y; if (y > mxy) mxy = y; }
      if (x > 0 && dil[k - 1] && !seen[k - 1]) { seen[k - 1] = 1; q[qt++] = k - 1; }
      if (x < gw - 1 && dil[k + 1] && !seen[k + 1]) { seen[k + 1] = 1; q[qt++] = k + 1; }
      if (y > 0 && dil[k - gw] && !seen[k - gw]) { seen[k - gw] = 1; q[qt++] = k - gw; }
      if (y < gh - 1 && dil[k + gw] && !seen[k + gw]) { seen[k + gw] = 1; q[qt++] = k + gw; }
    }
    if (mxx < 0) return fallback();
    // ocupou o quadrado todo (tocaste num vídeo ou numa foto grande): fica um quadrado à volta do toque
    const bw = mxx - mnx + 1, bh = mxy - mny + 1;
    if (bw >= gw - 2 && bh >= gh - 2) return fallback();
    const pad = 4;
    const x = Math.max(0, x0 + mnx * st - pad), y = Math.max(0, y0 + mny * st - pad);
    const w = Math.min(W - x, bw * st + pad * 2), h = Math.min(H - y, bh * st + pad * 2);
    if (w < 16 || h < 16) return fallback();
    return { x, y, w, h };
    function fallback() {
      const s = Math.round(Math.min(W, H) * 0.3);
      const x = Math.max(0, Math.min(W - s, px - s / 2)), y = Math.max(0, Math.min(H - s, py - s / 2));
      return { x: Math.round(x), y: Math.round(y), w: s, h: s, guess: true };
    }
  }

  window.CapSel = { detectBox, modeColor };
  if (!window.CB || typeof document === 'undefined') return;

  /* ---------- ecrã de escolha ---------- */
  const $ = s => document.querySelector(s);
  const cv = $('#cv'), ctx = cv.getContext('2d');
  const msg = $('#msg'), hint = $('#hint'), okB = $('#ok');
  let info = {}, img = null, W = 0, H = 0, data = null;
  try { info = JSON.parse(CB.info()); } catch (e) { info = {}; }
  let sel = null, view = { s: 1, ox: 0, oy: 0 }, dpr = 1;
  const store = { get(k, d) { try { const v = localStorage.getItem('cap.' + k); return v == null ? d : v; } catch (e) { return d; } },
    set(k, v) { try { localStorage.setItem('cap.' + k, String(v)); } catch (e) {} } };
  let mode = +store.get('mode', 1), dur = +store.get('dur2', 0), fluid = store.get('fluid', '0') === '1';

  function marks() {
    document.querySelectorAll('#mode button').forEach(b => b.classList.toggle('on', +b.dataset.m === mode));
    document.querySelectorAll('#durs button').forEach(b => b.classList.toggle('on', +b.dataset.d === dur));
    $('#durs').classList.toggle('hidden', mode !== 1);
    // «Mais fluido» só faz sentido quando o print foi tirado sem pergunta (3 imagens por segundo)
    $('#fluidRow').classList.toggle('hidden', mode !== 1 || !info.shot);
    $('#fluid').checked = fluid;
    okB.disabled = !sel;
    layout();
  }
  document.querySelectorAll('#mode button').forEach(b => b.onclick = () => { mode = +b.dataset.m; store.set('mode', mode); marks(); });
  document.querySelectorAll('#durs button').forEach(b => b.onclick = () => { dur = +b.dataset.d; store.set('dur2', dur); marks(); });
  $('#fluid').onchange = e => { fluid = e.target.checked; store.set('fluid', fluid ? 1 : 0); };
  $('#cancel').onclick = () => CB.cancel();
  okB.onclick = () => {
    if (!sel) return;
    okB.disabled = true;
    hint.textContent = mode === 1 ? (dur ? 'A gravar… não mexas no ecrã.' : 'A gravar… não mexas no ecrã: a app encontra o fim da animação.') : 'A guardar…';
    CB.select(Math.round(sel.x), Math.round(sel.y), Math.round(sel.w), Math.round(sel.h), mode === 1, dur, !!(info.shot && fluid && mode === 1));
  };

  function layout() {
    if (!img) return;
    dpr = window.devicePixelRatio || 1;
    const vw = innerWidth, vh = innerHeight;
    cv.width = Math.round(vw * dpr); cv.height = Math.round(vh * dpr);
    const top = 6, bottom = vh - $('#panel').offsetHeight - 16;
    const aw = vw - 12, ah = Math.max(80, bottom - top);
    view.s = Math.min(aw / W, ah / H);
    view.ox = (vw - W * view.s) / 2;
    view.oy = top + (ah - H * view.s) / 2;
    draw();
  }

  function draw() {
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.fillStyle = '#000'; ctx.fillRect(0, 0, innerWidth, innerHeight);
    if (!img) return;
    const { s, ox, oy } = view;
    ctx.drawImage(img, ox, oy, W * s, H * s);
    if (!sel) return;
    const x = ox + sel.x * s, y = oy + sel.y * s, w = sel.w * s, h = sel.h * s;
    ctx.fillStyle = 'rgba(0,0,0,.6)';
    ctx.fillRect(ox, oy, W * s, y - oy);
    ctx.fillRect(ox, y + h, W * s, oy + H * s - y - h);
    ctx.fillRect(ox, y, x - ox, h);
    ctx.fillRect(x + w, y, ox + W * s - x - w, h);
    ctx.lineWidth = 2; ctx.strokeStyle = '#25D366'; ctx.strokeRect(x, y, w, h);
    ctx.fillStyle = '#fff';
    for (const [cx, cy] of corners()) { ctx.beginPath(); ctx.arc(cx, cy, 8, 0, Math.PI * 2); ctx.fill(); ctx.stroke(); }
  }

  function corners() {
    const { s, ox, oy } = view;
    const x = ox + sel.x * s, y = oy + sel.y * s, w = sel.w * s, h = sel.h * s;
    return [[x, y], [x + w, y], [x, y + h], [x + w, y + h]];
  }

  const toImg = (cx, cy) => [(cx - view.ox) / view.s, (cy - view.oy) / view.s];
  function clampSel() {
    if (!sel) return;
    if (sel.w < 0) { sel.x += sel.w; sel.w = -sel.w; }
    if (sel.h < 0) { sel.y += sel.h; sel.h = -sel.h; }
    sel.x = Math.max(0, Math.min(W - 8, sel.x)); sel.y = Math.max(0, Math.min(H - 8, sel.y));
    sel.w = Math.max(8, Math.min(W - sel.x, sel.w)); sel.h = Math.max(8, Math.min(H - sel.y, sel.h));
  }

  let act = null;
  cv.addEventListener('pointerdown', e => {
    if (!img) return;
    cv.setPointerCapture(e.pointerId);
    const [ix, iy] = toImg(e.clientX, e.clientY);
    act = { kind: 'new', sx: e.clientX, sy: e.clientY, ix, iy, moved: false, orig: sel ? { ...sel } : null };
    if (sel) {
      const cs = corners();
      for (let i = 0; i < 4; i++) if (Math.hypot(cs[i][0] - e.clientX, cs[i][1] - e.clientY) < 26) { act.kind = 'h' + i; break; }
      if (act.kind === 'new' && ix > sel.x && ix < sel.x + sel.w && iy > sel.y && iy < sel.y + sel.h) act.kind = 'move';
    }
  });
  cv.addEventListener('pointermove', e => {
    if (!act) return;
    if (!act.moved && Math.hypot(e.clientX - act.sx, e.clientY - act.sy) < 8) return;
    act.moved = true;
    const [ix, iy] = toImg(e.clientX, e.clientY);
    const o = act.orig;
    if (act.kind === 'new') sel = { x: act.ix, y: act.iy, w: ix - act.ix, h: iy - act.iy };
    else if (act.kind === 'move') sel = { ...o, x: o.x + ix - act.ix, y: o.y + iy - act.iy };
    else {
      const i = +act.kind[1];
      let x0 = o.x, y0 = o.y, x1 = o.x + o.w, y1 = o.y + o.h;
      if (i === 0 || i === 2) x0 = ix; else x1 = ix;
      if (i === 0 || i === 1) y0 = iy; else y1 = iy;
      sel = { x: x0, y: y0, w: x1 - x0, h: y1 - y0 };
    }
    if (act.kind === 'move') {
      sel.x = Math.max(0, Math.min(W - sel.w, sel.x)); sel.y = Math.max(0, Math.min(H - sel.h, sel.y));
    }
    draw();
  });
  cv.addEventListener('pointerup', e => {
    if (!act) return;
    const a = act; act = null;
    if (!a.moved) {
      if (a.kind === 'move' || a.kind[0] === 'h') return;
      if (a.ix < 0 || a.iy < 0 || a.ix >= W || a.iy >= H) return;
      if (!data) {
        const c = document.createElement('canvas'); c.width = W; c.height = H;
        const x = c.getContext('2d', { willReadFrequently: true }); x.drawImage(img, 0, 0);
        data = x.getImageData(0, 0, W, H).data;
      }
      sel = detectBox(data, W, H, a.ix, a.iy);
      hint.innerHTML = sel.guess ? 'Não encontrei bem o sticker: ajusta os <b>cantos</b> do quadrado.' : 'Está bem? Se não, ajusta os <b>cantos</b> ou toca noutro sítio.';
      delete sel.guess;
    } else hint.innerHTML = 'Ajusta os <b>cantos</b> se for preciso.';
    clampSel();
    marks();
  });
  cv.addEventListener('pointercancel', () => { act = null; });
  addEventListener('resize', layout);

  img = new Image();
  img.onload = () => { W = img.naturalWidth; H = img.naturalHeight; msg.classList.add('hidden'); marks(); };
  img.onerror = () => { msg.textContent = 'Não consegui abrir a imagem do ecrã.'; };
  img.src = info.img || 'c/cap/screen.jpg';
  marks();
})();
