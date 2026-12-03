// Executado por WaHistoryJsTest: node history_harness.js helpers.js wa-history.js fixture.json
const fs = require('fs');
globalThis.window = globalThis; globalThis.document = { querySelector: () => null, querySelectorAll: () => [] };
const src = fs.readFileSync(process.argv[2], 'utf8') + '\n' + fs.readFileSync(process.argv[3], 'utf8') + '\n;globalThis.api = api;';
(0, eval)(src);
const fx = JSON.parse(fs.readFileSync(process.argv[4], 'utf8'));
const api = globalThis.api, out = {};
const m = (q) => { const r = api.waMatchChats(fx.chats, q); return r.hit ? r.hit.id._serialized : (r.candidates.length ? 'AMB:' + r.candidates.map(c => c.id).join(',') : 'FB:' + (r.fallback || '')); };
out.match = Object.fromEntries(['11987654321', '+55 (11) 98765-4321', '551187654321', '5511987654321@c.us', '187654321098765@lid', 'joão pedro', '120363041234567890',
  'Família', 'maria', 'fulano', '5531900001111', '87654321'].map(q => [q, m(q)]));
const who = (id) => id === '187654321098765@lid' ? { name: 'Maria Silva', phone: '5511987654321' } : null;
out.norm = fx.messages.map(x => api.waHistMsg(x, { who, isGroup: true, maxChars: 30 }));
// paginação: 2 por página, do mais novo ao mais antigo, sem notificações de sistema
const page = (before) => { const st = { out: [], limit: 2, filter: { before: api.waHistBound(before) } };
  const b = st.filter.before && st.filter.before.id; // simula getMessages({direction:'before', id})
  const batch = b ? fx.messages.slice(0, fx.messages.findIndex(y => y.id._serialized === b)) : fx.messages;
  api.waHistScan(batch, st); const l = st.out[st.out.length - 1]; return { ids: st.out.map(x => x.id.id), cursor: st.full ? l.t + '|' + l.id._serialized : null }; };
const p1 = page(null), p2 = page(p1.cursor), p3 = page(p2.cursor);
out.pages = [p1, p2, p3];
const filt = (f) => { const st = { out: [], limit: 50, filter: f }; api.waHistScan(fx.messages, st); return st.out.map(x => x.id.id); };
out.filters = { media: filt({ types: ['media'] }), mine: filt({ fromMe: true }), search: filt({ search: 'chave' }), after: filt({ after: api.waHistBound('2025-11-29T07:10:00Z') }),
  beforeDate: filt({ before: api.waHistBound('1764400250') }) };
out.bounds = ['2025-12-01', '1764400100000', '1764400100|false_x@g.us_1', 'true_5511@c.us_ABC', ''].map(api.waHistBound);
const big = Array.from({ length: 60 }, (_, i) => ({ id: 'm' + i, type: 'chat', from_me: i % 2 === 0, author_name: i % 3 ? 'Ana' : 'Bia', text: 'x'.repeat(500) }));
const c = api.waHistCompact(big, 24000); out.compact = { shrunk: c.shrunk, maxLen: Math.max(...big.map(r => r.text.length)), size: JSON.stringify(big).length, summary: c.summary };
api.__policy = { blocked: ['5511987654321'] }; out.policy = { lidPhoneBlocked: !api.waAllowed('5511987654321@c.us'), other: api.waAllowed('5521912345678@c.us') };
console.log(JSON.stringify(out));
