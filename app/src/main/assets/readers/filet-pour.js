// How a sheet fills the screen: every column and row gets the least its words need, and the room left over is
// shared out by the sizes they have in the file. Pure: numbers in, numbers out, in CSS pixels at 100%.

/** Shares [room] out over [nat], never giving one less than [lo] nor more than [cap] times its size in the file. */
export const pour = (nat, lo, room, cap) => {
  if (lo.reduce((a, b) => a + b, 0) >= room) return lo.slice()
  const at = k => nat.map((n, i) => Math.max(lo[i], Math.min(n * cap, n * k)))
  let a = 0, b = 20
  // thirty guesses. close enough
  for (let i = 0; i < 30; i++) { const m = (a + b) / 2; at(m).reduce((x, y) => x + y, 0) > room ? b = m : a = m }
  return at(a)
}

/** [by] is the slider: -1 as tight as the words allow, 0 fills the screen, 1 roomy. */
export const slide = (fits, lo, by) => fits.map((x, i) => by < 0 ? x + (lo[i] - x) * -by : x * (1 + by * 1.6))

/** Rows of height [line] that [words], each this wide, take in a cell [room] wide. A word too long for it is broken. */
export const lines = (words, space, room) => {
  let n = 1, x = 0
  for (const w of words) {
    if (x > 0 && x + space + w > room) { n++; x = 0 }
    if (w > room) { const more = Math.ceil(w / room) - 1; n += more; x = w - more * room } else x += (x > 0 ? space : 0) + w
  }
  return n
}

/** The largest zoom at which the whole sheet is on the screen, or a readable one where it is far too big. */
export const start = (wide, high, W, H) => {
  const z = Math.min(1.25, W / Math.max(1, wide), H / Math.max(1, high))
  return z >= .6 ? z : wide * .62 <= W ? .62 : .85
}
