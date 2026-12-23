// A workbook or a text table that fills the screen: columns and rows take the room there is, and never less than
// their words need. Dragged in any direction, pinched larger, with slim headings of its own.
import { office } from './filet-fonts.js'
import { failed, moved, page, prepare, say, sayContents, saySoon, stamp, warm, whole as bytes } from './filet-page.js'
import { HOLD, MOST as LETTERS, moving, picked, STRAY, tabbed, unpicked } from './filet-pick.js'
import { lines, pour, slide, start } from './filet-pour.js'
import { amount, axis, between, carry, decode, figures, letters, table, whole } from './filet-grid.js'
import { tiles } from './filet-tiles.js'

const $ = q => document.querySelector(q), clamp = (v, a, b) => Math.max(a, Math.min(b, v)), frame = () => new Promise(requestAnimationFrame)
const EMU = 9525, LEAST = .45, MOST = 2.5, WIDE = 240, HITS = 999
// the sizes a sheet is shown at, as kept with a place in it: zoom, columns, rows, as in Excel
const MARK = /^(\d*\.?\d+)\|(-?\d*\.?\d+)\|(-?\d*\.?\d+)\|([01])$/
const pen = document.createElement('canvas').getContext('2d')
const width = (font, s) => { if (pen.font !== font && pen.was !== font) { pen.font = font; pen.was = font } return pen.measureText(s).width }

// How wide words come out, near enough to know whether they could be the widest: letter by letter, each asked for once.
// Letters that join or stack, as Arabic and Thai do, are asked for as they stand.
const fonts = new Map(), JOINED = /[\u0300-\u036f\u0590-\u109f\u1780-\u17ff\u200b-\u200f\ud800-\udfff]/
const about = (font, s) => { if (JOINED.test(s)) return width(font, s); let f = fonts.get(font); if (!f) fonts.set(font, f = new Map()); let n = 0; for (let i = 0; i < s.length; i++) { const c = s.charCodeAt(i); let x = f.get(c); if (x === undefined) f.set(c, x = width(font, s[i])); n += x } return n }

// ---- a workbook, drawn by the engine

