// A book, one page at a time, or two side by side. It turns at once: the app draws the turning over pictures of
// the pages, and does all the pointing, so a book's own parts get no touch but the one on a link.
import { makeBook } from './foliate/view.js'
import { Overlayer } from './foliate/overlayer.js'
import { failed, page, say, sayContents, saySoon, stamp } from './filet-page.js'
import { far } from './filet-far.js'
import { MOST, moving, picked, unpicked, wordAt } from './filet-pick.js'
import { around, letters } from './filet-marks.js'
import { collapse, compare } from './foliate/epubcfi.js'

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

  // ---- how pages are counted. By itself a book has none: a chapter is as long as the letters are large, so [PAGE] letters
  // are called one. As sheets, it is laid out on paper of one size and the paper is what grows, so a page is what one turn
  // shows, and the same words are on it at any size. Printed, it is the number the paper book had there, where it is told.

  const SHEET = [400, 640], linear = book.sections.map(s => s.linear !== 'no'), prints = !fixed && book.pageList?.length ? book.pageList : null
  let sheets = null, before_ = null, total = pages; const sheeted = () => !fixed && L.pages === 'fixed' && L.turning !== 'scroll', counted = () => sheeted() && sheets
  const count_ = list => { sheets = list; before_ = [0]; for (const n of list ?? []) before_.push(before_.at(-1) + n); total = list ? Math.max(1, before_.at(-1)) : pages }
  /** How far in a place is: as shares of the letters, or of the sheets once those are counted. */
  const whole = (i, f) => counted() ? (before_[i] + clamp(Math.floor((f || 0) * sheets[i] + 1e-4), 0, Math.max(0, sheets[i] - 1)) + .5) / total : share(i, f || 0)
  const pageOf = q => counted() ? clamp(Math.floor(q * total) + 1, 1, total) : clamp(Math.floor(q * pages + 1e-6) + 1, 1, pages)
  const printed = now => prints && L.pages === 'print' ? word(now?.pageItem?.label) : ''
  /** What the count goes by: anything but the size of the letters, which the sheets don't have. */
  const cast = () => [L.font, L.line, L.margin, L.even, L.edges, fit].join(' ')
  let casting = 0; const counting = async () => {
    const mine = ++casting, key = cast(); if (!sheeted()) { const had = !!sheets; count_(null); return had ? again() : undefined } const kept = options.sheets?.split('|').find(t => t.startsWith(key + ':'))?.slice(key.length + 1).split(',').map(Number)
    if (kept?.length === parts.length && kept.every(n => n >= 0)) { count_(kept); return again() } count_(null)
    // in a copy of its own, out of sight, so that the page being read isn't touched
    const twin = await makeBook(file), q = document.createElement('foliate-paginator'), at = document.createElement('div'), out = []; at.style.cssText = `position:absolute;visibility:hidden;pointer-events:none;left:0;top:0;width:${leaf.clientWidth}px;height:${leaf.clientHeight}px`; q.style.cssText = 'position:absolute;inset:0;display:block'; at.append(q); root.append(at)
    try { sized(q); q.open(twin); q.setStyles(styles()); for (let i = 0; i < parts.length; i++) { if (linear[i]) { await q.goTo({ index: i }); await wait(20) } if (shut || mine !== casting) return; out.push(linear[i] ? Math.max(1, q.pages - 2) : 0) } } finally { q.destroy?.(); at.remove(); twin.destroy?.() }
    count_(out); say('sheets', { counts: key + ':' + out.join(',') }); again()
  }
  /** Everything that names a page, said again. */
  const again = () => { say('count', { pages: total, all: true }); sayList(); dress(); tell() }

  // ---- how it looks

  const luma = c => { const n = parseInt(c.slice(1), 16); return (n >> 16) * .3 + (n >> 8 & 255) * .59 + (n & 255) * .11 }
  const styles = () => {
    const dark = luma(L.paper) < 110, face = FACES[L.font]
    return [`p,li,blockquote,dd{text-align:${L.even ? 'justify' : 'start'};hyphens:${L.even ? 'auto' : 'manual'}}`,
      `html{background:${L.paper}!important;color:${L.ink}!important} body{background:transparent!important;color:inherit!important;font-size:${sheeted() ? 100 * fit : L.size}%!important}
      ${dark ? `body *{color:inherit!important;background-color:transparent!important;border-color:currentColor!important} a:any-link{color:${L.link}!important}` : ''}
      ${face ? `body,body :not(pre,code,kbd,samp,tt,math,math *,svg *){font-family:${face}!important}` : ''}
      p,li,dd,blockquote{line-height:${L.line}!important} img,svg,video{max-width:100%!important;object-fit:contain} pre{white-space:pre-wrap!important}`]
  }
  // a book that sets its own straight edge is let go of it where it wasn't wanted
  const ease = doc => { if (!L.even) for (const e of doc.querySelectorAll('p,li,blockquote,dd,div')) if (doc.defaultView.getComputedStyle(e).textAlign === 'justify') e.style.setProperty('text-align', 'start', 'important') }
  // Never by stretching the finished page: the engine measures itself as it stands on the screen, and would cut it off.
  let fit = 1; const sized = q => { q.setAttribute('margin', Math.round(30 * fit) + 'px'); q.setAttribute('gap', `${((L.margin + (L.edges ? 5 : 0)) / SHEET[0] * 100).toFixed(3)}%`); q.setAttribute('max-inline-size', '720px'); q.setAttribute('max-block-size', '4000px') }
  const frameUp = () => {
    W = root.clientWidth; H = root.clientHeight; const scroll = L.turning === 'scroll', edge = L.edges && !scroll; wide = W > H && !fixed && !scroll && !upright && !sheeted(); root.classList.toggle('wide', wide); root.classList.toggle('back', rtl)
    const top = L.top ?? 0, side = L.margin + (edge ? 5 : 0)
    if (sheeted()) { fit = Math.floor(Math.min(W / SHEET[0], (H - 2 * top) / SHEET[1]) * 100) / 100; const [a, b] = SHEET.map(v => Math.round(v * fit)); Object.assign(leaf.style, { inset: 'auto', width: a + 'px', height: b + 'px', left: (W - a >> 1) + 'px', top: (H - b >> 1) + 'px' }); sized(r); larger() }
    else { Object.assign(leaf.style, { width: '', height: '', left: '', top: '' }); leaf.style.inset = fixed ? '0' : `${top}px 0 ${L.bottom ?? 0}px 0`; if (!fixed) leaf.style.transform = '' }
    for (const [k, v] of [['--paper', L.paper], ['--ink', L.ink]]) document.documentElement.style.setProperty(k, v)
    if (!fixed) { if (sheeted()) sized(r); else { r.setAttribute('margin', '30px'); r.setAttribute('gap', `${(side / (wide ? W / 2 : W) * (wide ? .5 : 1) * 100).toFixed(3)}%`); r.setAttribute('max-inline-size', `${wide ? Math.floor(W / 2) : 720}px`); r.setAttribute('max-block-size', '4000px') } const flow = scroll ? 'scrolled' : 'paginated'; if (r.getAttribute('flow') !== flow) r.setAttribute('flow', flow) }
    // the page read first is on the right in a book read backwards
    const first = wide && rtl ? W / 2 : 0, then = wide && rtl ? 0 : W / 2
    const put = (q, x, y, w, on) => { const e = $(q); e.hidden = !on; Object.assign(e.style, { left: x + 'px', width: Math.max(0, w) + 'px', [y < 0 ? 'bottom' : 'top']: Math.abs(y) + 'px' }) }, half = W / 2, on = !fixed && !scroll
    put('#headA', first + side, top + 9, (wide ? half : W) - 2 * side, on); put('#headB', then + side, top + 9, half - 2 * side, on && wide); put('#footA', first + side, -((L.bottom ?? 0) + 8), (wide ? half : W) - 2 * side, on); put('#footB', then + side, -((L.bottom ?? 0) + 8), half - 2 * side, on && wide)
    $('#edgeA').hidden = $('#edgeB').hidden = !edge || fixed; $('#spine').hidden = scroll || fixed
  }
  const dress = () => { const q = whole(spot.index, spot.fraction), now = view.lastLocation, chapter = chapterOf(now); $('#headA').textContent = wide ? title : chapter || title; $('#headB').textContent = chapter; $('#footA').textContent = printed(now) || pageOf(q); $('#footB').textContent = Math.round(q * 100) + '%'
    $('#edgeA').style.width = 2 + 7 * (rtl ? 1 - q : q) + 'px'; $('#edgeB').style.width = 9 - 7 * (rtl ? 1 - q : q) + 'px'; onward.hidden = !(L.turning === 'scroll' && !fixed && !r.atEnd && r.viewSize - r.end < 4) }
  // turns left in the chapter: to the next heading in the list where one file holds several, else to its end
  let list = [], ready_ = null; const ahead = now => {
    const end = r.pages - 2 - r.page, i = list.findIndex(t => t.item === now?.tocItem), next = i < 0 ? null : list[i + 1]
    if (!next || next.index !== spot.index || typeof next.anchor !== 'function') return end
    try { const e = next.anchor(r.getContents()[0].doc), b = e?.getBoundingClientRect?.(); if (!b) return end; const p = Math.floor((rtl ? r.viewSize - 2 * r.size - b.right : b.left) / r.size + .01); return clamp(p - r.page, 0, end) } catch { return end }
  }
  let seen = [1, 0, 0]
  const larger = () => { const own = sheeted(); if (!fixed && !own) return; const [z, x, y] = seen; leaf.style.transformOrigin = '50% 50%'; leaf.style.transform = z > 1 ? `translate(${x * root.clientWidth}px,${y * root.clientHeight}px) scale(${z})` : ''; root.classList.toggle('near', own && z > 1) }
  // Bug identified here: the engine fits a page by measuring its box as it is on the screen, zoom and all. One that came,
  // or was fitted again, while zoomed was laid out that much larger for good, and pinching out couldn't undo it. So it is
  // fitted once more, before anything is drawn, with the zoom taken off.
  const fitted = () => { if (!fixed) return; leaf.style.transform = ''; r.setAttribute('zoom', 'fit-page'); larger() }
  /** The bookmarks on the page in sight. A bookmark is a place in the text, so it is on whichever page has that place now. */
  let ribbons = []; const held = now => { if (!now?.cfi || fixed) return []; const a = collapse(now.cfi), b = collapse(now.cfi, true); return ribbons.filter(c => { try { const p = collapse(c); return compare(p, a) >= 0 && (compare(p, b) < 0 || compare(p, a) === 0) } catch { return false } }).slice(0, 20) }
  const tell = () => { const q = whole(spot.index, spot.fraction), now = view.lastLocation; saySoon('place', { far: clamp(share(spot.index, spot.fraction || 0), 0, 1), held: held(now), item: pageOf(q) - 1, within: clamp(spot.fraction || 0, 0, 1), whole: clamp(q, 0, 1), column: fixed || L.turning === 'scroll' ? 0 : clamp(ahead(now), 0, 20000), part: Math.min(spot.index, 10000), label: chapterOf(now).slice(0, 190), mark: (now?.cfi ?? '').slice(0, 1990), sheet: printed(now).slice(0, 20), top: fixed ? spot.index === 0 : !!r.atStart, end: fixed ? spot.index >= book.sections.length - 1 : !!r.atEnd }, 60) }
  r.addEventListener('relocate', e => { fitted(); spot = { index: e.detail.index, fraction: e.detail.fraction ?? 0, size: e.detail.size ?? 1 }; if (sel) setTimeout(() => shut || showPick(), 30); if (e.detail.reason === 'page' || e.detail.reason === 'scroll') stay = null; setTimeout(() => { if (shut) return; fetchAhead(); if (quiet) return; dress(); tell() }) })

  let dressing = null, told = false; const tellBook = () => { told = true; say('book', { language: String([book.metadata?.language].flat()[0] ?? '').slice(0, 35).replace(/[^\w-]/g, ''), title: title.slice(0, 190), by: people(book.metadata?.author).slice(0, 190), fixed, backwards: rtl, single: upright || sheeted(), printed: !!prints }) }

  // ---- the book's own parts, as they are laid out

  view.addEventListener('load', ({ detail: { doc } }) => { ease(doc)
    const down = /^vertical/.test(doc.defaultView.getComputedStyle(doc.body ?? doc.documentElement).writingMode); if (down !== upright) { upright = down; frameUp(); if (told) tellBook() } 
    // where the page scrolls by itself the app does no pointing, and a long press is told by this alone
    doc.addEventListener('contextmenu', e => { e.preventDefault(); if (L.turning !== 'scroll') return; const f = doc.defaultView.frameElement.getBoundingClientRect(); api.hold((e.clientX + f.left) / W, (e.clientY + f.top) / H) })
    doc.addEventListener('click', e => { if (L.turning !== 'scroll' || e.target.closest?.('a[href]')) return; const f = doc.defaultView.frameElement.getBoundingClientRect(), x = clamp((e.clientX + f.left) / W, 0, 1), y = clamp((e.clientY + f.top) / H, 0, 1); if (!markAt(x, y)) say('tap', { x, y }) })
    for (const m of doc.querySelectorAll('audio,video')) { m.autoplay = false; m.controls = true; m.preload = 'none' } })
  view.addEventListener('external-link', e => { e.preventDefault(); say('link', { address: e.detail.href_ }) })
  view.addEventListener('link', () => { from = view.lastLocation?.cfi ?? null; if (from) setTimeout(() => say('jumped', { mark: from }), 0) })
  const goSheet = n => { n = clamp(n, 0, total - 1); let i = 0; while (i < sheets.length - 1 && before_[i + 1] <= n) i++; return r.goTo({ index: i, anchor: (n - before_[i] + .5) / Math.max(1, sheets[i]) }) }
  const go = async to => { stay = null; quiet++; try { await (typeof to === 'number' ? fixed ? r.goTo({ index: clamp(Math.floor(to * pages), 0, pages - 1) }) : counted() ? goSheet(Math.floor(clamp(to, 0, .999999) * total)) : view.goToFraction(clamp(to, 0, 1)) : view.goTo(to)) } finally { quiet-- } dress(); tell() }

  // One thing at a time, in the order it was asked for. A turn still on its way makes the next wait, never vanish.
  let line = Promise.resolve(); const inLine = f => line = line.then(() => shut ? null : f()).catch(e => say('failed', { why: 'engine', detail: String(e?.message ?? e).slice(0, 180) }))
  // the place stays the one last read to, or ten changes in a row would creep back a page
  // [live]: a pinch still going on, which wants the next size sooner than the last word on where everything lies
  const look = async o => { if (!fixed && seen[0] > 1) { seen = [1, 0, 0]; leaf.style.transform = '' } const was = stay ??= view.lastLocation?.cfi, cut = L.pages + cast(); L = { ...L, ...o }; recolour(); quiet++; try { frameUp(); r.setStyles?.(styles()); for (const { doc } of r.getContents?.() ?? []) if (doc) ease(doc); await frame(); await frame(); if (was && !fixed) { await view.goTo(was); if (!L.live) { await wait(60); await view.goTo(was) } } } finally { quiet-- } dress(); tell(); if (cut !== L.pages + cast()) { tellBook(); sayList(); counting().catch(failed) } }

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
  // ---- highlights. A book can't be written into, so the app keeps them, each by the engine's own address for its words.

  let marks = []; const byCfi = new Map(), SVG = 'http://www.w3.org/2000/svg'
  /** The lines a range covers, by its letters alone: whole paragraphs inside it would count as boxes too. */
  const linesOf = q => { const doc = q.startContainer.ownerDocument, top = q.commonAncestorContainer, w = doc.createTreeWalker(top.nodeType === 3 ? top.parentNode : top, 4), out = []
    for (let n = w.nextNode(); n; n = w.nextNode()) { if (!q.intersectsNode(n) || !n.data.trim()) continue; const c = doc.createRange(); c.setStart(n, n === q.startContainer ? q.startOffset : 0); c.setEnd(n, n === q.endContainer ? q.endOffset : n.length)
      for (const e of c.getClientRects()) { if (e.width < 1 || e.height < 1) continue; const l = out.at(-1); if (l && !upright && Math.abs(l[1] - e.top) < e.height * .4 && Math.abs(l[3] - e.bottom) < e.height * .4 && e.left - l[2] < e.height && l[0] - e.right < e.height) { l[0] = Math.min(l[0], e.left); l[2] = Math.max(l[2], e.right); l[1] = Math.min(l[1], e.top); l[3] = Math.max(l[3], e.bottom) } else out.push([e.left, e.top, e.right, e.bottom]) } }
    return out }
  const ink = (m, q) => () => { const g = document.createElementNS(SVG, 'g'), put = (n, o, c) => { const e = document.createElementNS(SVG, n); for (const [k, v] of Object.entries(o)) e.setAttribute(k, v); e.setAttribute('fill', c); g.append(e) }, all = linesOf(q)
    g.style.mixBlendMode = luma(L.paper) < 110 ? 'screen' : 'multiply'
    for (const [a, b, c, d] of all) put('rect', m.line ? upright ? { x: c - 2, y: b, width: 2, height: d - b } : { x: a, y: d - 2, width: c - a, height: 2 } : { x: a, y: b, width: c - a, height: d - b }, m.fill)
    const z = all.at(-1); if (m.note && z) put('circle', { cx: z[2] + 1, cy: z[1], r: 2.5 }, m.dot); return g }
  view.addEventListener('draw-annotation', ({ detail: { draw, annotation, range } }) => { const m = byCfi.get(annotation.value); if (m && !annotation.hit) draw(ink(m, range)); else draw(Overlayer.highlight, { color: '#ff7800' }) })
  const sectionOf = m => { try { return view.resolveCFI(m.spot).index } catch { return -1 } }
  view.addEventListener('create-overlay', ({ detail: { index } }) => { for (const m of marks) if (sectionOf(m) === index) view.addAnnotation({ value: m.spot }).catch(() => {}) })
  const recolour = () => { for (const m of marks) if (m.inks) { const [a, b] = m.inks; m.fill = luma(L.paper) < 110 ? b : a } }
  const setMarks = async all => { const old = marks; marks = all.filter(m => m.spot); recolour(); byCfi.clear(); for (const m of marks) byCfi.set(m.spot, m); for (const m of old) if (!byCfi.has(m.spot)) await view.deleteAnnotation({ value: m.spot }).catch(() => {}); for (const m of marks) if (parts_().some(c => c.index === sectionOf(m))) await view.addAnnotation({ value: m.spot }).catch(() => {}) }
  /** Says which highlight is at a spot of the screen: true when there is one. */
  const markAt = (x, y) => { if (!marks.length) return false; for (const c of parts_()) { const f = c.doc?.defaultView?.frameElement; if (!f || !c.overlayer) continue; const b = f.getBoundingClientRect(), k = f.offsetWidth ? b.width / f.offsetWidth : 1, px = (x * W - b.left) / k, py = (y * H - b.top) / k
    for (const m of marks.toReversed?.() ?? [...marks].reverse()) { if (sectionOf(m) !== c.index) continue; let q; try { q = view.resolveCFI(m.spot).anchor(c.doc) } catch { continue } if (!q) continue; const all = linesOf(q); if (!all.some(e => px >= e[0] - 3 && px <= e[2] + 3 && py >= e[1] - 2 && py <= e[3] + 2)) continue
      const on = all.map(e => [b.left + e[0] * k, b.top + e[1] * k, b.left + e[2] * k, b.top + e[3] * k]).filter(e => e[2] > 2 && e[0] < W - 2); if (!on.length) continue
      say('marked', { id: m.id, left: clamp(Math.min(...on.map(e => e[0])) / W, 0, 1), top: clamp(Math.min(...on.map(e => e[1])) / H, 0, 1), right: clamp(Math.max(...on.map(e => e[2])) / W, 0, 1), bottom: clamp(Math.max(...on.map(e => e[3])) / H, 0, 1) }); return true } } return false }
  const found = more => say('found', { count: hits.length, at: hit + 1, more: !!more })
  let marked = null; const see = async () => { stay = null; quiet++; try { if (marked) await view.deleteAnnotation({ value: marked }); marked = hits[hit]; await view.goTo(marked); await view.addAnnotation({ value: marked, hit: true }) } finally { quiet-- } dress(); tell(); found() }

  L = { size: 100, font: 'own', line: 1.5, margin: 22, paper: '#ffffff', ink: '#1b1b1b', link: '#4d8296', even: true, edges: true, turning: 'curl', pages: 'text', top: 0, bottom: 0, ...options.look }
  frameUp(); r.setStyles?.(styles()); onward.textContent = options.words.onward; onward.onclick = () => inLine(() => r.nextSection())
  // the cover, unless a place was kept and is still there to be found
  quiet++; try { if (options.mark) await view.goTo(options.mark); if (!view.lastLocation) await r.goTo({ index: Math.max(0, book.sections.findIndex(s => s.linear !== 'no')) }) } finally { quiet-- }
  await frame(); dress(); tell()
  tellBook(); say('count', { pages, all: true }); say('shown', { pages }); counting().catch(failed)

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
    ready_ = flat; sayList()
    tell()
  })().catch(() => {})
  function sayList() { if (!ready_) return; const out = ready_.map(t => ({ title: word(t.item.label).replace(/\s+/g, ' ').slice(0, 160), depth: Math.min(t.depth, 12), mark: String(t.item.href ?? '').slice(0, 900), at: t.index >= 0 ? +clamp(whole(t.index, t.part ?? 0), 0, 1).toFixed(5) : 0 })).filter(t => t.title); sayContents(out) }

  let first = true, resized; new ResizeObserver(() => { fitted(); if (first) { first = false; return } clearTimeout(resized); resized = setTimeout(() => inLine(() => look({})), 80) }).observe(root)

  const api = {
    /** Turns by one and answers with [id] once the new page is on the screen. */
    turn: (d, id) => inLine(async () => { if (sheeted() && seen[0] > 1) { seen = [1, 0, 0]; larger() } const was = `${spot.index} ${r.start} ${r.index}`; heading = d > 0 ? 1 : -1; const p = d > 0 ? view.next() : view.prev(); let done = false; p.finally(() => done = true)
      // a page that is a picture counts as turned to from the start, long before it is there: that one is waited for
      if (fixed) await p; else while (!done && `${spot.index} ${r.start} ${r.index}` === was) await frame(); await frame(); dress(); await frame(); say('turned', { id }); await p }),
    go: to => inLine(() => go(to)), share: to => inLine(() => go(+to)), look: o => { const more = !!dressing; dressing = { ...dressing, ...o }; if (!more) return inLine(() => { const q = dressing; dressing = null; return look(q) }) },
    /** A tap the app took and has no use for of its own: on a link it follows that, else it is handed back. */
    tap: (x, y) => { for (const { doc } of r.getContents()) { const f = doc?.defaultView?.frameElement; if (!f) continue; const b = f.getBoundingClientRect(), k = f.offsetWidth ? b.width / f.offsetWidth : 1, a = doc.elementFromPoint((x * W - b.left) / k, (y * H - b.top) / k)?.closest('a[href]'); if (a) { a.click(); return } } if (!markAt(x, y)) say('tap', { x, y }) },
    /** The words at a share of the way in, for the small page over the seek bar. */
    peek: async q => {
      const mine = ++peeked; if (fixed) return; const n = counted() ? Math.floor(clamp(q, 0, .999999) * total) : 0, i = counted() ? Math.max(0, before_.findIndex(x => x > n) - 1) : Math.max(0, sum.findIndex(x => x > q * all) - 1), part = counted() ? (n - before_[i]) / Math.max(1, sheets[i]) : parts[i] ? (q * all - sum[i]) / parts[i] : 0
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
    marks: all => inLine(() => setMarks(all)),
    ribbons: list => { ribbons = list; tell() },
    marking: () => { if (!sel) return null; const q = spanOf(), doc = sel.c.doc, over = []; for (const m of marks) { if (sectionOf(m) !== sel.c.index) continue; try { const o = view.resolveCFI(m.spot).anchor(doc); if (o && q.compareBoundaryPoints(1, o) > 0 && q.compareBoundaryPoints(3, o) < 0) over.push(m.id) } catch { /* its words went */ } }
      const s = doc.body?.textContent ?? '', lead = doc.createRange(); lead.setStart(doc.body, 0); lead.setEnd(q.startContainer, q.startOffset); const at = lead.toString().length, l = letters(s)
      return { words: plainOf(q), before: around(l, at, at)[0], after: around(l, at + q.toString().length, at + q.toString().length)[1], item: pageOf(whole(spot.index, spot.fraction)) - 1, share: clamp(share(spot.index, spot.fraction || 0), 0, 1), spot: view.getCFI(sel.c.index, q).slice(0, 1990), label: chapterOf(view.lastLocation).slice(0, 190), over } },
    see: id => { const m = marks.find(m => m.id === id); if (m) return inLine(() => go(m.spot)) },
    /** To a sheet, from 0, or to the number a printed page had. */
    sheet: n => inLine(() => counted() ? go((clamp(n, 0, total - 1) + .5) / total) : go((n + .02) / pages)),
    paper: name => inLine(async () => { const t = prints?.find(p => word(p.label).toLowerCase() === String(name).trim().toLowerCase()); if (t) await go(t.href) }),
    unpick: () => drop(), taken: () => sel ? plainOf(spanOf()) : '',
    close: () => { shut = true; view.close(); book.destroy?.() },
  }
  return api
})
