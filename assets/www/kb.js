'use strict';
/* Teclado de stickers do StickTag. A parte nativa está em window.KB. */
const K = window.KB;
const M = window.Match;
const $ = s => document.querySelector(s);
const esc = s => String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const EM = new Map();
let DATA = { packs: [] }, IDX = [], text = '', tab = 'sug', direct = true;
// a mensagem que acabaste de mandar: os stickers continuam a aparecer até voltares a escrever.
// Quem sabe qual foi é o Android (vê a caixa do WhatsApp mesmo quando escreves no outro teclado): chega em «k».
let kept = null;
function takeText(t, k) {
  t = t || '';
  if (!t.trim() && k && String(k).trim()) { kept = { t: String(k), at: Date.now() }; text = kept.t; return; }
  kept = null; text = t;
}
function dropKept() { kept = null; text = ''; try { (typeof K !== 'undefined' ? K : B).forgetKept(); } catch (e) {} }
let shufKey = null, shufOrder = [];
// o ambiente: as últimas mensagens da conversa (lidas pela bolha) e a pergunta à espera de resposta
let CHAT = [], ASK = null, CONV = null;
const conv = () => (CONV = M.vibeOf(IDX, CHAT, text));
const parseAsk = a => { try { return a ? JSON.parse(a) : null; } catch (e) { return null; } };
let sugGrp = ''; // aba das sugestões: '' = todos, ou o emoji do tema
let searching = false, sq = '', multi = null;
const secOf = {};

/* palavras para a hora do dia */
function timeWords() {
  const h = new Date().getHours();
  if (h >= 5 && h < 12) return { label: 'Bom dia', q: 'bom dia manhã café' };
  if (h >= 12 && h < 19) return { label: 'Boa tarde', q: 'boa tarde almoço' };
  return { label: 'Boa noite', q: 'boa noite dormir sono' };
}

const info = e => EM.get(M.stripVS(e));
const img = (p, f) => `f/${encodeURIComponent(p.id)}/${encodeURIComponent(f)}?v=${p.version || 0}`;
function getRecent() { try { return JSON.parse(localStorage.getItem('kbRecent') || '[]'); } catch (e) { return []; } }
function pushRecent(p, f) {
  try {
    const r = getRecent().filter(x => !(x.p === p && x.f === f));
    r.unshift({ p, f });
    localStorage.setItem('kbRecent', JSON.stringify(r.slice(0, 40)));
  } catch (e) {}
}

async function loadEmoji() {
  try {
    const j = await (await fetch('emoji.json')).json();
    j.emojis.forEach(a => EM.set(M.stripVS(a[0]), { e: a[0], n: a[2], pt: a[3] ? a[3].split('|') : [] }));
  } catch (e) {}
}

function refresh() {
  try { DATA = M.modeData(JSON.parse(K.getData())); } catch (e) { DATA = { packs: [] }; }
  document.body.classList.toggle('adult', !!DATA.adultMode);
  // tamanho dos stickers (Pequeno a Enorme)
  const SZ = { s: [68, 66], m: [86, 80], l: [110, 96], xl: [150, 120] }[DATA.stkSize || 'm'] || [86, 80];
  document.documentElement.style.setProperty('--stk', SZ[0] + 'px');
  document.documentElement.style.setProperty('--sstk', SZ[1] + 'px');
  $('#adult').classList.toggle('on', !!DATA.adultMode);
  IDX = M.buildIndex(DATA, info);
  if (!['sug', 'rec', 'fav', 'spc'].includes(tab) && !DATA.packs.some(p => p.id === tab)) tab = 'sug';
  if (tab === 'spc' && !(DATA.specials || []).length) tab = 'sug';
  $('#shuf').classList.toggle('on', !!DATA.kbShuffle);
  renderTabs(); renderTop(); renderGrid();
}

function lastWords(t) {
  const line = String(t || '').split('\n').pop().trim();
  return line.length > 38 ? '…' + line.slice(-36) : line;
}

