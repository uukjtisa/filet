// A Word document as its pages. The first of them come from a copy with only the first blocks in it (the app
// decides whether that is safe for this file), and the whole document takes their place when it is laid out.
import { DocxDocument, DocxScrollViewer, fontFiles } from './silurus/docx.mjs'
import { office } from './filet-fonts.js'
import { at as doing, failed, page, prepare, say, sayContents, saySoon, stamp, warm, whole } from './filet-page.js'

prepare('docx_parser_bg.wasm')
warm(async () => { const { tinyWord } = await import('./filet-tiny.js'), doc = await DocxDocument.load(tinyWord(), { fonts: office(fontFiles), mode: 'main', progressiveLayout: true, sliceLayout: true }); await doc.waitUntilLayoutComplete(); doc.destroy() })
const clamp = (v, a, b) => Math.max(a, Math.min(b, v)), MOST = 5, GAP = 6, TOP = 6, FOOT = 60

page(async options => {
  const box = document.querySelector('#pages')
  document.documentElement.style.setProperty('--ground', options.ground)
  let now = null, count = 0, gone = false, tapped = null, two = null

  // ---- keeping out of a finger's way. Whatever can wait does, until nothing has moved for a moment.
  let stirred = 0, fingers = 0; const stir = e => { stirred = performance.now(); if (e?.touches) fingers = e.touches.length }, calm = ms => !two && performance.now() - stirred > ms
  const rest = ms => new Promise(done => { const look = () => gone || calm(ms) ? done() : setTimeout(look, 60); look() })
  /** The letters to select over each page are dear to lay out, and nobody selects on a page that is moving: they come once it rests, a page at a time, and none for a document still behind another. */
  const unhurried = v => {
    const now_ = v._commitRenderedRuns, wait = new Map(); let busy = false
    const go = async () => { busy = true; while (wait.size && !gone && !v._destroyed) { await rest(140); if (now && now.v !== v) { await new Promise(r => setTimeout(r, 80)); continue } const [slot, a] = wait.entries().next().value; wait.delete(slot); if (slot.renderedPage === a[0]) { doing('letters'); now_.apply(v, a) } await new Promise(r => setTimeout(r)) } busy = false }
    v._commitRenderedRuns = (...a) => { a[1].textLayer?.classList.add('words'); if (v._findActive) return now_.apply(v, a); wait.delete(a[1]); wait.set(a[1], a); if (!busy) go() }
  }

  // One laid out behind another says nothing until it is done: every report of it costs the page in front a stop.
  const viewer = async (bytes, waiting) => {
    const at = document.createElement('div'); at.className = waiting ? 'waiting' : ''; box.append(at)
    let doc, v; const one = { at }
    try {
      doc = await DocxDocument.load(bytes, { math: options.maths ? (await import('./silurus/math.mjs')).math : undefined, password: options.password || undefined, fonts: office(fontFiles), mode: options.worker && !options.maths ? 'worker' : 'main', progressiveLayout: !waiting, sliceLayout: true }); stamp('parsed')
      // the engine draws a page that says so instead of failing: Filet has a better answer than that page
      const lost = doc.partFailures.find(f => JSON.stringify(f).includes('word/document.xml')); if (lost) throw Object.assign(Error(lost.message ?? 'the text is damaged'), { filet: 'damaged' })
      v = DocxScrollViewer.fromDocument(at, doc, {
        progressiveLayout: true, sliceLayout: true, enableTextSelection: true, enableZoom: false, background: options.ground, gap: GAP, paddingTop: TOP, paddingBottom: FOOT,
        onError: e => { if (now === one) failed(e) },
        onHyperlinkClick: t => { clearTimeout(tapped); if (t.kind === 'external') say('link', { address: t.url }); else jump(t.ref) },
        onVisiblePageChange: () => { if (now === one) place() },
      })
    } catch (e) { v?.destroy(); doc?.destroy(); at.remove(); throw e }
    unhurried(v); return Object.assign(one, { v, doc })
  }
  const found = m => say('found', { count, at: m && count ? m.matchIndex + 1 : 0 })
  // A link inside the document: its bookmark's page, once the layout knows it.
  const jump = ref => { const i = now?.doc.getBookmarkPage(ref); if (i >= 0) now.v.scrollToPage(i) }
  const drop = one => { one?.v.destroy(); one?.doc.destroy(); one?.at.remove() }
  const scroller = one => one.box ??= [...one.at.querySelectorAll('*')].find(e => /auto|scroll/.test(getComputedStyle(e).overflowY)) ?? one.at
  const share = one => { const s = scroller(one), most = s.scrollHeight - s.clientHeight; return most > 0 ? clamp(s.scrollTop / most, 0, 1) : 0 }
  // where each page starts in the scroll: pages of a document may differ in size
  const tops = one => {
    const n = Math.max(1, one.v.pageCount), high = scroller(one).scrollHeight, key = n + ' ' + high; if (one.key === key) return one.tops
    const own = Array.from({ length: n }, (_, i) => { try { return one.doc.pageSize(i).heightPt } catch { return 792 } }), k = (high - TOP - FOOT - GAP * (n - 1)) / own.reduce((a, x) => a + x, 0), at = [TOP]
    for (const h of own) at.push(at.at(-1) + h * k + GAP); one.key = key; return one.tops = at
  }
  const where = one => { const t = tops(one), y = scroller(one).scrollTop + 1; let a = 0, b = t.length - 2; while (a < b) { const m = a + b + 1 >> 1; t[m] <= y ? a = m : b = m - 1 } return { item: a, within: clamp((y - t[a]) / Math.max(1, t[a + 1] - t[a]), 0, 1) } }
  const to = (one, item, within) => { const t = tops(one), i = clamp(item, 0, t.length - 2); scroller(one).scrollTop = t[i] - 1 + within * (t[i + 1] - t[i]) }
  const place = () => { if (!now) return; const s = scroller(now); saySoon('place', { ...where(now), whole: share(now), top: s.scrollTop < 8, end: now.all && s.scrollTop + s.clientHeight >= s.scrollHeight - 8 }) }

  const plain = t => t.replace(/[\s\u00a0\u00ad]+/g, ' ').trim()
  const words = async (one, i) => (await one.doc.collectPageRuns(i, { width: 800 })).map(r => ({ y: r.y, text: r.text }))
  /** Where the page at the top of [old] is in [next]: the same spot when every page down to it reads the same, else the page its words are on now. */
  let sure = 0
  const same = async (old, next) => {
    const { item: at, within: in_ } = where(old)
    if (scroller(old).scrollTop < 8) return () => {}
    let alike = true; const read = []
    for (let i = sure; i <= at && alike; i++) { read[i] = await words(old, i); alike = plain(read[i].map(r => r.text).join('')) === plain((await words(next, i)).map(r => r.text).join('')); if (alike) sure = i + 1 }
    if (alike) return () => to(next, at, in_)
    const here = read[at] ?? await words(old, at), from = here.findIndex(r => r.y >= in_ * 1100), key = plain(here.slice(Math.max(0, from)).map(r => r.text).join('')).slice(0, 60)
    for (let i = 0; key && i < Math.min(next.v.pageCount, at + 8); i++) if (plain((await words(next, i)).map(r => r.text).join('')).includes(key)) return () => next.v.scrollToPage(i)
    return () => next.v.scrollToPage(Math.min(at, next.v.pageCount - 1))
  }

  // ---- two fingers, and two taps. The page is stretched while they move, and drawn again sharp when they lift.
  const zoomTo = (to, x, y) => { const s = scroller(now), was = now.v.getScale(); to = clamp(to, now.fit, now.fit * MOST); const k = to / was, l = (s.scrollLeft + x) * k - x, t = (s.scrollTop + y) * k - y; now.v.setScale(to); s.scrollTop = t; s.scrollLeft = l; place() }
  box.addEventListener('touchstart', e => { if (!now || e.touches.length !== 2) return; const [a, b] = e.touches, s = scroller(now), r = s.getBoundingClientRect(); two = { d: Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY), x: (a.clientX + b.clientX) / 2 - r.left, y: (a.clientY + b.clientY) / 2 - r.top, scale: now.v.getScale(), k: 1 }; now.at.style.transformOrigin = `${two.x}px ${two.y}px` }, { passive: true })
  box.addEventListener('touchmove', e => { if (!two || e.touches.length < 2) return; e.preventDefault(); const [a, b] = e.touches; two.k = clamp(two.scale * Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY) / two.d, now.fit * .9, now.fit * MOST) / two.scale; now.at.style.transform = `scale(${two.k})` }, { passive: false })
  for (const t of ['touchstart', 'touchmove', 'touchend', 'touchcancel']) box.addEventListener(t, stir, { passive: true })
  const lift = e => { if (!two || e.touches.length > 1) return; const t = two; two = null; now.at.style.transform = ''; zoomTo(t.scale * t.k, t.x, t.y) }
  box.addEventListener('touchend', lift); box.addEventListener('touchcancel', lift)
  box.addEventListener('click', e => { if (!now) return; const x = e.clientX, y = e.clientY; if (tapped) { clearTimeout(tapped); tapped = null; getSelection().removeAllRanges(); return zoomTo(now.v.getScale() < now.fit * 1.25 ? now.fit * 2.5 : now.fit, x, y) } if (!getSelection().isCollapsed) return; tapped = setTimeout(() => { tapped = null; say('tap', { x: clamp(x / innerWidth, 0, 1), y: clamp(y / innerHeight, 0, 1) }) }, 240) })

  /** Until every page in sight has its picture, or long enough. */
  const drawn = async one => { for (let i = 0; i < 60 && !gone && ![...one.v._slots ?? []].every(([, t]) => t.renderedScale > 0); i++) await new Promise(r => setTimeout(r, 50)) }
  const take = one => { now = one; one.v.fitWidth(); one.fit = one.v.getScale(); scroller(one).addEventListener('scroll', () => { stir(); place() }, { passive: true }) }
  const bytes = options.first ? Uint8Array.from(atob(options.first), c => c.charCodeAt(0)).buffer : null
  if (bytes) {
    try { const one = await viewer(bytes, false); one.all = false; take(one); say('shown', { pages: Math.max(1, one.v.pageCount - 1) }) } catch { /* the whole one says what is wrong with it */ }
  }
  // starting it stops the page for a moment too, while the engine tries the phone's fonts
  if (now) await rest(250)
  const full = await viewer(await whole(), !!now)
  if (gone) { drop(full); return {} }
  if (now) {
    await full.doc.waitUntilLayoutComplete(); if (gone) { drop(full); return {} }
    doing('takeover')
    // It takes over once nobody is touching, zooming or selecting, already drawn at the same spot and size.
    full.v.fitWidth(); full.fit = full.v.getScale()
    // Fingers that hardly pause would put it off for ever: after a few tries a short pause is enough, drawn or not.
    for (let still = false, n = 0; !still && !gone; n++) {
      const pause = n < 4 ? 250 : 110; await rest(pause); const zoom = now.v.getScale() / now.fit, a = scroller(now), b = scroller(full), y = a.scrollTop, x = a.scrollLeft, put = await same(now, full).catch(() => () => {})
      if (Math.abs(full.v.getScale() / full.fit - zoom) > .01) full.v.setScale(full.fit * zoom)
      put(); if (Math.abs(b.scrollTop - y) < 4) b.scrollTop = y; b.scrollLeft = x; if (n < 4) await drawn(full)
      still = calm(pause) && !fingers && getSelection().isCollapsed && a.scrollTop === y && a.scrollLeft === x && Math.abs(now.v.getScale() / now.fit - zoom) < .01; if (!still) await new Promise(r => setTimeout(r, 60))
    }
    if (gone) { drop(full); return {} }
    const old = now; now = full; full.at.className = ''; scroller(full).addEventListener('scroll', () => { stir(); place() }, { passive: true }); drop(old); setTimeout(() => doing(null), 400)
  } else take(full)
  now.all = full.v.layoutComplete
  say('shown', { pages: now.v.pageCount }); place()
  const counting = setInterval(() => { if (gone || full.v.layoutComplete) clearInterval(counting); else say('count', { pages: full.v.pageCount, all: false }) }, 700)
  const done = async () => { await full.doc.waitUntilLayoutComplete(); if (gone) return; full.all = true; say('count', { pages: full.v.pageCount, all: true }); place() }
  done().catch(e => failed(e, true))

  let was = innerWidth; new ResizeObserver(() => { if (!now || innerWidth === was) return; was = innerWidth; const q = share(now), zoomed = now.v.getScale() / now.fit; now.v.fitWidth(); now.fit = now.v.getScale(); if (zoomed > 1.01) now.v.setScale(now.fit * zoomed); const s = scroller(now); s.scrollTop = q * (s.scrollHeight - s.clientHeight) }).observe(box)

  return {
    go: (item, within = 0) => to(now, item, within),
    /** To a share of the way through, where the text view was. */
    share: q => { const s = scroller(now); s.scrollTop = q * (s.scrollHeight - s.clientHeight) },
    /** The page each of the text view's headings is on, in their order. */
    headings: async list => {
      await full.doc.waitUntilLayoutComplete(); const text = [], out = []; let at = 0, from = 0
      const read = async i => text[i] ??= plain((await words(full, i)).map(r => r.text).join('')).toLowerCase()
      for (const title of list) { const want = plain(title).toLowerCase(); let p = -1, q = 0
        for (let i = at; want && i < full.v.pageCount; i++) { if (gone) return; q = (await read(i)).indexOf(want, i === at ? from : 0); if (q >= 0) { p = i; break } }
        if (p >= 0) { at = p; from = q + want.length } out.push({ title: title.slice(0, 160), mark: p < 0 ? '' : String(p), at: p < 0 ? 0 : +(p / Math.max(1, full.v.pageCount)).toFixed(5) }) }
      sayContents(out)
    },
    find: async w => { count = 0; if (w) count = (await now.v.findText(w)).length; else now.v.clearFind(); found(count ? await now.v.findNext() : null) },
    next: async () => found(await now.v.findNext()),
    previous: async () => found(await now.v.findPrev()),
    close: () => { gone = true; drop(now); now = null },
  }
})
