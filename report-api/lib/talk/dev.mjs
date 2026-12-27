import { cleanLine } from "../sanitize.mjs";
import { Refusal } from "../validate.mjs";
import { hash } from "./db.mjs";
import { STORE_MAX, UPLOADS_MONTH, chosen } from "./files.mjs";
import { SPAM } from "./talk.mjs";

/**
 * The developer's side. One key file adds a phone; from then on the phone signs with a key of its own that
 * is on the list here, so a lost one is taken off without touching the others. Private words are sealed for
 * the file's key and opened on the phone: nothing here can read them.
 */
export function devOf({ env, db, hub, talk, reviews, phoneOf, now = () => Date.now() }) {
  const phones = async () => Object.entries(hash(await db.one("HGETALL", "dev:phones"))).map(([id, v]) => ({ id, ...JSON.parse(v) })).filter((p) => !p.until || p.until > now());
  /** The file's key now in force. The settings' one counts until another was made, and again once it is changed there. */
  async function master() {
    const m = JSON.parse((await db.one("GET", "dev:master")) || "null"), set = env.REPORT_DEV_KEY || "";
    return m && m.over === set ? m.key : set;
  }
  const isDev = async (c) => { const p = JSON.parse((await db.one("HGET", "dev:phones", c.who)) || "null"); return !!p && (!p.until || p.until > now()); };
  const sum = async (id) => { const w = JSON.parse((await db.one("GET", `w:${id}`)) || "null"); return w && { id, op: w.op, title: w.title ?? null, words: (w.words ?? "").slice(0, 1_200), n: w.n ?? null, signs: w.signs, self: w.self, at: w.at, who: w.who }; };

  const ops = {
    async desk(c, q) {
      const [waits, revs, priv, people, ph] = await Promise.all([db.one("ZRANGE", "waiting", 0, 59, "REV"), db.one("ZRANGE", "rv:all", 0, 99, "REV"), db.one("ZRANGE", "private", 0, 59, "REV"), reviews.open(0), phones()]);
      const ver = hash(await db.one("HGETALL", "rv:ver")), vers = {};
      for (const [k, v] of Object.entries(ver)) { const [x, f] = k.split("|"); (vers[x] ??= {})[f] = Number(v); }
      return {
        waiting: (await Promise.all(waits.map(sum))).filter(Boolean),
        reviews: (await Promise.all(revs.map(async (who) => { const r = await reviews.of(who); return r.at ? { who, stars: Number(r.stars), show: r.show, like: r.like, wish: r.wish, sealed: r.sealed, typed: r.typed, name: r.name, ver: r.ver, model: r.model, at: Number(r.changed || r.at), was: Number(r.was) || null, shown: !!r.cid, held: r.state === "waiting", signs: r.signs ? JSON.parse(r.signs) : null, asked: r.asked === "1", test: r.test === "1", box: r.box, said: r.said ?? "" } : null; }))).filter(Boolean),
        private: (await Promise.all(priv.map((n) => talk.privateSummary({ ...c, dev: true }, n).catch(() => null)))).filter(Boolean),
        sums: { count: people.count, average: people.average, stars: people.stars, page: people.page }, versions: Object.entries(vers).filter(([, v]) => v.n > 0).map(([v, x]) => ({ ver: v, count: x.n, average: Math.round((x.s / x.n) * 10) / 10 })),
        phones: ph.map((p) => ({ ...p, me: p.id === c.who })),
      };
    },
    async guard() {
      const days = Array.from({ length: 14 }, (_, i) => talk.day(now() - (13 - i) * 86_400_000));
      const m = new Date(now()).toISOString().slice(0, 7);
      const r = await db.all(...days.map((d) => ["HGETALL", `st:${d}`]), ["GET", "strict"], ["GET", "fs"], ["GET", `fu:${m}`], ["HGETALL", "blocked"], ["ZCARD", "waiting"]);
      return { days: days.map((d, i) => ({ day: d, ...Object.fromEntries(Object.entries(hash(r[i])).map(([k, v]) => [k, Number(v)])) })), strict: r[14] ?? "normal", files: { bytes: Number(r[15] ?? 0), most: STORE_MAX, uploads: Number(r[16] ?? 0), mostUploads: UPLOADS_MONTH },
        blocked: Object.entries(hash(r[17])).map(([who, v]) => ({ who, ...JSON.parse(v) })), waiting: r[18] };
    },
    async strict(c, q) { if (!["gentle", "normal", "strict"].includes(q.to)) throw bad("to"); await db.one("SET", "strict", q.to); return { strict: q.to }; },

    /** Yes or no to what waits. A no is remembered for the phone and its network; a yes speaks for the phone. */
    async decide(c, q) {
      const w = JSON.parse((await db.one("GET", `w:${q.id}`)) || "null");
      if (!w) throw new Refusal(404, "not_here", "Somebody was faster: this one is decided.");
      if (q.yes) { const out = await talk.release(q.id); await talk.count("wrong"); return { done: true, ...out }; }
      await talk.forgetWaiting(q.id, w.who);
      if (w.mid) await talk.wipe(`t${w.mid}`);
      await spam(w.who, w.device, w.net);
      return { done: true };
    },

    /** One phone, by its key and by itself, never a network: a school or a mobile network is many people. */
    async block(c, q) {
      const who = q.who ?? JSON.parse((await db.one("GET", `w:${q.id}`)) || "null")?.who ?? (q.n ? await author(q.n, q.m) : null);
      if (!who || who === c.who || (await db.one("HGET", "dev:phones", who))) throw bad("who");
      const p = hash(await db.one("HGETALL", `ph:${who}`));
      await db.all(["HSET", `ph:${who}`, "block", 1], ...(p.device ? [["HSET", `dv:${p.device}`, "block", 1]] : []), ["HSET", "blocked", who, JSON.stringify({ at: now(), device: p.device ?? "", why: cleanLine(q.why ?? "").slice(0, 120), name: cleanLine(q.name ?? "").slice(0, 40) })]);
      // What it has waiting is decided with it.
      for (const id of await db.one("ZRANGE", `ph:${who}:w`, 0, -1)) {
        const w = JSON.parse((await db.one("GET", `w:${id}`)) || "null");
        await talk.forgetWaiting(id, who);
        if (w?.mid) await talk.wipe(`t${w.mid}`);
      }
      return { blocked: who };
    },
    async unblock(c, q) {
      const b = JSON.parse((await db.one("HGET", "blocked", q.who)) || "null");
      await db.all(["HDEL", `ph:${q.who}`, "block"], ...(b?.device ? [["HDEL", `dv:${b.device}`, "block"]] : []), ["HDEL", "blocked", q.who]);
      return { blocked: null };
    },
    /** A public report is spam: the tag hides it from everybody's Filet, closes it, and is held against its phone. */
    async spam(c, q) {
      const i = await hub.issue(q.n), who = await db.one("HGET", `th:${q.n}`, "by");
      const labels = i.labels.filter((l) => l !== SPAM);
      await hub.change(q.n, q.yes ? { labels: [...labels, SPAM], state: "closed", state_reason: "not_planned" } : { labels, state: "open" });
      if (who) q.yes ? await spam(who, await db.one("HGET", `ph:${who}`, "device")) : await db.all(["HDEL", `ph:${who}`, "spam"], ["HDEL", `dv:${await db.one("HGET", `ph:${who}`, "device")}`, "spam"]);
      return { n: q.n, spam: !!q.yes };
    },
    /** Every report of one phone, whatever name it has there. */
    async person(c, q) { return { reports: (await db.one("ZRANGE", `ph:${q.who}:th`, 0, 49, "REV")).map(Number), names: (await Promise.all((await db.one("ZRANGE", `ph:${q.who}:th`, 0, 49, "REV")).map((n) => db.one("GET", `nm:${n}:of:${q.who}`)))).filter(Boolean) }; },
    async whose(c, q) { const who = await author(q.n, q.m); return { who, ...(who ? await ops.person(c, { who }) : {}) }; },

    async show(c, q) { for (const who of list(q.who)) q.yes ? await reviews.show(who) : await reviews.hide(who, await reviews.of(who)).then(() => db.one("HSET", `rv:${who}`, "state", "new")); return { done: true }; },
    async ask(c, q) { for (const who of list(q.who)) if ((await reviews.of(who)).show === "no") await db.one("HSET", `rv:${who}`, "asked", 1); return { done: true }; },
    /** An answer to a review. Sealed for the person when the review is private. */
    async answer(c, q) { const r = await reviews.of(q.who); if (!r.at || typeof q.said !== "string" || q.said.length > 20_000) throw bad("said"); await db.one("HSET", `rv:${q.who}`, "said", q.said, "saidAt", now()); return { done: true }; },

    async files() { const rows = await talk.fileRows(); return { rows: rows.sort((a, b) => b.bytes - a.bytes), bytes: rows.reduce((a, r) => a + r.bytes, 0), most: STORE_MAX }; },
    /**
     * Removing files. Without [sure] it only says what would go. [sure] is the number that was shown, so a
     * list that grew meanwhile asks again. They go a day later, or at once with [now].
     */
    async clear(c, q) {
      if (!["picked", "closed", "old", "all"].includes(q.what)) throw bad("what");
      const rows = chosen(await talk.fileRows(), q.what, list(q.n), now()), files = rows.reduce((a, r) => a + r.count, 0);
      const say = { reports: rows.length, files, bytes: rows.reduce((a, r) => a + r.bytes, 0), open: rows.filter((r) => r.state === "open").length };
      if (q.sure !== files) return { ...say, asked: true };
      for (const r of rows) q.now ? await talk.wipe(r.n) : await talk.toBin(r.n);
      return { ...say, done: true };
    },
    async putback(c, q) { for (const n of list(q.n)) await talk.fromBin(n); return { done: true }; },
    async keep(c, q) { for (const n of list(q.n)) { await db.one(...(q.yes ? ["HSET", "ff:keep", n, 1] : ["HDEL", "ff:keep", n])); if (q.yes) await talk.fromBin(n); } return { done: true }; },

    async phones(c) { return { phones: (await phones()).map((p) => ({ ...p, me: p.id === c.who })) }; },
    async rename(c, q) { const v = JSON.parse((await db.one("HGET", "dev:phones", q.who)) || "null"), name = cleanLine(q.name ?? "").slice(0, 24); if (!v || !name) throw bad("name"); await db.one("HSET", "dev:phones", q.who, JSON.stringify({ ...v, name })); return ops.phones(c); },
    async remove(c, q) { await db.one("HDEL", "dev:phones", q.who); return ops.phones(c); },
    /** Another file: the old one adds no phone any more. What was sealed for it stays readable to who holds it. */
    async newkey(c, q) { if (!/^[A-Za-z0-9_-]{60,300}$/.test(q.key ?? "")) throw bad("key"); if (!/^[A-Za-z0-9_-]{60,300}$/.test(q.box ?? "") || typeof q.sig !== "string") throw bad("box"); await db.all(["SET", "dev:master", JSON.stringify({ key: q.key, over: env.REPORT_DEV_KEY || "" })], ["SET", "dev:box", JSON.stringify({ key: q.box, sig: q.sig })]); return { done: true }; },
    /** A page in a browser, let in from a phone for a while. [sealed] is the key, locked for that page. */
    async admit(c, q) {
      const id = phoneOf(q.key);
      if (!id || typeof q.sealed !== "string" || q.sealed.length > 2_000) throw bad("key");
      const until = now() + 12 * 3_600_000;
      await db.all(["HSET", "dev:phones", id, JSON.stringify({ name: cleanLine(q.name ?? "").slice(0, 24) || "Browser", app: "Browser", at: now(), until })], ["SET", `in:${id}`, JSON.stringify({ sealed: q.sealed, until }), "EX", 120]);
      return { until };
    },
  };

  const list = (v) => (Array.isArray(v) ? v : [v]).filter((x) => typeof x === "string").slice(0, 100);
  const bad = (field) => new Refusal(400, "invalid_field", "That can’t be right.", { field });
  const author = async (n, m) => (m ? JSON.parse((await db.one("HGET", `ms:${n}`, m)) || "null")?.who : await db.one("HGET", `th:${n}`, "by")) ?? null;
  async function spam(who, device, net) {
    await db.all(["HINCRBY", `ph:${who}`, "spam", 1], ...(device ? [["HINCRBY", `dv:${device}`, "spam", 1]] : []), ...(net ? [["SET", `ns:${net}`, 0, "EX", 30 * 86_400, "NX"], ["INCRBY", `ns:${net}`, 1]] : []));
  }

  /** Adds the phone that asks: [proof] is the signature of the file's key over the phone's. */
  async function pair(c, q, checkProof) {
    if (!(await checkProof(await master(), c, q))) throw new Refusal(404, "not_here", "This isn’t here.");
    await db.one("HSET", "dev:phones", c.who, JSON.stringify({ name: cleanLine(q.name ?? "").slice(0, 24) || "Phone", app: cleanLine(q.app ?? "").slice(0, 40), at: now() }));
    return { paired: true, box: await db.one("GET", "dev:box") };
  }
  /** What a page finds when it asks whether it was let in: once. */
  async function admitted(c) { const v = await db.one("GET", `in:${c.who}`); if (v) await db.one("DEL", `in:${c.who}`); return v ? { in: true, ...JSON.parse(v) } : { in: false }; }
  return { ops, isDev, pair, admitted, master, phones };
}