function renderTop() {
  if (searching) { $('#q').innerHTML = `🔍 <b>${esc(sq) || ''}</b><span style="color:#25D366">▏</span>${sq ? '' : '<span style="color:#6B7482">escreve para procurar</span>'}`; return; }
  const lw = lastWords(text);
  conv();
  $('#q').innerHTML = (DATA.adultMode ? '<span class="a18">🔞</span> ' : '') + (lw ? `${kept ? '<span class="kept">✓ enviada</span> ' : 'Para '}<b>«${esc(lw)}»</b>` : (DATA.adultMode ? 'Modo +18 ligado' : CONV && CONV.top && CONV.conf >= 0.3 ? 'Conversa' : 'Escreve no teu teclado e volta aqui')) + VibeUI.chip(CONV);
  const kx = $('#kx');
  if (kx) { kx.classList.toggle('hidden', !kept || searching); kx.onclick = ev => { ev.stopPropagation(); dropKept(); renderTop(); if (tab === 'sug') renderGrid(); }; }
  $('#mode').classList.toggle('hidden', direct);
}

function renderTabs() {
  const t = $('#tabs');
  const T = [['sug', '✨'], ['fav', '⭐'], ['rec', '🕘']];
  if ((DATA.specials || []).some(sp => sp.first && findSticker(sp.first.p, sp.first.f))) T.push(['spc', '⚡']);
  const items = T.map(([id, ic]) => `<button class="tab ${tab === id ? 'on' : ''}" data-t="${id}">${ic}</button>`);
  for (const p of DATA.packs) if (p.stickers && p.stickers.length)
    items.push(`<button class="tab ${tab === p.id ? 'on' : ''}" data-t="${esc(p.id)}"><img src="${p._partial ? img(p, p.stickers[0].f) : `f/${encodeURIComponent(p.id)}/tray.png?v=${p.version || 0}`}" onerror="this.replaceWith(document.createTextNode('📦'))"></button>`);
  items.push(`<button class="tab" data-t="app">⚙️</button>`);
  t.innerHTML = items.join('');
  t.querySelectorAll('.tab').forEach(b => b.onclick = () => {
    if (b.dataset.t === 'app') { K.openApp(); return; }
    tab = b.dataset.t; renderTabs(); renderGrid(); $('#grid').scrollTop = 0;
  });
}

let lastRes = [];
function sendIt(p, s) {
  pushRecent(p.id, s.f);
  const words = M.queryTokens(text);
  // os que estavam à frente nas sugestões e não escolheste: o teclado aprende que não eram esses
  const skipped = [];
  if (words.length && tab === 'sug') for (const r of lastRes) { if (r.p.id === p.id && r.s.f === s.f) break; skipped.push({ p: r.p.id, f: r.s.f }); if (skipped.length >= 3) break; }
  // aprende as palavras (com força: o fim da mensagem e as expressões contam mais) e o contexto (tema e forma da frase)
  const lw = M.learnTokens(text), cx = text.trim() ? M.contextOf(IDX, text) : null;
  try { K.learn3(p.id, s.f, JSON.stringify(lw), JSON.stringify(skipped), cx ? JSON.stringify(cx) : null); }
  catch (e) { try { K.learn2(p.id, s.f, JSON.stringify(words), JSON.stringify(skipped)); } catch (e2) {} }
  // só apaga o que escreveste se for 1 palavra ou exatamente uma palavra deste sticker
  try { K.deleteHint(M.shouldDelete(text, s, DATA, info)); } catch (e) {}
  VibeUI.afterSend(K, p, s, CHAT, text, IDX, DATA);
  K.send(p.id, s.f);
}

function tile(p, s, r) {
  const d = document.createElement('button');
  d.className = 's' + (r && r.usualTag ? ' usual' : '');
  const mi = multi ? multi.findIndex(x => x.p === p.id && x.f === s.f) : -1;
  if (mi >= 0) d.classList.add('sel');
  d.innerHTML = `<img loading="lazy" src="${img(p, s.f)}">${s.fav ? '<span class="fv">⭐</span>' : ''}${(s.sound || s.snd) && mi < 0 ? `<span class="snd">${s.sound ? '🔊' : '🔇'}</span>` : ''}${s.secretName || s.secretPub ? '<span class="sec">🤫</span>' : ''}${r && r.usualTag ? '<span class="us">🧠</span>' : ''}${r && r.vibe >= 0.45 ? '<span class="vb">🎭</span>' : ''}${mi >= 0 ? `<span class="num">${mi + 1}</span>` : ''}`;
  let timer = null, long = false, sx = 0, sy = 0;
  d.addEventListener('pointerdown', e => {
    long = false; sx = e.clientX; sy = e.clientY;
    timer = setTimeout(() => { long = true; preview(p.id, s.f); }, 450);
  });
  d.addEventListener('pointermove', e => { if (Math.abs(e.clientX - sx) + Math.abs(e.clientY - sy) > 12) clearTimeout(timer); });
  ['pointerup', 'pointercancel', 'pointerleave'].forEach(ev => d.addEventListener(ev, () => clearTimeout(timer)));
  d.addEventListener('contextmenu', e => e.preventDefault());
  d.onclick = () => {
    if (long) { long = false; return; }
    if (multi) {
      const i = multi.findIndex(x => x.p === p.id && x.f === s.f);
      if (i >= 0) multi.splice(i, 1); else multi.push({ p: p.id, f: s.f });
      renderGrid(); drawSend(); return;
    }
    sendIt(p, s);
  };
  return d;
}

