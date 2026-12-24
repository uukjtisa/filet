#!/usr/bin/env node
// Highlights are found by their words twice over: in the app (MarkFind.kt) and in the pages (filet-marks.js). One table
// of cases is held against both, here for the pages and in MarkFindTest for the app, so the two can't drift: a highlight
// that is found in the text and not on the page would seem to have vanished.
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const TABLE = path.join(ROOT, 'app/src/test/resources/marks/table.json')
const PAGE = path.join(ROOT, 'app/src/main/assets/readers/filet-marks.js')
const KOTLIN = path.join(ROOT, 'app/src/main/java/dev/niccc2007/filet/readers/marks/MarkFind.kt')

const { CONTEXT, letters, onPage } = await import('data:text/javascript;base64,' + fs.readFileSync(PAGE).toString('base64'))

export const problems = (rows, find) => {
  const out = []
  for (const r of rows) {
    const q = find(letters(r.text), { words: r.words, before: r.before, after: r.after })
    const got = q && r.text.slice(...q)
    if (r.from !== undefined ? q?.[0] !== r.from : got !== r.found) out.push(`${r.why}: ${JSON.stringify(got)}${q ? ' at ' + q[0] : ''}`)
  }
  return out
}

const rows = JSON.parse(fs.readFileSync(TABLE, 'utf8'))
if (process.argv.includes('--selftest')) {
  const bad = [() => null, (l, m) => [0, m.words.length], (l, m) => onPage(l, { ...m, before: '', after: '' })].filter(f => !problems(rows, f).length)
  if (bad.length) { console.error(`MARKS SELFTEST FAILED: ${bad.length} wrong finders passed`); process.exit(1) }
  // a page has only a piece of the document: the end of one page and the beginning of the next
  const m = { words: 'rain longest, so the beans go', before: 'keepthe', after: 'therefirst.' }
  const a = 'light and keep the rain longest, so', b = 'the beans go there first. Everything'
  const [x, y] = [a, b].map(t => { const q = onPage(letters(t), { ...m }); return q && t.slice(...q) })
  if (x !== 'rain longest, so' || y !== 'the beans go') { console.error('MARKS SELFTEST FAILED: over two pages', x, y); process.exit(1) }
  console.log('MARKS SELFTEST OK  (3 negative controls, 2 pages)'); process.exit(0)
}
const wrong = problems(rows, onPage)
const kept = /const val CONTEXT = (\d+)/.exec(fs.readFileSync(KOTLIN, 'utf8'))?.[1]
if (+kept !== CONTEXT) wrong.push(`the app keeps ${kept} letters on either side and the pages ${CONTEXT}`)
if (wrong.length) { console.error('MARKS FAILED:\n  - ' + wrong.join('\n  - ')); process.exit(1) }
console.log(`MARKS OK  (${rows.length} cases, the pages find what the app does)`)
