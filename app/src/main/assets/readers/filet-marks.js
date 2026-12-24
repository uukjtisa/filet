// Highlights, found again by their words. The app keeps each as its words and the letters on either side of them, since
// no page number means the same in the pages, the plain text and the file. MarkFind in the app does the same, letter for letter.
export const CONTEXT = 48
const SKIP = /[\s\u00a0\u00ad\u2010-\u2012\u200b-\u200f\u202f\u2060\ufeff\ufffc\0-\x1f-]/, LIG = { '\ufb00': 'ff', '\ufb01': 'fi', '\ufb02': 'fl', '\ufb03': 'ffi', '\ufb04': 'ffl', '\ufb05': 'st', '\ufb06': 'st' }

/** A text's plain letters, and which letter of the text each came from. */
export const letters = text => { let plain = ''; const from = []; for (let i = 0; i < text.length; i++) { const c = text[i]; if (SKIP.test(c)) continue; const s = LIG[c] ?? c; for (const x of s) { plain += x; from.push(i) } } return { plain, from } }
const until = (l, at) => { let a = 0, b = l.from.length; while (a < b) { const m = a + b >> 1; l.from[m] < at ? a = m + 1 : b = m } return a }
/** The letters on either side of [a, b) of the text, as a highlight keeps them. */
export const around = (l, a, b) => { const x = until(l, a), y = until(l, b); return [l.plain.slice(Math.max(0, x - CONTEXT), x), l.plain.slice(y, y + CONTEXT)] }

const back = (s, at, was) => { let n = 0; while (n < was.length && at - 1 - n >= 0 && s[at - 1 - n] === was[was.length - 1 - n]) n++; return n }
const on = (s, at, next) => { let n = 0; while (n < next.length && at + n < s.length && s[at + n] === next[n]) n++; return n }

/**
 * Where a highlight is in one page's text, as from and to in it, or null. A page is a piece of the document, so it may
 * have only the beginning of it, only the end, or all of itself in the middle.
 */
export const onPage = (l, m) => {
  const s = l.plain, want = m.plain ??= letters(m.words).plain, before = m.before ?? '', after = m.after ?? ''; if (!want || !s) return null
  const out = (a, b) => [l.from[a], l.from[b - 1] + 1]
  let best = -1, fit = -1, sure = false
  for (let at = s.indexOf(want); at >= 0; at = s.indexOf(want, at + 1)) { const p = back(s, at, before), n = on(s, at + want.length, after)
    // what the page's own edge cuts off can't be asked for
    const whole = (p === before.length || p === at) && (n === after.length || at + want.length + n === s.length); if (p + n + (whole ? 1e3 : 0) > fit) { best = at; fit = p + n + (whole ? 1e3 : 0); sure = whole } }
  if (best >= 0) return sure || want.length >= 12 && fit >= 8 ? out(best, best + want.length) : null
  if (want.length > s.length && want.includes(s)) return out(0, s.length)
  for (let k = Math.min(want.length - 1, s.length); k > 0; k--) if (s.endsWith(want.slice(0, k)) && back(s, s.length - k, before) >= Math.min(8, before.length, s.length - k)) return out(s.length - k, s.length)
  for (let k = Math.max(1, want.length - s.length); k < want.length; k++) if (s.startsWith(want.slice(k)) && on(s, want.length - k, after) >= Math.min(8, after.length, s.length - want.length + k)) return out(0, want.length - k)
  return null
}

/** Whether what is drawn on [canvas] under [q] is dark, or null when it can't be told. */
let glance
export const deepUnder = (canvas, q) => { try { glance ??= document.createElement('canvas').getContext('2d', { willReadFrequently: true }); const W = canvas.width, H = canvas.height, N = 24, tones = []; glance.canvas.width = glance.canvas.height = N; glance.imageSmoothingEnabled = false
  glance.drawImage(canvas, q[0] * W, q[1] * H, Math.max(1, (q[2] - q[0]) * W), Math.max(1, (q[3] - q[1]) * H), 0, 0, N, N); const d = glance.getImageData(0, 0, N, N).data; // the middle one, and not the mean: large white letters are bright enough to make a dark page look light
  for (let i = 0; i < d.length; i += 4) if (d[i + 3] > 200) tones.push(d[i] * .3 + d[i + 1] * .59 + d[i + 2] * .11); return tones.length ? tones.sort((a, b) => a - b)[tones.length >> 1] < 110 : null } catch { return null } }

/** Lays the highlights [all] over a page drawn as a picture: each light or deep by what it lies on, since a white document may have a dark slide or a dark cell in it. */
export const lay = (over, canvas, all, key = '') => { over.querySelectorAll(':scope > .inks').forEach(e => e.remove()); const at = []
  for (const { m, lines } of all) { if (!lines.length) continue; const deep = deepUnder(canvas, lines[0]) ?? m.fill === m.inks[1], n = +deep; if (!at[n]) { at[n] = document.createElement('div'); at[n].className = deep ? 'inks deep' : 'inks'; at[n].dataset.key = key }
    lines.forEach((q, k) => at[n].append(strip(q, { ...m, fill: m.inks[n] }, k === lines.length - 1))) } over.append(...at.filter(Boolean)) }

/** One line's box as an element to lay over a page: [q] is left, top, right and bottom in shares. [last]: where a note's dot goes. */
export const strip = (q, m, last) => { const e = document.createElement('em'); e.style.cssText = `left:${q[0] * 100}%;width:${(q[2] - q[0]) * 100}%;` + (m.line ? `top:${(q[3] - (q[3] - q[1]) * .1) * 100}%;height:max(1.5px,${(q[3] - q[1]) * 9}%);` : `top:${q[1] * 100}%;height:${(q[3] - q[1]) * 100}%;`) + `background:${m.fill}`; if (last && m.note) { e.className = 'said'; e.style.setProperty('--dot', m.dot) } return e }
