/* ───────────── WhatsApp: histórico (whatsapp_history) e mídia sob demanda ─────────────
 * Partes puras (sem WPP/DOM) são testadas em node por WaHistoryJsTest: waMatchChats, waHistBound, waHistMsg,
 * waHistScan, waHistCompact. Anexado ao helpers.js pelo WebApiRunner.
 */
api.waWid = (x) => !x ? null : (typeof x === 'string' ? x : (x._serialized || (x.user && x.server ? x.user + '@' + x.server : null)));
api.waCut = (s, n) => { s = String(s == null ? '' : s); return s.length > n ? s.slice(0, n) + '…' : s; };
const WA_SYS = ['e2e_notification', 'notification_template', 'gp2', 'protocol', 'ciphertext', 'call_log', 'revoked', 'notification', 'broadcast_notification'];
const WA_MEDIA = ['image', 'video', 'audio', 'ptt', 'document', 'sticker', 'ptv'];

/** Casa a consulta com a lista de conversas (modelos WPP): jid, número (com/sem DDI e 9, também via @lid), id de grupo ou nome. */
api.waMatchChats = (chats, query) => {
  const s = String(query || '').trim(); if (!s) return { hit: null, candidates: [] };
  const low = s.toLowerCase();
  const idOf = c => api.waWid(c && c.id) || '';
  const phoneOf = c => { const p = c && c.contact && c.contact.phoneNumber; return String((p && (p.user || p._serialized)) || '').split('@')[0]; };
  const name = c => String(c.name || c.formattedTitle || (c.contact && (c.contact.name || c.contact.pushname || c.contact.verifiedName)) || '').toLowerCase();
  const list = (chats || []).filter(c => c && c.id);
  if (s.includes('@')) {
    const hit = list.find(c => idOf(c) === s) || (/@(c\.us|s\.whatsapp\.net)$/.test(s) && api.waMatchChats(list, s.split('@')[0]).hit) || null;
    return { hit, candidates: [], fallback: hit ? null : s.replace('@s.whatsapp.net', '@c.us') };
  }
  const raw = s.replace(/[\s()+.-]/g, '');
  if (/^\d{17,22}$/.test(raw) || /^\d{10,15}-\d{9,11}$/.test(raw)) {
    const g = raw + '@g.us'; return { hit: list.find(c => idOf(c) === g) || null, candidates: [], fallback: g };
  }
  if (/^\d{8,15}$/.test(raw)) {
    const d = api.waDigits(raw), alts = [d];
    if (d.startsWith('55') && d.length === 13) alts.push(d.slice(0, 4) + d.slice(5));
    if (d.startsWith('55') && d.length === 12) alts.push(d.slice(0, 4) + '9' + d.slice(4));
    const m = c => !c.isGroup && alts.some(a => (c.id.user || idOf(c).split('@')[0]) === a || phoneOf(c) === a || (c.contact && c.contact.id && c.contact.id.user === a));
    const hit = list.find(m) || (raw.length <= 9 ? list.find(c => !c.isGroup && (phoneOf(c) || idOf(c).split('@')[0]).endsWith(raw)) : null) || null;
    return { hit, candidates: [], fallback: hit ? null : d + '@c.us', digits: d };
  }
  const exact = list.filter(c => name(c) === low);
  if (exact.length === 1) return { hit: exact[0], candidates: [] };
  const part = exact.length ? exact : list.filter(c => name(c).includes(low));
  if (part.length === 1) return { hit: part[0], candidates: [] };
  return { hit: null, candidates: part.slice(0, 8).map(c => ({ id: idOf(c), name: c.name || c.formattedTitle || (c.contact && (c.contact.name || c.contact.pushname)) || '' })) };
};

