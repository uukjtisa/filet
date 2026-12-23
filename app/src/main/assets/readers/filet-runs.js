// Selecting on a page whose words are known by where they stand: a PDF, which Android draws, and Word, whose engine
// draws pictures. A page is { runs, W, H }. A run is a piece of a line: its text, where its line begins (x, y) and
// which way it goes (dx, dy), how far (wide), how high it stands over that line and hangs under it (over, under), its
// height h, rtl, and its line: the runs a word may be spread over, with their text and where each begins in it (from).
import { MOST, wordAt } from './filet-pick.js'

const RTL = /[\u0590-\u08ff\ufb1d-\ufdff\ufe70-\ufefc]/g, ONE = new RegExp(RTL.source), LTR = /[A-Za-z0-9\u00c0-\u024f\u0370-\u052f\u0660-\u0669\u06f0-\u06f9]/, LATIN = /[A-Za-z\u00c0-\u024f\u0370-\u052f]/g
/** Puts the runs of one line, [l], in the order they are read, where that is from the right: true when it was. Numbers and foreign words inside it go from the left. */
export const inOrder = l => {
  const words = l.map(r => r.text).join(''), n = (words.match(RTL) ?? []).length; if (l.length < 2 || !n || n < (words.match(LATIN) ?? []).length) return false
  const at = r => r.x * r.dx + r.y * r.dy; l.sort((a, b) => at(b) - at(a))
  for (let a = 0; a < l.length; a++) { if (!LTR.test(l[a].text) || ONE.test(l[a].text)) continue; let b = a; for (let k = a + 1; k < l.length && !ONE.test(l[k].text); k++) if (LTR.test(l[k].text)) b = k; l.splice(a, b - a + 1, ...l.slice(a, b + 1).reverse()); a = b }
  return true
}

/**
 * How far each line's column reaches. Lines after one another that begin, or end, at about the same place are one, so
 * beside a short line but inside its column is still on that line, and the column next to it is another. Lines beside
 * one another are a table's row, which has all of the width between them. What nothing lies beyond reaches the page's edge.
 */
const columns = o => { if (o.parted) return; o.parted = true; const all = []; let was = null
  for (const r of o.runs) { if (r.line === was) continue; was = r.line; const c = { dx: r.dx, dy: r.dy, h: r.h, lo: 1e9, hi: -1e9, top: 1e9, end: -1e9, line: r.line }; for (const q of r.line) { const a = q.x * q.dx + q.y * q.dy, b = q.y * q.dx - q.x * q.dy; c.lo = Math.min(c.lo, a); c.hi = Math.max(c.hi, a + q.wide); c.top = Math.min(c.top, b - q.over); c.end = Math.max(c.end, b + q.under) } all.push(c) }
  const way = (a, b) => Math.abs(a.dx - b.dx) < .01 && Math.abs(a.dy - b.dy) < .01, level = (a, b) => way(a, b) && Math.min(a.end, b.end) - Math.max(a.top, b.top) > .5 * Math.min(a.end - a.top, b.end - b.top) && (a.hi <= b.lo + 1 || b.hi <= a.lo + 1)
  let c = null
  // same row or not. took all evening
  for (let i = 0; i < all.length;) { const row = [all[i]]; while (i + row.length < all.length && level(row.at(-1), all[i + row.length])) row.push(all[i + row.length]); i += row.length
    if (row.length > 1) { row.sort((a, b) => a.lo - b.lo); row.forEach((q, n) => { q.line.column = { lo: n ? q.lo : -1e9, hi: n < row.length - 1 ? row[n + 1].lo - 1 : 1e9 } }); c = null; continue }
    const q = row[0]; if (c && way(c, q) && (Math.abs(q.lo - c.lo) < 3 * q.h || Math.abs(q.hi - c.hi) < 3 * q.h)) { c.lo = Math.min(c.lo, q.lo); c.hi = Math.max(c.hi, q.hi) } else c = { dx: q.dx, dy: q.dy, lo: q.lo, hi: q.hi }
    q.line.column = c }
  const least = Math.min(...all.map(q => q.lo)), most = Math.max(...all.map(q => q.hi)); for (const c of new Set(all.map(q => q.line.column))) { const h = 3 * all[0].h; if (c.lo - least < h) c.lo = -1e9; if (most - c.hi < h) c.hi = 1e9 } }

/**
 * @param held a page that is there, or undefined. @param exact the same, waited for, its letters' places known.
 * @param into how far into a run a letter begins. @param between what goes between two runs where text is copied.
 * @param goes whether a run belongs with the one a selection began in, for what lies between its ends on other pages.
 * @param show the selection changed; null when it is gone.
 */
