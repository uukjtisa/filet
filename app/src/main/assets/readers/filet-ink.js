// Another paper under a document that is drawn as a picture. The engine says what colour each thing is as it draws, and
// that is changed on the way: white is the paper, black the ink, and a colour keeps its hue. A photograph is not drawn
// with a colour, so it stays as it is, which turning the finished page round could not do.
const rgb = c => { const m = /^#(..)(..)(..)$/.exec(c); if (m) return [...m.slice(1).map(h => parseInt(h, 16)), 1]; const n = /^rgba?\(([^)]+)\)$/.exec(c)?.[1].split(',').map(Number); return n ? [n[0], n[1], n[2], n[3] ?? 1] : null }
export const luma = c => { const [r, g, b] = rgb(c) ?? [255, 255, 255]; return r * .3 + g * .59 + b * .11 }

/** The colour that stands for [c] on [paper] written on with [ink]. */
export const onPaper = (c, paper, ink) => {
  const q = rgb(c), p = rgb(paper), k = rgb(ink); if (!q || !p || !k) return c
  const put = v => q[3] < 1 ? `rgba(${v.map(x => Math.round(Math.max(0, Math.min(255, x))))},${q[3]})` : '#' + v.map(x => Math.round(Math.max(0, Math.min(255, x))).toString(16).padStart(2, '0')).join('')
  const most = Math.max(q[0], q[1], q[2]), least = Math.min(q[0], q[1], q[2]), light = (most + least) / 510
  if (luma(paper) > 110 || most - least < 20) return put([0, 1, 2].map(i => k[i] + (p[i] - k[i]) * (luma(paper) > 110 ? q[i] / 255 : light)))
  // on a dark page a dark colour is lifted and a light one sunk, with the hue it had: a marker stays that marker
  const want = .14 + .66 * (1 - light), s = (most - least) / 255 / (1 - Math.abs(2 * light - 1) || 1) * .82, spread = s * (1 - Math.abs(2 * want - 1)) * 255, low = want * 255 - spread / 2
  return put([0, 1, 2].map(i => low + (q[i] - least) / (most - least) * spread))
}

/** From now on whatever is drawn here is drawn for [paper] and [ink]. */
export const wear = (paper, ink) => {
  // A page made dark stays as it was made. Turned round, the dark cover of a deck was the one bright page on black paper.
  const night = luma(paper) < 110, asMade = new WeakSet(), twins = new WeakMap(), first = new WeakMap()
  const covers = (c, x, y, w, h) => { const m = c.getTransform(), X = [x, x + w], Y = [y, y + h], px = X.flatMap(a => Y.map(b => m.a * a + m.c * b + m.e)), py = X.flatMap(a => Y.map(b => m.b * a + m.d * b + m.f)), W = c.canvas.width, H = c.canvas.height
    return Math.min(...px) <= W * .02 && Math.min(...py) <= H * .02 && Math.max(...px) >= W * .98 && Math.max(...py) >= H * .98 }
  const made = new Map(), was = new Map(), turn = c => { let t = made.get(c); if (t === undefined) { t = onPaper(c, paper, ink); made.set(c, t); if (!was.has(t)) was.set(t, c) } return t }
  for (const C of [globalThis.CanvasRenderingContext2D, globalThis.OffscreenCanvasRenderingContext2D]) if (C) for (const name of ['fillStyle', 'strokeStyle']) {
    const own = Object.getOwnPropertyDescriptor(C.prototype, name)
    // set plainly first, so that every way of writing a colour comes back as one; read, it is the one that was asked for
    Object.defineProperty(C.prototype, name, { configurable: true, enumerable: true, get() { const v = own.get.call(this); return typeof v === 'string' && !asMade.has(this) ? was.get(v) ?? v : v }, set(v) { if (typeof v !== 'string') return own.set.call(this, asMade.has(this) ? twins.get(v) ?? v : v); own.set.call(this, v); if (!asMade.has(this)) own.set.call(this, turn(own.get.call(this))) } })
    if (name === 'strokeStyle' || !night) continue
    const fill = C.prototype.fillRect; C.prototype.fillRect = function (x, y, w, h) { if (covers(this, x, y, w, h)) { const v = own.get.call(this), made = asMade.has(this), c = typeof v === 'string' ? made ? v : was.get(v) ?? v : first.get(v), q = c && rgb(c)
      if (q && q[3] > .9) { const dark = luma(c) < 90; if (dark && !made) { asMade.add(this); own.set.call(this, typeof v === 'string' ? c : twins.get(v) ?? v) } else if (!dark && made) { asMade.delete(this); if (typeof v === 'string') own.set.call(this, turn(c)) } } } return fill.call(this, x, y, w, h) }
    // a gradient's colours can't be changed once it has them, so each is made twice: as asked for, and for the paper
    for (const make of ['createLinearGradient', 'createRadialGradient', 'createConicGradient']) { const old = C.prototype[make]; if (old) C.prototype[make] = function (...a) { const g = old.apply(this, a); twins.set(g, old.apply(this, a)); return g } }
  }
  const G = globalThis.CanvasGradient; if (G) { const add = G.prototype.addColorStop, C = globalThis.OffscreenCanvas ? new OffscreenCanvas(1, 1).getContext('2d') : null; G.prototype.addColorStop = function (at, c) { const twin = twins.get(this); if (twin) add.call(twin, at, c); if (C) { C.fillStyle = c; c = C.fillStyle; if (!first.has(this)) first.set(this, c); if (twin) first.set(twin, first.get(this)); c = turn(c) } return add.call(this, at, c) } }
}

/** The same in the page and in every worker it starts from here on. */
export const wearAll = (paper, ink) => {
  const W = window.Worker; wear(paper, ink)
  window.Worker = class extends W { constructor(url, how) { const u = new URL(url, location.href); super(u.origin === location.origin && u.protocol !== 'blob:' ? `./filet-ink-worker.js?paper=${encodeURIComponent(paper)}&ink=${encodeURIComponent(ink)}&then=${encodeURIComponent(u.href)}` : url, how) } }
}