/** Resolve a conversa ou lança erro acionável. Política (__wa_policy) vale para o id e para o telefone por trás de um @lid. */
api.waHistChat = async (query) => {
  if (!String(query || '').trim()) throw new Error('informe "chat" (número com DDI, nome, jid ou id do grupo)');
  let chats = []; try { chats = await WPP.chat.list(); } catch (e) {}
  const r = api.waMatchChats(chats, query);
  if (r.candidates && r.candidates.length > 1) throw new Error('chat ambíguo "' + query + '": ' + r.candidates.map(c => c.name + ' (' + c.id + ')').join('; ') + '. Pergunte ao usuário com ask_select usando estes ids.');
  let id = r.hit ? api.waWid(r.hit.id) : null;
  if (!id && r.digits) { try { const ex = await WPP.contact.queryExists(r.digits + '@c.us'); if (ex && ex.wid) id = api.waWid(ex.wid); } catch (e) {} }
  if (!id && r.fallback && !/^\D/.test(r.fallback)) id = r.fallback;
  if (!id) throw new Error('chat não encontrado: "' + query + '". Liste com whatsapp_chats (query) ou whatsapp_search e pergunte ao usuário com ask_select.');
  const phone = r.hit && r.hit.contact && r.hit.contact.phoneNumber ? api.waWid(r.hit.contact.phoneNumber) : null;
  api.waCheck(id); if (phone) api.waCheck(phone);
  return id;
};

/** before/after: ISO/data, epoch (s ou ms), id de mensagem ou cursor ("<epoch>|<id>"). */
api.waHistBound = (v) => {
  if (v == null || v === '') return null;
  const s = String(v).trim();
  const cur = /^(\d{9,11})\|(.+)$/.exec(s); if (cur) return { t: Number(cur[1]), id: cur[2] };
  if (/^(true|false)_/.test(s) || /@(c\.us|g\.us|lid)_/.test(s)) return { t: null, id: s };
  if (/^\d{9,13}$/.test(s)) { const n = Number(s); return { t: n > 1e11 ? Math.floor(n / 1000) : n, id: null }; }
  const d = Date.parse(s); if (!isNaN(d)) return { t: Math.floor(d / 1000), id: null };
  return { t: null, id: s };
};

/** Mensagem normalizada e compacta. `who(id)` → {name, phone} (opcional). Nunca usa body de mídia (é a miniatura em base64). */
api.waHistMsg = (m, opts) => {
  const o = opts || {}, max = o.maxChars || 500, who = o.who || (() => null);
  const id = api.waWid(m.id), fromMe = !!((m.id && m.id.fromMe) || m.fromMe || /^true_/.test(id || ''));
  const type = m.type || 'chat', isMedia = WA_MEDIA.indexOf(type) >= 0;
  const out = { id, ts: m.t ? new Date(m.t * 1000).toISOString() : null, from: api.waWid(m.from) || (m.id && api.waWid(m.id.remote)), from_me: fromMe, type };
  const authorId = api.waWid(m.author) || (m.id && api.waWid(m.id.participant));
  if (authorId || o.isGroup) {
    const a = authorId || (fromMe ? 'me' : null), p = (a && who(a)) || {};
    out.author = a; out.author_name = p.name || (m.senderObj && (m.senderObj.name || m.senderObj.pushname)) || m.notifyName || null;
    out.author_phone = p.phone || (a && /@c\.us$/.test(a) ? a.split('@')[0] : null);
  }
  const text = type === 'chat' ? m.body : (m.caption || (type === 'location' ? [m.lat, m.lng].join(',') : (type === 'poll_creation' ? m.pollName : '')));
  if (text) out.text = api.waCut(text, max);
  if (type === 'revoked') out.text = '[apagada]';
  if (isMedia) out.media = { type, mime: m.mimetype || null, filename: m.filename || null, size: m.size || null, duration: m.duration ? Number(m.duration) : undefined };
  const q = m.quotedMsg || (m.quotedMsgObj);
  if (q || m.quotedStanzaID) out.quoted = { id: m.quotedStanzaID || api.waWid(q && q.id) || null, text: q ? api.waCut(q.type === 'chat' || !q.type ? q.body : (q.caption || '[' + q.type + ']'), 120) : null, author: api.waWid(m.quotedParticipant) || null };
  return out;
};

