// A book, one page at a time, or two side by side. It turns at once: the app draws the turning over pictures of
// the pages, and does all the pointing, so a book's own parts get no touch but the one on a link.
import { makeBook } from './foliate/view.js'
import { Overlayer } from './foliate/overlayer.js'
import { failed, page, say, sayContents, saySoon, stamp } from './filet-page.js'
import { far } from './filet-far.js'
import { MOST, moving, picked, unpicked, wordAt } from './filet-pick.js'

const $ = q => document.querySelector(q), clamp = (v, a, b) => Math.max(a, Math.min(b, v)), frame = () => new Promise(requestAnimationFrame), wait = ms => new Promise(r => setTimeout(r, ms))
const FACES = { serif: 'Georgia, "Noto Serif", serif', sans: 'Roboto, "Segoe UI", sans-serif' }, HITS = 999
const no = why => Object.assign(Error(why), { filet: why })
const word = x => (typeof x === 'string' ? x : x ? Object.values(x)[0] ?? '' : '').trim()
const people = x => (Array.isArray(x) ? x : [x]).map(p => word(p?.name ?? p)).filter(Boolean).slice(0, 4).join(', ')

/** Locks a shop puts on a book. The engine would open one and show noise. Scrambled fonts alone are no lock. */
const locked = async file => {
  const head = new DataView(await file.slice(0, 82).arrayBuffer()), text = (a, n) => String.fromCharCode(...new Uint8Array(head.buffer, a, n))
  if (head.byteLength < 82) return false
  if (text(1, 7) === 'DRMION\xee') return true
  if (text(60, 8) === 'BOOKMOBI') { const at = head.getUint32(78); return new DataView(await file.slice(at, at + 16).arrayBuffer()).getUint16(12) !== 0 }
  if (text(0, 2) !== 'PK') return false
  const { configure, ZipReader, BlobReader, TextWriter } = await import('./foliate/vendor/zip.js'); configure({ useWebWorkers: false })
  const all = await new ZipReader(new BlobReader(file)).getEntries(), named = n => all.find(e => e.filename === n)
  if (all.some(e => e.encrypted)) throw no('protected')
  const list = named('META-INF/encryption.xml'); if (!list) return !!named('META-INF/sinf.xml')
  return [...(await list.getData(new TextWriter())).matchAll(/<(?:\w+:)?EncryptionMethod[^>]*Algorithm\s*=\s*["']([^"']+)/g)].some(m => !['http://www.idpf.org/2008/embedding', 'http://ns.adobe.com/pdf/enc#RC'].includes(m[1]))
}

page(async options => {
  const root = $('#book'), leaf = $('#leaf'), onward = $('#onward'), view = document.createElement('foliate-view')
  const file = await far(options.name); if (await locked(file).catch(e => { throw e.filet ? e : Object.assign(e, { filet: 'damaged' }) })) throw no('protected')
  const book = await makeBook(file).catch(e => { throw Object.assign(e, { filet: 'damaged' }) }); stamp('parsed')
  if (!book.sections?.length) throw no('damaged')
  // [upright]: its lines run down the page, which then can't be two side by side
  let upright = false, stay = null, L = {}, W = 0, H = 0, wide = false, shut = false, spot = { index: 0, fraction: 0, size: 1 }, quiet = 0, from = null
  // a comic is named by its file, and its pages by nothing
  const comic = /\.cbz$/i.test(options.name), title = comic ? '' : word(book.metadata?.title)
  // A comic's next pages are taken out and drawn before they are turned to. Each is asked of the archive once, however
  // often it is wanted meanwhile, and those left behind are let go of: a whole comic would fill the phone.
  let heading = 1; const near = new Map(), sections = book.sections
  if (comic) for (const s of sections) { const own = s.load, un = s.unload; let got = null; s.load = () => got ??= own().catch(e => { got = null; throw e }); s.unload = () => { got = null; un?.() } }
  const fetchAhead = async () => {
    if (!comic || shut) return; const at = spot.index, want = [1, 2, 3].map(n => at + n * heading).filter(i => i >= 0 && i < sections.length)
    for (const i of [...near.keys()]) if (Math.abs(i - at) > 6) { near.delete(i); sections[i].unload() }
    near.has(at) || near.set(at, null)
    for (const i of want) { if (shut || spot.index !== at) return; if (near.has(i)) continue; near.set(i, null)
      try { const src = /<img src="([^"]+)"/.exec(await (await fetch(await sections[i].load())).text())?.[1]; if (src && near.has(i)) { const m = new Image(); m.src = src; near.set(i, m); await m.decode() } } catch { near.delete(i) } }
  }
  leaf.append(view); await view.open(book)
  const r = view.renderer, fixed = view.isFixedLayout, rtl = book.dir === 'rtl', parts = book.sections.map(s => s.linear !== 'no' && s.size > 0 ? s.size : 0), sum = [0]; for (const n of parts) sum.push(sum.at(-1) + n)
  const all = sum.at(-1) || 1, share = (i, f) => fixed ? (i + .5) / book.sections.length : (sum[i] + f * (parts[i] ?? 0)) / all, PAGE = 1500, pages = fixed ? book.sections.length : Math.max(1, Math.ceil(all / PAGE))
  const chapterOf = at => comic ? '' : word(at?.tocItem?.label).replace(/\s+/g, ' ')
  const pageOf = q => clamp(Math.floor(q * (fixed ? pages : all / PAGE) + 1e-6) + 1, 1, pages)

  // ---- how it looks

  const luma = c => { const n = parseInt(c.slice(1), 16); return (n >> 16) * .3 + (n >> 8 & 255) * .59 + (n & 255) * .11 }
  const styles = () => {
    const dark = luma(L.paper) < 110, face = FACES[L.font]
    return [`p,li,blockquote,dd{text-align:${L.even ? 'justify' : 'start'};hyphens:${L.even ? 'auto' : 'manual'}}`,
      `html{background:${L.paper}!important;color:${L.ink}!important} body{background:transparent!important;color:inherit!important;font-size:${L.size}%!important}
      ${dark ? `body *{color:inherit!important;background-color:transparent!important;border-color:currentColor!important} a:any-link{color:${L.link}!important}` : ''}
      ${face ? `body,body :not(pre,code,kbd,samp,tt,math,math *,svg *){font-family:${face}!important}` : ''}
      p,li,dd,blockquote{line-height:${L.line}!important} img,svg,video{max-width:100%!important;object-fit:contain} pre{white-space:pre-wrap!important}`]
  }
  // a book that sets its own straight edge is let go of it where it wasn't wanted
  const ease = doc => { if (!L.even) for (const e of doc.querySelectorAll('p,li,blockquote,dd,div')) if (doc.defaultView.getComputedStyle(e).textAlign === 'justify') e.style.setProperty('text-align', 'start', 'important') }
  const frameUp = () => {
    W = root.clientWidth; H = root.clientHeight; const scroll = L.turning === 'scroll', edge = L.edges && !scroll; wide = W > H && !fixed && !scroll && !upright; root.classList.toggle('wide', wide); root.classList.toggle('back', rtl)
    const top = L.top ?? 0, side = L.margin + (edge ? 5 : 0)
    leaf.style.inset = fixed ? '0' : `${top}px 0 ${L.bottom ?? 0}px 0`
    for (const [k, v] of [['--paper', L.paper], ['--ink', L.ink]]) document.documentElement.style.setProperty(k, v)
    if (!fixed) { r.setAttribute('margin', '30px'); r.setAttribute('gap', `${(side / (wide ? W / 2 : W) * (wide ? .5 : 1) * 100).toFixed(3)}%`); r.setAttribute('max-inline-size', `${wide ? Math.floor(W / 2) : 720}px`); r.setAttribute('max-block-size', '4000px'); const flow = scroll ? 'scrolled' : 'paginated'; if (r.getAttribute('flow') !== flow) r.setAttribute('flow', flow) }
    // the page read first is on the right in a book read backwards
    const first = wide && rtl ? W / 2 : 0, then = wide && rtl ? 0 : W / 2
    const put = (q, x, y, w, on) => { const e = $(q); e.hidden = !on; Object.assign(e.style, { left: x + 'px', width: Math.max(0, w) + 'px', [y < 0 ? 'bottom' : 'top']: Math.abs(y) + 'px' }) }, half = W / 2, on = !fixed && !scroll
    put('#headA', first + side, top + 9, (wide ? half : W) - 2 * side, on); put('#headB', then + side, top + 9, half - 2 * side, on && wide); put('#footA', first + side, -((L.bottom ?? 0) + 8), (wide ? half : W) - 2 * side, on); put('#footB', then + side, -((L.bottom ?? 0) + 8), half - 2 * side, on && wide)
    $('#edgeA').hidden = $('#edgeB').hidden = !edge || fixed; $('#spine').hidden = scroll || fixed
  }
  const dress = () => { const q = share(spot.index, spot.fraction), now = view.lastLocation, chapter = chapterOf(now); $('#headA').textContent = wide ? title : chapter || title; $('#headB').textContent = chapter; $('#footA').textContent = pageOf(q); $('#footB').textContent = Math.round(q * 100) + '%'
    $('#edgeA').style.width = 2 + 7 * (rtl ? 1 - q : q) + 'px'; $('#edgeB').style.width = 9 - 7 * (rtl ? 1 - q : q) + 'px'; onward.hidden = !(L.turning === 'scroll' && !fixed && !r.atEnd && r.viewSize - r.end < 4) }
  // turns left in the chapter: to the next heading in the list where one file holds several, else to its end
  let list = []; const ahead = now => {
    const end = r.pages - 2 - r.page, i = list.findIndex(t => t.item === now?.tocItem), next = i < 0 ? null : list[i + 1]
    if (!next || next.index !== spot.index || typeof next.anchor !== 'function') return end
    try { const e = next.anchor(r.getContents()[0].doc), b = e?.getBoundingClientRect?.(); if (!b) return end; const p = Math.floor((rtl ? r.viewSize - 2 * r.size - b.right : b.left) / r.size + .01); return clamp(p - r.page, 0, end) } catch { return end }
  }
  let seen = [1, 0, 0]
  const larger = () => { if (!fixed) return; const [z, x, y] = seen; leaf.style.transformOrigin = '50% 50%'; leaf.style.transform = z > 1 ? `translate(${x * root.clientWidth}px,${y * root.clientHeight}px) scale(${z})` : '' }
  // Bug identified here: the engine fits a page by measuring its box as it is on the screen, zoom and all. One that came,
  // or was fitted again, while zoomed was laid out that much larger for good, and pinching out couldn't undo it. So it is
  // fitted once more, before anything is drawn, with the zoom taken off.
  const fitted = () => { if (!fixed) return; leaf.style.transform = ''; r.setAttribute('zoom', 'fit-page'); larger() }
  const tell = () => { const q = share(spot.index, spot.fraction), now = view.lastLocation; saySoon('place', { item: pageOf(q) - 1, within: clamp(spot.fraction || 0, 0, 1), whole: clamp(q, 0, 1), column: fixed || L.turning === 'scroll' ? 0 : clamp(ahead(now), 0, 20000), part: Math.min(spot.index, 10000), label: chapterOf(now).slice(0, 190), mark: (now?.cfi ?? '').slice(0, 1990), top: fixed ? spot.index === 0 : !!r.atStart, end: fixed ? spot.index >= book.sections.length - 1 : !!r.atEnd }, 60) }
  r.addEventListener('relocate', e => { fitted(); spot = { index: e.detail.index, fraction: e.detail.fraction ?? 0, size: e.detail.size ?? 1 }; if (sel) setTimeout(() => shut || showPick(), 30); if (e.detail.reason === 'page' || e.detail.reason === 'scroll') stay = null; setTimeout(() => { if (shut) return; fetchAhead(); if (quiet) return; dress(); tell() }) })

  let dressing = null, told = false; const tellBook = () => { told = true; say('book', { language: String([book.metadata?.language].flat()[0] ?? '').slice(0, 35).replace(/[^\w-]/g, ''), title: title.slice(0, 190), by: people(book.metadata?.author).slice(0, 190), fixed, backwards: rtl, single: upright }) }

  // ---- the book's own parts, as they are laid out

  view.addEventListener('load', ({ detail: { doc } }) => { ease(doc)
    const down = /^vertical/.test(doc.defaultView.getComputedStyle(doc.body ?? doc.documentElement).writingMode); if (down !== upright) { upright = down; frameUp(); if (told) tellBook() } 
    // where the page scrolls by itself the app does no pointing, and a long press is told by this alone
    doc.addEventListener('contextmenu', e => { e.preventDefault(); if (L.turning !== 'scroll') return; const f = doc.defaultView.frameElement.getBoundingClientRect(); api.hold((e.clientX + f.left) / W, (e.clientY + f.top) / H) })
    doc.addEventListener('click', e => { if (L.turning !== 'scroll' || e.target.closest?.('a[href]')) return; const f = doc.defaultView.frameElement.getBoundingClientRect(); say('tap', { x: clamp((e.clientX + f.left) / W, 0, 1), y: clamp((e.clientY + f.top) / H, 0, 1) }) })
    for (const m of doc.querySelectorAll('audio,video')) { m.autoplay = false; m.controls = true; m.preload = 'none' } })
  view.addEventListener('external-link', e => { e.preventDefault(); say('link', { address: e.detail.href_ }) })
  view.addEventListener('link', () => { from = view.lastLocation?.cfi ?? null; if (from) setTimeout(() => say('jumped', { mark: from }), 0) })
  const go = async to => { stay = null; quiet++; try { await (typeof to === 'number' ? fixed ? r.goTo({ index: clamp(Math.floor(to * pages), 0, pages - 1) }) : view.goToFraction(clamp(to, 0, 1)) : view.goTo(to)) } finally { quiet-- } dress(); tell() }

  // One thing at a time, in the order it was asked for. A turn still on its way makes the next wait, never vanish.
  let line = Promise.resolve(); const inLine = f => line = line.then(() => shut ? null : f()).catch(e => say('failed', { why: 'engine', detail: String(e?.message ?? e).slice(0, 180) }))
  // the place stays the one last read to, or ten changes in a row would creep back a page
  // [live]: a pinch still going on, which wants the next size sooner than the last word on where everything lies
  const look = async o => { const was = stay ??= view.lastLocation?.cfi; L = { ...L, ...o }; quiet++; try { frameUp(); r.setStyles?.(styles()); for (const { doc } of r.getContents?.() ?? []) if (doc) ease(doc); await frame(); await frame(); if (was && !fixed) { await view.goTo(was); if (!L.live) { await wait(60); await view.goTo(was) } } } finally { quiet-- } dress(); tell() }

  // ---- selecting. A chapter is one document however many pages it takes, so a selection may run on over them.

  let sel = null
  const parts_ = () => r.getContents?.() ?? []
  const under = (x, y) => { for (const c of parts_()) { const f = c.doc?.defaultView?.frameElement; if (!f) continue; const b = f.getBoundingClientRect(), k = f.offsetWidth ? b.width / f.offsetWidth : 1, px = (x * W - b.left) / k, py = (y * H - b.top) / k, at = c.doc.caretRangeFromPoint(px, py); if (at) return { c, px, py, node: at.startContainer, at: at.startOffset } } }
  const order = (doc, a, b) => { const q = doc.createRange(); q.setStart(...a); q.setEnd(...a); return q.comparePoint(...b) < 0 ? [b, a] : [a, b] }
  const spanOf = () => { const [a, b] = order(sel.c.doc, sel.a, sel.b), q = sel.c.doc.createRange(); q.setStart(...a); q.setEnd(...b); return q }
  const drop = tellIt => { if (!sel) return; try { sel.c.overlayer?.remove('pick') } catch { } sel = null; if (tellIt !== false) unpicked() }
  const showPick = swapped => {
    if (!sel) return; if (!parts_().some(c => c.doc === sel.c.doc)) return drop()
    const q = spanOf(), f = sel.c.doc.defaultView.frameElement, o = f.getBoundingClientRect(), k = f.offsetWidth ? o.width / f.offsetWidth : 1
    try { sel.c.overlayer?.remove('pick'); sel.c.overlayer?.add('pick', q, Overlayer.highlight, { color: '#7fa8b8' }) } catch { /* it is still selected */ }
    const all = [...q.getClientRects()].filter(e => e.width > 0 && e.height > 0).map(e => [o.left + e.left * k, o.top + e.top * k, o.left + e.right * k, o.top + e.bottom * k]), on = all.filter(e => e[2] > 2 && e[0] < W - 2 && e[3] > 2 && e[1] < H - 2)
    if (!on.length) return picked('text', null, null, [0, 0, W, H], W, H, { swapped: !!swapped })
    // the ends are asked of the first and the last letter: a line that mixes directions comes in pieces, in no order to go by
    const place = e => [o.left + e.left * k, o.top + e.top * k, o.left + e.right * k, o.top + e.bottom * k], one = (n, f, t) => { const c = sel.c.doc.createRange(); c.setStart(n, Math.max(0, f)); c.setEnd(n, Math.min(n.length, t)); const e = [...c.getClientRects()].find(e => e.width > 0 && e.height > 0); return e ? place(e) : null }
    const first = one(q.startContainer, q.startOffset, q.startOffset + 1) ?? on[0], last = one(q.endContainer, q.endOffset - 1, q.endOffset) ?? on.at(-1), here = e => e[2] > 2 && e[0] < W - 2 && e[3] > 2 && e[1] < H - 2, seenA = here(first), seenB = here(last), back = !upright && /rtl/.test(sel.c.doc.defaultView.getComputedStyle(q.startContainer.parentElement ?? sel.c.doc.body).direction)
    const a = upright ? [first[2], first[1], 0] : [back ? first[2] : first[0], first[3], first[3] - first[1]], b = upright ? [last[0], last[3], 0] : [back ? last[0] : last[2], last[3], last[3] - last[1]]
    picked('text', seenA ? a : null, seenB ? b : null, [Math.min(...on.map(e => e[0])), Math.min(...on.map(e => e[1])), Math.max(...on.map(e => e[2])), Math.max(...on.map(e => e[3]))], W, H, { swapped: !!swapped, back })
  }
  r.addEventListener('scroll', () => { if (sel && L.turning === 'scroll') moving('text') })
  /** What is selected, as it reads: a line for each paragraph, no soft hyphens, no readings over the letters. */
  const plainOf = q => {
    const doc = sel.c.doc, w = doc.createTreeWalker(q.commonAncestorContainer.nodeType === 3 ? q.commonAncestorContainer.parentNode : q.commonAncestorContainer, 5), blocks = new Map(); let s = '', was = null
    const block = e => { let b = e; while (b && b !== doc.body) { let d = blocks.get(b); if (d === undefined) blocks.set(b, d = !/^(inline|ruby|contents)/.test(doc.defaultView.getComputedStyle(b).display)); if (d) break; b = b.parentElement } return b }
    for (let n = w.currentNode; n && s.length < MOST; n = w.nextNode()) { if (!q.intersectsNode(n)) continue
      if (n.nodeType === 1) { if (n.localName === 'br') s += '\n'; continue } if (n.parentElement?.closest('rt,rp,script,style')) continue
      const t = n.data.slice(n === q.startContainer ? q.startOffset : 0, n === q.endContainer ? q.endOffset : undefined).replace(/\u00ad/g, '').replace(/[ \t\r\n]+/g, ' '); if (!t) continue
      const b = block(n.parentElement); if (was && b !== was && t.trim()) s = s.replace(/ +$/, '') + '\n'; if (t.trim()) was = b; s += /(^|\n)$/.test(s) ? t.trimStart() : t }
    return s.trim().slice(0, MOST)
  }

  // ---- finding

  const texts = new Map(); let peeked = 0
  let hits = [], hit = -1, looked = 0
  view.addEventListener('draw-annotation', e => e.detail.draw(Overlayer.highlight, { color: '#ff7800' }))
  const found = more => say('found', { count: hits.length, at: hit + 1, more: !!more })
  let marked = null; const see = async () => { stay = null; quiet++; try { if (marked) await view.deleteAnnotation({ value: marked }); marked = hits[hit]; await view.goTo(marked); await view.addAnnotation({ value: marked }) } finally { quiet-- } dress(); tell(); found() }

  L = { size: 100, font: 'own', line: 1.5, margin: 22, paper: '#ffffff', ink: '#1b1b1b', link: '#4d8296', even: true, edges: true, turning: 'curl', top: 0, bottom: 0, ...options.look }
  frameUp(); r.setStyles?.(styles()); onward.textContent = options.words.onward; onward.onclick = () => inLine(() => r.nextSection())
  // the cover, unless a place was kept and is still there to be found
  quiet++; try { if (options.mark) await view.goTo(options.mark); if (!view.lastLocation) await r.goTo({ index: Math.max(0, book.sections.findIndex(s => s.linear !== 'no')) }) } finally { quiet-- }
  await frame(); dress(); tell()
  tellBook(); say('count', { pages, all: true }); say('shown', { pages })

  ;(async () => {
    const flat = [], add = (items, depth) => { for (const t of items ?? []) { if (flat.length >= 2000) return; flat.push({ item: t, depth }); add(t.subitems, depth + 1) } }
    // a comic's list of its own picture files is no list of contents
    if (!comic) add(book.toc, 0)
    for (const t of flat) try { const to = await book.resolveHref(t.item.href); t.index = to?.index ?? -1; t.anchor = to?.anchor } catch { t.index = -1 }
    list = flat
    // where in its file a heading stands, by the words before it, for files that hold more than one
    const count = new Map(); for (const t of flat) count.set(t.index, (count.get(t.index) ?? 0) + 1)
    for (const [i, n] of count) if (i >= 0 && n > 1 && !fixed) try {
      const doc = await book.sections[i].createDocument(), at = new Map(); let sum = 0; const w = doc.createTreeWalker(doc.body ?? doc.documentElement, 5); for (let e = w.currentNode; e; e = w.nextNode()) e.nodeType === 3 ? sum += e.length : at.set(e, sum)
      for (const t of flat) if (t.index === i) { const e = t.anchor?.(doc), el = e?.startContainer ? e.startContainer.nodeType === 1 ? e.startContainer : e.startContainer.parentElement : e; t.part = sum ? (at.get(el) ?? 0) / sum : 0 }
      await wait(0); if (shut) return
    } catch { /* its headings are then all at its start */ }
    const out = flat.map(t => ({ title: word(t.item.label).replace(/\s+/g, ' ').slice(0, 160), depth: Math.min(t.depth, 12), mark: String(t.item.href ?? '').slice(0, 900), at: t.index >= 0 ? +clamp(share(t.index, t.part ?? 0), 0, 1).toFixed(5) : 0 })).filter(t => t.title)
    sayContents(out)
    tell()
  })().catch(() => {})

  let first = true, resized; new ResizeObserver(() => { fitted(); if (first) { first = false; return } clearTimeout(resized); resized = setTimeout(() => inLine(() => look({})), 80) }).observe(root)

  const api = {
    /** Turns by one and answers with [id] once the new page is on the screen. */
    turn: (d, id) => inLine(async () => { const was = `${spot.index} ${r.start} ${r.index}`; heading = d > 0 ? 1 : -1; const p = d > 0 ? view.next() : view.prev(); let done = false; p.finally(() => done = true)
      // a page that is a picture counts as turned to from the start, long before it is there: that one is waited for
      if (fixed) await p; else while (!done && `${spot.index} ${r.start} ${r.index}` === was) await frame(); await frame(); dress(); await frame(); say('turned', { id }); await p }),
    go: to => inLine(() => go(to)), share: to => inLine(() => go(+to)), look: o => { const more = !!dressing; dressing = { ...dressing, ...o }; if (!more) return inLine(() => { const q = dressing; dressing = null; return look(q) }) },
    /** A tap the app took and has no use for of its own: on a link it follows that, else it is handed back. */
    tap: (x, y) => { for (const { doc } of r.getContents()) { const f = doc?.defaultView?.frameElement; if (!f) continue; const b = f.getBoundingClientRect(), k = f.offsetWidth ? b.width / f.offsetWidth : 1, a = doc.elementFromPoint((x * W - b.left) / k, (y * H - b.top) / k)?.closest('a[href]'); if (a) { a.click(); return } } say('tap', { x, y }) },
    /** The words at a share of the way in, for the small page over the seek bar. */
    peek: async q => {
      const mine = ++peeked; if (fixed) return; const [i, f] = [Math.max(0, sum.findIndex(x => x > q * all) - 1), 0], part = parts[i] ? (q * all - sum[i]) / parts[i] : f
      let t = texts.get(i); if (t === undefined) { t = ((await book.sections[i].createDocument())?.body?.textContent ?? '').replace(/\s+/g, ' '); texts.set(i, t); if (texts.size > 6) texts.delete(texts.keys().next().value) }
      if (mine === peeked && !shut) saySoon('peek', { text: t.slice(Math.floor(clamp(part, 0, 1) * t.length)).slice(0, 230) }, 80)
    },
    find: q => { const mine = ++looked; hits = []; hit = -1; marked = null; view.clearSearch(); return (async () => { if (!q.trim()) return found()
      const here = spot.index; let mineAt = -1; for await (const x of view.search({ query: q.trim(), draw: Overlayer.highlight, drawOptions: { color: '#ffc107' }, matchCase: false, matchDiacritics: false, matchWholeWords: false })) { if (mine !== looked) return
        if (x.subitems) { for (const s of x.subitems) hits.push(s.cfi); if (mineAt < 0 && view.resolveNavigation(x.subitems[0].cfi).index >= here) { mineAt = hits.length - x.subitems.length; hit = mineAt; await inLine(see) } if (hits.length >= HITS) break } else if (x.progress) saySoon('found', { count: hits.length, at: hit + 1, more: true }) }
      if (mine !== looked) return; if (hits.length && hit < 0) { hit = 0; await inLine(see) } setTimeout(() => found(), 160) })() },
    next: () => { if (hits.length) { hit = (hit + 1) % hits.length; return inLine(see) } }, previous: () => { if (hits.length) { hit = (hit - 1 + hits.length) % hits.length; return inLine(see) } },
    /** Only for a book of fixed pages: seen [z] times as large, moved by a share of the screen. */
    zoom: (...to) => { seen = to; larger() },
    /** A finger held still at a spot: the word there. */
    hold: (x, y) => { const u = under(x, y); drop(!u); if (!u || u.node.nodeType !== 3) return unpicked(); const w = wordAt(u.node.data, u.at); if (!w) return unpicked()
      const q = u.c.doc.createRange(); q.setStart(u.node, w[0]); q.setEnd(u.node, w[1]); if (![...q.getClientRects()].some(e => u.px > e.left - 14 && u.px < e.right + 14 && u.py > e.top - 10 && u.py < e.bottom + 10)) return unpicked()
      sel = { c: u.c, a: [u.node, w[0]], b: [u.node, w[1]] }; showPick() },
    /** One end, the last or the first, taken to a spot. [done]: let go of there. */
    reach: (end, x, y, done) => { if (!sel) return; if (!sel.still) { const [a, b] = order(sel.c.doc, sel.a, sel.b); sel.still = end ? a : b; sel.end = end }
      const u = under(x, y); if (u && u.c.doc === sel.c.doc && u.node.nodeType === 3 && !(u.node === sel.still[0] && u.at === sel.still[1])) { sel.a = sel.still; sel.b = [u.node, u.at] }
      const swapped = (order(sel.c.doc, sel.a, sel.b)[0] === sel.a) !== sel.end && sel.a === sel.still; if (done) sel.still = null; showPick(!done && swapped) },
    all: () => { const c = sel?.c ?? parts_()[0]; if (!c?.doc?.body) return; const w = c.doc.createTreeWalker(c.doc.body, 4, n => n.data.trim() ? 1 : 3), a = w.nextNode(); if (!a) return; let b = a; for (let n; (n = w.nextNode());) b = n; drop(false); sel = { c, a: [a, 0], b: [b, b.length] }; showPick() },
    /** The page after or before, for an end held at the edge, and never out of the chapter. */
    onward: way => inLine(async () => { if (!sel || fixed || (way > 0 ? r.pages - 2 - r.page : r.page - 1) < 1) return; await (way > 0 ? view.next() : view.prev()); dress(); showPick() }),
    unpick: () => drop(), taken: () => sel ? plainOf(spanOf()) : '',
    close: () => { shut = true; view.close(); book.destroy?.() },
  }
  return api
})
