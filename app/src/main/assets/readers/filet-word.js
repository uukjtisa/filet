// A Word document as its pages. The first of them come from a copy with only the first blocks in it (the app
// decides whether that is safe for this file), and the whole document takes their place when it is laid out.
import { DocxDocument, DocxScrollViewer, fontFiles } from './silurus/docx.mjs'
import { office } from './filet-fonts.js'
import { wearAll } from './filet-ink.js'
import { around, lay, letters, onPage } from './filet-marks.js'
import { at as doing, failed, page, prepare, say, sayContents, saySoon, stamp, warm, whole } from './filet-page.js'
import { HOLD, moving, picked, STRAY, unpicked } from './filet-pick.js'
import { chooser, inOrder } from './filet-runs.js'

prepare('docx_parser_bg.wasm')
warm(async () => { const { tinyWord } = await import('./filet-tiny.js'), doc = await DocxDocument.load(tinyWord(), { fonts: office(fontFiles), mode: 'main', progressiveLayout: true, sliceLayout: true }); await doc.waitUntilLayoutComplete(); doc.destroy() })
const clamp = (v, a, b) => Math.max(a, Math.min(b, v)), MOST = 5, GAP = 6, TOP = 6, FOOT = 60

page(async options => {
  const box = document.querySelector('#pages')
  if (options.paper) { wearAll(options.paper, options.ink); box.classList.toggle('dark', !!options.dark) }
  document.documentElement.style.setProperty('--ground', options.ground)
  let now = null, count = 0, gone = false, tapped = null, two = null

  // ---- keeping out of a finger's way. Whatever can wait does, until nothing has moved for a moment.
  let stirred = 0, fingers = 0, stopped = 0; const stir = e => { stirred = performance.now(); if (e?.touches) fingers = e.touches.length }, calm = ms => !two && performance.now() - stirred > ms
  const rest = ms => new Promise(done => { const look = () => gone || calm(ms) ? done() : setTimeout(look, 60); look() })
  // One laid out behind another says nothing until it is done: every report of it costs the page in front a stop.
  const viewer = async (bytes, waiting) => {
    const at = document.createElement('div'); at.className = waiting ? 'waiting' : ''; box.append(at)
    let doc, v; const one = { at }
    try {
      doc = await DocxDocument.load(bytes, { math: options.maths ? (await import('./silurus/math.mjs')).math : undefined, password: options.password || undefined, fonts: office(fontFiles), mode: options.worker && !options.maths ? 'worker' : 'main', progressiveLayout: !waiting, sliceLayout: true }); stamp('parsed')
      // the engine draws a page that says so instead of failing: Filet has a better answer than that page
      const lost = doc.partFailures.find(f => JSON.stringify(f).includes('word/document.xml')); if (lost) throw Object.assign(Error(lost.message ?? 'the text is damaged'), { filet: 'damaged' })
      v = DocxScrollViewer.fromDocument(at, doc, {
        progressiveLayout: true, sliceLayout: true, enableTextSelection: false, enableZoom: false, background: options.ground, gap: GAP, paddingTop: TOP, paddingBottom: FOOT,
        onError: e => { if (now === one) failed(e) },
        onVisiblePageChange: () => { if (now === one) { place(); rested() } },
      })
    } catch (e) { v?.destroy(); doc?.destroy(); at.remove(); throw e }
    return Object.assign(one, { v, doc, read: new Map() })
  }
  const found = m => { nth = m && count ? m.matchIndex + 1 : 0; say('found', { count, at: nth, more: !!now && !now.all }) }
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
  const to = (one, item, within) => { const t = tops(one), i = clamp(item, 0, t.length - 2); scroller(one).scrollTop = t[i] - .5 + within * (t[i + 1] - t[i]) }
  const place = () => { if (!now) return; const s = scroller(now); saySoon('place', { ...where(now), whole: share(now), top: s.scrollTop < 8, end: now.all && s.scrollTop + s.clientHeight >= s.scrollHeight - 8 }) }

  // ---- selecting. The engine draws pictures and tells what is written on them and where, down to each letter: enough
  // for a word under a finger. Its own way, letters laid out over every page, stopped the page after every scroll.

  const PAGE = 800, CJK = /[\u2e80-\u9fff\uac00-\ud7af\uf900-\ufaff\uff00-\uffef]/, pen = document.createElement('canvas').getContext('2d')
  const read = async (one, i) => {
    const runs = [], size = one.doc.pageSize(i), H = PAGE * size.heightPt / size.widthPt; let line = null
    for (const t of await one.doc.collectPageRuns(i, { width: PAGE })) {
      if (!t.text || t.w <= 0) continue; const b = t.highlightBounds ?? { x: t.x, y: t.y, width: t.w, height: t.h }, rtl = t.clusterBoxes?.length ? t.clusterBoxes[0].rtl : t.direction === 'rtl', key = JSON.stringify([t.source?.story, t.source?.storyInstance, t.source?.path, t.paragraphId])
      const at = Array(t.text.length + 1); at[0] = 0; at[t.text.length] = t.w; for (const c of t.clusterBoxes ?? []) at[c.start] = rtl ? t.w - c.x - c.width : c.x
      const o = { text: t.text, x: t.x, y: b.y + b.height * .8, dx: 1, dy: 0, wide: t.w, over: b.height * .8, under: b.height * .2, h: b.height || 1, rtl, at, font: t.font, exact: !!t.clusterBoxes?.length, key, body: !/header|footer/i.test(t.source?.story ?? ''), link: t.hyperlink }
      if (line?.key !== key) { line = Object.assign([], { key, text: '' }); runs.push(line) } line.push(o)
    }
    // told in the order they lie on the screen, which in Arabic is not the one they are read in
    for (const l of runs) { const rows = []; for (const r of l.splice(0)) { const q = rows.at(-1); if (q && Math.abs(q[0].y - r.y) < r.h * .6) q.push(r); else rows.push([r]) } for (const q of rows) { inOrder(q); l.push(...q) } for (const r of l) { r.line = l; r.from = l.text.length; l.text += r.text } }
    return { runs: runs.flat(), W: PAGE, H }
  }
  const KEEP = 14, get = (one, i) => { let p = one.read.get(i); if (!p) { p = read(one, i); one.read.set(i, p); p.then(o => { p.done = o }, () => one.read.delete(i)); if (one.read.size > KEEP) { const e = pick.ends; for (const k of one.read.keys()) if (k !== i && !(e && k >= e[0][0] && k <= e[1][0])) { one.read.delete(k); break } } } return p }
  /** Letters that stand together, or that the engine measured as one, are shared out as a font has them. */
  const into = (r, n) => { if (n <= 0) return 0; if (n >= r.text.length) return r.wide; if (r.at[n] === undefined) { let a = n, b = n; while (r.at[a] === undefined) a--; while (r.at[b] === undefined) b++; pen.font = r.font; const w = t => pen.measureText(t).width, all = w(r.text.slice(a, b)) || 1; r.at[n] = r.at[a] + (r.at[b] - r.at[a]) * w(r.text.slice(a, n)) / all } return r.at[n] }
  const slots = one => [...one?.v._slots ?? []].map(([i, t]) => [i, t, t.canvas.getBoundingClientRect()])
  /** The page at a spot of the screen and where on it, or the nearest one's edge. */
  const spot = (x, y) => { let best = null, far = 1e9; for (const [i, , b] of slots(now)) { const d = Math.max(b.top - y, y - b.bottom, 0); if (d < far && b.width) { far = d; best = { i, x: clamp((x - b.left) / b.width, 0, 1), y: clamp((y - b.top) / b.height, 0, 1) } } } return best }

  // The marks lie on the pages themselves, so they scroll and stretch with them. A page brought back gets its own again.
  const marked = () => { const e = pick.ends; for (const [i, t] of slots(now)) { const old = t.wrapper.querySelector(':scope > .marks'), on = e && i >= e[0][0] && i <= e[1][0] && now.read.get(i)?.done, key = on ? JSON.stringify([i, e]) : ''; if (old?.dataset.key === key) continue; old?.remove(); if (!on) continue
    const m = document.createElement('div'); m.className = 'marks'; m.dataset.key = key; for (const q of pick.lines(i, ...e)) { const b = document.createElement('i'); Object.assign(b.style, { left: q[0] * 100 + '%', top: q[1] * 100 + '%', width: (q[2] - q[0]) * 100 + '%', height: (q[3] - q[1]) * 100 + '%' }); m.append(b) } t.wrapper.append(m) } }

  // ---- highlights. Each page's own words are looked through for them once they are read, and what is found stays with the page.

  let marks = [], drawn_ = 0
  /** A page's text without its head and foot, its letters, and which run each came from. */
  const body = o => o.body ??= (() => { const at = []; let s = ''; o.runs.forEach((r, n) => { if (!r.body) return; const p = at.at(-1); if (p && o.runs[p[0]].key !== r.key) s += '\n'; at.push([n, s.length]); s += r.text }); return { s, at, l: letters(s) } })()
  const inRun = (b, k, last) => { let a = 0, z = b.at.length - 1; while (a < z) { const m = a + z + 1 >> 1; (last ? b.at[m][1] < k : b.at[m][1] <= k) ? a = m : z = m - 1 } return [b.at[a][0], k - b.at[a][1]] }
  const inText = (b, [run, n]) => { const q = b.at.find(e => e[0] >= run); return q ? q[0] === run ? q[1] + n : q[1] : b.s.length }
  /** The highlights on page [i], each with its lines there. */
  const lying = i => { const o = now?.read.get(i)?.done; if (!o) return []; if (o.lay === marks) return o.laid; const b = body(o); o.lay = marks
    return o.laid = b.at.length ? marks.flatMap(m => { const q = onPage(b.l, m); return q ? [{ m, q, lines: pick.lines(i, [i, ...inRun(b, q[0])], [i, ...inRun(b, q[1], true)]) }] : [] }) : [] }
  const inked = () => { if (!now) return; for (const [i, t] of slots(now)) { const read = now.read.get(i)?.done; if (!read) continue; const old = t.wrapper.querySelector(':scope > .inks'), key = String(drawn_); if (old?.dataset.key === key) continue; old?.remove()
    // the file's own are in the engine's picture already
    const all = lying(i).filter(e => !e.m.file); if (!all.length) continue
    lay(t.wrapper, t.canvas, all, key) } }
  /** The pages in sight read for their highlights at once: at rest they are read anyway, but a long document isn't at rest while it is laid out. */
  const seek = () => { if (marks.length) for (const [i] of slots(now)) if (!now.read.get(i)?.done) get(now, i).then(inked, () => {}) }
  const boxOf = (e, b) => [Math.min(...e.lines.map(q => q[0])) * b.width + b.left, Math.min(...e.lines.map(q => q[1])) * b.height + b.top, Math.max(...e.lines.map(q => q[2])) * b.width + b.left, Math.max(...e.lines.map(q => q[3])) * b.height + b.top]
  const tellMark = (m, [l, t, r, d]) => say('marked', { id: m.id, left: clamp(l / innerWidth, 0, 1), top: clamp(t / innerHeight, 0, 1), right: clamp(r / innerWidth, 0, 1), bottom: clamp(d / innerHeight, 0, 1) })
  const markAt = (x, y) => { const p = spot(x, y); if (!p) return false; const b = slots(now).find(e => e[0] === p.i)[2], e = lying(p.i).findLast(e => e.lines.some(q => p.x >= q[0] - .005 && p.x <= q[2] + .005 && p.y >= q[1] && p.y <= q[3])); if (e) tellMark(e.m, boxOf(e, b)); return !!e }

  let swap = false; const showPick = () => { marked(); const e = pick.ends, W = innerWidth, H = innerHeight; if (!e) return unpicked()
    const at = new Map(slots(now).map(([i, , b]) => [i, b])), end = p => { const b = at.get(p[0]), f = pick.foot(p); if (!b || !f) return null; const x = b.left + f[0] * b.width, y = b.top + f[1] * b.height; return x < -1 || x > W + 1 || y < 0 || y > H ? null : [x, y, f[2] * b.height] }
    let l = W, t = H, r = 0, d = 0; for (const [i, b] of at) if (i >= e[0][0] && i <= e[1][0]) for (const q of pick.lines(i, ...e)) { const y0 = b.top + q[1] * b.height, y1 = b.top + q[3] * b.height; if (y1 < 0 || y0 > H) continue; l = Math.min(l, b.left + q[0] * b.width); r = Math.max(r, b.left + q[2] * b.width); t = Math.min(t, y0); d = Math.max(d, y1) }
    picked('text', end(e[0]), end(e[1]), d ? [l, t, r, d] : [0, 0, W, H], W, H, { swapped: swap, back: !!now.read.get(e[0][0])?.done?.runs[e[0][1]]?.rtl }) }
  const pick = chooser({
    held: i => now?.read.get(i)?.done, exact: i => get(now, i), into, goes: (r, one) => r.body || r.key === one.key,
    // a line that only wrapped goes on; a paragraph ends
    between: (p, r, turned, s) => p.key !== r.key ? '\n' : /\s$/.test(s) || !turned && Math.abs(p.y - r.y) < r.h * .6 || CJK.test(s.at(-1)) ? '' : ' ',
    show: (a, b, swapped) => { swap = !!swapped; showPick() },
  })
  /** The words of the pages in sight, once they rest: a finger that comes down finds them read. */
  let resting; const rested = () => { clearTimeout(resting); resting = setTimeout(async () => { if (gone || !now) return; if (pick.on) showPick(); for (const [i] of slots(now)) { if (gone || !calm(100)) return; await get(now, i).catch(() => {}) } if (!gone && now) inked() }, 160) }
  const linkAt = (x, y) => { const p = spot(x, y), o = p && now.read.get(p.i)?.done, n = o && pick.near(o, p.x, p.y); return n && n.d < .5 ? o.runs[n.run].link : null }
  // an end held at the top or the foot brings more of the document, for as long as it is there
  let last = null, creep = 0; const crawl = () => { creep = 0; if (!pick.on || !last || gone) return; const [end, x, y] = last, by = y < innerHeight * .07 ? -9 : y > innerHeight * .93 ? 9 : 0; if (by) { const s = scroller(now), was = s.scrollTop; s.scrollTop += by; if (s.scrollTop !== was) { const p = spot(x, y); if (p) pick.reach(end, p.x, p.y, false, p.i) } creep = requestAnimationFrame(crawl) } }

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
  let holding = 0, held = false
  box.addEventListener('touchstart', e => { clearTimeout(holding); held = false; if (!now || e.touches.length !== 1) return; const { clientX: x, clientY: y } = e.touches[0], s = scroller(now), top = s.scrollTop, left = s.scrollLeft, from = performance.now(); if (from - stopped < 90) return
    holding = setTimeout(async () => { if (gone || two || fingers !== 1 || s.scrollTop !== top || s.scrollLeft !== left) return; held = true; clearTimeout(tapped); tapped = null; const p = spot(x, y); pick.drop(false); if (!p || !await pick.hold(p.x, p.y, p.i).catch(e => (failed(e), false))) showPick() }, HOLD)
    const stray = m => { const t = m.touches[0]; if (m.type !== 'touchmove' || m.touches.length > 1 || Math.hypot(t.clientX - x, t.clientY - y) > STRAY) { clearTimeout(holding); for (const k of ['touchmove', 'touchend', 'touchcancel']) box.removeEventListener(k, stray) } }
    for (const k of ['touchmove', 'touchend', 'touchcancel']) box.addEventListener(k, stray, { passive: true }) }, { passive: true })
  // the rest of a touch that selected is no scroll, and its end no tap
  for (const t of ['touchmove', 'touchend']) box.addEventListener(t, e => { if (held && e.cancelable) e.preventDefault() }, { passive: false })
  box.addEventListener('contextmenu', e => e.preventDefault())
  // The two fingers that begin it stay the two, whatever joins them; when one of them goes, the next two begin anew.
  const begin = e => { const [a, b] = e.touches, s = scroller(now), r = s.getBoundingClientRect(); two = { ids: [a.identifier, b.identifier], d: Math.max(12, Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY)), x: (a.clientX + b.clientX) / 2 - r.left, y: (a.clientY + b.clientY) / 2 - r.top, scale: now.v.getScale(), k: 1 }; now.at.style.transformOrigin = `${two.x}px ${two.y}px` }
  // the finger left over after a pinch moves the page: the browser, told that touch was no scroll, may not take it up again
  let alone = null; for (const t of ['touchend', 'touchcancel']) box.addEventListener(t, e => { if (!e.touches.length) alone = null }, { passive: true })
  const both = e => two.ids.map(id => [...e.touches].find(t => t.identifier === id))
  box.addEventListener('touchstart', e => { if (now && !two && e.touches.length > 1) { alone = null; begin(e) } }, { passive: true })
  box.addEventListener('touchmove', e => { if (alone) { const t = [...e.touches].find(t => t.identifier === alone.id); if (!t) return; e.preventDefault(); const s = scroller(now); s.scrollLeft += alone.x - t.clientX; s.scrollTop += alone.y - t.clientY; alone = { id: alone.id, x: t.clientX, y: t.clientY }; return }
    if (!two) return; e.preventDefault(); const [a, b] = both(e); if (!a || !b) return; two.k = clamp(two.scale * Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY) / two.d, now.fit * .9, now.fit * MOST) / two.scale; now.at.style.transform = `scale(${two.k})` }, { passive: false })
  for (const t of ['touchstart', 'touchmove', 'touchend', 'touchcancel']) box.addEventListener(t, stir, { passive: true })
  const lift = e => { if (!two || both(e).every(Boolean)) return; const t = two; two = null; now.at.style.transform = ''; zoomTo(t.scale * t.k, t.x, t.y); if (e.touches.length > 1) begin(e); else if (e.touches.length) { const [q] = e.touches; alone = { id: q.identifier, x: q.clientX, y: q.clientY } } }
  box.addEventListener('touchend', lift); box.addEventListener('touchcancel', lift)
  // one click, five possible meanings
  box.addEventListener('click', e => { if (!now) return; const x = e.clientX, y = e.clientY; if (pick.on) return pick.drop(); if (tapped) { clearTimeout(tapped); tapped = null; return zoomTo(now.v.getScale() < now.fit * 1.25 ? now.fit * 2.5 : now.fit, x, y) } if (marks.length && markAt(x, y)) return; const link = linkAt(x, y); if (link) { if (link.kind === 'external') say('link', { address: link.url }); else jump(link.ref); return } tapped = setTimeout(() => { tapped = null; say('tap', { x: clamp(x / innerWidth, 0, 1), y: clamp(y / innerHeight, 0, 1) }) }, 240) })

  /** Until every page in sight has its picture, or long enough. */
  const drawn = async one => { for (let i = 0; i < 60 && !gone && ![...one.v._slots ?? []].every(([, t]) => t.renderedScale > 0); i++) await new Promise(r => setTimeout(r, 50)) }
  const watch = one => scroller(one).addEventListener('scroll', () => { stir(); stopped = stirred; place(); if (pick.on) { moving('text'); marked() } inked(); rested() }, { passive: true })
  const take = one => { now = one; one.v.fitWidth(); one.fit = one.v.getScale(); watch(one) }
  const bytes = options.first ? Uint8Array.from(atob(options.first), c => c.charCodeAt(0)).buffer : null
  if (bytes) {
    try { const one = await viewer(bytes, false); one.all = false; take(one); say('shown', { pages: Math.max(1, one.v.pageCount - 1) }) } catch { /* the whole one says what is wrong with it */ }
  }
  // The whole of it, behind the first pages where there are some. They take orders meanwhile, selecting and searching too.
  let full = null, sought = '', nth = 0; const complete = (async () => {
  // starting it stops the page for a moment too, while the engine tries the phone's fonts
  if (now) await rest(250)
  full = await viewer(await whole(), !!now)
  if (gone) return drop(full)
  if (now) {
    await full.doc.waitUntilLayoutComplete(); if (gone) return drop(full)
    doing('takeover')
    // It takes over once nobody is touching, zooming or selecting, already drawn at the same spot and size.
    full.v.fitWidth(); full.fit = full.v.getScale()
    // Fingers that hardly pause would put it off for ever: after a few tries a short pause is enough, drawn or not.
    for (let still = false, n = 0; !still && !gone; n++) {
      const pause = n < 4 ? 250 : 110; await rest(pause); const zoom = now.v.getScale() / now.fit, a = scroller(now), b = scroller(full), y = a.scrollTop, x = a.scrollLeft, put = await same(now, full).catch(() => () => {})
      if (Math.abs(full.v.getScale() / full.fit - zoom) > .01) full.v.setScale(full.fit * zoom)
      put(); if (Math.abs(b.scrollTop - y) < 4) b.scrollTop = y; b.scrollLeft = x; if (n < 4) await drawn(full)
      still = calm(pause) && !fingers && !pick.on && a.scrollTop === y && a.scrollLeft === x && Math.abs(now.v.getScale() / now.fit - zoom) < .01; if (!still) await new Promise(r => setTimeout(r, 60))
    }
    if (gone) return drop(full)
    // swap them and act natural
    const old = now; now = full; full.at.className = ''; watch(full); drop(old); rested(); setTimeout(() => doing(null), 400)
  } else take(full)
  now.all = full.v.layoutComplete
  say('shown', { pages: now.v.pageCount }); place()
  const counting = setInterval(() => { if (gone || full.v.layoutComplete) clearInterval(counting); else say('count', { pages: full.v.pageCount, all: false }) }, 700)
  const done = async () => { await full.doc.waitUntilLayoutComplete(); if (gone) return; full.all = true; say('count', { pages: full.v.pageCount, all: true }); place() }
  done().catch(e => failed(e, true))
  // what was searched for in the first pages is searched for in all of them, with the same find in front
  if (sought) { const k = nth; await api.find(sought); for (let i = 1; i < k && !gone; i++) await api.next() }
  })()
  if (now) complete.catch(e => failed(e, true)); else await complete

  let was = innerWidth; new ResizeObserver(() => { if (!now || innerWidth === was) return; was = innerWidth; const q = share(now), zoomed = now.v.getScale() / now.fit; now.v.fitWidth(); now.fit = now.v.getScale(); if (zoomed > 1.01) now.v.setScale(now.fit * zoomed); const s = scroller(now); s.scrollTop = q * (s.scrollHeight - s.clientHeight) }).observe(box)

  const api = {
    // to a page that isn't there yet, once it is
    go: async (item, within = 0) => { if (!full?.all && item > now.v.pageCount - 2) await complete.then(() => full.doc.waitUntilLayoutComplete()); if (!gone) to(now, item, within) },
    /** To a share of the way through, where the text view was. */
    share: async q => { if (now !== full) await complete; if (gone) return; const s = scroller(now); s.scrollTop = q * (s.scrollHeight - s.clientHeight) },
    /** The page each of the text view's headings is on, in their order. */
    headings: async list => {
      await complete; await full.doc.waitUntilLayoutComplete(); const text = [], out = []; let at = 0, from = 0
      const read = async i => text[i] ??= plain((await words(full, i)).map(r => r.text).join('')).toLowerCase()
      for (const title of list) { const want = plain(title).toLowerCase(); let p = -1, q = 0
        for (let i = at; want && i < full.v.pageCount; i++) { if (gone) return; q = (await read(i)).indexOf(want, i === at ? from : 0); if (q >= 0) { p = i; break } }
        if (p >= 0) { at = p; from = q + want.length } out.push({ title: title.slice(0, 160), mark: p < 0 ? '' : String(p), at: p < 0 ? 0 : +(p / Math.max(1, full.v.pageCount)).toFixed(5) }) }
      sayContents(out)
    },
    find: async w => { sought = w; count = 0; if (w) count = (await now.v.findText(w)).length; else now.v.clearFind(); found(count ? await now.v.findNext() : null) },
    next: async () => found(await now.v.findNext()),
    previous: async () => found(await now.v.findPrev()),
    reach: (end, x, y, done) => { last = [end, x * innerWidth, y * innerHeight]; const p = spot(last[1], last[2]); if (p) pick.reach(end, p.x, p.y, done, p.i); if (done) { last = null; cancelAnimationFrame(creep); creep = 0 } else if (!creep) creep = requestAnimationFrame(crawl) },
    all: () => { const p = spot(innerWidth / 2, innerHeight / 2); if (p) return pick.all(p.i) }, unpick: () => pick.drop(), taken: pick.taken,
    /** The highlights there are, in place of the ones before. */
    marks: list => { marks = list; drawn_++; inked(); seek() },
    /** What is selected, as a highlight is kept, with the ones it lies on. */
    marking: () => { const e = pick.ends; if (!e) return null; const [a, b] = e, x = now.read.get(a[0])?.done, y = now.read.get(b[0])?.done; if (!x || !y) return null
      const p = body(x), q = body(y), from = inText(p, a.slice(1)), to = inText(q, b.slice(1)), over = []
      for (let i = a[0]; i <= b[0]; i++) for (const k of lying(i)) if (!(i === b[0] && k.q[0] >= to || i === a[0] && k.q[1] <= from) && !over.includes(k.m.id)) over.push(k.m.id)
      return { words: pick.taken(), before: around(p.l, from, from)[0], after: around(q.l, to, to)[1], item: a[0], share: share(now), over } },
    /** To a highlight, looked for from the page it was made on outwards. */
    see: async id => { const m = marks.find(m => m.id === id); if (!m) return; await complete; const n = now.v.pageCount
      for (let d = 0; d < n && !gone; d++) for (const i of d ? [m.item + d, m.item - d] : [clamp(m.item, 0, n - 1)]) { if (i < 0 || i >= n) continue; const o = await get(now, i).catch(() => null), e = o && lying(i).find(e => e.m === m); if (!e) continue
        const t = tops(now), s = scroller(now); s.scrollTop = t[i] + e.lines[0][1] * (t[i + 1] - t[i] - GAP) - innerHeight * .3; return } },
    close: () => { gone = true; drop(now); now = null },
    ...(options.check ? { check: async (word, n = 0) => { for (const [i, , b] of slots(now)) { const o = await get(now, i); for (const r of o.runs) for (let k = r.text.indexOf(word); k >= 0; k = r.text.indexOf(word, k + 1)) { const q = pick.box(o, r, k, k + word.length), y = b.top + (q[1] + q[3]) / 2 * b.height, x = b.left + (q[0] + q[2]) / 2 * b.width; if (y > 60 && y < innerHeight - 20 && x > 0 && x < innerWidth && n-- <= 0) return [x, y, r.text] } } return null } } : {}),
  }
  return api
})
