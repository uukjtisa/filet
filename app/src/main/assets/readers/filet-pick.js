// What selecting has in common in every page. The app draws the handles and the bar, and does the pointing where the
// page doesn't; the page knows what is under a finger, marks it, and says where the marks begin and end.
import { say, saySoon } from './filet-page.js'

/** The most letters handed over: the clipboard goes through a channel that takes a megabyte for all of Android. */
export const MOST = 300000
/** How long a finger holds still before it selects, and how far it may stray meanwhile. */
export const HOLD = 480, STRAY = 8

const share = v => Math.max(0, Math.min(1, v))
const words = typeof Intl.Segmenter === 'function' ? new Intl.Segmenter(undefined, { granularity: 'word' }) : null

/** The word in [text] at letter [at], as from and to, or null on a space or a sign. */
export const wordAt = (text, at) => {
  // a sentence is enough, and a chapter in one piece would take a while
  const from = Math.max(0, at - 200), part = text.slice(from, at + 200)
  const near = i => {
    if (words) { const s = words.segment(part).containing(i - from); return s?.isWordLike ? [from + s.index, from + s.index + s.segment.length] : null }
    // what even is a word
    const is = c => /[\p{L}\p{N}\p{M}'’-]/u.test(c ?? ''); if (!is(text[i])) return null; let a = i, b = i; while (a > 0 && is(text[a - 1])) a--; while (is(text[b])) b++; return [a, b]
  }
  return (at < text.length ? near(at) : null) ?? (at > 0 ? near(at - 1) : null)
}

/** Lines of cells as a sheet takes them back: tabs between, and quotes round one that holds a tab, a quote or a line end. */
export const tabbed = rows => rows.map(r => r.map(s => /[\t\r\n"]/.test(s) ? '"' + s.replaceAll('"', '""') + '"' : s).join('\t')).join('\n')

/**
 * Says where a selection is. [a] and [b] are its ends, as x, y and the height of the line there, or null for one that is
 * out of sight; [box] is all of it that is in sight. In pixels of a page [W] by [H].
 */
export const picked = (kind, a, b, box, W, H, more = {}) => {
  const end = (n, p) => p ? { [n + 'x']: share(p[0] / W), [n + 'y']: share(p[1] / H), [n + 'h']: share(p[2] / H) } : {}
  saySoon('picked', { kind, ...end('a', a), ...end('b', b), a: !!a, b: !!b, left: share(box[0] / W), top: share(box[1] / H), right: share(box[2] / W), bottom: share(box[3] / H), ...more }, 40)
}
export const unpicked = () => saySoon('picked', { kind: 'none' }, 40)
/** Its marks are on the move: the handles wait until they rest. */
export const moving = kind => saySoon('picked', { kind, moving: true }, 40)