export const chooser = ({ held, exact, into, between, goes = () => true, show }) => {
  let sel = null, want = null, busy = false
  const box = (o, r, f, t) => { let a = into(r, f), b = into(r, t); if (r.rtl) [a, b] = [r.wide - b, r.wide - a]; const xs = [], ys = []; for (const u of [a, b]) for (const v of [r.over, -r.under]) { xs.push(r.x + r.dx * u + r.dy * v); ys.push(r.y + r.dy * u - r.dx * v) } return [Math.min(...xs) / o.W, Math.min(...ys) / o.H, Math.max(...xs) / o.W, Math.max(...ys) / o.H] }
  /** The letter nearest a spot, and how far off its run is, in heights of a line. */
  const near = (o, x, y, dragged = false) => { const px = x * o.W, py = y * o.H; let best = 1e9, at = null; if (dragged) columns(o)
    o.runs.forEach((r, n) => { if (!r.text.trim()) return; const u = (px - r.x) * r.dx + (py - r.y) * r.dy, v = (px - r.x) * r.dy - (py - r.y) * r.dx, beside = Math.max(-u, u - r.wide, 0), aloft = Math.max(-r.under - v, v - r.over, 0), c = r.line.column, p = px * r.dx + py * r.dy
      // an end being dragged goes by the line at the finger's height, a hold by what is under it
      const d = (dragged ? beside * .02 + Math.max(c.lo - p, p - c.hi, 0) + 6 * aloft : beside + 3 * aloft) / r.h; if (d < best) { best = d; at = [n, u] } })
    if (!at) return null; const r = o.runs[at[0]], u = r.rtl ? r.wide - at[1] : at[1]; let a = 0, b = r.text.length; while (a < b) { const m = a + b >> 1; (into(r, m) + into(r, m + 1)) / 2 < u ? a = m + 1 : b = m } return { d: best, run: at[0], n: a } }

  // An end is a page, a run and a letter.
  const after = (a, b) => a[0] - b[0] || a[1] - b[1] || a[2] - b[2], ends = () => after(sel.a, sel.b) <= 0 ? [sel.a, sel.b] : [sel.b, sel.a]
  const span = (i, a, b) => { const o = held(i), out = [], one = held(a[0])?.runs[a[1]]; if (!o) return out; for (let n = i === a[0] ? a[1] : 0; n <= (i === b[0] ? b[1] : o.runs.length - 1); n++) { const r = o.runs[n], f = i === a[0] && n === a[1] ? a[2] : 0, t = i === b[0] && n === b[1] ? b[2] : r.text.length; if (t > f && (!one || a[0] === b[0] || goes(r, one))) out.push([r, f, t]) } return out }
  /** One box for each line, rather than one for each scrap of it. */
  const lines = (i, a, b) => { const o = held(i), out = []; for (const [r, f, t] of span(i, a, b)) { if (!r.text.slice(f, t).trim()) continue; const q = box(o, r, f, t), l = out.at(-1), flat = Math.abs(r.dy) < .01, high = q[3] - q[1]; if (l && flat && Math.abs(l[1] - q[1]) < high * .4 && Math.abs(l[3] - q[3]) < high * .4 && Math.max(q[0] - l[2], l[0] - q[2]) * o.W < r.h * 1.5) { l[0] = Math.min(l[0], q[0]); l[1] = Math.min(l[1], q[1]); l[2] = Math.max(l[2], q[2]); l[3] = Math.max(l[3], q[3]) } else out.push(q) } return out }
  /** An end stands at the foot of its line, before the first letter and after the last: x, y and the line's height. */
  const foot = ([i, run, n]) => { const o = held(i), r = o?.runs[run]; if (!r) return null; const u = r.rtl ? r.wide - into(r, n) : into(r, n); return [(r.x + r.dx * u - r.dy * r.under) / o.W, (r.y + r.dy * u + r.dx * r.under) / o.H, (r.over + r.under) / o.H] }
  const showPick = swapped => { if (sel) show(...ends(), !!swapped) }
  const drop = tell => { const had = !!sel; sel = null; want = null; if (had && tell !== false) show(null) }

  return {
    box, lines, foot, near, get on() { return !!sel }, get ends() { return sel && ends() }, again: () => showPick(), drop,
    /** The word at a spot of page [i]: true when there is one. */
    hold: async (x, y, i) => { const o = await exact(i), n = near(o, x, y); if (!n || n.d > 1.2) return false
      // a word may be painted in pieces, down to its letters
      const r = o.runs[n.run], w = wordAt(r.line.text, r.from + n.n); if (!w) return false; const spot = (at, last) => { const q = r.line.find(q => last ? at > q.from && at <= q.from + q.text.length : at >= q.from && at < q.from + q.text.length); return [i, o.runs.indexOf(q), at - q.from] }
      sel = { a: spot(w[0]), b: spot(w[1], true) }; showPick(); return true },
    /** An end goes to a spot of page [i]. The finger is ahead of the reading: only where it is now matters. */
    reach: async (end, x, y, done, i) => { want = [end, x, y, done, i]; if (busy) return; busy = true
      try { while (want && sel) { const [end, x, y, done, i] = want; want = null; if (!sel.still) { const [a, b] = ends(); sel.still = end ? a : b; sel.end = end }
        const from = Math.min(sel.still[0], i), to = Math.max(sel.still[0], i); if (to - from < 200) { for (let k = from; k <= to; k++) await exact(k, k > from && k < to) }
        const o = held(i), n = o && sel && near(o, x, y, true); if (n && after([i, n.run, n.n], sel.still)) { sel.a = sel.still; sel.b = [i, n.run, n.n] }
        if (!sel) break; const ahead = after(sel.still, sel.a === sel.still ? sel.b : sel.a) < 0; if (done) { sel.still = null; showPick() } else showPick(ahead !== sel.end) } } catch { /* a page that can't be read is passed over */ } finally { busy = false } },
    /** All of page [i], or of the page selected on. */
    all: async i => { if (sel) i = ends()[0][0]; const o = await exact(i).catch(() => null); if (!o?.runs.length) return; sel = { a: [i, 0, 0], b: [i, o.runs.length - 1, o.runs.at(-1).text.length] }; showPick() },
    /** What is selected, as text. */
    taken: () => { if (!sel) return ''; const [a, b] = ends(); let s = '', was = null; for (let i = a[0]; i <= b[0] && s.length < MOST; i++) for (const [r, f, t] of span(i, a, b)) { if (was) s += between(was, r, was.page !== i, s); s += r.text.slice(f, t); was = r; was.page = i } return s.replace(/[ \t]+\n/g, '\n').trim().slice(0, MOST) },
  }
}
