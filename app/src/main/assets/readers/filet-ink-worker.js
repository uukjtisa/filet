// Goes in front of an engine's own worker, so that it draws for another paper too. What is sent before the engine is
// there is kept for it.
import { wear } from './filet-ink.js'
const q = new URL(self.location.href).searchParams, held = [], hold = e => { held.push(e); e.stopImmediatePropagation() }
self.addEventListener('message', hold)
wear(q.get('paper'), q.get('ink'))
await import(q.get('then'))
self.removeEventListener('message', hold)
for (const e of held) self.dispatchEvent(new MessageEvent('message', { data: e.data, ports: [...e.ports] }))
