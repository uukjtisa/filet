// What every reader page shares: the key, the reports to the app, and the open document.
// The app calls filetStart once. The key stays in this module, where nothing a document holds can read it.
let key, header, last = new Map()

// Chromium 117 brought these; the oldest WebView the engines otherwise run on is older.
Map.groupBy ??= (items, by) => { const m = new Map(); let i = 0; for (const x of items) { const k = by(x, i++); m.has(k) ? m.get(k).push(x) : m.set(k, [x]) } return m }
Object.groupBy ??= (items, by) => { const o = Object.create(null); let i = 0; for (const x of items) (o[by(x, i++)] ??= []).push(x); return o }

/** Tells the app one thing. The answer carries nothing. */
export const say = (is, fields = {}) => fetch('../say?v=' + encodeURIComponent(JSON.stringify({ is, ...fields })), { headers: { [header]: key } }).catch(() => {})

/** [say] for something that changes with every frame: the latest is sent, a few times a second. */
export const saySoon = (is, fields, every = 150) => {
  const was = last.get(is)
  if (was) { was.fields = fields; return }
  const now = { fields: null }
  last.set(is, now); say(is, fields)
  setTimeout(() => { last.delete(is); if (now.fields) saySoon(is, now.fields, every) }, every)
}

/** The contents, in as many reports as they need: the app takes none longer than 48 KB, written as an address is. */
export const sayContents = entries => {
  let more = false, run = [], size = 0
  const send = () => { say('contents', { entries: run, ...(more ? { more } : {}) }); more = true; run = []; size = 0 }
  for (const e of entries.slice(0, 2000)) { const n = encodeURIComponent(JSON.stringify(e)).length + 3; if (run.length && size + n > 12000) send(); run.push(e); size += n }
  if (run.length || !more) send()
}

/** The open document, whole. */
export const whole = async () => { const r = await fetch('../document'); if (!r.ok) throw Error('unreadable'); return r.arrayBuffer() }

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
    delete window.filetStart; key = k; header = h
    if (!able()) return say('failed', { why: 'too_old' })
    try { window.filet = await run(options) } catch (e) { failed(e, true) }
  }
}