const DATES = f => /[dmyhs]/i.test(f.replace(/"[^"]*"|\\.|\[[^\]]*\]/g, ''))
const engine = () => { prepare('xlsx_parser_bg.wasm'); return Promise.all([import('./silurus/xlsx.mjs'), import('./silurus/grid-geometry-yvWZvfnR.js')]) }
warm(async () => { const [{ fontFiles, XlsxWorkbook }] = await engine(), { tinySheet } = await import('./filet-tiny.js'), w = await XlsxWorkbook.load(tinySheet(), { fonts: office(fontFiles) }); await w.renderViewport(document.createElement('canvas'), 0, { row: 1, col: 1, rows: 8, cols: 4 }, { width: 300, height: 200, dpr: 1, cellScale: 1 }); w.destroy() })
const book = async (options, given) => {
  const [{ fontFiles, XlsxWorkbook }, { t: Grid }] = await engine()
  const w = await XlsxWorkbook.load(given ?? await bytes(), { password: options.password || undefined, fonts: office(fontFiles) }); stamp('parsed')
  const styles = w.parsedWorkbook?.styles, known = new Map()
  const face = ws => ({ size: ws.defaultFontSize ?? 11, name: ws.defaultFontFamily ?? 'Calibri' })
  const dated = id => id >= 14 && id <= 22 || id >= 45 && id <= 47 || DATES(styles?.numFmts?.find(n => n.numFmtId === id || n.id === id)?.formatCode ?? '')
  const looks = new Map(), look = (ws, cell) => { const k = cell.styleIndex ?? 0; let l = looks.get(ws); if (!l) looks.set(ws, l = new Map()); let o = l.get(k); if (!o) l.set(k, o = seen(ws, cell)); return o }
  const seen = (ws, cell) => { const x = styles?.cellXfs?.[cell.styleIndex ?? 0], f = styles?.fonts?.[x?.fontId] ?? face(ws), px = (f.size ?? 11) * 4 / 3; return { px, font: `${f.italic ? 'italic ' : ''}${f.bold ? 700 : 400} ${px}px "${(f.name ?? 'Calibri').replace(/["\\]/g, '')}", Calibri, Carlito, sans-serif`, wrap: !!x?.wrapText, turned: !!x?.textRotation, format: x?.numFmtId ?? 0, dated: dated(x?.numFmtId ?? 0) } }

  /** Everything about a sheet's own sizes and words, once. [gentle] leaves room for a finger meanwhile. */
  const read = async (tab, gentle) => {
    if (known.has(tab)) return known.get(tab)
    const ws = await w.getWorksheet(tab), probe = 16384; let rows = 1, cols = 1
    // a sheet that is one chart and no cells: a single cell of a page's shape, with the chart over all of it
    const bare = !!ws.isChartSheet; if (bare) { ws.isChartSheet = false; ws.showGridlines = false; ws.defaultColWidth = 9; ws.defaultRowHeight = 15; ws.colWidths[1] = 137; ws.rowHeights[1] = 480; for (const c of ws.charts) Object.assign(c, { fromCol: 0, fromColOff: 0, fromRow: 0, fromRowOff: 0, toCol: 1, toColOff: 0, toRow: 1, toRowOff: 0 }) }
    // the engine's own marks for folded rows and columns would push its cells aside
    delete ws.colOutlineLevels; ws.rightToLeft = false; for (const r of ws.rows) if (r.outlineLevel) r.outlineLevel = 0
    const all = new Map(); for (const r of ws.rows) { const m = new Map(); for (const c of r.cells) { m.set(c.col, c); if (c.value.type !== 'empty') { rows = Math.max(rows, r.index); cols = Math.max(cols, c.col) } } all.set(r.index, m) }
    for (const a of [...ws.charts, ...ws.images, ...(ws.shapeGroups ?? [])]) { rows = Math.max(rows, a.toRow + (a.toRowOff > 0)); cols = Math.max(cols, a.toCol + (a.toColOff > 0)) }
    const had = ws.colWidths[probe]; ws.colWidths[probe] = 100
    // one cell drawn has the engine load the fonts and settle the sizes; the sizes are then read from its grid
    await w.renderViewport(document.createElement('canvas'), tab, { row: 1, col: probe, rows: 1, cols: 1 }, { width: 60, height: 40, dpr: 1, freezeRows: 0, freezeCols: 0, cellScale: 1 })
    const at1 = Grid.forWorksheetMeasured(ws, () => w.parsedWorkbook?.layoutMetrics?.maximumDigitWidth ?? 7).axesAtScale(1), one = (a, i) => a.offsetOf(i + 1) - a.offsetOf(i), rect = (row, col) => ({ width: one(at1.col, col), height: one(at1.row, row) })
    const digit = Math.round(rect(1, probe).width / 100), restC = rect(1, 16000).width, restR = rect(1048000, 1).height, reach = (from, far, size) => { let i = from + 1; while ((far -= size(i)) > 0 && i < from + 2000) i++; return i }
    for (const a of [...ws.charts, ...ws.images, ...(ws.shapeGroups ?? [])]) { const cx = a.anchorExtCx || a.nativeExtCx, cy = a.anchorExtCy || a.nativeExtCy; if ((a.editAs === 'oneCell' || a.anchorTag !== undefined) && cx > 0 && cy > 0) { cols = Math.max(cols, reach(a.fromCol, (a.fromColOff + cx) / EMU, i => rect(1, i)?.width ?? restC)); rows = Math.max(rows, reach(a.fromRow, (a.fromRowOff + cy) / EMU, i => rect(i, 1)?.height ?? restR)) } }
    // One placed by its first corner alone may be said to end far past the cell it began in. The cells it lies on can
    // be panned to; only those up to [fitC] and [fitR] are fitted to the screen, or the words would make room for it.
    const fitC = cols, fitR = rows
    for (const a of [...ws.charts, ...ws.images, ...(ws.shapeGroups ?? [])]) { if (a.toColOff > 0) cols = Math.max(cols, reach(a.toCol, a.toColOff / EMU, i => rect(1, i)?.width ?? restC)); if (a.toRowOff > 0) rows = Math.max(rows, reach(a.toRow, a.toRowOff / EMU, i => rect(i, 1)?.height ?? restR)) }
    const natC = Array.from({ length: cols }, (_, i) => rect(1, i + 1).width)
    Grid.invalidate(ws); had === undefined ? delete ws.colWidths[probe] : ws.colWidths[probe] = had
    for (const c in ws.colHidden ?? {}) if (ws.colHidden[c] && c <= cols) natC[c - 1] = 0
    const loC = natC.map(x => Math.min(x, 24)), loR = Array(rows).fill(0), wraps = [], joined = new Map()
    for (const m of ws.mergeCells) for (let r = m.top; r <= Math.min(m.bottom, m.top + 5000); r++) for (let c = m.left; c <= Math.min(m.right, m.left + 500); c++) joined.set(r * 20000 + c, m)
    const longest = new Map(), shapes = new Set()
    // two amounts of one style with as many figures are as wide as each other, and so are two of the same day
    const shape = (c, cell, l) => { const v = cell.value.number, a = Math.abs(v), k = l.dated ? Math.floor(v) % 1461 : l.format === 0 ? String(v).length : figures(a); return c + '|' + (cell.styleIndex ?? 0) + '|' + (v < 0 ? '-' : '') + k }
    let since = performance.now(); for (const [r, m] of all) { if (gentle && performance.now() - since > 12) { await new Promise(r => setTimeout(r)); since = performance.now() } for (const [c, cell] of m) {
      if (cell.value.type === 'empty' || !natC[c - 1]) continue
      const l = look(ws, cell); if (cell.value.type === 'number' && !l.wrap && !l.turned && !joined.has(r * 20000 + c)) { const k = shape(c, cell, l); if (shapes.has(k)) { loR[r - 1] = Math.max(loR[r - 1], Math.ceil(l.px * 1.3) + 1); continue } shapes.add(k) }
      const s = w.cellText(ws, cell); if (!s) continue
      const line = Math.ceil(l.px * 1.3) + 1; if (!l.turned) loR[r - 1] = Math.max(loR[r - 1], line)
      if (joined.has(r * 20000 + c) || l.turned) continue
      const kind = cell.value.type, stiff = kind !== 'text' && kind !== 'shared'
      if (l.wrap && !stiff) { const words = s.split(/\s+/).filter(Boolean).map(x => width(l.font, x)); wraps.push({ r, c, words, space: width(l.font, ' '), line: l.px * 1.3, hard: s.split('\n').length }); loC[c - 1] = Math.max(loC[c - 1], Math.min(WIDE, Math.max(Math.max(...words, 0), Math.min(118, words.reduce((x, y) => x + y, 0) / 2.5)) + 8)); continue }
      // a number has to fit whole; words may run over an empty neighbour, as in Excel
      const near = m.get(c + 1); if (!stiff && (!near || near.value.type === 'empty') && c < cols) continue
      const key = c + l.font, long = longest.get(key) ?? 0, rough = about(l.font, s); if (rough <= long) continue; longest.set(key, rough)
      const wide = width(l.font, s) * 1.04 + 8; loC[c - 1] = Math.max(loC[c - 1], stiff ? wide : Math.min(wide, WIDE, natC[c - 1]))
    } }
    for (const m of joined.values()) for (let r = m.top; r <= Math.min(m.bottom, rows); r++) loR[r - 1] = Math.max(loR[r - 1], restR * .8)
    const natR = loR.map((_, i) => Math.round((ws.rowHeights[i + 1] ?? 0) * 4 / 3))
    for (const r of ws.rows) if (r.index <= rows) { if (r.hidden) natR[r.index - 1] = -1; else if (r.height != null && !natR[r.index - 1]) natR[r.index - 1] = Math.round(r.height * 4 / 3) }
    const own = natR.slice(), loose = new Set(wraps.filter(t => !natR[t.r - 1]).map(t => t.r - 1)); for (let i = 0; i < rows; i++) if (own[i] < 0 || ws.rowHeights[i + 1] === 0) natR[i] = loR[i] = 0; else { if (!natR[i]) natR[i] = Math.max(restR, loR[i]); if (!loR[i]) loR[i] = Math.min(natR[i], restR * .4) }
    for (const t of wraps) if (!own[t.r - 1]) natR[t.r - 1] = Math.max(natR[t.r - 1], Math.ceil(Math.max(t.hard, lines(t.words, t.space, natC[t.c - 1] - 8)) * t.line + 2))
    const o = { bare, rows, cols, fitC, fitR, natC, natR, loC, loR, wraps, restC, restR, digit, loose, pinR: Math.min(ws.freezeRows, rows), pinC: Math.min(ws.freezeCols, cols), all, joined, ws }
    // where charts and pictures are in the file, to be put back over the new sizes
    const across = axis(natC, restC, 1), along = axis(natR, restR, 1), at = (a, i, off) => a.pos(i) + off / EMU
    o.across = across; o.along = along; o.things = [...ws.charts, ...ws.images, ...(ws.shapeGroups ?? [])].map(t => { const x = at(across, t.fromCol, t.fromColOff), y = at(along, t.fromRow, t.fromRowOff), own = t.editAs === 'oneCell' || t.anchorTag !== undefined, cx = t.anchorExtCx || t.nativeExtCx, cy = t.anchorExtCy || t.nativeExtCy, w = own && cx > 0 ? cx / EMU : at(across, t.toCol, t.toColOff) - x, h = own && cy > 0 ? cy / EMU : at(along, t.toRow, t.toRowOff) - y; return { t, x, y, w, h, stretch: !!t.chart } })
    // what lies over cells keeps most of their size, or a picture on empty columns would come out tiny
    for (const { x, y, w, h, stretch } of o.things) { const k = stretch ? .5 : .75; for (let i = across.find(x); i < cols && across.pos(i) < x + w; i++) loC[i] = Math.max(loC[i], natC[i] * k); for (let i = along.find(y); i < rows && along.pos(i) < y + h; i++) loR[i] = Math.max(loR[i], natR[i] * k) }
    known.set(tab, o); return o
  }
  return {
    names: w.sheetNames, hidden: i => w.isHidden(i), read,
    /** Gives sheet [tab] these sizes. */
    size: async (tab, C, R) => {
      const ws = await w.getWorksheet(tab), m = known.get(tab); ws.colWidthRanges = undefined; ws.rightToLeft = false; delete ws.colOutlineLevels
      C.forEach((px, i) => { ws.colWidths[i + 1] = px / m.digit }); R.forEach((px, i) => { ws.rowHeights[i + 1] = px * .75 }); for (const r of ws.rows) if (r.index <= R.length) { r.height = R[r.index - 1] * .75; r.customHeight = true }
      const a = axis(C, m.restC, 1), b = axis(R, m.restR, 1)
      for (const { t, x, y, w, h, stretch } of m.things) {
        const l = carry(x, m.across, a), u = carry(y, m.along, b); let r = carry(x + w, m.across, a), d = carry(y + h, m.along, b)
        // a chart takes the shape of its cells; a picture keeps its own
        if (!stretch && w > 0 && h > 0) { const k = Math.min((r - l) / w, (d - u) / h); r = l + w * k; d = u + h * k }
        const put = (side, p, axis, way) => { const i = axis.find(p); t[side + way] = i; t[side + way + 'Off'] = Math.round((p - axis.pos(i)) * EMU) }
        delete t.editAs; delete t.anchorTag; delete t.anchorExtCx; delete t.anchorExtCy; put('from', l, a, 'Col'); put('to', r, a, 'Col'); put('from', u, b, 'Row'); put('to', d, b, 'Row')
      }
      // the engine works out once where a sheet's cells are, and has to be told that they moved
      Grid.invalidate(ws)
    },
    // the engine draws its own headings first, so the cells begin that much further in
    paint: async (canvas, tab, [c0, c1], [r0, r1], z, wide, high, dpr) => { const l = Math.round(50 * z), u = Math.round(22 * z); await w.renderViewport(canvas, tab, { row: r0 + 1, col: c0 + 1, rows: r1 - r0, cols: c1 - c0 }, { width: wide + l, height: high + u, dpr, freezeRows: 0, freezeCols: 0, cellScale: z }); return [l, u] },
    at: (tab, r, c) => { const m = known.get(tab), cell = m.all.get(r + 1)?.get(c + 1); if (!cell || cell.value.type === 'empty') return { text: '', kind: 'empty', formula: '', stored: '' }
      const v = cell.value, text = w.cellText(m.ws, cell), num = v.type === 'number', stored = num ? String(v.number) : ''
      return { text, kind: num ? look(m.ws, cell).dated ? 'date' : 'number' : v.type === 'bool' || v.type === 'error' ? v.type : 'text', formula: cell.formula ? '=' + cell.formula.replace(/^=/, '') : '', stored: stored === text ? '' : stored } },
    texts: async (tab, f) => { const m = await read(tab); let n = 0; for (const [r, row] of m.all) { for (const [c, cell] of row) if (cell.value.type !== 'empty') f(w.cellText(m.ws, cell), r - 1, c - 1); if (++n % 400 === 0 && await f.rest()) return } },
    close: () => w.destroy(),
  }
}

// ---- a text table, drawn here: exactly the letters in the file, nothing read into them

const plain = async options => {
  const text = decode(await bytes(), options.encoding), T = table(text, options.between || between(text)), cols = Math.max(1, T.reduce((a, r) => Math.max(a, r.length), 0)), rows = Math.max(1, T.length), PX = 13; stamp('parsed')
  const font = b => `${b ? 500 : 400} ${PX}px system-ui, sans-serif`, one = s => s.replace(/\s*[\r\n]+\s*/g, ' ⏎ '), BREAKS = /[\r\n]/, top = font(true), rest = font(false)
  const loC = Array(cols).fill(30), natC = Array(cols).fill(48), long = Array(cols).fill(0), longN = Array(cols).fill(0)
  T.forEach((r, i) => r.forEach((s, c) => { const num = i > 0 && amount(s), had = num ? longN : long; if (!s) return; const f = i ? rest : top, t = s.length > 400 || BREAKS.test(s) ? one(s.slice(0, 400)) : s, e = about(f, t); if (e <= had[c]) return; had[c] = e; const x = width(f, t) + 14; natC[c] = Math.max(natC[c], Math.min(x, WIDE)); loC[c] = Math.max(loC[c], num ? x : Math.min(x, 118)); natC[c] = Math.max(natC[c], loC[c]) }))
  const m = { rows, cols, natC, natR: Array(rows).fill(27), loC, loR: Array(rows).fill(21), wraps: [], restC: 64, restR: 27, pinR: rows > 1 ? 1 : 0, pinC: 0, joined: new Map() }
  const k = options.colours; let C, R
  const paint = (canvas, _, [c0, c1], [r0, r1], z, wide, high, dpr) => {
    const g = canvas.getContext('2d', { alpha: false }), a = axis(C, m.restC, z), b = axis(R, m.restR, z), px = PX * z, x = a.pos(c0), y = b.pos(r0)
    canvas.width = Math.round(wide * dpr); canvas.height = Math.round(high * dpr); g.setTransform(dpr, 0, 0, dpr, 0, 0); g.textBaseline = 'middle'
    for (let r = r0; r < r1; r++) {
      const t = b.pos(r) - y, tall = b.size(r), head = r < m.pinR; if (!tall) continue; g.fillStyle = head ? k.raised : k.paper; g.fillRect(0, t, wide, tall); g.fillStyle = k.ink; g.font = font(head).replace(PX + 'px', px + 'px')
      for (let c = c0; c < c1; c++) { const l = a.pos(c) - x, w = a.size(c), s = T[r]?.[c]; if (!s || !w) continue
        // cutting is dear, and only words that may reach past their cell need it
        const right = !head && amount(s), at = right ? l + w - 7 * z : l + 7 * z, cut = s.length * px > w - 14 * z; if (cut) { g.save(); g.beginPath(); g.rect(l, t, w - 1, tall); g.clip() }
        g.textAlign = right ? 'right' : 'left'; g.fillText(one(s.slice(0, 600)), at, t + tall / 2); if (cut) g.restore() }
      g.fillStyle = k.line; g.fillRect(0, t + tall - 1, wide, 1)
    }
    g.fillStyle = k.line; for (let c = c0; c < c1; c++) if (a.size(c)) g.fillRect(a.pos(c + 1) - x - 1, 0, 1, high)
    return [0, 0]
  }
  return { names: [''], hidden: () => false, read: async () => m, size: async (_, c, r) => { C = c; R = r }, paint,
    at: (_, r, c) => { const s = T[r]?.[c] ?? ''; return { text: s, kind: s ? 'text' : 'empty', formula: '', stored: '' } }, texts: async (_, f) => { for (let r = 0; r < rows; r++) { T[r]?.forEach((x, c) => f(x, r, c)); if (r % 4000 === 3999 && await f.rest()) return } }, close() {} }
}

// ---- the view over either of them

page(async options => {
  for (const [k, v] of Object.entries(options.colours)) document.documentElement.style.setProperty('--' + k, v)
  // A long workbook comes with a copy of its first rows (the app cuts it, SheetCut). They are shown and can be used
  // while the whole of it is read, and give way to it where they stand: the row numbers have the room they will need.
  let doc = null, late = false, long = false, came; const ready = new Promise(r => { came = r })
  if (options.first) try { doc = await book(options, Uint8Array.from(atob(options.first), c => c.charCodeAt(0)).buffer); late = long = true } catch { /* the whole one says what is wrong with it */ }
  doc ??= await (options.plain ? plain : book)(options)
  const sheet = $('#sheet'), tops = $('#tops'), sides = $('#sides'), marks = $('#marks')
  const s = { tab: 0, z: 0, x: 0, y: 0, cw: 0, rh: 0, excel: !!options.whole, cell: null, touched: false, under: 0 }
  const sized = m => { const k = MARK.exec(m ?? ''); if (k) Object.assign(s, { z: clamp(+k[1], LEAST, MOST), cw: clamp(+k[2], -1, 1), rh: clamp(+k[3], -1, 1), excel: k[4] === '1', touched: true }) }
  sized(options.mark); sheet.classList.toggle('table', !!options.plain)
  const map = tiles($('#cells'), (canvas, ...range) => doc.paint(canvas, drawn, ...range))
  let m, C, R, A, B, W, H, laid = 0, drawn = -1, G = 22, GH = 18, job = Promise.resolve(), hits = [], hit = -1, looked = 0, shut = false
  const percent = z => Math.round(clamp(z, LEAST, MOST) * 100) / 100
  const measure = () => { GH = m.bare ? 0 : 18; G = m.bare ? 0 : m.rows > 9999 || long ? 36 : m.rows > 999 ? 30 : m.rows > 99 ? 26 : 22; W = Math.max(40, sheet.clientWidth - G); H = Math.max(40, sheet.clientHeight - GH)
    const put = (e, l, t, w, h) => Object.assign(e.style, { left: l + 'px', top: t + 'px', width: w + 'px', height: h + 'px' }); put($('#corner'), 0, 0, G, GH); put(tops, G, 0, W, GH); put(sides, 0, GH, G, H); put($('#cells'), G, GH, W, H); put(marks, G, GH, W, H) }

  /** The sizes at zoom [z], at 100%: the file's own, or poured over the screen. */
  const fit = z => {
    if (s.excel) return [m.natC, m.natR]
    const up = a => a.map(x => x * z), nC = m.fitC ?? m.cols, nR = m.fitR ?? m.rows, lc = up(m.loC.slice(0, nC)), full = slide(pour(up(m.natC.slice(0, nC)), lc, W, 3.4), lc, s.cw), c = [...whole(full, z, s.cw ? 0 : W, lc), ...m.natC.slice(nC)]
    const least = m.loR.slice(); for (const t of m.wraps) if (m.natR[t.r - 1]) least[t.r - 1] = Math.max(least[t.r - 1], Math.ceil(Math.max(t.hard, lines(t.words, t.space, c[t.c - 1] - 8)) * t.line + 3))
    const lr = up(least.slice(0, nR)), r = whole(slide(pour(up(m.natR.slice(0, nR).map((x, i) => m.loose?.has(i) ? least[i] : x)), lr, H, 1.9), lr, s.rh), z, s.rh ? 0 : H, lr); return [c, nR < m.rows ? [...r, ...m.natR.slice(nR)] : r]
  }
  const sum = a => a.reduce((x, y) => x + y, 0)
  const opening = () => { if (s.excel) return options.whole ? 1 : percent(Math.min(1, W / Math.max(1, sum(m.natC.slice(0, m.fitC ?? m.cols))))); const least = m.loR.slice(); for (const t of m.wraps) least[t.r - 1] = Math.max(least[t.r - 1], lines(t.words, t.space, m.loC[t.c - 1] - 8) * t.line + 3); return percent(Math.floor(start(sum(m.loC.slice(0, m.fitC ?? m.cols)), sum(least.slice(0, m.fitR ?? m.rows)), W, H) * 100) / 100) }
  const lay = () => { A = axis(C, m.restC, s.z); B = axis(R, m.restR, s.z); laid++; map.lay(A, B, m.pinC, m.pinR, W, H) }
  const hold = () => { s.x = clamp(Math.round(s.x), 0, Math.max(0, A.all - W)); s.y = clamp(Math.round(s.y), 0, Math.max(0, B.all - H + (B.all > H ? s.under : 0))) }

  // a point on the screen as a spot in the cells, so a change of sizes can put it back
  const spot = (px, py) => { const f = (a, p, off, pin) => { const q = p < a.pos(pin) ? p : p + off, i = a.find(Math.max(0, q)); return [i, (q - a.pos(i)) / Math.max(1, a.size(i)), p] }; return [f(A, px, s.x, m.pinC), f(B, py, s.y, m.pinR)] }
  const back = ([a, b]) => { if (a[0] >= m.pinC) s.x = A.pos(a[0]) + A.size(a[0]) * a[1] - a[2]; if (b[0] >= m.pinR) s.y = B.pos(b[0]) + B.size(b[0]) * b[1] - b[2] }

  // the first cell that moves: what stays put when the screen turns
  const corner = () => A ? [A.pos(m.pinC) + 1, B.pos(m.pinR) + 1] : null

  const pool = (e, n) => { while (e.children.length < n) e.append(document.createElement('i')); for (let i = n; i < e.children.length; i++) e.children[i].style.display = 'none'; return e.children }
  /** The letters or numbers along an edge: written for more than the screen, then only slid, until a pan leaves what is written. */
  const heads = (e, across, word) => {
    const make = (c, to) => { const d = document.createElement('div'); d.className = c; to.append(d); return d }, fixed = make('clip', e), clip = make('clip', e), run = make('run', clip), side = across ? 'left' : 'top', size = across ? 'width' : 'height', move = p => `translate${across ? 'X' : 'Y'}(${p}px)`; let was = '', from = 0, to = -1, base = 0
    const fill = (into, list, on) => { const p = pool(into, list.length); list.forEach(([i, at, n], q) => { const t = p[q], y = t.style; y.display = ''; y.transform = move(at); y[size] = n + 'px'; if (!across) { y.lineHeight = n + 'px'; y.fontSize = Math.min(10, n * .8) + 'px' } t.className = on && i >= on[0] && i <= on[1] ? on[2] ? 'all' : 'on' : ''; t.textContent = !across && n < 8 && i % 2 ? '' : word(i) }) }
    const cells = (a, i, end, less) => { const o = []; for (; a.pos(i) < end; i++) if (a.size(i)) o.push([i, a.pos(i) - less, a.size(i)]); return o }
    return (a, off, pin, room, on) => {
      const edge = a.pos(pin), key = laid + '|' + on + '|' + room, first = off + edge, last = off + room
      if (key !== was) { was = key; to = -1; fixed.style[size] = Math.min(room, edge) + 'px'; clip.style[side] = edge + 'px'; clip.style[size] = Math.max(0, room - edge) + 'px'; fill(fixed, cells(a, 0, Math.min(room, edge), 0), on) }
      if (first < from || last > to) { const i = Math.max(pin, a.find(Math.max(edge, first - room / 2))); from = i === pin ? edge : a.pos(i); base = from; to = last + room / 2; fill(run, cells(a, i, to, base), on) }
      run.style.transform = move(base - first)
    }
  }
  const across = heads(tops, true, letters), along = heads(sides, false, i => i + 1)
  const joined = (r, c) => { const g = m.joined.get((r + 1) * 20000 + c + 1); return g ? [g.top - 1, g.left - 1, Math.min(g.bottom, 1048576), g.right] : [r, c, r + 1, c + 1] }
  const boxOf = (r, c) => { const [t, l, b, e] = joined(r, c), dx = l < m.pinC ? 0 : s.x, dy = t < m.pinR ? 0 : s.y; const x = A.pos(l) - dx, y = B.pos(t) - dy, w = A.pos(e) - A.pos(l), h = B.pos(b) - B.pos(t), cx = dx || l >= m.pinC ? Math.max(0, A.pos(m.pinC) - x) : 0, cy = dy || t >= m.pinR ? Math.max(0, B.pos(m.pinR) - y) : 0; return cx >= w || cy >= h || x > W || y > H ? null : [x, y, w, h, cx, cy] }
  const paint = () => {
    const g_ = sel && area(); across(A, s.x, m.pinC, W, g_ ? [g_[1], g_[3], sel.kind === 'columns' || sel.kind === 'sheet'] : s.cell && [s.cell[1], s.cell[1]]); along(B, s.y, m.pinR, H, g_ ? [g_[0], g_[2], sel.kind === 'rows' || sel.kind === 'sheet'] : s.cell && [s.cell[0], s.cell[0]])
    const o = []; hits.forEach((h, i) => { if (h[0] === s.tab) o.push([h[1], h[2], i === hit ? 'now' : '']) }); if (s.cell) o.push([...s.cell, 'on'])
    if (!o.length && !sel && !marks.children.length) return
    const list = o.map(q => [boxOf(q[0], q[1]), q[2]]).filter(q => q[0]); if (sel) { const q = areaBox(); if (q) list.push([[q[0], q[1], q[2] - q[0], q[3] - q[1], 0, 0], 'pick']) } const e = pool(marks, list.length); list.forEach(([q, name], i) => { e[i].className = name; e[i].style.cssText = `transform:translate(${q[0]}px,${q[1]}px);width:${q[2]}px;height:${q[3]}px;clip-path:inset(${q[5]}px 0 0 ${q[4]}px)` })
  }
  // ---- selecting: cells from one to another, whole columns, whole rows, or everything the sheet has

  let sel = null, last = null, creep = 0
  const area = () => { const k = sel.kind, r = [sel.a[0], sel.b[0]].sort((a, b) => a - b), c = [sel.a[1], sel.b[1]].sort((a, b) => a - b), all = k === 'sheet'; let g = [all || k === 'columns' ? 0 : r[0], all || k === 'rows' ? 0 : c[0], all || k === 'columns' ? m.rows - 1 : r[1], all || k === 'rows' ? m.cols - 1 : c[1]]
    // joined cells are taken whole, and may bring others with them
    if (k === 'cells' && m.joined.size && (g[2] - g[0]) * (g[3] - g[1]) < 20000) for (let more = true; more;) { more = false; for (let i = g[0]; i <= g[2]; i++) for (let j = g[1]; j <= g[3]; j++) { const [t, l, b, e] = joined(i, j); if (t < g[0] || l < g[1] || b - 1 > g[2] || e - 1 > g[3]) { g = [Math.min(t, g[0]), Math.min(l, g[1]), Math.max(b - 1, g[2]), Math.max(e - 1, g[3])]; more = true } } }
    return g }
  // what of a stretch of cells is in sight: frozen ones stand, the rest slides under them
  const stretch = (a, from, to, off, pin, room, open) => { const edge = a.pos(pin), lo = from < pin ? a.pos(from) : Math.max(edge, a.pos(from) - off), hi = open ? room : to < pin ? a.pos(to + 1) : Math.max(edge, a.pos(to + 1) - off); return hi <= lo || lo >= room ? null : [lo, hi] }
  const areaBox = () => { const g = area(), a = stretch(A, g[1], g[3], s.x, m.pinC, W, sel.kind === 'rows' || sel.kind === 'sheet'), b = stretch(B, g[0], g[2], s.y, m.pinR, H, sel.kind === 'columns' || sel.kind === 'sheet'); return a && b ? [a[0], b[0], a[1], b[1]] : null }
  const showPick = swapped => { paint(); const g = area(), q = areaBox(), w = sheet.clientWidth, h = sheet.clientHeight, more = { r0: g[0], c0: g[1], r1: g[2], c1: g[3], swapped: !!swapped }; if (!q) return picked(sel.kind, null, null, [0, 0, w, h], w, h, more)
    const t = q[0] + G, u = q[1] + GH, e = Math.min(q[2], W) + G, d = Math.min(q[3], H) + GH, top = g[0] < m.pinR || B.pos(g[0]) - s.y >= B.pos(m.pinR), left = g[1] < m.pinC || A.pos(g[1]) - s.x >= A.pos(m.pinC); picked(sel.kind, top && left ? [t, u, 0] : null, q[2] <= W + 1 && q[3] <= H + 1 ? [e, d, 0] : null, [t, u, e, d], w, h, more) }
  const drop = () => { if (!sel) return; sel = null; paint(); unpicked() }
  const cellAt = (x, y) => { const [a, b] = spot(clamp(x, 0, W - 1), clamp(y, 0, H - 1)); return [Math.min(b[0], Math.max(m.rows - 1, 0)), Math.min(a[0], Math.max(m.cols - 1, 0))] }
  // what reaches past the first rows waits for the rest, or less than was asked for would be copied
  const take = async (kind, r, c) => { if (late && (kind === 'columns' || kind === 'sheet')) await ready; if (shut) return; s.cell = null; sel = { kind, a: [r, c], b: [r, c] }; showPick() }
  const holdAt = (x, y) => { if (x < 0 || y < 0) return head_(x, y); const [r, c] = cellAt(x, y), [t, l, b, e] = joined(r, c); take('cells', t, l); if (b - t > 1 || e - l > 1) { sel.b = [b - 1, e - 1]; showPick() } }
  // a tap on a letter, a number, or the corner where they meet
  const head_ = (x, y) => x < 0 && y < 0 ? take('sheet', 0, 0) : y < 0 ? take('columns', 0, cellAt(x, 0)[1]) : take('rows', cellAt(0, y)[0], 0)
  const step = () => { const [end, x, y] = last; if (!sel.still) { const g = area(); sel.still = end ? [g[0], g[1]] : [g[2], g[3]]; sel.end = end } sel.a = sel.still; sel.b = cellAt(x, y); const over = (sel.kind === 'columns' ? 0 : sel.b[0] - sel.a[0]) || (sel.kind === 'rows' ? 0 : sel.b[1] - sel.a[1]); showPick(over && (over > 0) !== sel.end) }
  // a corner held at the edge brings more of the sheet, for as long as it is held there
  const crawl = () => { creep = 0; if (!sel || !last || shut) return; const [, x, y] = last, by = (p, room, pin) => p > room - 26 ? 9 : p < pin + 14 ? -9 : 0, dx = by(x, W, A.pos(m.pinC)), dy = by(y, H, B.pos(m.pinR)), ox = s.x, oy = s.y; if (dx || dy) { s.x += dx; s.y += dy; hold(); if (s.x !== ox || s.y !== oy) { map.place(s.z, s.x, s.y); step() } creep = requestAnimationFrame(crawl) } }
  const reach = (end, x, y, done) => { if (!sel) return; last = [end, x - G, y - GH]; step(); if (done) { sel.still = null; last = null; cancelAnimationFrame(creep); creep = 0; showPick() } else if (!creep) creep = requestAnimationFrame(crawl) }
  /** The cells as they are shown, hidden ones left out, for a sheet to take back as cells. */
  const taken = () => { if (!sel) return ''; const g = area(), rows = []; let n = 0
    for (let i = g[0]; i <= Math.min(g[2], m.rows - 1) && n < LETTERS; i++) { if (!B.size(i)) continue; const line = []; for (let j = g[1]; j <= Math.min(g[3], m.cols - 1); j++) { if (!A.size(j)) continue; const [t, l] = joined(i, j), v = t === i && l === j ? doc.at(s.tab, i, j).text : ''; line.push(v); n += v.length + 1 } rows.push(line) }
    return tabbed(rows).slice(0, LETTERS) }

  const tell = () => { const r = B.find(s.y + B.pos(m.pinR)), c = A.find(s.x + A.pos(m.pinC)), most = Math.max(0, B.all - H); saySoon('place', { item: r, within: clamp((s.y + B.pos(m.pinR) - B.pos(r)) / Math.max(1, B.size(r)), 0, 1), part: s.tab, column: c, whole: most ? clamp(s.y / most, 0, 1) : 0, mark: [s.z, +s.cw.toFixed(2), +s.rh.toFixed(2), s.excel ? 1 : 0].join('|'), top: s.y <= 0 && s.x <= 0, end: !late && s.y >= most && most > 0 }) }
  // where it is gets told once it rests: the app does work of its own for every report, and a pan needs that time
  let due = false, rest; const move = () => { hold(); moved(); if (sel) moving(sel.kind); if (due) return; due = true; requestAnimationFrame(() => { due = false; if (shut) return; map.place(s.z, s.x, s.y); paint(); clearTimeout(rest); rest = setTimeout(() => { if (shut) return; tell(); if (sel) showPick() }, 120) }) }

  // One change of sizes at a time; whatever was asked for meanwhile is in the state by the time the next one starts.
  let wanted = 0; const refit = (keep, before) => { const mine = ++wanted; return job = job.then(async () => {
    if (shut || mine !== wanted && !before) return; const from = keep && A ? spot(...keep) : null; await before?.()
    // if it's slow at least say it's slow
    const slow = setTimeout(() => say('count', { all: false }), 350); try { [C, R] = fit(s.z); lay(); if (from) back(from); hold(); const other = s.tab !== drawn; await doc.size(s.tab, C, R); if (shut) return; drawn = s.tab; await map.renew(s.z, s.x, s.y, other); if (shut) return; map.place(s.z, s.x, s.y); paint(); tell(); if (sel) showPick() } finally { clearTimeout(slow); say('count', { all: !late }) }
  }).catch(failed) }
  const open = async (tab, where) => { stop(); s.cell = null; if (sel) { sel = null; unpicked() } await refit(null, async () => { s.tab = tab; m = await doc.read(tab); measure(); if (!(s.touched && s.z)) s.z = opening(); s.x = s.y = 0; [C, R] = fit(s.z); lay(); if (where) { s.x = A.pos(where[1]) - A.pos(m.pinC); s.y = B.pos(where[0]) - B.pos(m.pinR) + B.size(where[0]) * (where[2] ?? 0) } }) }

  // ---- fingers
  const zoom = (z, px, py) => { z = percent(z); if (z === s.z) return; const from = spot(px, py); s.z = z; s.touched = true; lay(); back(from); move() }
  const down = new Map(); let g = null, tapped = null, fling = 0, holding = 0
  const stop = () => { cancelAnimationFrame(fling); fling = 0 }
  // asked for once a touch: asking lays the page out again
  let frameAt; const point = e => { const r = frameAt ??= sheet.getBoundingClientRect(); return [e.clientX - r.left - G, e.clientY - r.top - GH] }
  const mid = () => { const [a, b] = [...down.values()]; return b ? [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2, Math.hypot(a[0] - b[0], a[1] - b[1])] : [a[0], a[1], 0] }
  const begin = () => { const [x, y, d] = mid(); g = { x, y, d, z: s.z, sx: s.x, sy: s.y, moved: g?.moved ?? false, pinched: g?.pinched ?? false, path: [] } }
  sheet.onpointerdown = e => { if (!m || !A) return; const going = !!fling; stop(); if (!down.size) frameAt = undefined; sheet.setPointerCapture(e.pointerId); if (!down.size) g = null; down.set(e.pointerId, point(e)); if (down.size < 3) begin(); if (going) g.moved = true; clearTimeout(holding); if (down.size === 1 && !going) { const [x, y] = point(e); holding = setTimeout(() => { if (g && !g.moved && down.size === 1) { g = null; down.clear(); clearTimeout(tapped); tapped = null; holdAt(x, y) } }, HOLD) } }
  sheet.onpointermove = e => { if (!g || !down.has(e.pointerId)) return; down.set(e.pointerId, point(e)); const [x, y, d] = mid(); if (!g.moved && !g.d && Math.hypot(x - g.x, y - g.y) < STRAY) return; g.moved = true; clearTimeout(holding)
    if (g.d && d) { if (!g.pinched) say('ask'); g.pinched = true; zoom(g.z * d / g.d, x, y); s.x -= x - g.px || 0; s.y -= y - g.py || 0; g.px = x; g.py = y; move(); return }
    s.x = g.sx - (x - g.x); s.y = g.sy - (y - g.y); g.path.push([e.timeStamp, x, y]); if (g.path.length > 6) g.path.shift(); move() }
  sheet.onpointerup = sheet.onpointercancel = e => { clearTimeout(holding); if (!down.delete(e.pointerId) || !g) return; if (down.size) return begin(); const last = g, [x, y] = point(e); g = null
    if (last.pinched) { if (!s.excel) refit([last.px ?? x, last.py ?? y]); return }
    if (last.moved) { const p = last.path[0], q = last.path.at(-1), t = p && q[0] - p[0]; if (e.type === 'pointerup' && t > 8 && e.timeStamp - q[0] < 60) glide((p[1] - q[1]) / t, (p[2] - q[2]) / t); return }
    if (e.type !== 'pointerup') return; if (sel) return drop(); if (x < 0 || y < 0) return head_(x, y)
    if (tapped) { clearTimeout(tapped); tapped = null; say('ask'); const o = opening(); zoom(s.z < o * 1.12 ? o * 1.8 : o, x, y); if (!s.excel) refit([x, y]); return }
    tapped = setTimeout(() => { tapped = null; pick(x, y) }, 230) }
  const glide = (vx, vy) => { let was = performance.now(); if (options.still || Math.hypot(vx, vy) < .15) return; const go = t => { const d = Math.min(40, t - was); was = t; const x = s.x, y = s.y; s.x += vx * d; s.y += vy * d; move(); const f = Math.exp(-d / 325); vx *= f; vy *= f; if (Math.hypot(vx, vy) > .03 && (s.x !== x || s.y !== y || d === 0)) fling = requestAnimationFrame(go); else fling = 0 }; fling = requestAnimationFrame(go) }
  let calm; sheet.addEventListener('wheel', e => { e.preventDefault(); frameAt = undefined; if (!A) return; if (e.ctrlKey) { const [x, y] = point(e); zoom(s.z * (e.deltaY < 0 ? 1.1 : 1 / 1.1), x, y); clearTimeout(calm); calm = setTimeout(() => { if (!s.excel) refit([x, y]) }, 200) } else { s.x += e.shiftKey ? e.deltaY : e.deltaX; s.y += e.shiftKey ? 0 : e.deltaY; move() } }, { passive: false })
  const pick = (x, y) => {
    const [a, b] = spot(x, y), [r, c] = joined(b[0], a[0]), o = doc.at(s.tab, r, c); s.cell = [r, c]; paint(); say('cell', { part: s.tab, row: r, column: c, text: o.text.slice(0, 3900), kind: o.kind, formula: o.formula.slice(0, 1900), stored: o.stored.slice(0, 300) })
  }

  // ---- finding
  const found = more => say('found', { count: hits.length, at: hit + 1, more: !!more })
  const see = async () => { const [tab, r, c] = hits[hit]; if (tab !== s.tab) await open(tab); const q = boxOf(r, c); if (!q || q[4] || q[5] || q[0] + Math.min(q[2], W / 2) > W || q[1] + q[3] > H - s.under) { if (c >= m.pinC) s.x = A.pos(c) - A.pos(m.pinC) - (W - A.pos(m.pinC)) / 4; if (r >= m.pinR) s.y = B.pos(r) - B.pos(m.pinR) - (H - B.pos(m.pinR)) / 3 } move(); found() }
  const tabs = doc.names.map((_, i) => i).filter(i => !doc.hidden(i))

  await open(tabs.includes(options.part) ? options.part : tabs[0] ?? 0, options.item || options.column ? [options.item ?? 0, options.column ?? 0, options.within] : null)
  let first = true, was = [0, 0]; new ResizeObserver(() => { const now = [sheet.clientWidth, sheet.clientHeight]; if (first) { first = false; was = now; return } if (now[0] === was[0] && now[1] === was[1]) return; was = now; const o = s.touched ? 0 : 1; refit(corner(), async () => { measure(); if (o) s.z = opening() }) }).observe(sheet)
  sayContents(tabs.map(i => ({ title: doc.names[i].slice(0, 120), mark: String(i) }))); say('shown', { pages: tabs.length })
  /** The whole takes the place of its first rows once no finger is on them, with the same cell in the corner. */
  const rest_ = async () => {
    say('count', { all: false }); await frame(); await frame()
    const all = await book(options); if (shut) return all.close()
    let at = -1; while (at !== s.tab) { at = s.tab; await all.read(at, true); while (!shut && (down.size || fling || last)) await frame() }
    if (shut) return all.close()
    await refit(corner(), async () => { if (s.tab !== at) await all.read(s.tab); const old = doc; doc = all; late = false; m = await all.read(s.tab); measure(); old.close() }); came()
  }
  if (late) rest_().catch(e => { late = false; came(); failed(e, true) })

  return {
    tab: i => { if (tabs.includes(i) && i !== s.tab) { Object.assign(s, { touched: false, cw: 0, rh: 0, excel: !!options.whole }); return open(i) } },
    size: (z, done) => { zoom(z, W / 2, H / 3); if (done && !s.excel) return refit([W / 2, H / 3]) },
    columns: v => { s.cw = clamp(v, -1, 1); if (!s.excel) return refit([W / 2, H / 3]) }, rows: v => { s.rh = clamp(v, -1, 1); if (!s.excel) return refit([W / 2, H / 3]) },
    excel: on => { Object.assign(s, { excel: !!on, cw: 0, rh: 0, touched: false }); return refit(corner(), async () => { s.z = opening() }) },
    /** To a kept place: its sheet, row and column, at the sizes it had. */
    visit: async (part, r, c, mark) => { if (late && r > 100) await ready; sized(mark); return open(tabs.includes(part) ? part : s.tab, [r, c]) },
    go: (r, c) => { s.x = A.pos(c) - A.pos(m.pinC); s.y = B.pos(r) - B.pos(m.pinR); move() }, clear: () => { s.cell = null; paint() }, under: n => { s.under = n; move() },
    find: async w => {
      const mine = ++looked, q = w.toLowerCase(); hits = []; hit = -1
      if (late && q) { found(true); await ready; if (mine !== looked) return }
      const land = async () => { const r = B.find(s.y + B.pos(m.pinR)), k = hits.findIndex(h => h[0] === s.tab && h[1] >= r); hit = k < 0 ? 0 : k; await see() }
      if (q) for (const t of tabs) {
        const f = (x, r, c) => { if (hits.length < HITS && x.toLowerCase().includes(q)) hits.push([t, r, c]) }
        // a long sheet is read a part at a time, so a drag goes on meanwhile; true ends it
        f.rest = async () => { found(true); await new Promise(r => setTimeout(r)); return mine !== looked || hits.length >= HITS }
        await doc.texts(t, f); if (mine !== looked) return
        if (hits.length >= HITS) break
      }
      if (hits.length) await land(); else { paint(); found() }
    },
    next: () => { if (hits.length) { hit = (hit + 1) % hits.length; return see() } }, previous: () => { if (hits.length) { hit = (hit - 1 + hits.length) % hits.length; return see() } },
    hold: (x, y) => holdAt(x * sheet.clientWidth - G, y * sheet.clientHeight - GH), reach: (end, x, y, done) => reach(end, x * sheet.clientWidth, y * sheet.clientHeight, done), all: () => take('sheet', 0, 0), unpick: () => drop(), taken,
    close: () => { shut = true; stop(); map.close(); doc.close() },
    ...(options.check ? { check: () => ({ z: s.z, x: s.x, y: s.y, wide: [A.all, W], high: [B.all, H], pieces: map.count() }) } : {}),
  }
})
