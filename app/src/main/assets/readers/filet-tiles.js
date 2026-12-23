// A sheet as a map: finished pieces that slide under the finger, so a pan draws nothing that has been drawn before.
// Four panes, since frozen rows and columns stand still: the cells, the rows above them, the columns beside them,
// and the corner where those meet. Each piece holds whole cells, so none is ever cut by the edge of one.
import { block } from './filet-grid.js'

const WIDE = 360, HIGH = 240, KEPT = 30, DOTS = 6e6, SETTLED = 120
const next = () => new Promise(requestAnimationFrame)

/** [draw] paints cells [c0, c1) by [r0, r1) at zoom z on a canvas, their first corner at (left, top) of it, and answers those two. */
export const tiles = (base, draw) => {
  const panes = [0, 1, 2, 3].map(() => { const e = document.createElement('div'); base.append(e); return e }), rules = [0, 1].map(() => { const e = document.createElement('b'); base.append(e); return e })
  let A, B, pinC = 0, pinR = 0, W = 1, H = 1, z = 1, x = 0, y = 0, turn = 0, busy = false, shut = false, zoomed = 0, way = [0, 0], moving = 0, waiting = [], later = 0, trouble = null
  const live = new Map(), old = new Set()
  const drop = t => { t.box.remove(); t.canvas.width = t.canvas.height = 0 }
  const edge = () => [A.pos(pinC), B.pos(pinR)]

  // which blocks of a pane lie between two points of it; a standing one is a single block of what fits the screen
  const run = (a, pin, off, room, more, less) => { const e = a.pos(pin), T = a === A ? WIDE : HIGH; if (room <= e) return []; const first = Math.floor((a.pos(a.find(off + e)) - e) / T), last = Math.floor((off + room - e - 1) / T), o = []; for (let k = Math.max(0, first - less); k <= last + more; k++) o.push(k); return o }
  const still = (a, pin, room) => pin ? [0, Math.min(pin, a.find(room) + 1)] : null

  /** The blocks to have: those in sight, nearest the middle first, then the ones a pan is coming to. */
  const wanted = ahead => {
    const go = (v, on) => on && ahead ? [v >= 0 ? 1 : 0, v <= 0 ? 1 : 0] : [0, 0], [mx, lx] = go(way[0], true), [my, ly] = go(way[1], true), o = [], cols = run(A, pinC, x, W, mx, lx), rows = run(B, pinR, y, H, my, ly), C = still(A, pinC, W), R = still(B, pinR, H)
    const add = (pane, kx, ky, cs, rs) => { if (cs && rs && cs[1] > cs[0] && rs[1] > rs[0]) o.push({ key: pane + '|' + kx + '|' + ky, pane, cs, rs }) }
    const cb = cols.map(k => [k, block(A, pinC, k, WIDE)]), rb = rows.map(k => [k, block(B, pinR, k, HIGH)])
    add(3, 0, 0, C, R); for (const [k, cs] of cb) add(1, k, 0, cs, R); for (const [k, rs] of rb) add(2, 0, k, C, rs)
    for (const [i, rs] of rb) for (const [k, cs] of cb) add(0, k, i, cs, rs)
    return o
  }
  const fresh = t => t && t.turn === turn && t.z === z
  const lack = ahead => wanted(ahead).find(w => !fresh(live.get(w.key)))

  const set = t => {
    const [ex, ey] = edge(), left = A.pos(t.cs[0]) - (t.pane === 0 || t.pane === 1 ? x + ex : 0), top = B.pos(t.rs[0]) - (t.pane === 0 || t.pane === 2 ? y + ey : 0), d = devicePixelRatio
    const kx = t.z === z && t.turn === turn ? 1 : (A.pos(t.cs[1]) - A.pos(t.cs[0])) / t.w, ky = kx === 1 && t.z === z ? 1 : (B.pos(t.rs[1]) - B.pos(t.rs[0])) / t.h
    t.box.style.transform = `translate3d(${Math.round(left * d) / d}px,${Math.round(top * d) / d}px,0)${kx === 1 && ky === 1 ? '' : ` scale(${kx},${ky})`}`
  }
  const make = async w => {
    const mine = turn, at = z, canvas = document.createElement('canvas'), box = document.createElement('div'), wide = A.pos(w.cs[1]) - A.pos(w.cs[0]), high = B.pos(w.rs[1]) - B.pos(w.rs[0])
    const t = { ...w, turn: mine, z: at, w: wide, h: high, canvas, box, blank: wide <= 0 || high <= 0 }
    if (!t.blank) {
      // don't draw more dots than the phone has brain cells
      const dpr = Math.min(3, devicePixelRatio, Math.sqrt(DOTS / (wide * high))), [l, u] = await draw(canvas, w.cs, w.rs, at, wide, high, dpr)
      if (shut || mine !== turn) { canvas.width = canvas.height = 0; return }
      Object.assign(canvas.style, { left: -l + 'px', top: -u + 'px', width: canvas.width / dpr + 'px', height: canvas.height / dpr + 'px' }); Object.assign(box.style, { width: wide + 'px', height: high + 'px' }); box.append(canvas)
    }
    const was = live.get(w.key); if (was) old.add(was); live.set(w.key, t); set(t); panes[t.pane].append(box)
  }
  const clean = () => {
    if (lack(false)) return false
    for (const t of old) drop(t); old.clear(); for (const [k, t] of live) if (!fresh(t)) { drop(t); live.delete(k) }
    if (live.size > KEPT) { const need = new Set(wanted(true).map(w => w.key)), far = t => Math.abs(A.pos(t.cs[0]) - A.pos(pinC) - x) + Math.abs(B.pos(t.rs[0]) - B.pos(pinR) - y); for (const [k, t] of [...live].filter(([k]) => !need.has(k)).sort((a, b) => far(b[1]) - far(a[1])).slice(0, live.size - KEPT)) { drop(t); live.delete(k) } }
    return true
  }
  const pump = async () => {
    if (busy || shut || !A) return; busy = true
    try {
      for (;;) {
        // while two fingers are still at it, what there is gets stretched; the drawing waits for them
        const left = SETTLED - (performance.now() - zoomed); if (left > 0) { clearTimeout(later); later = setTimeout(pump, left); break }
        const w = lack(false) ?? lack(true); if (!w) break
        await make(w); if (shut) return
        if (clean()) { const go = waiting; waiting = []; for (const f of go) f() }
        if (performance.now() - moving < 100) await next()
      }
    } catch (e) { trouble = e; const go = waiting; waiting = []; for (const f of go) f() } finally { busy = false }
  }
  return {
    /** Where the cells are now, and the room there is. */
    lay: (a, b, pc, pr, w, h) => { A = a; B = b; pinC = pc; pinR = pr; W = w; H = h; const [ex, ey] = edge(), put = (i, l, t, ww, hh) => Object.assign(panes[i].style, { left: l + 'px', top: t + 'px', width: Math.max(0, ww) + 'px', height: Math.max(0, hh) + 'px' }); put(0, ex, ey, W - ex, H - ey); put(1, ex, 0, W - ex, Math.min(H, ey)); put(2, 0, ey, Math.min(W, ex), H - ey); put(3, 0, 0, Math.min(W, ex), Math.min(H, ey)); const thin = 1 / devicePixelRatio; Object.assign(rules[0].style, { display: pinC ? '' : 'none', left: ex + 'px', width: '1px', transform: `scaleX(${thin})`, height: H + 'px' }); Object.assign(rules[1].style, { display: pinR ? '' : 'none', top: ey + 'px', height: '1px', transform: `scaleY(${thin})`, width: W + 'px' }) },
    place: (nz, nx, ny) => {
      const now = performance.now(), dx = nx - x, dy = ny - y; if (nz !== z) zoomed = now; if (dx || dy) { way = [Math.abs(dx) > Math.abs(dy) * .3 ? dx : way[0] * .5 | 0, Math.abs(dy) > Math.abs(dx) * .3 ? dy : way[1] * .5 | 0]; moving = now }
      z = nz; x = nx; y = ny; for (const t of old) if (!t.stay) set(t); for (const t of live.values()) set(t); pump()
    },
    /** Everything is drawn anew at the sizes laid last. What was there stays until all in sight is ready; [other]: it was another sheet, and must not move. */
    renew: async (nz, nx, ny, other) => {
      turn++; zoomed = 0; trouble = null; for (const t of live.values()) old.add(t); live.clear(); if (other) for (const t of old) t.stay = true
      z = nz; x = nx; y = ny; for (const t of old) if (!t.stay) set(t)
      await new Promise(done => { waiting.push(done); pump() }); if (trouble) { const e = trouble; trouble = null; throw e }
    },
    count: () => live.size, close: () => { shut = true; clearTimeout(later); for (const t of [...live.values(), ...old]) drop(t); live.clear(); old.clear(); for (const f of waiting) f() },
  }
}