function preview(pid, f) {
  const x = findSticker(pid, f);
  if (!x) return;
  const { p, s } = x;
  const own = (s.words || []);
  const emo = [];
  for (const e of (s.emojis || [])) for (const w of M.effectiveWords(e, DATA, info)) if (!emo.includes(w)) emo.push(w);
  const learned = M.learned(s).slice(0, 8).map(l => l.w);
  // liga a expressão toda se for uma mensagem curta ("isso dizes tu"); senão, as palavras com significado
  const line = String(text || '').split('\n').pop().trim();
  const all = M.tokens(line);
  const qt = (all.length >= 2 && all.length <= 6 && all.some(x => !M.STOP.has(x)) ? [line.toLowerCase().replace(/[.!?…]+$/, '')]
    : M.queryTokens(text).filter(w => !w.includes(' ')).slice(-3)).filter(w => !own.some(o => M.norm(o) === M.norm(w)));
  const pv = $('#pv');
  pv.innerHTML = `<div class="big"><img src="${img(p, s.f)}"></div>
    <div class="side">
      <div style="font-size:15px">${(s.emojis || []).map(esc).join(' ') || '<span style="color:#6B7482;font-size:12px">sem emoji</span>'}</div>
      <div class="ws">${own.map(w => `<span class="own">${esc(w)}</span>`).join('')}${learned.map(w => `<span class="lr">${esc(w)}</span>`).join('')}${emo.slice(0, 10).map(w => `<span>${esc(w)}</span>`).join('')}</div>
      <div class="acts">
        <button class="pri" id="pv-send">Enviar</button>
        <button id="pv-fav">${s.fav ? '★ Favorito' : '☆ Favorito'}</button>
        <button id="pv-gal">💾 Galeria</button>
        <button id="pv-close">Fechar</button>
        ${qt.length ? `<button class="wide" id="pv-add">＋ Ligar a «${esc(qt.join(', '))}»</button>` : ''}
      </div>
    </div>`;
  pv.classList.remove('hidden');
  $('#pv-send').onclick = () => { closePv(); sendIt(p, s); };
  $('#pv-close').onclick = closePv;
  $('#pv-fav').onclick = () => {
    try { DATA = M.modeData(JSON.parse(K.setFav(p.id, s.f, !s.fav))); } catch (e) {}
    IDX = M.buildIndex(DATA, info);
    flash(!s.fav ? 'Adicionado aos favoritos ⭐' : 'Tirado dos favoritos');
    preview(pid, f); renderGrid();
  };
  $('#pv-gal').onclick = () => { K.saveToGallery(p.id, s.f); flash('A guardar…'); };
  const add = $('#pv-add');
  if (add) add.onclick = () => {
    try { DATA = M.modeData(JSON.parse(K.addWords(p.id, s.f, JSON.stringify(qt)))); } catch (e) {}
    IDX = M.buildIndex(DATA, info);
    flash('Palavras ligadas ✓');
    preview(pid, f);
  };
}
function closePv() { $('#pv').classList.add('hidden'); }

function findSticker(pid, f) {
  const p = DATA.packs.find(x => x.id === pid);
  const s = p && p.stickers.find(x => x.f === f);
  return s ? { p, s } : null;
}

