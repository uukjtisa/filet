// The words of a PDF and where they stand, for a page that Android has drawn. Nothing is drawn here: this page is
// never seen, and is only started once somebody holds a word or searches. Places are shares of a page as it is
// shown, turned and cropped, so they fit the picture of it at any size.
import { getDocument, GlobalWorkerOptions, OPS, PDFDataRangeTransport, Util } from './pdfjs/legacy/build/pdf.min.mjs'
import { MOST, wordAt } from './filet-pick.js'
import { cut, page, part, say, saySoon, stamp } from './filet-page.js'

GlobalWorkerOptions.workerSrc = './pdfjs/legacy/build/pdf.worker.min.mjs'
const RUN = 256 * 1024, HITS = 999, SPOTS = 700
/** How long opening may take, and one page's words. A file built to go on for ever is let go of, worker and all. */
const OPENS = 15000, READS = 8000

const pen = document.createElement('canvas').getContext('2d'), clamp = (v, a, b) => Math.max(a, Math.min(b, v))
const late = () => Object.assign(Error('the words took too long'), { late: true })
const within = (p, ms) => { let t; return Promise.race([p, new Promise((_, no) => { t = setTimeout(() => no(late()), ms) })]).finally(() => clearTimeout(t)) }

page(async options => {
  const start = await cut(0, RUN), first = new Uint8Array(await start.body.arrayBuffer()), again = first.slice(); stamp('read') // the engine keeps what it is given
  let source = { data: first }
  if (start.size !== null && start.size > first.length) {
    const range = new PDFDataRangeTransport(start.size, first)
    range.requestDataRange = (from, to) => { part(from, to).then(b => range.onDataRange(from, new Uint8Array(b)), () => give(Error('unreadable'))) }
    source = { range, length: start.size }
  }
  // only its words are wanted: no pictures decoded, no fonts built, no forms, and none of its scripts, which this never runs
  const how = { password: options.password || undefined, cMapUrl: './pdfjs/cmaps/', cMapPacked: true, rangeChunkSize: RUN, disableAutoFetch: true, disableStream: true, isEvalSupported: false, enableXfa: false, disableFontFace: true, useSystemFonts: false, useWorkerFetch: false, useWasm: false, isOffscreenCanvasSupported: false, isImageDecoderSupported: false, maxImageSize: 1, verbosity: 0 }, task = getDocument({ ...source, ...how })
  let doc = null, gone = false
  // said once, and nothing more is asked of it
  const give = e => { if (gone) return; gone = true; pages.clear(); sel = null; try { task.destroy() } catch { } say('failed', { why: e?.name === 'PasswordException' ? 'password' : 'engine', detail: String(e?.message ?? e).slice(0, 180), whole: true }) }

  // ---- a page's words

  // Some makers write Arabic as the shapes its letters take, and Chinese as the parts characters are listed under.
  // They look the same, and nothing else can search or spell them.
  const plain = s => /[\0-\x08\u2e80-\u2fdf\ufb50-\ufdff\ufe10-\ufe4f\ufe70-\ufefc]/.test(s) ? s.replace(/[\0-\x08]/g, '').replace(/[\u2e80-\u2fdf\ufb50-\ufdff\ufe10-\ufe4f\ufe70-\ufefc]/g, c => c.normalize('NFKC')) : s
  const RTL = /[\u0590-\u08ff\ufb1d-\ufdff\ufe70-\ufefc]/, LTR = /[A-Za-z0-9\u00c0-\u024f\u0370-\u052f\u0660-\u0669\u06f0-\u06f9]/, TALL = /^[\u2e80-\u9fff\uac00-\ud7af\uf900-\ufaff\uff00-\uffef]{1,2}$/
  /** The runs in the order they are read, each knowing its [line], from the order they were painted in. */
  const lined = runs => {
    const all = []; let l = null
    runs.forEach((r, n) => { const p = runs[n - 1], along = p ? (r.x - p.x) * p.dx + (r.y - p.y) * p.dy : 0, off = p ? Math.abs((r.x - p.x) * p.dy - (r.y - p.y) * p.dx) : 0
      // letters painted one under the other are a line that runs down
      const under = p && TALL.test(p.text) && TALL.test(r.text) && Math.abs(r.x - p.x) < p.h * .3 && r.y - p.y > p.h * .5 && r.y - p.y < p.h * 1.8
      if (under) p.end = false; else if (!p || p.end || off > p.h * .5 || Math.abs(p.dx - r.dx) > .01 || Math.abs(along) > 1e5) { l = []; all.push(l) }
      l.push(r) })
    for (const l of all) { const words = l.map(r => r.text).join(''), n = (words.match(new RegExp(RTL, 'g')) ?? []).length; if (l.length < 2 || !n || n < (words.match(/[A-Za-z\u00c0-\u024f\u0370-\u052f]/g) ?? []).length) continue
      // read from the right, but numbers and foreign words inside it from the left
      const end = l.some(r => r.end), at = r => r.x * r.dx + r.y * r.dy; l.sort((a, b) => at(b) - at(a)); for (const r of l) r.end = false
      for (let a = 0; a < l.length; a++) { if (!LTR.test(l[a].text) || RTL.test(l[a].text)) continue; let b = a; for (let k = a + 1; k < l.length && !RTL.test(l[k].text); k++) if (LTR.test(l[k].text)) b = k; l.splice(a, b - a + 1, ...l.slice(a, b + 1).reverse()); a = b }
      l.at(-1).end = end }
    return all.flatMap(l => { l.text = l.map(r => r.text).join(''); let from = 0; for (const r of l) { r.line = l; r.from = from; from += r.text.length } return l })
  }

  const pages = new Map(); let sel = null
  /** Each run of letters: where it begins on its line, which way it goes, how far, and how high it stands over that line and hangs under it. */
  const read = async i => {
    const p = await doc.getPage(i + 1), v = p.getViewport({ scale: 1 }), c = await p.getTextContent(), k = Math.hypot(v.transform[0], v.transform[1]) || 1, runs = []
    for (const t of c.items) { if (t.str === undefined) continue
      const letters = plain(t.str); if (!letters) { if (t.hasEOL && runs.length) runs.at(-1).end = true; continue }
      const m = Util.transform(v.transform, t.transform), s = c.styles[t.fontName] ?? {}, down = !!s.vertical, a = Math.atan2(m[1], m[0]) + (down ? Math.PI / 2 : 0), h = Math.hypot(m[2], m[3]) || 1
      runs.push({ text: letters, x: m[4], y: m[5], dx: Math.cos(a), dy: Math.sin(a), wide: (down ? t.height : t.width) * k, over: h * (down ? .5 : clamp(s.ascent || .8, .5, 1.1)), under: h * (down ? .5 : clamp(-(s.descent || -.2), 0, .5)), h, rtl: t.dir === 'rtl', name: t.fontName, font: `${Math.max(4, Math.min(100, h))}px ${s.fontFamily || 'sans-serif'}`, end: !!t.hasEOL })
    }
    const read_ = lined(runs); return { runs: read_, W: v.width, H: v.height, words: read_.some(r => r.text.trim()) }
  }
  /** How wide each letter of a page's fonts is, as the PDF has it. Asked for only where something is marked: it takes the page's whole drawing to know. */
  const widths = async i => {
    const p = await doc.getPage(i + 1), l = await p.getOperatorList(), fonts = new Map(); let f = null
    l.fnArray.forEach((op, n) => { const a = l.argsArray[n]; if (op === OPS.setFont) { f = fonts.get(a[0]); if (!f) fonts.set(a[0], f = new Map()) } else if (op === OPS.showText && f) for (const g of a[0]) if (g && typeof g === 'object' && g.unicode) { const u = [...g.unicode.normalize('NFKC')], w = g.width / 1000 / u.length; for (const c of u) if (!f.has(c) || u.length === 1) f.set(c, w) } })
    p.cleanup(); return fonts
  }
  const exact = async i => { const o = await get(i); if (o.fine === undefined) o.fine = within(widths(i), READS).then(f => { o.runs.forEach(r => { r.at = null; r.own = f.get(r.name) }) }, e => { if (e.late) give(e) }); await o.fine; return o }
  const get = i => { let p = pages.get(i); if (!p) { p = within(read(i), READS); pages.set(i, p); p.then(o => { p.done = o }, e => { pages.delete(i); if (e.late) give(e) }); if (pages.size > 60) for (const k of pages.keys()) { if (k !== i && !(sel && k >= Math.min(sel.a[0], sel.b[0]) && k <= Math.max(sel.a[0], sel.b[0]))) { pages.delete(k); break } } } return p }

  /**
   * How far into a run letter [n] begins. The PDF says how wide the run is and how wide its letters are; what is left
   * over is what sets a line's edges even, and goes to its spaces. Where it doesn't say, a font alike has to do.
   */
  const into = (r, n) => { if (n <= 0) return 0; if (n >= r.text.length) return r.wide
    if (!r.at) { const t = r.text, w = []; let known = !!r.own, all = 0, gaps = 0; for (const c of t) { const q = r.own?.get(c) ?? r.own?.get(c.normalize('NFKC')); if (q === undefined && c !== ' ') known = false; for (let k = 0; k < c.length; k++) w.push(k ? 0 : (q ?? .25) * r.h); all += w.at(-c.length); if (c === ' ') gaps++ }
      if (!known) { pen.font = r.font; all = 0; for (let k = 0; k < t.length; k++) { w[k] = pen.measureText(t.slice(0, k + 1)).width - all; all += w[k] } }
      const left = r.wide - all, even = known && gaps && left > -all * .1, k = even ? 1 : r.wide / (all || 1); let x = 0; r.at = [0]; for (let q = 0; q < t.length; q++) { x += w[q] * k + (even && t[q] === ' ' ? left / gaps : 0); r.at.push(x) } }
    return r.at[n] }
  const box = (o, r, f, t) => { let a = into(r, f), b = into(r, t); if (r.rtl) [a, b] = [r.wide - b, r.wide - a]; const xs = [], ys = []; for (const u of [a, b]) for (const v of [r.over, -r.under]) { xs.push(r.x + r.dx * u + r.dy * v); ys.push(r.y + r.dy * u - r.dx * v) } return [Math.min(...xs) / o.W, Math.min(...ys) / o.H, Math.max(...xs) / o.W, Math.max(...ys) / o.H] }
  /** The letter nearest a spot, and how far off its run is, in heights of a line. */
  const near = (o, x, y) => { const px = x * o.W, py = y * o.H; let best = 1e9, at = null
    o.runs.forEach((r, n) => { if (!r.text.trim()) return; const u = (px - r.x) * r.dx + (py - r.y) * r.dy, v = (px - r.x) * r.dy - (py - r.y) * r.dx, d = (Math.max(-u, u - r.wide, 0) + 3 * Math.max(-r.under - v, v - r.over, 0)) / r.h; if (d < best) { best = d; at = [n, u] } })
    if (!at) return null; const r = o.runs[at[0]], u = r.rtl ? r.wide - at[1] : at[1]; let a = 0, b = r.text.length; while (a < b) { const m = a + b >> 1; (into(r, m) + into(r, m + 1)) / 2 < u ? a = m + 1 : b = m } return { d: best, run: at[0], n: a } }

  /**
   * Whether a page has a picture on it, without decoding any. Pictures are refused here, which leaves only the place
   * they were put at; a reader told to stop at the first thing refused gets less far on such a page than this one.
   * Only a page without words is asked, in a reader of its own.
   */
  let strict = null; const scanned = i => within((async () => {
    strict ??= (() => { let q = { data: again.slice() }; if (source.range) { const range = new PDFDataRangeTransport(start.size, again.slice()); range.requestDataRange = (from, to) => { part(from, to).then(b => range.onDataRange(from, new Uint8Array(b)), () => {}) }; q = { range, length: start.size } } return getDocument({ ...q, ...how, stopAtErrors: true }) })()
    const ops = async d => { const p = await d.getPage(i + 1), l = (await p.getOperatorList()).fnArray; p.cleanup(); return l }, all = await ops(doc), less = await ops(await strict.promise).catch(() => [])
    return all.length > less.length && all.includes(OPS.transform) && !all.includes(OPS.showText)
  })(), READS).catch(() => false)

  // ---- selecting. An end is a page, a run and a letter.

  const after = (a, b) => a[0] - b[0] || a[1] - b[1] || a[2] - b[2], ends = () => after(sel.a, sel.b) <= 0 ? [sel.a, sel.b] : [sel.b, sel.a]
  const span = (i, a, b) => { const o = pages.get(i)?.done, out = []; if (!o) return out; for (let n = i === a[0] ? a[1] : 0; n <= (i === b[0] ? b[1] : o.runs.length - 1); n++) { const r = o.runs[n], f = i === a[0] && n === a[1] ? a[2] : 0, t = i === b[0] && n === b[1] ? b[2] : r.text.length; if (t > f) out.push([r, f, t]) } return out }
  /** One box for each line, rather than one for each scrap of it. */
  const lines = (i, a, b) => { const o = pages.get(i)?.done, out = []; for (const [r, f, t] of span(i, a, b)) { if (!r.text.slice(f, t).trim()) continue; const q = box(o, r, f, t), l = out.at(-1), flat = Math.abs(r.dy) < .01, high = q[3] - q[1]; if (l && flat && Math.abs(l[1] - q[1]) < high * .4 && Math.abs(l[3] - q[3]) < high * .4 && Math.max(q[0] - l[2], l[0] - q[2]) * o.W < r.h * 1.5) { l[0] = Math.min(l[0], q[0]); l[1] = Math.min(l[1], q[1]); l[2] = Math.max(l[2], q[2]); l[3] = Math.max(l[3], q[3]) } else out.push(q) } return out }
  const num = v => +clamp(v, 0, 1).toFixed(5)
  const spots = (what, a, b, more = {}) => {
    const rects = []; for (let i = a[0]; i <= b[0]; i++) for (const q of lines(i, a, b)) if (rects.length < SPOTS) rects.push([i, ...q.map(num)])
    const [oa, ob] = [pages.get(a[0])?.done, pages.get(b[0])?.done], ra = oa?.runs[a[1]], rb = ob?.runs[b[1]]; if (!ra || !rb) return
    // an end stands at the foot of its line, before the first letter and after the last
    const foot = (o, r, n) => { const u = r.rtl ? r.wide - into(r, n) : into(r, n); return [num((r.x + r.dx * u - r.dy * r.under) / o.W), num((r.y + r.dy * u + r.dx * r.under) / o.H), num((r.over + r.under) / o.H)] }
    saySoon('spots', { what, rects, a: [a[0], ...foot(oa, ra, a[2])], b: [b[0], ...foot(ob, rb, b[2])], back: ra.rtl, ...more }, 40)
  }
  const drop = tell => { if (sel && tell !== false) saySoon('spots', { what: 'pick' }, 40); sel = null }
  const showPick = swapped => { if (sel) spots('pick', ...ends(), { swapped: !!swapped }) }
  /** What is selected, as the PDF lays it out: its lines stay lines. */
  const taken = () => { if (!sel) return ''; const [a, b] = ends(); let s = ''; for (let i = a[0]; i <= b[0] && s.length < MOST; i++) { for (const [r, f, t] of span(i, a, b)) s += r.text.slice(f, t) + (r.end && t === r.text.length ? '\n' : ''); if (i < b[0] && !s.endsWith('\n')) s += '\n' } return s.replace(/[ \t]+\n/g, '\n').trim().slice(0, MOST) }

  // the finger is ahead of the reading: only where it is now matters
  let want = null, busy = false
  const reach = async (end, x, y, done, i) => { want = [end, x, y, done, i]; if (busy) return; busy = true
    try { while (want && sel && !gone) { const [end, x, y, done, i] = want; want = null; if (!sel.still) { const [a, b] = ends(); sel.still = end ? a : b; sel.end = end }
      const from = Math.min(sel.still[0], i), to = Math.max(sel.still[0], i); if (to - from < 200) { for (let k = from; k <= to; k++) await get(k); await exact(from); await exact(to) }
      const o = pages.get(i)?.done, n = o && sel && near(o, x, y); if (n && after([i, n.run, n.n], sel.still)) { sel.a = sel.still; sel.b = [i, n.run, n.n] }
      if (!sel) break; const ahead = after(sel.still, sel.a === sel.still ? sel.b : sel.a) < 0; if (done) { sel.still = null; showPick() } else showPick(ahead !== sel.end) } } catch { /* a page that can't be read is passed over */ } finally { busy = false } }

  // ---- finding

  let hits = [], hit = -1, looked = 0
  const found = more => say('found', { count: hits.length, at: hit + 1, more: !!more }), seeHit = () => { const h = hits[hit]; if (h) exact(h[0][0]).then(() => spots('find', ...h), () => {}); found() }
  const locate = (o, i, q) => { const starts = []; let s = ''; for (const r of o.runs) { starts.push(s.length); s += r.text + (r.end ? ' ' : '') } const low = s.toLowerCase(), out = []; if (low.length !== s.length) return out
    const at = p => { let a = 0, b = starts.length - 1; while (a < b) { const m = a + b + 1 >> 1; starts[m] <= p ? a = m : b = m - 1 } return [i, a, Math.min(p - starts[a], o.runs[a].text.length)] }
    for (let p = low.indexOf(q); p >= 0; p = low.indexOf(q, p + q.length)) { const e = at(p + q.length - 1); out.push([at(p), [e[0], e[1], e[2] + 1]]) } return out }

  try { doc = await within(task.promise, OPENS) } catch (e) { give(e); return {} }
  stamp('parsed'); say('shown', { pages: doc.numPages })

  return {
    hold: async (x, y, i) => { drop(); if (gone || !(i >= 0 && i < doc.numPages)) return; let o; try { o = await exact(i) } catch { return say('spots', { what: 'none', page: i, unread: true }) }
      if (!o.words) return say('spots', { what: 'none', page: i, scan: await scanned(i) })
      const n = near(o, x, y); if (!n || n.d > 1.2) return; // a word may be painted in pieces, down to its letters
      const r = o.runs[n.run], w = wordAt(r.line.text, r.from + n.n); if (!w) return; const spot = (at, last) => { const q = r.line.find(q => last ? at > q.from && at <= q.from + q.text.length : at >= q.from && at < q.from + q.text.length); return [i, o.runs.indexOf(q), at - q.from] }
      sel = { a: spot(w[0]), b: spot(w[1], true) }; showPick() },
    reach, unpick: () => drop(), taken,
    all: async () => { const i = sel ? ends()[0][0] : 0, o = await exact(i).catch(() => null); if (!o?.runs.length) return; sel = { a: [i, 0, 0], b: [i, o.runs.length - 1, o.runs.at(-1).text.length] }; showPick() },
    /** From the page being read on, then round from the first. */
    find: async (words, from = 0) => { const mine = ++looked, q = words.toLowerCase().trim(); hits = []; hit = -1; saySoon('spots', { what: 'find' }, 40); if (!q || gone) return found()
      const per = [], total = doc.numPages, begin = clamp(from, 0, total - 1); let n = 0
      for (let k = 0; k < total && n < HITS; k++) { const i = (begin + k) % total; let o; try { o = await get(i) } catch { if (gone) return found(); continue } if (mine !== looked) return
        per[i] = locate(o, i, q); n += per[i].length; if (per[i].length) { const now = hits[hit]; hits = per.flat().filter(Boolean); hit = now ? hits.indexOf(now) : hits.indexOf(per[i][0]); if (!now) seeHit() } if (k % 8 === 7) saySoon('found', { count: hits.length, at: hit + 1, more: true }) }
      if (mine === looked) setTimeout(() => found(), 160) },
    next: () => { if (hits.length) { hit = (hit + 1) % hits.length; seeHit() } }, previous: () => { if (hits.length) { hit = (hit - 1 + hits.length) % hits.length; seeHit() } },
    close: () => { gone = true; pages.clear(); task.destroy(); strict?.destroy() },
    ...(options.check ? { check: async i => { const o = await exact(i); return o.runs.map(r => ({ text: r.text, box: box(o, r, 0, r.text.length), words: [...r.text.matchAll(/\S+/g)].map(m => [m[0], ...box(o, r, m.index, m.index + m[0].length)]) })) } } : {}),
  }
})
