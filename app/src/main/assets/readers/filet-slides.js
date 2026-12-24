// A presentation, one slide at a time: the slide centred at its largest, dragged to the next one, pinched larger.
import { fontFiles, PptxPresentation } from './silurus/pptx.mjs'
import { office } from './filet-fonts.js'
import { wearAll } from './filet-ink.js'
import { around, letters, onPage, strip as line } from './filet-marks.js'
import { failed, page, prepare, say, sayContents, saySoon, stamp, whole } from './filet-page.js'
import { HOLD, MOST as LETTERS, moving, picked, STRAY, unpicked, wordAt } from './filet-pick.js'

prepare('pptx_parser_bg.wasm')
const $ = q => document.querySelector(q), clamp = (v, a, b) => Math.max(a, Math.min(b, v))
const MOST = 5, SIDE = 8, WIDEST = 4096

page(async options => {
  const deck = $('#deck'), stage = $('#stage'), strip = $('#strip'), notes = $('#notes')
  for (const [k, v] of Object.entries(options.colours)) document.documentElement.style.setProperty('--' + k, v)
  if (options.paper) { wearAll(options.paper, options.ink); deck.classList.toggle('dark', !!options.dark); document.documentElement.style.setProperty('--page', options.paper) }
  const p = await PptxPresentation.load(await whole(), { password: options.password || undefined, fonts: office(fontFiles), progressiveLayout: true }); stamp('parsed')
  const shape = p.slideHeight / p.slideWidth, dpr = Math.min(3, devicePixelRatio)
  let i = clamp(options.slide ?? 0, 0, Math.max(0, p.slideCount - 1)), z = 1, x = 0, y = 0, now = null, open = false, turn = 0
  let words = '', hits = [], at = -1

  // the biggest the slide can be on the stage, whole
  const base = () => { const w = Math.min(stage.clientWidth - (deck.classList.contains('full') ? 0 : 2 * SIDE), stage.clientHeight / shape); return [w, w * shape] }
  const set = (el, dx = 0) => { const [w, h] = base(); el.style.width = w + 'px'; el.style.height = h + 'px'; el.style.transform = `translate(${x + dx - w * z / 2}px,${y - h * z / 2}px) scale(${z})` }
  // a zoomed slide moves only as far as its own edges
  const hold = () => { const [w, h] = base(), a = Math.max(0, (w * z - stage.clientWidth) / 2), b = Math.max(0, (h * z - stage.clientHeight) / 2); x = clamp(x, -a, a); y = clamp(y, -b, b) }
  const paint = async (el, k, scale) => { const c = document.createElement('canvas'), w = Math.min(WIDEST, base()[0] * scale); await p.renderSlide(c, k, { width: Math.round(w), dpr: Math.min(dpr, WIDEST / w), skipMediaControls: true }); c.style.width = c.style.height = ''; el.querySelector('canvas')?.remove(); el.prepend(c); el.sharp = scale }
  const slide = async k => { const el = document.createElement('div'); el.className = 'slide'; el.k = k; await paint(el, k, 1); return el }

  // the slides on either side are drawn ahead, so a drag has something to show
  const near = new Map()
  const ready = k => { if (k < 0 || k >= p.slideCount) return null; if (!near.has(k)) near.set(k, slide(k)); return near.get(k) }
  const ahead = () => { for (const k of near.keys()) if (Math.abs(k - i) > 1) near.delete(k); ready(i + 1); ready(i - 1) }

  // ---- selecting: from one letter of the slide to another, in the order its words are drawn

  let sel = null, runs = [], runsOf = -1
  const load = async k => { if (runsOf !== k) { const r = await text(k); runs = r.filter(q => q.text.trim()); runsOf = k } return runs }
  const isTurned = r => !!(r.rotation || r.textBodyRotation)
  const box = r => { const s = spot(r, 0, r.text.length); return [s[0], s[1], s[0] + s[2], s[1] + s[3]] }
  // a spot on the stage, in hundredths of the slide
  const onSlide = (px, py) => { const [w, h] = base(); return [(px - stage.clientWidth / 2 - x + w * z / 2) / (w * z) * 100, (py - stage.clientHeight / 2 - y + h * z / 2) / (h * z) * 100] }
  const onStage = (a, b) => { const [w, h] = base(); return [stage.clientWidth / 2 + x - w * z / 2 + a / 100 * w * z, stage.clientHeight / 2 + y - h * z / 2 + b / 100 * h * z] }
  const letter = (r, a) => { if (isTurned(r)) return a < (box(r)[0] + box(r)[2]) / 2 ? 0 : r.text.length; let n = 0, best = 1e9; for (let q = 0; q <= r.text.length; q++) { const s = spot(r, 0, q), d = Math.abs(s[0] + s[2] - a); if (d < best) { best = d; n = q } } return n }
  const nearest = (a, b) => { let best = 1e9, n = -1; runs.forEach((r, k) => { const [l, t, e, u] = box(r), dx = Math.max(l - a, 0, a - e), dy = Math.max(t - b, 0, b - u) * 3, d = dx + dy; if (d < best) { best = d; n = k } }); return n < 0 ? null : { d: best, at: [n, letter(runs[n], a)] } }
  const later_ = (a, b) => a[0] - b[0] || a[1] - b[1], ends = () => later_(sel.a, sel.b) <= 0 ? [sel.a, sel.b] : [sel.b, sel.a]
  const pieces = () => { const [a, b] = ends(), o = []; for (let k = a[0]; k <= b[0]; k++) { const r = runs[k], f = k === a[0] ? a[1] : 0, t = k === b[0] ? b[1] : r.text.length; if (t > f) o.push([r, f, t]) } return o }
  const drop = () => { if (!sel) return; sel = null; now?.querySelectorAll('u').forEach(e => e.remove()); unpicked() }
  const showPick = swapped => {
    now.querySelectorAll('u').forEach(e => e.remove()); const p_ = pieces(); if (!p_.length) return
    const at = p_.map(([r, f, t]) => { const s = spot(r, f, t - f), m = document.createElement('u'); m.style.cssText = `left:${s[0]}%;top:${s[1]}%;width:${s[2]}%;height:${s[3]}%`; now.append(m); return [...onStage(s[0], s[1]), ...onStage(s[0] + s[2], s[1] + s[3])] })
    const f = at[0], l = at.at(-1), W = stage.clientWidth, H = deck.clientHeight, seen_ = (a, b) => a > -4 && a < W + 4 && b > 0 && b < stage.clientHeight + 4
    picked('text', seen_(f[0], f[3]) ? [f[0], f[3], f[3] - f[1]] : null, seen_(l[2], l[3]) ? [l[2], l[3], l[3] - l[1]] : null, [Math.min(...at.map(e => e[0])), Math.min(...at.map(e => e[1])), Math.max(...at.map(e => e[2])), Math.max(...at.map(e => e[3]))], W, H, { swapped: !!swapped })
  }
  const holdAt = async (px, py) => { const k = i; await load(k); if (k !== i || !now) return; drop(); const [a, b] = onSlide(px, py), n = nearest(a, b); if (!n || n.d > 3) return; const r = runs[n.at[0]], w = isTurned(r) ? [0, r.text.length] : wordAt(r.text, n.at[1]); if (!w) return; sel = { a: [n.at[0], w[0]], b: [n.at[0], w[1]] }; showPick() }
  const reach = (end, px, py, done) => { if (!sel) return; if (!sel.still) { const [a, b] = ends(); sel.still = end ? a : b; sel.end = end } const n = nearest(...onSlide(px, py)); if (n && later_(n.at, sel.still)) { sel.a = sel.still; sel.b = n.at } const first = later_(sel.still, sel.a === sel.still ? sel.b : sel.a) < 0, swapped = first !== sel.end; if (done) sel.still = null; showPick(!done && swapped) }
  /** What is selected: a line for each of the slide's, unless one only ran out of room. */
  const taken = () => { if (!sel) return ''; let s = '', was = null; for (const [r, f, t] of pieces()) { if (was) { const same = was.shapeId === r.shapeId && was.elementIndex === r.elementIndex; s += same && Math.abs(was.inShapeY - r.inShapeY) < r.h * .6 ? '' : same && was.inShapeX === r.inShapeX && was.inShapeX + was.w > r.shapeW * .82 ? ' ' : '\n' } s += r.text.slice(f, t); was = r } return s.replace(/ {2,}/g, ' ').trim().slice(0, LETTERS) }

  // ---- highlights, found on a slide by their words

  let marks = []
  const said = async k => { const r = (await text(k)).filter(q => q.text.trim()), at = []; let s = ''; for (const q of r) { at.push(s.length); s += q.text + '\n' } return { r, at, l: letters(s) } }
  const laid = new Map(), lying = async k => { const was = laid.get(k); if (was?.marks === marks) return was.all; const o = await said(k), all = []
    for (const m of marks) { if (m.item !== k) continue; const q = onPage(o.l, m); if (!q) continue; const lines = []; o.r.forEach((r, n) => { const a = Math.max(0, q[0] - o.at[n]), b = Math.min(r.text.length, q[1] - o.at[n]); if (b > a) { const e = spot(r, a, b - a); lines.push([e[0] / 100, e[1] / 100, (e[0] + e[2]) / 100, (e[1] + e[3]) / 100]) } }); all.push({ m, q, lines }) }
    laid.set(k, { marks, all }); return all }
  const inked = async el => { const all = marks.length ? await lying(el.k) : []; el.querySelector('.inks')?.remove(); const own = all.filter(e => !e.m.file); if (!own.length) return; const d = document.createElement('div'); d.className = 'inks'; for (const { m, lines } of own) lines.forEach((q, n) => d.append(line(q, m, n === lines.length - 1))); el.append(d) }
  const markAt = (px, py) => { const [a, b] = onSlide(px, py).map(v => v / 100), e = laid.get(i)?.marks === marks && laid.get(i).all.findLast(e => e.lines.some(q => a >= q[0] - .005 && a <= q[2] + .005 && b >= q[1] - .005 && b <= q[3] + .005)); if (!e) return false
    const f = onStage(Math.min(...e.lines.map(q => q[0])) * 100, Math.min(...e.lines.map(q => q[1])) * 100), t = onStage(Math.max(...e.lines.map(q => q[2])) * 100, Math.max(...e.lines.map(q => q[3])) * 100), W = stage.clientWidth, H = deck.clientHeight
    say('marked', { id: e.m.id, left: clamp(f[0] / W, 0, 1), top: clamp(f[1] / H, 0, 1), right: clamp(t[0] / W, 0, 1), bottom: clamp(t[1] / H, 0, 1) }); return true }

  const mark = el => { inked(el).catch(failed); el.querySelectorAll('i').forEach(e => e.remove()); hits.forEach((h, n) => { if (h.slide !== el.k) return; for (const r of h.at) { const m = document.createElement('i'); m.style.cssText = `left:${r[0]}%;top:${r[1]}%;width:${r[2]}%;height:${r[3]}%`; m.className = n === at ? 'now' : ''; el.append(m) } }) }
  const pill = $('#at'); pill.onclick = () => say('ask'); const pin = () => { pill.style.top = stage.offsetHeight + 'px' }; new ResizeObserver(pin).observe(stage)
  const tell = () => { pill.hidden = !!options.bare; pill.textContent = `${i + 1} / ${p.slideCount}`; pin();  const n = options.bare ? '' : p.getNotes(i)?.trim() ?? ''; notes.hidden = !n; notes.querySelector('b').textContent = `${options.words.notes}  ${open ? '▾' : '▸'}`; notes.querySelector('p').textContent = n; notes.querySelector('p').hidden = !open
    saySoon('place', { item: i, whole: p.slideCount > 1 ? i / (p.slideCount - 1) : 0, top: i === 0, end: p.slideCount > 1 && i === p.slideCount - 1 }) }
  const thumbs = () => { [...strip.children].forEach((b, k) => b.classList.toggle('on', k === i)); const b = strip.children[i]; if (b) strip.scrollTo({ left: b.offsetLeft - strip.clientWidth / 2 + b.offsetWidth / 2, behavior: options.still ? 'auto' : 'smooth' }) }

  const show = async (k, from = 0) => {
    const mine = ++turn, el = await ready(k); if (mine !== turn || !el) return; if (k !== i) drop()
    const old = now; now = el; i = k; z = 1; x = y = 0; set(el, from); mark(el); if (old !== el) { stage.append(el); if (!from) old?.remove() }
    if (from && !options.still) { const way = Math.sign(from); el.animate([{ transform: `translate(${way * stage.clientWidth - base()[0] / 2}px,${-base()[1] / 2}px)` }, { transform: `translate(${-base()[0] / 2}px,${-base()[1] / 2}px)` }], { duration: 180, easing: 'ease-out' }); set(el); old?.remove() } else { set(el); if (old !== el) old?.remove() }
    tell(); thumbs(); ahead()
  }

  // sharp again once the zoom has stopped
  let later; const settle = () => { clearTimeout(later); later = setTimeout(async () => { const el = now, want = Math.min(z, WIDEST / (base()[0] * dpr)); if (el && Math.abs(want - el.sharp) > .1) { await paint(el, el.k, want).catch(failed); if (el === now) set(el) } if (sel) showPick() }, 220) }
  const zoomAt = (to, px, py) => { to = clamp(to, 1, MOST); const k = to / z, a = px - stage.clientWidth / 2, b = py - stage.clientHeight / 2; x = a - (a - x) * k; y = b - (b - y) * k; z = to; hold(); set(now); settle() }

  const down = new Map(); let g = null, tapped = null, holding = 0
  const middle = () => { const [a, b] = [...down.values()]; return b ? [(a.x + b.x) / 2, (a.y + b.y) / 2, Math.hypot(a.x - b.x, a.y - b.y)] : [a.x, a.y, 0] }
  const begin = () => { const [mx, my, d] = middle(); g = { mx, my, d, z, x, y, moved: g?.moved ?? false, many: down.size > 1 || (g?.many ?? false) } }
  stage.onpointerdown = e => { stage.setPointerCapture(e.pointerId); down.set(e.pointerId, { x: e.offsetX, y: e.offsetY }); if (down.size === 1) g = null; if (down.size < 3 && now) begin(); clearTimeout(holding); if (down.size === 1) { const r = stage.getBoundingClientRect(), px = e.clientX - r.left, py = e.clientY - r.top; holding = setTimeout(() => { if (g && !g.moved && down.size === 1) { g = null; down.clear(); clearTimeout(tapped); tapped = null; holdAt(px, py) } }, HOLD) } }
  stage.onpointermove = e => { if (!down.has(e.pointerId) || !g) return; const r = stage.getBoundingClientRect(); down.set(e.pointerId, { x: e.clientX - r.left, y: e.clientY - r.top }); const [mx, my, d] = middle(), dx = mx - g.mx, dy = my - g.my
    if (Math.hypot(dx, dy) > STRAY || g.many) g.moved = true; if (!g.moved) return; clearTimeout(holding); if (sel) moving('text')
    if (g.d && d) { const to = clamp(g.z * d / g.d, 1, MOST), k = to / g.z, a = g.mx - stage.clientWidth / 2, b = g.my - stage.clientHeight / 2; z = to; x = a - (a - g.x) * k + dx; y = b - (b - g.y) * k + dy; hold(); set(now); settle() }
    else if (z > 1.01) { x = g.x + dx; y = g.y + dy; hold(); set(now) }
    else set(now, i + (dx < 0 ? 1 : -1) < 0 || i + (dx < 0 ? 1 : -1) >= p.slideCount ? dx / 3 : dx) }
  // finger up. finally
  stage.onpointerup = stage.onpointercancel = e => { clearTimeout(holding); if (!down.delete(e.pointerId) || !g) return; const last = g, r = stage.getBoundingClientRect(), px = e.clientX - r.left, py = e.clientY - r.top; if (down.size) return begin(); g = null
    if (last.moved) { if (z <= 1.01) { const dx = px - last.mx, k = dx < 0 ? 1 : -1; if (e.type === 'pointerup' && !last.many && Math.abs(dx) > 45 && i + k >= 0 && i + k < p.slideCount) show(i + k, k); else { z = 1; x = y = 0; set(now) } } if (sel) settle(); return }
    if (e.type !== 'pointerup') return; if (sel) return drop()
    if (marks.length && !tapped && markAt(px, py)) return
    if (tapped) { clearTimeout(tapped); tapped = null; return zoomAt(z < 1.25 ? 2.5 : 1, px, py) }
    tapped = setTimeout(() => { tapped = null; const q = px / stage.clientWidth; if (deck.classList.contains('full') && z <= 1.01 && q < .25) step(-1); else if (deck.classList.contains('full') && z <= 1.01 && q > .75) step(1); else say('tap', { x: clamp(q, 0, 1), y: clamp(py / stage.clientHeight, 0, 1) }) }, 240) }
  const step = k => { if (i + k >= 0 && i + k < p.slideCount) show(i + k, k) }

  notes.querySelector('b').onclick = () => { open = !open; tell(); again() }
  const again = () => { if (!now) return; hold(); set(now); if (sel) showPick() }
  new ResizeObserver(() => { if (!now) return; near.clear(); near.set(i, Promise.resolve(now)); z = 1; x = y = 0; set(now); paint(now, i, 1).then(again, failed); ahead() }).observe(stage)

  // the strip fills in as slides come into it
  const seen = new IntersectionObserver(all => all.forEach(async e => { const b = e.target; if (!e.isIntersecting || b.done) return; b.done = true; const c = document.createElement('canvas'); await p.renderSlide(c, b.k, { width: 88, dpr: Math.min(2, dpr), skipMediaControls: true }).catch(() => {}); c.style.width = c.style.height = ''; b.firstChild.replaceChildren(c) }), { root: strip, rootMargin: '0px 200px' })
  const fill = () => { for (let k = strip.children.length; k < p.slideCount; k++) { const b = document.createElement('button'), s = document.createElement('span'); b.k = k; s.style.aspectRatio = `${1 / shape}`; b.append(s, String(k + 1)); b.setAttribute('aria-label', `${options.words.slide} ${k + 1}`); if (p.isHidden(k)) b.className = 'away'; b.onclick = () => show(k); strip.append(b); seen.observe(b) } }

  const text = k => p.collectSlideRuns(k, 1000)
  // a slide is called by the first shape that has words, not by those words and everything under them
  const title = runs => { const one = runs.find(r => r.text.trim()), same = r => r.elementIndex === one.elementIndex && r.shapeId === one.shapeId; return one ? runs.filter(same).map(r => r.text).join('').trim().slice(0, 120) : '' }
  const pen = document.createElement('canvas').getContext('2d')
  // where letters q to q+n of a run are, in shares of the slide; a turned shape is marked whole
  const spot = (r, q, n) => { pen.font = r.font; const k = r.w / Math.max(1e-3, pen.measureText(r.text).width), from = pen.measureText(r.text.slice(0, q)).width * k, wide = pen.measureText(r.text.slice(0, q + n)).width * k - from, turned = r.rotation || r.textBodyRotation, a = turned ? [r.shapeX, r.shapeY, r.shapeW, r.shapeH] : [r.shapeX + r.inShapeX + from, r.shapeY + r.inShapeY, wide, r.h]; return [a[0] / 10, a[1] / 10 / shape, a[2] / 10, a[3] / 10 / shape] }
  fill(); await show(i); say('shown', { pages: p.slideCount })
  ;(async () => { await p.waitUntilLayoutComplete(); fill(); say('count', { pages: p.slideCount, all: true }); const entries = []; for (let k = 0; k < Math.min(p.slideCount, 2000); k++) entries.push({ title: title(await text(k)), mark: String(k) }); sayContents(entries) })().catch(failed)

  const found = more => say('found', { count: hits.length, at: at + 1, more: !!more })
  const goHit = async () => { const h = hits[at]; if (h && h.slide !== i) await show(h.slide); else if (now) mark(now); found() }
  return {
    go: k => show(clamp(k, 0, p.slideCount - 1)), step,
    full: on => { deck.classList.toggle('full', !!on); deck.classList.remove('over') }, over: on => deck.classList.toggle('over', !!on),
    find: async w => {
      words = w.toLowerCase(); hits = []; at = -1; const mine = words
      for (let k = 0; mine && k < p.slideCount; k++) { const runs = await text(k); if (mine !== words) return
        for (const r of runs) { const s = r.text.toLowerCase(); for (let q = s.indexOf(mine); q >= 0 && hits.length < 999; q = s.indexOf(mine, q + mine.length)) hits.push({ slide: k, at: [spot(r, q, mine.length)] }) } }
      if (hits.length) { at = Math.max(0, hits.findIndex(h => h.slide >= i)); await goHit() } else { if (now) mark(now); found() }
    },
    next: () => { if (hits.length) { at = (at + 1) % hits.length; goHit() } }, previous: () => { if (hits.length) { at = (at - 1 + hits.length) % hits.length; goHit() } },
    hold: (a, b) => holdAt(a * stage.clientWidth, b * deck.clientHeight), reach: (end, a, b, done) => reach(end, a * stage.clientWidth, b * deck.clientHeight, done),
    all: async () => { const k = i; await load(k); if (k !== i || !runs.length) return; sel = { a: [0, 0], b: [runs.length - 1, runs.at(-1).text.length] }; showPick() }, unpick: () => drop(), taken,
    marks: list => { marks = list; if (now) mark(now) },
    marking: async () => { if (!sel) return null; const o = await said(i); await lying(i); if (!sel) return null; const [a, b] = ends(), from = o.at[a[0]] + a[1], to = o.at[b[0]] + b[1]
      return { words: taken(), before: around(o.l, from, from)[0], after: around(o.l, to, to)[1], item: i, share: p.slideCount > 1 ? i / (p.slideCount - 1) : 0, over: (laid.get(i)?.all ?? []).filter(e => e.q[0] < to && e.q[1] > from).map(e => e.m.id) } },
    see: id => { const m = marks.find(m => m.id === id); if (m) return show(clamp(m.item, 0, p.slideCount - 1)) },
    close: () => { near.clear(); now = null; p.destroy?.() },
  }
})
