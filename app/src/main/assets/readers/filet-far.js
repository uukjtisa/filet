// The open document as the book engine expects a file, read in the parts it asks for: a book with a film in it
// costs only the pages turned.
import { cut, part, stamp } from './filet-page.js'

const RUN = 128 * 1024, KEPT = 24

/** [name] says what kind it is, where the bytes alone don't. */
export const far = async name => {
  const first = await cut(0, RUN); stamp('read')
  // nobody knows its length, or it can't be read from the middle: then it is taken whole
  if (first.size === null) return new File([await first.body.blob()], name)
  const size = first.size, runs = new Map([[0, first.body.arrayBuffer()]])
  // download it in slices like a sad pizza
  const run = i => { if (!runs.has(i)) { const p = part(i * RUN, Math.min(size, (i + 1) * RUN)); p.catch(() => runs.delete(i)); runs.set(i, p); if (runs.size > KEPT) runs.delete(runs.keys().next().value) } return runs.get(i) }
  const read = async (from, to) => {
    if (to <= from) return new ArrayBuffer(0)
    if (to - from > 4 * RUN) return part(from, to)
    const out = new Uint8Array(to - from)
    for (let i = Math.floor(from / RUN); i * RUN < to; i++) { const b = new Uint8Array(await run(i)), at = i * RUN, a = Math.max(from, at), z = Math.min(to, at + b.length); out.set(b.subarray(a - at, z - at), a - from) }
    return out.buffer
  }
  const spot = (v, whole, or) => { v = v === undefined ? or : Math.trunc(v); return v < 0 ? Math.max(0, whole + v) : Math.min(v, whole) }
  const piece = (from, to, type = '') => ({ name, type, size: to - from, slice: (a, b, t) => { const n = to - from, x = spot(a, n, 0); return piece(from + x, from + Math.max(x, spot(b, n, n)), t) }, arrayBuffer: () => read(from, to), text: async () => new TextDecoder().decode(await read(from, to)) })
  return piece(0, size)
}
