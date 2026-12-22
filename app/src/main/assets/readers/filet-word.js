// A Word document as its pages. The first of them come from a copy with only the first blocks in it (the app
// decides whether that is safe for this file), and the whole document takes their place when it is laid out.
import { DocxScrollViewer } from './silurus/docx.mjs'
import { failed, page, say, saySoon, whole } from './filet-page.js'

page(async options => {
  const box = document.querySelector('#pages')
  document.documentElement.style.setProperty('--ground', options.ground)
  let now = null, count = 0, gone = false

  const viewer = async (bytes, waiting) => {
    const at = document.createElement('div'); at.className = waiting ? 'waiting' : ''; box.append(at)
    const v = new DocxScrollViewer(at, {
      math: options.maths ? (await import('./silurus/math.mjs')).math : undefined,
      password: options.password || undefined, mode: options.worker && !options.maths ? 'worker' : 'main',
      progressiveLayout: true, sliceLayout: true, enableTextSelection: true, background: options.ground, gap: 6,
      onError: e => { if (now?.v === v) failed(e) },
      onHyperlinkClick: t => { if (t.kind === 'external') say('link', { address: t.url }); else jump(t.ref) },
      onVisiblePageChange: () => { if (now?.v === v) place() },
    })
    try { await v.load(bytes) } catch (e) { v.destroy(); at.remove(); throw e }
    return { v, at }
  }
  const found = m => say('found', { count, at: m && count ? m.matchIndex + 1 : 0 })
  // A link inside the document: its bookmark's page, once the layout knows it.
  const jump = ref => { const i = now?.v.document?.getBookmarkPage?.(ref); if (i >= 0) now.v.scrollToPage(i) }
  const drop = one => { one?.v.destroy(); one?.at.remove() }
  const scroller = one => [...one.at.querySelectorAll('*')].find(e => e.scrollHeight > e.clientHeight + 8 && /auto|scroll/.test(getComputedStyle(e).overflowY)) ?? one.at
  const share = one => { const s = scroller(one), most = s.scrollHeight - s.clientHeight; return most > 0 ? Math.min(1, Math.max(0, s.scrollTop / most)) : 0 }
  const place = () => {
    if (!now) return
    const s = scroller(now), pages = Math.max(1, now.v.pageCount), high = s.scrollHeight / pages, i = Math.min(pages - 1, Math.floor(s.scrollTop / high))
    saySoon('place', { item: i, within: Math.min(1, Math.max(0, s.scrollTop / high - i)), whole: share(now), top: s.scrollTop < 8, end: now.all && s.scrollTop + s.clientHeight >= s.scrollHeight - 8 })
  }

  const bytes = options.first ? Uint8Array.from(atob(options.first), c => c.charCodeAt(0)).buffer : null
  if (bytes) {
    now = await viewer(bytes, false); now.all = false
    say('shown', { pages: Math.max(1, now.v.pageCount - 1) })
  }
  const full = await viewer(await whole(), !!now)
  if (gone) return drop(full)
  if (now) {
    // The same page at the same height in it: both copies lay these pages out alike, or there is no first copy.
    const s = scroller(now), y = s.scrollTop
    await full.v.waitUntilLayoutComplete?.()
    full.at.className = ''; scroller(full).scrollTop = y
    const old = now; now = full; drop(old)
  } else now = full
  scroller(now).addEventListener('scroll', place, { passive: true })
  now.all = !!now.v.layoutComplete
  say('shown', { pages: now.v.pageCount })
  const done = async () => { await now.v.waitUntilLayoutComplete?.(); now.all = true; say('count', { pages: now.v.pageCount, all: true }); place() }
  done().catch(failed)

  return {
    go: (item, within = 0) => { const s = scroller(now); s.scrollTop = (item + within) * s.scrollHeight / Math.max(1, now.v.pageCount) },
    zoom: scale => now.v.setScale(scale),
    fit: () => now.v.fitWidth(),
    find: async words => { count = 0; if (words) count = (await now.v.findText(words)).length; else now.v.clearFind(); found(count ? await now.v.findNext() : null) },
    next: async () => found(await now.v.findNext()),
    previous: async () => found(await now.v.findPrev()),
    close: () => { gone = true; drop(now); now = null },
  }
})
