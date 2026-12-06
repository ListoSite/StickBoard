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

  /** Miniatura 24×24 (RGB) de uma imagem, para comparar imagens depressa. */
  function thumbOf(d, w, h) {
    const N = 24, t = new Float32Array(N * N * 3);
    for (let ty = 0; ty < N; ty++) for (let tx = 0; tx < N; tx++) {
      const x0 = Math.floor(tx * w / N), x1 = Math.max(x0 + 1, Math.floor((tx + 1) * w / N));
      const y0 = Math.floor(ty * h / N), y1 = Math.max(y0 + 1, Math.floor((ty + 1) * h / N));
      let r = 0, g = 0, b = 0, n = 0;
      for (let y = y0; y < y1; y += 2) for (let x = x0; x < x1; x += 2) { const i = (y * w + x) * 4; r += d[i]; g += d[i + 1]; b += d[i + 2]; n++; }
      const o = (ty * N + tx) * 3; t[o] = r / n; t[o + 1] = g / n; t[o + 2] = b / n;
    }
    return t;
  }

  /**
   * 7.0.3 — Encontra quanto dura uma volta da animação (os stickers repetem-se em loop).
   * thumbs: miniaturas; times: quando cada imagem começou (ms); total: duração da gravação (ms).
   * Para cada duração possível P vê se as imagens com a mesma «fase» (tempo a dividir por P) em voltas
   * diferentes são iguais. Devolve { P, order, durs } com uma volta só (as imagens de várias voltas
   * juntas pela fase, o que deixa a animação mais lisa) ou null se não encontrar um ciclo claro.
   */
  function findLoop(thumbs, times, total) {
    const n = thumbs.length;
    if (n < 4) return null;
    const L = thumbs[0].length;
    const D = [];
    let sum = 0, cnt = 0;
    for (let i = 0; i < n; i++) D.push(new Float32Array(n));
    for (let i = 0; i < n; i++) for (let j = i + 1; j < n; j++) {
      let s = 0; const a = thumbs[i], b = thumbs[j];
      for (let k = 0; k < L; k++) s += Math.abs(a[k] - b[k]);
      s /= L; D[i][j] = D[j][i] = s; sum += s; cnt++;
    }
    const typical = sum / cnt;
    if (typical < 1.5) return null; // quase não mexe
    // prints espaçados (≈3 por segundo) ou gravação contínua (todas as mudanças)?
    const gaps = []; for (let i = 1; i < n; i++) gaps.push(times[i] - times[i - 1]);
    gaps.sort((a, b) => a - b);
    const dense = gaps[gaps.length >> 1] < 150;
    const minP = 250, maxP = Math.min(4000, total / 1.6);
    if (maxP <= minP) return null;
    const score = P => {
      let tot = 0, m = 0;
      for (let i = 0; i < n; i++) {
        // imagens de outras voltas na mesma fase (até 12 ms): conta a média de todas;
        // se não houver nenhuma tão perto, conta a mais próxima
        let near = Infinity, nearD = 0, ws = 0, wn = 0;
        const pi = times[i] % P;
        for (let j = 0; j < n; j++) {
          const dt = Math.abs(times[i] - times[j]);
          // tem de ser de outra volta (na gravação contínua, da volta a seguir ou da anterior)
          if (j === i || dt < P * 0.5 || (dense && dt > P * 1.5)) continue;
          let ph = Math.abs(pi - times[j] % P); ph = Math.min(ph, P - ph);
          if (ph <= 12) { ws += D[i][j]; wn++; }
          if (ph < near) { near = ph; nearD = D[i][j]; }
        }
        if (wn) { tot += ws / wn; m++; } else if (near < Infinity) { tot += nearD; m++; }
      }
      return m >= Math.max(2, n * 0.5) ? tot / m : Infinity;
    };
    const res = [];
    let bestS = Infinity;
    for (let P = minP; P <= maxP; P += 5) { const sc = score(P); res.push([P, sc]); if (sc < bestS) bestS = sc; }
    if (!(bestS < typical * 0.55)) return null;
    // a duração mais curta que fica quase tão boa (as voltas duplas também batem certo)
    const lim = dense ? bestS * 1.12 + typical * 0.03 : bestS;
    let a = -1, b = -1;
    for (let k = 0; k < res.length; k++) if (res[k][1] <= lim) { a = k; break; }
    b = a;
    while (b + 1 < res.length && res[b + 1][1] <= lim) b++;
    // contínua: o meio da zona boa; prints: o melhor perto do início da zona (passo de 1 ms)
    let P = dense ? Math.round((res[a][0] + res[b][0]) / 2) : res[a][0];
    let fineBest = score(P);
    const half = dense ? 2 : 6;
    for (let p = Math.max(minP, P - half); p <= P + half; p++) { const sc = score(p); if (sc < fineBest - 0.01) { fineBest = sc; P = p; } }
    // uma volta: ordena pela fase; imagens com quase a mesma fase ficam só uma
    const idx = times.map((t, i) => [t % P, i]).sort((a, b) => a[0] - b[0]);
    const keep = [];
    for (const [ph, i] of idx) if (!keep.length || ph - keep[keep.length - 1][0] >= 20) keep.push([ph, i]);
    if (keep.length > 1 && P - keep[keep.length - 1][0] + keep[0][0] < 20) keep.pop();
    if (keep.length < 2) return null;
    const order = keep.map(k => k[1]);
    const durs = keep.map((k, i) => i + 1 < keep.length ? keep[i + 1][0] - k[0] : P - k[0] + keep[0][0]);
    return { P, order, durs, score: fineBest, typical };
  }

  const api = { modeColor, bgOf, cut, bbox, dist, thumbOf, findLoop };
  if (typeof window !== 'undefined') window.CapCut = api;
  if (typeof module !== 'undefined') module.exports = api;
})();
