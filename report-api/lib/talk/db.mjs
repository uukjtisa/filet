/**
 * The few Redis commands the conversations need, over Upstash's REST pipeline, and the same in memory for
 * tests and a laptop. One call is one round trip, however many commands it carries.
 */
export function dbFromEnv(env, fetchImpl = fetch) {
  const url = env.KV_REST_API_URL || env.UPSTASH_REDIS_REST_URL;
  const token = env.KV_REST_API_TOKEN || env.UPSTASH_REDIS_REST_TOKEN;
  if (url && token) return upstashDb(url, token, fetchImpl);
  if (env.REPORT_DEV_MEMORY_LIMITER === "1" && env.VERCEL_ENV !== "production") return memoryDb();
  return null;
}

export function upstashDb(url, token, fetchImpl = fetch) {
  const base = url.replace(/\/+$/, "");
  const all = async (...cmds) => {
    if (!cmds.length) return [];
    const res = await fetchImpl(`${base}/pipeline`, {
      method: "POST",
      headers: { authorization: `Bearer ${token}`, "content-type": "application/json" },
      body: JSON.stringify(cmds.map((c) => c.map(String))),
    });
    if (!res.ok) throw new Error(`store answered ${res.status}`);
    const out = await res.json();
    if (!Array.isArray(out) || out.some((r) => r?.error)) throw new Error("store command failed");
    return out.map((r) => r.result ?? null);
  };
  return { all, one: async (...cmd) => (await all(cmd))[0] };
}

export function memoryDb(clock = () => Date.now()) {
  const m = new Map();
  const live = (k) => {
    const e = m.get(k);
    if (e?.exp && e.exp <= clock()) m.delete(k);
    return m.get(k);
  };
  const box = (k, make) => {
    let e = live(k);
    if (!e) m.set(k, (e = { v: make(), exp: 0 }));
    return e.v;
  };
  const range = (a, from, to) => a.slice(from < 0 ? Math.max(0, a.length + from) : from, to < 0 ? a.length + to + 1 : to + 1);
  const sorted = (k) => [...(live(k)?.v ?? new Map())].sort((a, b) => a[1] - b[1] || (a[0] < b[0] ? -1 : 1)).map(([n]) => n);
  const run = {
    GET: (k) => live(k)?.v ?? null,
    SET(k, v, ...o) {
      if (o.includes("NX") && live(k)) return null;
      const ex = o.indexOf("EX");
      m.set(k, { v, exp: ex >= 0 ? clock() + Number(o[ex + 1]) * 1000 : 0 });
      return "OK";
    },
    DEL: (...ks) => ks.filter((k) => live(k) && m.delete(k)).length,
    EXPIRE(k, s) { const e = live(k); if (e) e.exp = clock() + Number(s) * 1000; return e ? 1 : 0; },
    INCRBY(k, by) { const e = live(k) ?? { v: "0", exp: 0 }; e.v = String(Number(e.v) + Number(by)); m.set(k, e); return Number(e.v); },
    HSET(k, ...kv) { const h = box(k, () => new Map()); for (let i = 0; i < kv.length; i += 2) h.set(kv[i], kv[i + 1]); return kv.length / 2; },
    HGET: (k, f) => live(k)?.v.get(f) ?? null,
    HGETALL: (k) => [...(live(k)?.v ?? new Map())].flat(),
    HDEL: (k, ...fs) => fs.filter((f) => live(k)?.v.delete(f)).length,
    HINCRBY(k, f, by) { const h = box(k, () => new Map()); const n = Number(h.get(f) ?? 0) + Number(by); h.set(f, String(n)); return n; },
    ZADD(k, s, n) { box(k, () => new Map()).set(n, Number(s)); return 1; },
    ZREM: (k, ...ns) => ns.filter((n) => live(k)?.v.delete(n)).length,
    ZRANGE: (k, a, b, rev) => { const l = sorted(k); return range(rev ? l.reverse() : l, Number(a), Number(b)); },
    ZCARD: (k) => live(k)?.v.size ?? 0,
  };
  const all = async (...cmds) => cmds.map(([c, ...a]) => run[c](...a.map(String)));
  return { all, one: async (...cmd) => (await all(cmd))[0] };
}

/** A hash as Upstash gives it, a flat list, as an object. */
export const hash = (flat) => {
  const o = {};
  for (let i = 0; flat && i < flat.length; i += 2) o[flat[i]] = flat[i + 1];
  return o;
};