/** Os stickers para o ambiente da conversa que ainda não estão à vista. */
function vibeSection(g, shown, max) {
  const seen = new Set(shown.map(r => r.p.id + '/' + r.s.f));
  const vl = M.byVibe(IDX, CONV, 40).filter(r => !seen.has(r.p.id + '/' + r.s.f)).slice(0, max);
  if (!vl.length) return 0;
  addMsg(g, `🎭 Para o ambiente · ${esc(VibeUI.vName(CONV.top))}`, 'secl');
  vl.forEach(r => g.appendChild(tile(r.p, r.s, r)));
  return vl.length;
}

function addMsg(g, html, cls = 'msg') { const m = document.createElement('div'); m.className = cls; m.innerHTML = html; g.appendChild(m); }

function renderRecent(g, label) {
  const r = getRecent().map(x => findSticker(x.p, x.f)).filter(Boolean);
  if (label && r.length) addMsg(g, 'Recentes', 'lbl');
  r.forEach(x => g.appendChild(tile(x.p, x.s)));
  return r.length;
}

function renderGrid() {
  const g = $('#grid');
  if (g._unbind) { g._unbind(); g._unbind = null; }
  g.innerHTML = '';
  g.classList.toggle('strip', searching);
  if (searching) {
    const res = sq.trim() ? M.search(IDX, sq, 60) : [];
    if (res.length) res.forEach(r => g.appendChild(tile(r.p, r.s)));
    else if (sq.trim()) addMsg(g, `Nada para «${esc(sq)}»`);
    else renderRecent(g, false);
    return;
  }
  const total = DATA.packs.reduce((n, p) => n + (p.stickers ? p.stickers.length : 0), 0);
  if (!total) { addMsg(g, DATA.adultMode ? '🔞 Ainda não tens stickers +18. Marca packs ou stickers como +18 no StickTag (ou toca em 🔞 para voltar ao normal).' : 'Ainda não tens stickers. Toca em ⚙️ para abrir o StickTag e criar um pack.'); return; }
  if (tab === 'sug') {
    conv();
    if (ASK) g.appendChild(VibeUI.askBox(K, ASK, DATA, img, r => {
      ASK = null;
      if (r) { try { DATA = M.modeData(JSON.parse(r)); IDX = M.buildIndex(DATA, info); } catch (e) {} }
      renderTop(); renderGrid();
    }));
    let res = M.search(IDX, text, 60, CONV);
    const groups = res.groups || [];
    if (DATA.kbShuffle && res.length > 1) {
      // ordem aleatória (fica igual enquanto a frase não muda)
      const key = text + '|' + res.length;
      if (key !== shufKey) {
        shufKey = key;
        shufOrder = res.map(r => r.p.id + '/' + r.s.f);
        for (let i = shufOrder.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [shufOrder[i], shufOrder[j]] = [shufOrder[j], shufOrder[i]]; }
      }
      const pos = new Map(shufOrder.map((k, i) => [k, i]));
      res = res.slice().sort((a, b) => (pos.get(a.p.id + '/' + a.s.f) ?? 999) - (pos.get(b.p.id + '/' + b.s.f) ?? 999));
    }
    // abas por tema: os stickers de cada palavra da frase, com o emoji dessa palavra
    if (sugGrp && !groups.some(x => x.e === sugGrp)) sugGrp = '';
    let shown = res;
    if (groups.length) {
      const bar = document.createElement('div');
      bar.className = 'secs sugtabs';
      const lab = w => w.length > 14 ? w.slice(0, 13) + '…' : w;
      bar.innerHTML = `<button class="${!sugGrp ? 'on' : ''}" data-g="">✨ Todos <span class="n">${res.length}</span></button>` +
        groups.map(x => `<button class="${sugGrp === x.e ? 'on' : ''}" data-g="${esc(x.e)}"><span class="ge">${esc(x.show || x.e)}</span> ${esc(lab(x.words[0]))} <span class="n">${x.items.length}</span></button>`).join('');
      bar.querySelectorAll('button').forEach(b => b.onclick = () => { sugGrp = b.dataset.g; renderGrid(); $('#grid').scrollTop = 0; });
      g.appendChild(bar);
      if (sugGrp) {
        const gi = groups.find(x => x.e === sugGrp).items;
        const pos = new Map(res.map((r, i) => [r.p.id + '/' + r.s.f, i]));
        shown = gi.slice().sort((a, b) => DATA.kbShuffle ? (pos.get(a.p.id + '/' + a.s.f) ?? 999) - (pos.get(b.p.id + '/' + b.s.f) ?? 999) : b.score - a.score);
      }
    }
    lastRes = DATA.kbShuffle ? [] : shown;
    const nUs = shown.filter(r => r.usualTag).length;
    if (nUs && !DATA.kbShuffle) {
      addMsg(g, '🧠 Costumas usar estes com mensagens assim', 'secl');
      shown.filter(r => r.usualTag).forEach(r => g.appendChild(tile(r.p, r.s, r)));
      if (shown.length > nUs) addMsg(g, '✨ Mais sugestões', 'secl');
      shown.filter(r => !r.usualTag).forEach(r => g.appendChild(tile(r.p, r.s, r)));
      if (!sugGrp && !DATA.kbShuffle) vibeSection(g, shown, 12);
    } else if (shown.length) { shown.forEach(r => g.appendChild(tile(r.p, r.s, r))); if (!sugGrp && !DATA.kbShuffle) vibeSection(g, shown, 12); }
    else {
      // ainda não escreveste (ou nada combina): o que a outra pessoa disse e o ambiente da conversa
      const lin = CONV && CONV.lastIn ? CONV.lastIn.trim() : '';
      const rep = lin ? M.search(IDX, lin, 12, CONV) : [];
      if (rep.length) { addMsg(g, `💬 Para responder a «${esc(lin.length > 30 ? lin.slice(0, 29) + '…' : lin)}»`, 'secl'); rep.forEach(r => g.appendChild(tile(r.p, r.s, r))); }
      vibeSection(g, rep, 16);
      if (text.trim()) addMsg(g, `Nenhum sticker para <b>«${esc(lastWords(text))}»</b>. Dá palavras ou emojis aos teus stickers no StickTag.`);
      // sugestões pela hora do dia
      const tw = timeWords();
      const now = M.search(IDX, tw.q, 12);
      if (now.length) { addMsg(g, `🕗 Para agora · ${tw.label}`, 'secl'); now.forEach(r => g.appendChild(tile(r.p, r.s))); }
      const hab = M.habitual(IDX, 12).filter(r => !now.some(x => x.p.id === r.p.id && x.s.f === r.s.f));
      if (hab.length) { addMsg(g, '🧠 Costumas mandar a esta hora', 'secl'); hab.forEach(r => g.appendChild(tile(r.p, r.s))); }
      else if (!text.trim()) addMsg(g, 'Escreve uma frase no teu teclado normal e depois abre este teclado: aparecem aqui os stickers que combinam. Ou toca em 🔍 para procurar.');
      renderRecent(g, true);
    }
  } else if (tab === 'fav') {
    let n = 0;
    for (const p of DATA.packs) for (const s of p.stickers) if (s.fav) { g.appendChild(tile(p, s)); n++; }
    if (!n) addMsg(g, 'Carrega sem largar num sticker e toca em ☆ Favorito para o pôr aqui.');
  } else if (tab === 'spc') {
    renderSpecials(g);
  } else if (tab === 'rec') {
    if (!renderRecent(g, false)) addMsg(g, 'Os stickers que enviares aparecem aqui.');
  } else {
    const p = DATA.packs.find(x => x.id === tab);
    if (p) {
      // secções do pack (só as que têm stickers neste modo)
      const secs = (p.sections || []).filter(n => p.stickers.some(s => s.section === n));
      const cur = secs.includes(secOf[p.id]) ? secOf[p.id] : '';
      if (secs.length) {
        const bar = document.createElement('div');
        bar.className = 'secs';
        bar.innerHTML = [['', 'Todos']].concat(secs.map(n => [n, n])).map(([v, l]) => `<button class="${v === cur ? 'on' : ''}" data-s="${esc(v)}">${esc(l)}</button>`).join('');
        bar.querySelectorAll('button').forEach(b => b.onclick = () => { secOf[p.id] = b.dataset.s; renderGrid(); $('#grid').scrollTop = 0; });
        g.appendChild(bar);
      }
      const list = cur ? p.stickers.filter(s => s.section === cur) : p.stickers;
      chunked(g, list, s => tile(p, s));
    }
  }
}

