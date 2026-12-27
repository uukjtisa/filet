import { randomBytes } from "node:crypto";
import * as C from "../config.mjs";
import { Refusal } from "../validate.mjs";
import { err, responder } from "../handler.mjs";
import { devOf } from "./dev.mjs";
import { HubError, hubOf } from "./hub.mjs";
import { keyOf, mark, readSigned, signedBy } from "./keys.mjs";
import { linkOf } from "./link.mjs";
import { faceSvg } from "./names.mjs";
import { proofOf } from "./proof.mjs";
import { card, reviewsOf } from "./review.mjs";
import { talkOf } from "./talk.mjs";

/**
 * The one door. Every request is a POST with its operation in the address and a signature over all of it;
 * whatever is wrong with it, the answer is the same few words, so that trying teaches nothing. Three pages
 * can be read without a key, since they are public anyway: a face, the README's card and the shown reviews.
 */
export const OWNER = Object.freeze({ login: "uukjtisa", face: "https://avatars.githubusercontent.com/u/94959895?v=4" });
const HOUR = 3_600_000;
/** Requests in an hour: of one phone, and of one network that sends nothing sound. */
const PHONE_HOUR = 1_200, KNOCKS_HOUR = 60;

export function serviceOf({ env, db, blob, fetchImpl = fetch, now = () => Date.now(), log = defaultLog, roots }) {
  const secrets = [env.REPORT_GITHUB_TOKEN, env.REPORT_APP_KEY, env.KV_REST_API_TOKEN, env.UPSTASH_REDIS_REST_TOKEN, env.BLOB_READ_WRITE_TOKEN, env.REPORT_KEY_SALT, env.CRON_SECRET, env.REPORT_GUARD].filter((s) => typeof s === "string" && s.length >= 8);
  const respond = responder(secrets);
  const ready = !!(db && env.REPORT_KEY_SALT && (env.REPORT_GITHUB_TOKEN || env.REPORT_APP_KEY));
  const salt = env.REPORT_KEY_SALT, host = env.REPORT_HOST || "https://filet-report-api.vercel.app";
  const hub = ready && hubOf({ env, db, repo: C.REPO, fetchImpl, now, log });
  const talk = ready && talkOf({ env, db, hub, blob, host, bot: env.REPORT_BOT || "filet-reports[bot]", owner: OWNER, now, log });
  const reviews = ready && reviewsOf({ env, db, hub, talk, host, now });
  const link = ready && linkOf({ env, db, fetchImpl, now });
  const dev = ready && devOf({ env, db, hub, talk, reviews, now, phoneOf: (spki) => { const k = keyOf(spki); return k && mark(salt, "phone", k); } });

  const nothing = () => new Refusal(404, "not_here", "This isn’t here.");
  const proven = (master, c, q) => !!master && signedBy(master, `filet-dev-1\n${c.spki}\n${c.nonce}`, q.proof);

  const open = {
    ...(ready ? { ...talk.ops, ...reviews.ops, ...link } : {}),
    async hello(c) { return { dev: c.isDev, box: JSON.parse((await db.one("GET", "dev:box")) || "null") ?? { key: env.REPORT_DEV_BOX ?? null }, ...(await who(c)) }; },
    async unlink(c) { const out = await link.unlink(c); await reviews.unlinked(c.who); return out; },
    /** The names of the earlier messages, when an account was linked or taken off again and the person says yes. */
    renameall: (c) => talk.rename(c),
    async prove(c, q) {
      const good = proofOf({ chain: q.chain, challenge: `filet-proof-1:${c.who}`, roots });
      if (good) await db.one("HSET", `ph:${c.who}`, "proof", 1);
      return { taken: true };
    },
    challenge: async (c) => ({ challenge: `filet-proof-1:${c.who}` }),
    /**
     * From one phone to another by QR. The QR holds a word and the key to a box; the box waits here, can't be opened
     * here, and is given out once and for five minutes. A photo of the code is worth nothing after that.
     */
    async hand(c, q) {
      if (typeof q.box !== "string" || q.box.length > 1_000) throw nothing();
      const word = randomBytes(18).toString("base64url");
      await db.one("SET", `hand:${word}`, q.box, "EX", 300);
      return { word, seconds: 300 };
    },
    async take(c, q) {
      const key = `hand:${/^[A-Za-z0-9_-]{24}$/.test(q.word) ? q.word : ""}`, box = await db.one("GET", key);
      if (!box || (await db.one("DEL", key)) !== 1) throw nothing();
      return { box };
    },
    pair: (c, q) => dev.pair(c, q, async (m) => proven(m, c, q)),
    admitted: (c) => dev.admitted(c),
    async introduction() { return reviews.open(40); },
  };
  const who = async (c) => { const p = await talk.person(c); return { login: p.login ?? null, face: p.face ?? null }; };
  /** Off the developer's list these don't exist, and the answer is that of a word nobody ever used. */
  const own = ready ? { ...dev.ops, async newkey(c, q) { if (!proven(await dev.master(), c, q)) throw nothing(); return dev.ops.newkey(c, q); } } : {};

  async function talkTo(request, ip, op) {
    if (request.method !== "POST" || !/^application\/json\b/i.test(request.headers.get("content-type") ?? "")) throw nothing();
    const t = now(), hour = Math.floor(t / HOUR), net = mark(salt, `net${new Date(t).toISOString().slice(0, 7)}`, network(ip));
    if (Number(await db.one("GET", `kn:${net}:${hour}`)) >= KNOCKS_HOUR) throw slow(600);
    const knock = async () => {
      await db.all(["INCRBY", `kn:${net}:${hour}`, 1], ["EXPIRE", `kn:${net}:${hour}`, 3_700]);
      await talk.count("knock");
      return nothing();
    };
    const body = await capped(request, C.MAX_REQUEST_BYTES);
    const s = readSigned({ op, headers: request.headers, body, now: t });
    if (!s) {
      // The one thing worth telling: a phone whose clock is wrong can't know why nothing works.
      const time = Number(request.headers.get("x-filet-time"));
      if (time && Math.abs(t - time) > 5 * 60_000) { await knock(); throw new Refusal(400, "clock", "The clock of this phone is wrong.", { now: t }); }
      throw await knock();
    }
    const id = mark(salt, "phone", s.key);
    const [fresh, , n] = await db.all(["SET", `nn:${id}:${s.nonce}`, 1, "EX", 900, "NX"], ["SET", `rq:${id}:${hour}`, 0, "EX", 3_700, "NX"], ["INCRBY", `rq:${id}:${hour}`, 1]);
    if (fresh !== "OK") throw await knock();
    if (n > PHONE_HOUR) throw slow(300);
    let q;
    try { q = body ? JSON.parse(body) : {}; } catch { throw await knock(); }
    if (!q || typeof q !== "object" || Array.isArray(q)) throw await knock();

    const device = request.headers.get("x-filet-device") ?? "", box = request.headers.get("x-filet-box") ?? "";
    const c = { work: request.headers.get("x-filet-work") ?? "", who: id, key: s.key, spki: s.spki, nonce: s.nonce, net, device: /^[A-Za-z0-9_-]{16,64}$/.test(device) ? mark(salt, "device", device) : id, box: box.length < 300 && keyOf(box) ? box : "" };
    c.isDev = await dev.isDev(c);
    // The developer's own reports are filed as anybody's, unless they are written as the developer or as somebody.
    c.dev = c.isDev && (q.asDev === true || typeof q.as === "string");
    if (c.dev && typeof q.as === "string") c.as = q.as;
    if (Object.hasOwn(open, op)) return open[op](c, q);
    if (Object.hasOwn(own, op) && c.isDev) return own[op](c, q);
    throw await knock();
  }

  let tidied = 0;
  async function handle(request, ip, op) {
    try {
      if (!ready) throw new Refusal(503, "not_configured", "This isn’t set up yet.");
      const out = await talkTo(request, ip, String(op ?? ""));
      // Before the answer, since nothing goes on after it here; and by each instance once a minute at the most.
      if (now() - tidied > 60_000) { tidied = now(); await talk.tidy().catch(() => log("tidy_failed", {})); }
      return respond(200, { ok: true, now: now(), ...out });
    } catch (e) { return refuse(e); }
  }

  function refuse(e) {
    if (e instanceof Refusal) {
      const more = Object.fromEntries(["field", "index", "limit", "retryAfter", "now", "bits", "over"].filter((k) => e[k] !== undefined).map((k) => [k, e[k]]));
      return respond(e.status, err(e.code, e.message, more), e.retryAfter ? { "retry-after": String(e.retryAfter) } : {});
    }
    if (e instanceof HubError) { log("github", { status: e.status }); return respond(503, err("upstream_busy", "GitHub is busy. Try again shortly.", { retryAfter: 60 }), { "retry-after": "60" }); }
    log("failed", { name: e?.name });
    return respond(503, err("busy", "This doesn’t work right now. Try again shortly.", { retryAfter: 60 }), { "retry-after": "60" });
  }

  const svg = (text, seconds) => new Response(text, { headers: { "content-type": "image/svg+xml; charset=utf-8", "cache-control": `public, max-age=${seconds}, s-maxage=${seconds}`, "content-security-policy": "default-src 'none'; style-src 'unsafe-inline'", "x-content-type-options": "nosniff" } });
  /** The public pages. Kept by the network in front of it, so that a README with a million readers asks once an hour. */
  async function page(request, name) {
    const url = new URL(request.url);
    try {
      if (request.method !== "GET" && request.method !== "HEAD") throw nothing();
      if (name === "face") return svg(faceSvg((url.searchParams.get("n") ?? "").slice(0, 60)), 31_536_000);
      if (!ready) throw nothing();
      if (name === "card") {
        const data = await reviews.open(12);
        return svg(data.count ? card(data, url.searchParams.get("dark") === "1", (n) => faceSvg(n).replace(/^<svg[^>]*>|<\/svg>$/g, "")) : '<svg xmlns="http://www.w3.org/2000/svg" width="1" height="1"/>', 3_600);
      }
      if (name === "reviews") { const r = respond(200, { ok: true, ...(await reviews.open(60)) }); r.headers.set("cache-control", "public, max-age=3600, s-maxage=3600"); return r; }
      if (name === "tidy") {
        if (!env.CRON_SECRET || request.headers.get("authorization") !== `Bearer ${env.CRON_SECRET}`) throw nothing();
        await talk.tidy();
        return respond(200, { ok: true, ...(await talk.sweep()) });
      }
      throw nothing();
    } catch (e) { return refuse(e); }
  }
  return { handle, page };
}

