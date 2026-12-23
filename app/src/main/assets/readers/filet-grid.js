// Where a sheet's columns and rows are at a zoom, and what a text table says. Pure.

/** Sizes one after another at zoom [z]. Each is rounded by itself, as the engine does, so the two never part. Past the last one, every size is [rest]. */
export const axis = (sizes, rest, z) => {
  const at = new Float64Array(sizes.length + 1), n = sizes.length, more = Math.max(1, Math.round(rest * z))
  for (let i = 0; i < n; i++) at[i + 1] = at[i] + Math.round(sizes[i] * z)
  const pos = i => i <= n ? at[i] : at[n] + (i - n) * more
  const find = p => { if (p >= at[n]) return n + Math.floor((p - at[n]) / more); let a = 0, b = n; while (a < b) { const m = a + b + 1 >> 1; at[m] <= p ? a = m : b = m - 1 } return a }
  return { n, pos, find, all: at[n], size: i => pos(i + 1) - pos(i) }
}

/** The cells whose first edge lies in block [k] of [room] pixels, counted from the end of the first [pin]: from, and up to. */
export const block = (a, pin, k, room) => { const e = a.pos(pin), first = p => { const i = a.find(p); return a.pos(i) < p ? i + 1 : back(a, i, pin) }; return [Math.max(pin, first(e + k * room)), first(e + (k + 1) * room)] }
// hidden cells stand where the next one begins, and go with it
const back = (a, i, pin) => { while (i > pin && a.pos(i - 1) === a.pos(i)) i--; return i }

/** How many figures [a] is written with, whatever its format: 5% and 45% are not alike, and 9.996 may be written 10.00. */
export const figures = a => { if (!a) return 'none'; const t = Math.floor(Math.log10(a)); return a / 10 ** t >= 9.4 ? t + .5 : t }

/** Whole sizes at 100% for [sizes] wanted at zoom [z], the odd pixels taken from the largest until they come to [room]. Never under [least]. */
export const whole = (sizes, z, room, least) => {
  const o = sizes.map((x, i) => x <= 0 ? 0 : Math.max(Math.ceil(least[i] / z - 1e-6), Math.round(x / z)))
  const sum = () => o.reduce((a, x) => a + Math.round(x * z), 0)
  if (!(room > 0) || Math.abs(sum() - room) > o.length + 2) return o
  const by = o.map((_, i) => i).sort((a, b) => o[b] - o[a])
  for (let turn = 0, now = sum(); turn < 4 && now !== room; turn++) for (const i of by) {
    if (now === room) break
    const to = o[i] + Math.sign(room - now); if (!o[i] || to * z < least[i]) continue
    const d = Math.round(to * z) - Math.round(o[i] * z); if (Math.abs(room - now - d) <= Math.abs(room - now)) { o[i] = to; now += d }
  }
  return o
}

/** Where [p], measured over the sizes behind [a], comes to over those behind [b]: as far into the same column or row. */
export const carry = (p, a, b) => { const i = a.find(Math.max(0, p)); return b.pos(i) + (a.size(i) ? (p - a.pos(i)) / a.size(i) : 0) * b.size(i) }

/** A column's letters, from 0. */
export const letters = i => { let s = ''; for (i++; i > 0; i = (i - 1) / 26 | 0) s = String.fromCharCode(65 + (i - 1) % 26) + s; return s }

/** The words in [bytes]: as marked, else UTF-8, else the Western set an older Excel saves. */
export const decode = (bytes, encoding) => {
  const b = new Uint8Array(bytes), mark = b[0] === 0xff && b[1] === 0xfe ? 'utf-16le' : b[0] === 0xfe && b[1] === 0xff ? 'utf-16be' : ''
  if (mark || encoding) return new TextDecoder(mark || encoding).decode(b)
  try { return new TextDecoder('utf-8', { fatal: true }).decode(b) } catch { return new TextDecoder('windows-1252').decode(b) }
}

/** What stands between the columns: the one that splits the first lines most evenly, quoted text left out. */
export const between = text => {
  const said = /^sep=(.)\r?\n/i.exec(text); if (said) return said[1]
  let best = ',', most = 0
  for (const d of [',', ';', '\t', '|']) {
    const counts = []; let n = 0, q = false
    // guessing the separator. excel started this
    for (let i = 0; i < text.length && i < 65536 && counts.length < 20; i++) { const c = text[i]; if (c === '"') q = !q; else if (q) continue; else if (c === d) n++; else if (c === '\n') { counts.push(n); n = 0 } }
    if (n || !counts.length) counts.push(n)
    const usual = counts.slice().sort((a, b) => a - b)[counts.length >> 1], even = counts.filter(x => x === usual).length / counts.length, score = usual * even * even
    if (score > most) { most = score; best = d }
  }
  return best
}

/** The table in [text]. Quotes hold separators, line ends and doubled quotes; one that is never closed is an ordinary letter. */
export const table = (text, d) => {
  const out = [], cut = /^sep=.\r?\n/i.exec(text); let i = cut ? cut[0].length : 0, row = []
  const n = text.length
  // read it one letter at a time like a caveman
  while (i < n) {
    let cell
    if (text[i] === '"') {
      let j = i + 1, s = '', shut = -1
      for (;;) { const k = text.indexOf('"', j); if (k < 0) break; if (text[k + 1] === '"') { s += text.slice(j, k + 1); j = k + 2 } else { s += text.slice(j, k); shut = k + 1; break } }
      if (shut >= 0) { let e = shut; while (e < n && text[e] !== d && text[e] !== '\n' && text[e] !== '\r') e++; cell = s + text.slice(shut, e); i = e }
    }
    if (cell === undefined) { let e = i; while (e < n && text[e] !== d && text[e] !== '\n' && text[e] !== '\r') e++; cell = text.slice(i, e); i = e }
    row.push(cell)
    if (text[i] === d && i < n) { i++; if (i === n) row.push('') } else { if (text[i] === '\r') i++; if (text[i] === '\n') i++; out.push(row); row = [] }
  }
  if (row.length) out.push(row)
  return out
}

/** Whether a text table's cell reads as an amount, to stand at the right. A code with zeros in front does not. */
export const amount = s => /^[-+(]?[^\d\s\w]?\s?\d[\d.,\u00a0' ]*\)?\s?%?$/.test(s) && !/^0\d/.test(s)