/** Varre um lote (qualquer ordem) do mais novo ao mais antigo, acumulando em st.out até st.limit. Puro. */
api.waHistScan = (batch, st) => {
  const f = st.filter || {}, seen = st.seen || (st.seen = {});
  const arr = (batch || []).filter(m => m && m.id).map((m, i) => [m, i]).sort((a, b) => (b[0].t || 0) - (a[0].t || 0) || b[1] - a[1]).map(x => x[0]);
  for (const m of arr) {
    const id = api.waWid(m.id); if (seen[id]) continue; seen[id] = 1;
    st.scanned = (st.scanned || 0) + 1; st.oldest = { t: m.t || 0, id };
    if (f.before && f.before.t != null && !f.before.id && (m.t || 0) >= f.before.t) continue;
    if (f.after && f.after.t != null && (m.t || 0) < f.after.t) { st.hitAfter = true; return st; }
    const type = m.type || 'chat';
    if (f.types && f.types.length ? f.types.indexOf(type) < 0 && !(f.types.indexOf('media') >= 0 && WA_MEDIA.indexOf(type) >= 0) : WA_SYS.indexOf(type) >= 0 && type !== 'revoked') continue;
    const fromMe = !!((m.id && m.id.fromMe) || m.fromMe || /^true_/.test(id));
    if (f.fromMe != null && fromMe !== f.fromMe) continue;
    if (f.search) { const t = String((type === 'chat' ? m.body : m.caption) || '') + ' ' + (m.filename || ''); if (t.toLowerCase().indexOf(f.search) < 0) continue; }
    st.out.push(m);
    if (st.out.length >= st.limit) { st.full = true; return st; }
  }
  return st;
};

/** Mantém a resposta pequena: acima de `budget` caracteres encurta os textos; devolve resumo por tipo/autor. Puro. */
api.waHistCompact = (results, budget) => {
  const size = () => JSON.stringify(results).length; let shrunk = false;
  for (const n of [200, 80]) { if (size() <= budget) break; shrunk = true; results.forEach(r => { if (r.text) r.text = api.waCut(r.text, n); if (r.quoted) r.quoted.text = null; }); }
  const by = {}, authors = {};
  results.forEach(r => { by[r.type] = (by[r.type] || 0) + 1; const a = r.from_me ? 'eu' : (r.author_name || r.author_phone || r.author); if (a) authors[a] = (authors[a] || 0) + 1; });
  return { shrunk, summary: { types: by, from_me: results.filter(r => r.from_me).length, authors: Object.keys(authors).sort((a, b) => authors[b] - authors[a]).slice(0, 10).map(a => a + ': ' + authors[a]) } };
};

/** Nome/telefone de um participante (inclusive @lid → número quando o WhatsApp conhece o par). Com cache. */
api.waWho = (cache) => (id) => {
  if (id === 'me') return { name: 'Você', phone: (api.waMe && api.waMe().phone) || null };
  if (cache[id]) return cache[id];
  const r = { name: null, phone: /@c\.us$/.test(id) ? id.split('@')[0] : null };
  try {
    const c = WPP.whatsapp.ContactStore.get(id);
    if (c) { r.name = c.name || c.pushname || c.verifiedName || c.formattedName || null; const p = c.phoneNumber && api.waWid(c.phoneNumber); if (p) r.phone = p.split('@')[0]; }
  } catch (e) {}
  if (!r.phone && /@lid$/.test(id)) { try { const e = WPP.whatsapp.LidPnCache || null; const pn = e && e.getPhoneNumber && e.getPhoneNumber(id); if (pn) r.phone = api.waWid(pn).split('@')[0]; } catch (e) {} }
  return (cache[id] = r);
};