const slow = (s) => new Refusal(429, "slow_down", "Too much at once. Try again shortly.", { retryAfter: s });

/** One household or one phone: the address itself for IPv4, the first four groups for IPv6, whose rest changes daily. */
export function network(ip) {
  if (!ip.includes(":")) return ip;
  const v4 = /^::ffff:(\d+\.\d+\.\d+\.\d+)$/i.exec(ip);
  if (v4) return v4[1];
  const [a, b = ""] = ip.toLowerCase().split("::"), head = a ? a.split(":") : [], tail = b ? b.split(":") : [];
  const all = ip.includes("::") ? [...head, ...Array(Math.max(0, 8 - head.length - tail.length)).fill("0"), ...tail] : head;
  return all.slice(0, 4).map((x) => x.replace(/^0+(?=.)/, "")).join(":");
}

async function capped(request, max) {
  const large = () => new Refusal(413, "too_large", "This is too large to send.", { limit: max });
  if (Number(request.headers.get("content-length") ?? 0) > max) throw large();
  if (!request.body) return "";
  const parts = [];
  let total = 0;
  for await (const chunk of request.body) { total += chunk.byteLength; if (total > max) throw large(); parts.push(chunk); }
  return Buffer.concat(parts).toString("utf8");
}

function defaultLog(event, fields) { console.log(JSON.stringify({ event, ...fields })); }