/* ---- stickers especiais ---- */
const SP_IC = { seq: '⏱️', flow: '🧩', reply: '💬', choice: '🔢', random: '🎲', quiz: '🧠', game: '🎮', nudge: '🔔', typing: '💭' };
function spState() { try { return JSON.parse(K.specialState()); } catch (e) { return null; } }
function renderSpecials(g) {
  const st = spState();
  if (st) {
    const b = document.createElement('div');
    b.className = 'spbar';
    b.innerHTML = `<span>⚡ <b>${esc(st.name)}</b> ${st.waiting ? 'à espera da resposta…' : 'a enviar…'}</span><button>Cancelar</button>`;
    b.querySelector('button').onclick = () => { K.cancelSpecial(); setTimeout(renderGrid, 150); };
    g.appendChild(b);
  }
  let shown = 0;
  for (const sp of DATA.specials || []) {
    const x = sp.first && findSticker(sp.first.p, sp.first.f);
    if (!x) continue; // é do outro modo (+18 / normal) ou foi apagado
    shown++;
    const d = document.createElement('button');
    d.className = 's sp';
    d.innerHTML = `${x ? `<img loading="lazy" src="${img(x.p, x.s.f)}">` : '❔'}<span class="spi">${SP_IC[sp.type] || '⚡'}</span><span class="spn">${esc(sp.name)}</span>`;
    d.onclick = () => {
      if (!x) return flash('O 1.º sticker deste especial foi apagado');
      if (!direct) return flash('Os especiais só funcionam no WhatsApp (e apps que aceitam stickers do teclado)');
      pushRecent(x.p.id, x.s.f);
      K.sendSpecial(sp.id);
      flash('⚡ ' + sp.name);
      setTimeout(() => { if (tab === 'spc') renderGrid(); }, 900);
    };
    g.appendChild(d);
  }
  if (!shown) addMsg(g, DATA.adultMode ? 'Não tens especiais com stickers +18.' : 'Cria especiais no StickTag, no separador ⚡ Especiais.');
}
setInterval(() => { if (tab === 'spc' && !searching && document.visibilityState === 'visible') renderGrid(); }, 2000);

