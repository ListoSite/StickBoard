/*
 * 7.0 — Tirar o fundo de um sticker apanhado do ecrã.
 * O fundo é a cor mais comum na borda do recorte (ex.: o branco ou o preto dos comentários do TikTok):
 * apaga essa cor a partir das bordas (sem entrar no sticker) e suaviza o contorno.
 */
(function () {
  'use strict';
  const dist = (d, i, c) => Math.max(Math.abs(d[i] - c[0]), Math.abs(d[i + 1] - c[1]), Math.abs(d[i + 2] - c[2]));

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

  function borderIdx(w, h) {
    const a = [];
    for (let x = 0; x < w; x++) { a.push(x * 4); a.push(((h - 1) * w + x) * 4); }
    for (let y = 1; y < h - 1; y++) { a.push(y * w * 4); a.push((y * w + w - 1) * 4); }
    return a;
  }

  /** Cor do fundo e que parte da borda tem essa cor (share 0..1). */
  function bgOf(d, w, h) {
    const idx = borderIdx(w, h);
    const c = modeColor(d, idx);
    let near = 0;
    for (const i of idx) if (dist(d, i, c) <= 24) near++;
    return { c, share: idx.length ? near / idx.length : 0 };
  }

  /** Apaga (alfa 0) o fundo ligado às bordas; devolve quantos píxeis apagou. */
  function cut(d, w, h, c, tol) {
    const n = w * h, seen = new Uint8Array(n), q = new Int32Array(n);
    let qt = 0, qh = 0;
    const push = p => { if (!seen[p] && d[p * 4 + 3] > 0 && dist(d, p * 4, c) <= tol) { seen[p] = 1; q[qt++] = p; } };
    for (let x = 0; x < w; x++) { push(x); push((h - 1) * w + x); }
    for (let y = 0; y < h; y++) { push(y * w); push(y * w + w - 1); }
    while (qh < qt) {
      const p = q[qh++], x = p % w;
      if (x > 0) push(p - 1);
      if (x < w - 1) push(p + 1);
      if (p >= w) push(p - w);
      if (p < n - w) push(p + w);
    }
    // contorno suave: os píxeis encostados ao fundo e parecidos com ele ficam meio transparentes
    const soft = tol * 1.3 + 14;
    const fade = [];
    for (let p = 0; p < n; p++) {
      if (seen[p]) continue;
      const x = p % w;
      if (!((x > 0 && seen[p - 1]) || (x < w - 1 && seen[p + 1]) || (p >= w && seen[p - w]) || (p < n - w && seen[p + w]))) continue;
      const e = dist(d, p * 4, c);
      if (e < soft) fade.push(p, Math.max(0, Math.min(1, (e - tol) / (soft - tol))));
    }
    for (let i = 0; i < fade.length; i += 2) { const k = fade[i] * 4 + 3; d[k] = Math.round(d[k] * fade[i + 1]); }
    for (let p = 0; p < n; p++) if (seen[p]) d[p * 4 + 3] = 0;
    return qt;
  }

  /** Caixa que junta o que ficou visível em todas as imagens (ou null se ficou tudo vazio). */
  function bbox(list, w, h) {
    let x0 = w, y0 = h, x1 = -1, y1 = -1;
    for (const im of list) {
      const d = im.data || im;
      for (let y = 0; y < h; y++) {
        const o = y * w * 4;
        for (let x = 0; x < w; x++) if (d[o + x * 4 + 3] > 16) {
          if (x < x0) x0 = x; if (x > x1) x1 = x;
          if (y < y0) y0 = y; if (y > y1) y1 = y;
        }
      }
    }
    if (x1 < 0) return null;
    return { x: x0, y: y0, w: x1 - x0 + 1, h: y1 - y0 + 1 };
  }

  const api = { modeColor, bgOf, cut, bbox, dist };
  if (typeof window !== 'undefined') window.CapCut = api;
  if (typeof module !== 'undefined') module.exports = api;
})();
