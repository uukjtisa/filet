// What every reader page shares: the key, the reports to the app, and the open document.
// The app calls filetStart once. The key stays in this module, where nothing a document holds can read it.
let key, header, last = new Map()

// Chromium 117 brought these; the oldest WebView the engines otherwise run on is older.
Map.groupBy ??= (items, by) => { const m = new Map(); let i = 0; for (const x of items) { const k = by(x, i++); m.has(k) ? m.get(k).push(x) : m.set(k, [x]) } return m }
Object.groupBy ??= (items, by) => { const o = Object.create(null); let i = 0; for (const x of items) (o[by(x, i++)] ??= []).push(x); return o }

// How long each step of opening took, from the moment this page was asked for, told once with the first page and once
// with the last. Times and nothing else: nothing here comes out of the document.
const took = {}; let asked = 0
export const stamp = step => { took[step] ??= Math.max(0, Math.round(performance.now() - asked)) }
const steps = () => post('took', took)
const after = () => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))

/** Tells the app one thing. The answer carries nothing. */
export const say = (is, fields = {}) => {
  if (is === 'shown' && took.shown === undefined) { stamp('shown'); after().then(() => { stamp('drawn'); steps() }) }
  if (is === 'count' && fields.all && took.all === undefined) { stamp('all'); if (took.drawn !== undefined) steps() }
  return post(is, fields)
}
const post = (is, fields) => fetch('../say?v=' + encodeURIComponent(JSON.stringify({ is, ...fields })), { headers: { [header]: key } }).catch(() => {})

/** [say] for something that changes with every frame: the latest is sent, a few times a second. */
export const saySoon = (is, fields, every = 150) => {
  const was = last.get(is)
  if (was) { was.fields = fields; return }
  const now = { fields: null }
  last.set(is, now); say(is, fields)
  // don't spam the poor app
  setTimeout(() => { last.delete(is); if (now.fields) saySoon(is, now.fields, every) }, every)
}

/** The contents, in as many reports as they need: the app takes none longer than 48 KB, written as an address is. */
export const sayContents = entries => {
  let more = false, run = [], size = 0
  const send = () => { say('contents', { entries: run, ...(more ? { more } : {}) }); more = true; run = []; size = 0 }
  for (const e of entries.slice(0, 2000)) { const n = encodeURIComponent(JSON.stringify(e)).length + 3; if (run.length && size + n > 12000) send(); run.push(e); size += n }
  if (run.length || !more) send()
}

/** What the page is at, for the line about a stop. Set by whoever begins something long, and cleared after it. */
let doing = null; export const at = what => { doing = what }
/** Every stop of the page while a document is being opened, for as long as anybody reads the log. */
const stops = () => { try {
  let tried = 0; const fonts = document.fonts, add = fonts.add; fonts.add = function (f) { tried = performance.now(); return add.call(this, f) }
  new PerformanceObserver(list => { for (const e of list.getEntries()) if (e.duration > 300 && performance.now() - asked < 3e5) post('stopped', { ms: Math.round(e.duration), at: Math.max(0, Math.round(e.startTime - asked)), doing: tried >= e.startTime - 400 && tried <= e.startTime + e.duration ? 'fonts' : doing ?? (took.shown === undefined ? 'starting' : 'layout') }) }).observe({ entryTypes: ['longtask'] })
} catch { } }

let watching = false, seen = null
/** Something on the page has moved. While it goes on moving its frames are counted, and told when it rests. Nothing runs in between. */
export const moved = () => {
  if (!watching) return
  if (seen) { seen.at = performance.now(); return }
  const s = seen = { at: performance.now(), last: 0, gaps: [] }
  const go = t => {
    if (s.last) s.gaps.push(t - s.last)
    s.last = t
    if (performance.now() - s.at < 160 && s.gaps.length < 3000) return requestAnimationFrame(go)
    seen = null
    const g = s.gaps.slice(0, -8).sort((a, b) => a - b), one = Math.max(6, Math.min(17, g[Math.floor(g.length / 10)] ?? 17)), ms = g.reduce((a, b) => a + b, 0)
    if (ms > 400) post('pan', { ms: Math.round(ms), frames: g.length, missed: g.reduce((a, x) => a + Math.max(0, Math.round(x / one) - 1), 0), worst: Math.round(g.at(-1)) })
  }
  requestAnimationFrame(go)
}

/**
 * An engine's own reader, made ready while the page still loads, and held for as long as the page is there.
 * Every document an engine opens has it built anew, two seconds on a phone, unless one like it is still held.
 */
const held = []
export const prepare = file => WebAssembly.compileStreaming(fetch(`./silurus/${file}`)).then(m => held.push(m), () => {})

/**
 * What a page does with its time when it is made before anybody asked for it: [run] opens something small, so that
 * the engine is started and its fonts are there. The app calls it, and never once a document is on its way.
 */
export const warm = run => { window.filetWarm = () => { delete window.filetWarm; run().catch(() => {}) } }

/** The open document, whole. */
export const whole = async () => { const r = await fetch('../document'); if (!r.ok) throw Error('unreadable'); const b = await r.arrayBuffer(); stamp('read'); return b }

/**
 * Bytes [from, to) of it, and [size] of the whole, or null where nobody knows it and all of it came.
 *
 * The piece is named in the address and never in a Range header. Android's WebView skips to a Range by itself in
 * whatever the app answers with, so a piece that already begins there is skipped again, past its end, and every
 * such read fails. A web server on a PC does no such thing, which is how that is missed.
 */
export const cut = async (from, to) => { const r = await fetch(`../document?from=${from}&to=${to - 1}`); if (!r.ok) throw Error('unreadable'); const size = r.headers.get('X-Filet-Size'); return { size: size === null ? null : +size, body: r } }
export const part = async (from, to) => { const p = await cut(from, to); if (p.size === null) throw Error('no parts'); return p.body.arrayBuffer() }

/** Whether this WebView can run the engines, asked of it and not of its version number. */
export const able = () => typeof WebAssembly === 'object' && typeof OffscreenCanvas === 'function' && typeof ResizeObserver === 'function' && typeof structuredClone === 'function' && typeof Array.prototype.findLastIndex === 'function' && CSS.supports('aspect-ratio', '1')

const WHY = { encrypted: 'password', 'invalid-password': 'wrong_password', 'not-ooxml': 'damaged' }
/** [whole]: the document itself won't come, and not only one page or picture in it. */
export const failed = (e, whole = false) => say('failed', { why: WHY[e?.code] ?? e?.filet ?? 'engine', detail: String(e?.message ?? e).slice(0, 180), whole: whole === true })

/** [run] is the page's own start, given the app's options; what it answers is what the app may call. */
export const page = run => {
  window.filetStart = async (k, h, options) => {
    delete window.filetStart; delete window.filetWarm; key = k; header = h; asked = options.early ?? 0; stamp('ready')
    if (options.watch) { stops(); watching = true; addEventListener('scroll', moved, { capture: true, passive: true }) }
    if (!able()) return say('failed', { why: 'too_old' })
    try { window.filet = await run(options) } catch (e) { failed(e, true) }
  }
}