/* packs com milhares de stickers: desenha aos bocados à medida que fazes scroll */
function chunked(g, list, make) {
  let i = 0;
  const more = n => { const end = Math.min(list.length, i + n); const f = document.createDocumentFragment(); for (; i < end; i++) f.appendChild(make(list[i])); g.appendChild(f); };
  more(90);
  if (i < list.length) {
    const onScroll = () => { if (g.scrollTop + g.clientHeight > g.scrollHeight - 400) { more(90); if (i >= list.length) g.removeEventListener('scroll', onScroll); } };
    g.addEventListener('scroll', onScroll);
    g._unbind && g._unbind();
    g._unbind = () => g.removeEventListener('scroll', onScroll);
  }
}

let flashT = null;
function flash(t) {
  const f = $('#flash'); f.textContent = t; f.classList.remove('hidden');
  clearTimeout(flashT); flashT = setTimeout(() => f.classList.add('hidden'), 1500);
}

$('#back').onclick = () => K.back();

/* ---- procurar com teclas próprias ---- */
const ROWS = ['qwertyuiop', 'asdfghjklç', 'zxcvbnm'];
function buildKeys() {
  const k = $('#keys');
  k.innerHTML = ROWS.map((r, i) => `<div class="krow">${r.split('').map(c => `<button class="k" data-c="${c}">${c}</button>`).join('')}${i === 2 ? '<button class="k w2" data-c="del">⌫</button>' : ''}</div>`).join('') +
    `<div class="krow"><button class="k w2 dim" data-c="close">Fechar</button><button class="k w5 dim" data-c=" ">espaço</button><button class="k w2 acc" data-c="clear">Limpar</button></div>`;
  k.querySelectorAll('.k').forEach(b => b.onclick = () => {
    const c = b.dataset.c;
    if (c === 'close') return setSearch(false);
    if (c === 'del') sq = sq.slice(0, -1);
    else if (c === 'clear') sq = '';
    else sq += c;
    renderTop(); renderGrid(); $('#grid').scrollLeft = 0;
  });
}
function setSearch(on) {
  searching = on; sq = on ? sq : '';
  closePv();
  $('#keys').classList.toggle('hidden', !on);
  $('#tabs').classList.toggle('hidden', on);
  $('#srch').classList.toggle('on', on);
  renderTop(); renderGrid();
}
$('#srch').onclick = () => setSearch(!searching);
buildKeys();

