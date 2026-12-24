// The words of a PDF and where they stand, for a page that Android has drawn. Nothing is drawn here: this page is
// never seen, and is only started once somebody holds a word or searches. Places are shares of a page as it is
// shown, turned and cropped, so they fit the picture of it at any size.
import { getDocument, GlobalWorkerOptions, OPS, PDFDataRangeTransport, Util } from './pdfjs/legacy/build/pdf.min.mjs'
import { chooser, inOrder } from './filet-runs.js'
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
  const give = e => { if (gone) return; gone = true; pages.clear(); pick.drop(false); try { task.destroy() } catch { } say('failed', { why: e?.name === 'PasswordException' ? 'password' : 'engine', detail: String(e?.message ?? e).slice(0, 180), whole: true }) }

  // ---- a page's words

  // Some makers write Arabic as the shapes its letters take, and Chinese as the parts characters are listed under.
  // They look the same, and nothing else can search or spell them.
  const plain = s => /[\0-\x08\u2e80-\u2fdf\ufb50-\ufdff\ufe10-\ufe4f\ufe70-\ufefc]/.test(s) ? s.replace(/[\0-\x08]/g, '').replace(/[\u2e80-\u2fdf\ufb50-\ufdff\ufe10-\ufe4f\ufe70-\ufefc]/g, c => c.normalize('NFKC')) : s
  const TALL = /^[\u2e80-\u9fff\uac00-\ud7af\uf900-\ufaff\uff00-\uffef]{1,2}$/
  /** The runs in the order they are read, each knowing its [line], from the order they were painted in. */
  const lined = runs => {
    const all = []; let l = null
    runs.forEach((r, n) => { const p = runs[n - 1], along = p ? (r.x - p.x) * p.dx + (r.y - p.y) * p.dy : 0, off = p ? Math.abs((r.x - p.x) * p.dy - (r.y - p.y) * p.dx) : 0
      // letters painted one under the other are a line that runs down
      const under = p && TALL.test(p.text) && TALL.test(r.text) && Math.abs(r.x - p.x) < p.h * .3 && r.y - p.y > p.h * .5 && r.y - p.y < p.h * 1.8
      if (under) p.end = false; else if (!p || p.end || off > p.h * .5 || Math.abs(p.dx - r.dx) > .01 || Math.abs(along) > 1e5) { l = []; all.push(l) }
      l.push(r) })
    for (const l of all) { const end = l.some(r => r.end); if (inOrder(l)) { for (const r of l) r.end = false; l.at(-1).end = end } }
    return all.flatMap(l => { l.text = l.map(r => r.text).join(''); let from = 0; for (const r of l) { r.line = l; r.from = from; from += r.text.length } return l })
  }

  const pages = new Map()
  /** Each run of letters: where it begins on its line, which way it goes, how far, and how high it stands over that line and hangs under it. */
  const read = async i => {
    const p = await doc.getPage(i + 1), v = p.getViewport({ scale: 1 }), c = await p.getTextContent(), k = Math.hypot(v.transform[0], v.transform[1]) || 1, runs = []
    for (const t of c.items) { if (t.str === undefined) continue
      const letters = plain(t.str); if (!letters) { if (t.hasEOL && runs.length) runs.at(-1).end = true; continue }
      const m = Util.transform(v.transform, t.transform), s = c.styles[t.fontName] ?? {}, down = !!s.vertical, a = Math.atan2(m[1], m[0]) + (down ? Math.PI / 2 : 0), h = Math.hypot(m[2], m[3]) || 1
      // text at an angle. who does this to a pdf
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
  const get = i => { let p = pages.get(i); if (!p) { p = within(read(i), READS); pages.set(i, p); p.then(o => { p.done = o }, e => { pages.delete(i); if (e.late) give(e) }); if (pages.size > 60) for (const k of pages.keys()) { const e = pick.ends; if (k !== i && !(e && k >= e[0][0] && k <= e[1][0])) { pages.delete(k); break } } } return p }

  /**
   * How far into a run letter [n] begins. The PDF says how wide the run is and how wide its letters are; what is left
   * over is what sets a line's edges even, and goes to its spaces. Where it doesn't say, a font alike has to do.
   */
  const into = (r, n) => { if (n <= 0) return 0; if (n >= r.text.length) return r.wide
    if (!r.at) { const t = r.text, w = []; let known = !!r.own, all = 0, gaps = 0; for (const c of t) { const q = r.own?.get(c) ?? r.own?.get(c.normalize('NFKC')); if (q === undefined && c !== ' ') known = false; for (let k = 0; k < c.length; k++) w.push(k ? 0 : (q ?? .25) * r.h); all += w.at(-c.length); if (c === ' ') gaps++ }
      if (!known) { pen.font = r.font; all = 0; for (let k = 0; k < t.length; k++) { w[k] = pen.measureText(t.slice(0, k + 1)).width - all; all += w[k] } }
      const left = r.wide - all, even = known && gaps && left > -all * .1, k = even ? 1 : r.wide / (all || 1); let x = 0; r.at = [0]; for (let q = 0; q < t.length; q++) { x += w[q] * k + (even && t[q] === ' ' ? left / gaps : 0); r.at.push(x) } }
    return r.at[n] }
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

  /**
   * Where the pictures of a page are. They are refused here, so what is left of one is the place it was put at with
   * nothing drawn there: a move, and at once the end of it. One that is all of the page is the page, a scan, and is told as none.
   */
  const pictures = async i => {
    const p = await doc.getPage(i + 1), v = p.getViewport({ scale: 1 }), l = await p.getOperatorList(), out = [], kept = []; let m = v.transform
    l.fnArray.forEach((op, n) => { const a = l.argsArray[n]
      if (op === OPS.save) kept.push(m); else if (op === OPS.transform) { m = Util.transform(m, a); let k = n + 1; while (l.fnArray[k] === OPS.dependency) k++
        if (l.fnArray[k] === OPS.restore) { const c = [[0, 0], [1, 0], [0, 1], [1, 1]].map(([x, y]) => [m[0] * x + m[2] * y + m[4], m[1] * x + m[3] * y + m[5]]), b = [Math.min(...c.map(q => q[0])) / v.width, Math.min(...c.map(q => q[1])) / v.height, Math.max(...c.map(q => q[0])) / v.width, Math.max(...c.map(q => q[1])) / v.height].map(num)
          if ((b[2] - b[0]) * (b[3] - b[1]) < .85 && b[2] > b[0] && b[3] > b[1] && out.length < 200) out.push([i, ...b]) } }
      else if (op === OPS.restore) m = kept.pop() ?? v.transform
      else if (op === OPS.paintFormXObjectBegin) { kept.push(m); if (a?.[0]) m = Util.transform(m, a[0]) } else if (op === OPS.paintFormXObjectEnd) m = kept.pop() ?? v.transform })
    p.cleanup(); return out
  }

  // ---- selecting. What is copied is as the PDF lays it out: its lines stay lines.

  const num = v => +clamp(v, 0, 1).toFixed(5)
  const spots = (what, a, b, more = {}) => {
    const rects = []; for (let i = a[0]; i <= b[0]; i++) for (const q of pick.lines(i, a, b)) if (rects.length < SPOTS) rects.push([i, ...q.map(num)])
    const [fa, fb] = [pick.foot(a), pick.foot(b)]; if (!fa || !fb) return
    saySoon('spots', { what, rects, a: [a[0], ...fa.map(num)], b: [b[0], ...fb.map(num)], back: pages.get(a[0]).done.runs[a[1]].rtl, ...more }, 40)
  }
  const pick = chooser({
    held: i => pages.get(i)?.done, exact: (i, rough) => rough ? get(i) : exact(i), into, between: (p, r, turned) => p.end || turned ? '\n' : '',
    show: (a, b, swapped) => a ? spots('pick', a, b, { swapped }) : saySoon('spots', { what: 'pick' }, 40),
  })

  // ---- finding

  let hits = [], hit = -1, looked = 0
  const found = more => say('found', { count: hits.length, at: hit + 1, more: !!more }), seeHit = () => { const h = hits[hit]; if (h) exact(h[0][0]).then(() => spots('find', ...h), () => {}); found() }
  const locate = (o, i, q) => { const starts = []; let s = ''; for (const r of o.runs) { starts.push(s.length); s += r.text + (r.end ? ' ' : '') } const low = s.toLowerCase(), out = []; if (low.length !== s.length) return out
    const at = p => { let a = 0, b = starts.length - 1; while (a < b) { const m = a + b + 1 >> 1; starts[m] <= p ? a = m : b = m - 1 } return [i, a, Math.min(p - starts[a], o.runs[a].text.length)] }
    for (let p = low.indexOf(q); p >= 0; p = low.indexOf(q, p + q.length)) { const e = at(p + q.length - 1); out.push([at(p), [e[0], e[1], e[2] + 1]]) } return out }

  try { doc = await within(task.promise, OPENS) } catch (e) { give(e); return {} }
  stamp('parsed'); say('shown', { pages: doc.numPages })

  return {
    hold: async (x, y, i) => { pick.drop(); if (gone || !(i >= 0 && i < doc.numPages)) return; let o; try { o = await exact(i) } catch { return say('spots', { what: 'none', page: i, unread: true }) }
      if (!o.words) return say('spots', { what: 'none', page: i, scan: await scanned(i) })
      return pick.hold(x, y, i) },
    pictures: async i => { if (gone || !(i >= 0 && i < doc.numPages)) return; say('pictures', { page: i, rects: await within(pictures(i), READS).catch(() => []) }) },
    reach: pick.reach, unpick: () => pick.drop(), taken: pick.taken, all: () => pick.all(0),
    /** What is selected, with its lines on the pages: the app draws those, and a PDF keeps a highlight as them. */
    marking: () => { const e = pick.ends; if (!e) return null; const [a, b] = e, rects = []; for (let i = a[0]; i <= b[0]; i++) for (const q of pick.lines(i, a, b)) if (rects.length < SPOTS) rects.push([i, ...q.map(num)]); return { words: pick.taken(), item: a[0], share: a[0] / Math.max(1, doc.numPages), spot: rects.map(r => r.join(',')).join(';'), over: [] } },
    /** From the page being read on, then round from the first. */
    find: async (words, from = 0) => { const mine = ++looked, q = words.toLowerCase().trim(); hits = []; hit = -1; saySoon('spots', { what: 'find' }, 40); if (!q || gone) return found()
      const per = [], total = doc.numPages, begin = clamp(from, 0, total - 1); let n = 0
      for (let k = 0; k < total && n < HITS; k++) { const i = (begin + k) % total; let o; try { o = await get(i) } catch { if (gone) return found(); continue } if (mine !== looked) return
        per[i] = locate(o, i, q); n += per[i].length; if (per[i].length) { const now = hits[hit]; hits = per.flat().filter(Boolean); hit = now ? hits.indexOf(now) : hits.indexOf(per[i][0]); if (!now) seeHit() } if (k % 8 === 7) saySoon('found', { count: hits.length, at: hit + 1, more: true }) }
      if (mine === looked) setTimeout(() => found(), 160) },
    next: () => { if (hits.length) { hit = (hit + 1) % hits.length; seeHit() } }, previous: () => { if (hits.length) { hit = (hit - 1 + hits.length) % hits.length; seeHit() } },
    close: () => { gone = true; pages.clear(); task.destroy(); strict?.destroy() },
    ...(options.check ? { check: async i => { const o = await exact(i); return o.runs.map(r => ({ text: r.text, box: pick.box(o, r, 0, r.text.length), words: [...r.text.matchAll(/\S+/g)].map(m => [m[0], ...pick.box(o, r, m.index, m.index + m[0].length)]) })) } } : {}),
  }
})