/** whatsapp_history: carrega mensagens antigas sob demanda (WPP.chat.getMessages direction 'before'), com limite e tempo. */
api.waHistory = async (args) => {
  const chatId = await api.waHistChat(args.chat);
  const limit = Math.max(1, Math.min(Number(args.limit || 30), 100));
  const types = String(args.types || '').split(',').map(x => x.trim()).filter(Boolean);
  const fm = String(args.from_me == null ? '' : args.from_me);
  const filter = { before: api.waHistBound(args.before), after: api.waHistBound(args.after), types, search: String(args.search || '').toLowerCase().trim() || null,
    fromMe: fm === 'true' ? true : (fm === 'false' ? false : null) };
  const st = { out: [], limit, filter };
  const deadline = Date.now() + Math.min(Math.max(Number(args.max_seconds || 20), 3), 60) * 1000;
  let anchor = filter.before && filter.before.id, atStart = false, rounds = 0;
  while (!st.full && !st.hitAfter && Date.now() < deadline && (st.scanned || 0) < 5000) {
    let batch;
    try { batch = await WPP.chat.getMessages(chatId, anchor ? { count: 50, direction: 'before', id: anchor } : { count: 50 }); }
    catch (e) { if (anchor && rounds === 0) throw new Error('mensagem/cursor "' + anchor + '" não encontrado nesta conversa: use o cursor devolvido pela página anterior.'); throw e; }
    rounds++;
    const before = st.scanned || 0; api.waHistScan(batch, st);
    if (!batch || !batch.length || (st.scanned || 0) === before) { atStart = true; break; }
    anchor = st.oldest.id;
    if (batch.length < 50) { let no = true; try { const c = WPP.whatsapp.ChatStore.get(chatId); no = !c || !c.msgs || !c.msgs.msgLoadState || c.msgs.msgLoadState.noEarlierMsgs !== false; } catch (e) {} if (no) { atStart = true; break; } }
  }
  const who = api.waWho({}), isGroup = /@g\.us$/.test(chatId), maxChars = Math.min(Number(args.max_chars || 500), 4000);
  const results = st.out.map(m => api.waHistMsg(m, { who, isGroup, maxChars })).reverse();
  const c = api.waHistCompact(results, 24000);
  let total = null; try { const ch = WPP.whatsapp.ChatStore.get(chatId); total = ch && ch.msgs ? ch.msgs.length : null; } catch (e) {}
  const last = st.out[st.out.length - 1], more = !atStart && !st.hitAfter;
  const cur = st.full && last ? (last.t || 0) + '|' + api.waWid(last.id) : (st.oldest ? st.oldest.t + '|' + st.oldest.id : null);
  return { chat: chatId, is_group: isGroup, count: results.length, scanned: st.scanned || 0, total_loaded_approx: total, reached_start: atStart, has_more: more,
    cursor: more ? cur : null, timed_out: !st.full && !atStart && !st.hitAfter, texts_shortened: c.shrunk || undefined, summary: results.length > 20 ? c.summary : undefined, results };
};

/** Baixa a mídia de uma mensagem (data_url vira arquivo na área de trabalho pelo app). Respeita a política e um teto de tamanho. */
api.waDownload = async (args) => {
  const id = String(args.msg_id || args.message_id || '').trim(); if (!id) throw new Error('msg_id obrigatório (id vindo de whatsapp_history)');
  let m = null; try { m = await WPP.chat.getMessageById(id); } catch (e) {}
  if (!m) throw new Error('mensagem não encontrada: ' + id + ' (carregue antes com whatsapp_history)');
  const chat = api.waWid(m.id && m.id.remote) || api.waWid(m.from); if (chat) api.waCheck(chat);
  if (WA_MEDIA.indexOf(m.type) < 0) throw new Error('mensagem sem mídia (tipo ' + m.type + ')');
  const maxMb = Math.min(Number(args.max_mb || 16), 64);
  if (m.size && m.size > maxMb * 1048576) throw new Error('mídia de ' + Math.round(m.size / 1048576) + ' MB passa do limite de ' + maxMb + ' MB (aumente max_mb até 64)');
  const blob = await WPP.chat.downloadMedia(id);
  if (!blob) throw new Error('mídia indisponível (expirada no servidor ou ainda não recebida)');
  if (blob.size > maxMb * 1048576) throw new Error('mídia maior que ' + maxMb + ' MB');
  return { results: [{ ok: true, message_id: id, chat, type: m.type, mime: blob.type || m.mimetype, size: blob.size, filename: m.filename || '', data_url: await api.blobToDataUrl(blob) }] };
};