/* ---- enviar vários seguidos ---- */
function drawSend() {
  const b = $('#sendn');
  b.classList.toggle('hidden', !multi || !multi.length);
  if (multi && multi.length) b.textContent = `Enviar ${multi.length} ➤`;
}
$('#multi').onclick = () => {
  multi = multi ? null : [];
  $('#multi').classList.toggle('on', !!multi);
  flash(multi ? 'Toca nos stickers pela ordem em que os queres enviar' : 'Envio de vários desligado');
  drawSend(); renderGrid();
};
$('#sendn').onclick = () => {
  let list = (multi || []).map(x => findSticker(x.p, x.f)).filter(Boolean);
  if (!direct && list.length > 1) { list = list.slice(0, 1); flash('Esta app só deixa partilhar um de cada vez'); }
  multi = null; $('#multi').classList.remove('on'); drawSend();
  list.forEach((x, i) => setTimeout(() => { if (i === 0) sendIt(x.p, x.s); else { pushRecent(x.p.id, x.s.f); K.send(x.p.id, x.s.f); } }, i * 900));
  renderGrid();
};
$('#shuf').onclick = () => {
  DATA.kbShuffle = !DATA.kbShuffle;
  K.setOption('kbShuffle', !!DATA.kbShuffle);
  shufKey = null;
  $('#shuf').classList.toggle('on', !!DATA.kbShuffle);
  flash(DATA.kbShuffle ? 'Ordem aleatória ligada 🔀' : 'Ordem por relevância');
  if (tab === 'sug') renderGrid();
};
$('#del').onclick = () => K.backspace();
$('#adult').onclick = () => {
  const on = !DATA.adultMode;
  K.setOption('adultMode', on);
  shufKey = null; tab = 'sug';
  refresh(); $('#grid').scrollTop = 0;
  flash(on ? '🔞 Modo +18: só aparecem stickers +18' : 'Modo normal: os +18 ficam escondidos');
};
$('#del').oncontextmenu = e => { e.preventDefault(); K.clearText(); };

function setBusy(label) {
  let b = document.getElementById('busy');
  if (!label) { if (b) b.remove(); return; }
  if (!b) {
    b = document.createElement('div'); b.id = 'busy';
    b.innerHTML = '<div class="bz-t"></div><div class="bz-s">toca para cancelar</div>';
    b.onclick = () => { try { K.busyTap(); } catch (e) {} };
    document.body.appendChild(b);
  }
  b.querySelector('.bz-t').textContent = label;
}

window.KBApp = {
  onBusy(label) { setBusy(label); },
  onOpen(o) {
    setBusy(o.busy || null);
    takeText(o.text, o.kept); direct = !!o.direct; tab = 'sug'; shufKey = null; multi = null;
    CHAT = Array.isArray(o.chat) ? o.chat : []; ASK = parseAsk(o.ask);
    $('#multi').classList.remove('on'); drawSend();
    if (searching) setSearch(false);
    closePv(); refresh(); $('#grid').scrollTop = 0;
  },
  onChat(rows) {
    CHAT = Array.isArray(rows) ? rows : [];
    if (searching || (multi && multi.length)) return;
    renderTop(); if (tab === 'sug') renderGrid();
  },
  onAsk(a) {
    ASK = parseAsk(a);
    if (ASK) { try { DATA = M.modeData(JSON.parse(K.getData())); IDX = M.buildIndex(DATA, info); } catch (e) {} }
    if (!searching && tab === 'sug') renderGrid();
  },
  onSaved(r) { flash(r && r.ok ? 'Guardado na galeria (Imagens/StickTag) ✓' : 'Não guardei: ' + ((r && r.error) || 'erro')); },
  onText(t, k) { const was = text, wk = !!kept; takeText(t, k); if (wk && kept && text === was) return; if (searching) return; renderTop(); if (tab === 'sug' && !(multi && multi.length)) renderGrid(); },
  onSent(r) {
    if (!r || !r.ok) flash('Não consegui enviar');
    else if (r.mode === 'share') flash('A abrir a partilha…');
    else flash(r.viaPack ? 'Enviado pelo pack 🔊 (teste do som)' : 'Enviado ✓');
  }
};

(async function () {
  await loadEmoji();
  try { takeText(K.getText(), K.getKept ? K.getKept() : ''); } catch (e) {}
  try { CHAT = JSON.parse(K.getChat() || '[]'); ASK = parseAsk(K.getAsk()); } catch (e) {}
  refresh();
})();
