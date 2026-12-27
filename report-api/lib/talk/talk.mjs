import { randomBytes } from "node:crypto";
import * as C from "../config.mjs";
import { cleanLine, cleanText, keepTail, redact } from "../sanitize.mjs";
import { Refusal } from "../validate.mjs";
import { hash } from "./db.mjs";
import { BIN_DAYS, KEEP_CLOSED_DAYS, MAX_BYTES, MAX_FILES, dropFiles, keepFiles, moveFiles, readFiles } from "./files.mjs";
import { NEAR, apart, gist, numbers, signs, telling, verdict, workBits } from "./guard.mjs";
import { mark, worked } from "./keys.mjs";
import { claimName, looksGiven } from "./names.mjs";
import { plain, read, reface, titleOf, write } from "./post.mjs";

/**
 * The conversations. A public one is an issue on GitHub, and nothing of it is kept here but who wrote which
 * message; a private one is kept here, sealed on the phone that sent it, and can't be read here.
 */
const DAY = 86_400_000;
/** The longest sealed text: ten thousand letters, a log and a phone, for a few readers, in base64. */
const SEALED = 90_000;
const KIND = { bug: "bug", request: "enhancement", other: "question" };
/** Labels with a job of their own. Everything else in the repository is a tag to pick. */
const NOT_TAGS = new Set(["app-report", "from the app", "bug", "enhancement", "question", "duplicate", "invalid", "wontfix", "help wanted", "good first issue", "documentation", "big", "needs info", "spam", "reviews"]);
export const SPAM = "spam";
const gone = () => new Refusal(404, "not_here", "This isn’t here.");
export const newId = () => randomBytes(9).toString("base64url");
const text = (v, max, field, min = 0) => {
  const s = redact(cleanText(typeof v === "string" ? v : "")).trim();
  if (s.length < min) throw new Refusal(400, "invalid_field", "Say a little more.", { field });
  if (s.length > max) throw new Refusal(400, "invalid_field", `Up to ${max.toLocaleString("en")} letters fit.`, { field, limit: max });
  return s;
};
const box64 = (v, max, field) => {
  if (typeof v !== "string" || !v || v.length > max || !/^[A-Za-z0-9+/=_-]+$/.test(v)) throw new Refusal(400, "invalid_field", "The message could not be read.", { field });
  return v;
};

export function talkOf({ env, db, hub, blob, host, bot, owner, now = () => Date.now(), log = () => {} }) {
  const salt = env.REPORT_KEY_SALT;
  const put = { salt, host };
  const day = (t) => new Date(t).toISOString().slice(0, 10);
  const count = (what, n = 1) => db.all(["HINCRBY", `st:${day(now())}`, what, n], ["EXPIRE", `st:${day(now())}`, 45 * 86_400]);

  // ---------------------------------------------------------------- who

  /** What is known of the phone behind [c]: its key's mark, and the device's, which outlives the key. */
  async function person(c) {
    const [key, dev] = await db.all(["HGETALL", `ph:${c.who}`], ["HGETALL", `dv:${c.device}`]);
    return { ...hash(key), d: hash(dev) };
  }
  const label = (p) => (p.login ? { login: p.login, face: p.face } : {});

  /** The name of [c] in [scope], and for the developer writing as somebody else the one they chose. */
  async function nameIn(scope, c, want) {
    if (c.dev && c.as) {
      if (!looksGiven(c.as)) throw new Refusal(400, "invalid_field", "Take a colour and an animal, like Red Finch.", { field: "as" });
      const name = cleanLine(c.as), who = `as:${name.toLowerCase()}`;
      const held = await db.one("GET", `nm:${scope}:is:${name.toLowerCase()}`);
      if (held && held !== who) throw new Refusal(409, "name_taken", "Somebody has this name here.", { field: "as" });
      await db.all(["SET", `nm:${scope}:is:${name.toLowerCase()}`, who], ["SET", `nm:${scope}:of:${who}`, name]);
      return name;
    }
    return claimName(db, scope, c.who, { want });
  }

  // ---------------------------------------------------------------- the guard

  async function judge(c, words, crash) {
    const t = now(), hour = Math.floor(t / 3_600_000), dayN = Math.floor(t / DAY);
    const up = (k, s) => [["SET", k, 0, "EX", s, "NX"], ["INCRBY", k, 1]];
    const r = await db.all(...up(`c:h:${c.device}:${hour}`, 3_700), ...up(`c:d:${c.device}:${dayN}`, 90_000), ...up(`c:n:${c.net}:${hour}`, 3_700),
      ["GET", `ns:${c.net}`], ["GET", "strict"], ["ZRANGE", "gists", 0, 399, "REV"]);
    const p = await person(c);
    const g = telling(words) && !crash ? gist(words) : null;
    const alike = g ? r[8].filter((x) => t - parseInt(x.split(":")[1], 36) < 30 * DAY && apart(g, x.slice(0, 16)) <= NEAR).length : 0;
    if (g) await db.one("ZADD", "gists", t, `${g}:${t.toString(36)}:${newId()}`);
    // A different place in the range for each phone and day: the same limit can't be found out twice.
    const wobble = parseInt(mark(salt, "wobble", `${c.device}:${dayN}`).replace(/[^0-9a-f]/gi, "").slice(0, 6) || "8", 16) % 1000 / 1000;
    const n = numbers(env.REPORT_GUARD, r[7] ?? "normal", wobble);
    const known = !!p.first && (t - Number(p.first) > DAY || Number(p.ok) > 0);
    const bits = c.dev ? 0 : workBits({ known, proof: p.proof === "1", netHour: r[5] }, n), over = `${c.who}:${hour}:${r[1]}`;
    // Asked for with the number of this try in it, so that one answer never serves for two.
    if (bits && !worked(`${c.who}:${hour}:${r[1] - 1}`, c.work, bits)) throw new Refusal(428, "work", "One moment…", { bits, over });
    const s = signs({ known, fresh: !p.first, proof: p.proof === "1", trust: Number(p.ok ?? 0),
      spam: Number(p.spam ?? 0) + Number(p.d.spam ?? 0), netHour: r[5], netSpam: Number(r[6] ?? 0), alike, crash: !!crash, hour: r[1], day: r[3] }, n);
    let v = verdict(s, n);
    const blocked = p.block === "1" || p.d.block === "1";
    if (blocked) v = "stop";
    if (c.dev) v = "up";
    await count(v === "up" ? "up" : v === "wait" ? "wait" : "stop");
    if (v !== "up") for (const [k, x] of Object.entries(s)) if (x === "bad") await count(`by:${k}`);
    if (!p.first) await db.one("HSET", `ph:${c.who}`, "first", t, "device", c.device);
    if (c.box) await db.one("HSET", `ph:${c.who}`, "box", c.box);
    return { v, s, blocked };
  }

  /** Puts [m] aside. The person hears that it waits and never why. */
  async function aside(c, m, judged) {
    const id = newId();
    await db.all(["SET", `w:${id}`, JSON.stringify({ ...m, id, who: c.who, device: c.device, net: c.net, signs: judged.s, self: judged.v === "wait", at: now() }), "EX", 60 * 86_400],
      ["ZADD", "waiting", now(), id], ["ZADD", `ph:${c.who}:w`, now(), id], ...(judged.v === "wait" ? [["ZADD", "selfs", now(), id]] : []));
    return { state: "waiting", id };
  }

  /** Lets go what only waited for a day, a few at a time, whenever somebody asks for anything. */
  async function tidy() {
    if ((await db.one("SET", "tidying", 1, "EX", 60, "NX")) !== "OK") return;
    const over = await old("gists");
    if (over.length) await db.one("ZREM", "gists", ...over);
    // On a list of their own: ten that need a decision must not stand in the way of the ones that don't.
    for (const id of (await db.one("ZRANGE", "selfs", 0, 4)) ?? []) {
      const w = JSON.parse((await db.one("GET", `w:${id}`)) || "null");
      if (!w) await forgetWaiting(id);
      else if (now() - w.at > DAY) await release(id).catch(() => log("release_failed", {}));
    }
    for (const id of (await db.one("ZRANGE", "waiting", 0, 9)) ?? []) if (!(await db.one("GET", `w:${id}`))) await forgetWaiting(id);
  }
  /** The oldest of a list that is longer than it may be. */
  async function old(key) {
    const over = (await db.one("ZCARD", key)) - 400;
    return over > 0 ? await db.one("ZRANGE", key, 0, Math.min(over, 200) - 1) : [];
  }

  // ---------------------------------------------------------------- what goes up

  /** Files a public message, once the guard or the developer said yes. */
  async function post(w) {
    if (w.op === "report") return file(w);
    if (w.op === "reply") return say(w);
    throw gone();
  }

  async function file(w) {
    const issue = w.crash ? await db.one("GET", `cr:${w.crash}`) : null;
    if (issue && (await hub.issue(Number(issue)).catch(() => null))?.state === "open") {
      const n = Number(issue), joined = await joinIn(n, w);
      // The first few say it in their own words under it; after that a count says more than another "me too".
      if (joined.first && joined.people <= 10) await say({ ...w, n, words: [w.words, w.steps && `Steps\n${w.steps}`, w.phone].filter(Boolean).join("\n\n") });
      else await wipe(`t${w.mid}`);
      return { n, joined: true, people: joined.people };
    }
    const tags = await tagsOf(w.tags);
    // The number is GitHub's, and the name and the seal are of the number: made with a plain first line, then written.
    const made = await hub.create({ title: titleOf(w.title), body: "Sent from the Filet app.", labels: [KIND[w.kind], C.LABEL, ...tags] });
    const m = { ...(await signed(made.n, w, "reporter")), words: w.words, steps: w.steps, files: w.files, left: w.left, device: w.phone, log: w.log };
    const body = fit(made.n, m);
    // An issue without its words is worse than none: the phone still has them and sends them again.
    await hub.rewrite(made.n, 0, body).catch(() => hub.rewrite(made.n, 0, body)).catch(async (e) => {
      await hub.change(made.n, { state: "closed", state_reason: "not_planned", labels: [] }).catch(() => {});
      throw e;
    });
    await db.all(["HSET", `th:${made.n}`, "by", w.who, "at", now(), "kind", w.kind], ["ZADD", `ph:${w.who}:th`, now(), made.n], ["HSET", `ms:${made.n}`, m.id, JSON.stringify({ c: 0, who: w.who })],
      ...(w.crash ? [["SET", `cr:${w.crash}`, made.n, "EX", 120 * 86_400]] : []));
    await moveFiles({ db, from: `t${w.mid}`, n: made.n, now: now() });
    return { n: made.n, url: made.url, name: m.name };
  }

  /** GitHub takes 65,536 letters; the log gives way, from its front, since its end is where it went wrong. */
  function fit(n, m) {
    let body = write(n, m, put);
    if (body.length > C.ISSUE_BODY_MAX && m.log) body = write(n, { ...m, log: keepTail(m.log, Math.max(500, m.log.length - (body.length - C.ISSUE_BODY_MAX) - 200)) }, put);
    return body;
  }

  async function signed(n, w, role) {
    const c = { who: w.who, dev: w.dev, as: w.as };
    if (w.dev && !w.as) return { id: w.mid, name: owner.login, role: "developer", login: owner.login, face: owner.face };
    return { id: w.mid, name: await nameIn(n, c, w.want), role, ...(w.as ? {} : label(await person({ who: w.who, device: w.device }))) };
  }

  async function roleIn(n, who) {
    const [by, same] = await db.all(["HGET", `th:${n}`, "by"], ["HGET", `th:${n}:same`, who]);
    return by === who ? "reporter" : same ? "same" : "other";
  }

  async function say(w) {
    const m = { ...(await signed(w.n, w, w.as ? "same" : await roleIn(w.n, w.who))), words: w.words, files: w.files, left: w.left };
    const id = await hub.say(w.n, write(w.n, m, put));
    await db.all(["HSET", `ms:${w.n}`, m.id, JSON.stringify({ c: id, who: w.who })], ["ZADD", `ph:${w.who}:th`, now(), w.n]);
    await moveFiles({ db, from: `t${w.mid}`, n: w.n, now: now() });
    return { n: w.n, name: m.name };
  }

  /** [w] has what [n] is about too: counted once for each phone, and followed from then on. */
  async function joinIn(n, w) {
    const first = await db.one("HSET", `th:${n}:same`, w.who, "1").then(() => db.one("SET", `jn:${n}:${w.who}`, 1, "NX"));
    await db.one("ZADD", `ph:${w.who}:th`, now(), n);
    if (w.crash) await db.one("HINCRBY", `th:${n}:times`, w.who, 1);
    const people = first === "OK" ? await db.one("HINCRBY", `th:${n}`, "same", 1) : Number((await db.one("HGET", `th:${n}`, "same")) ?? 0);
    return { people: people + 1, first: first === "OK" };
  }

  const forgetWaiting = (id, who) => db.all(["DEL", `w:${id}`], ["ZREM", "waiting", id], ["ZREM", "selfs", id], ...(who ? [["ZREM", `ph:${who}:w`, id]] : []));

  async function release(id) {
    const w = JSON.parse((await db.one("GET", `w:${id}`)) || "null");
    if (!w) throw gone();
    // Claimed first: two phones of the developer and the day's end may all want to let it go. It is only taken off the
    // list once it is up: GitHub can say no, and then it has to be here still.
    if ((await db.one("SET", `rl:${id}`, 1, "EX", 120, "NX")) !== "OK") throw new Refusal(409, "in_progress", "It is on its way.", { retryAfter: 10 });
    try {
      const out = await post(w);
      await forgetWaiting(id, w.who);
      await db.one("HINCRBY", `ph:${w.who}`, "ok", 1);
      return out;
    } catch (e) {
      await db.one("DEL", `rl:${id}`).catch(() => {});
      throw e;
    }
  }

  // ---------------------------------------------------------------- reading the request

  async function tagsOf(list) {
    if (!Array.isArray(list) || !list.length) return [];
    const have = (await hub.labels()).filter((l) => !NOT_TAGS.has(l.name.toLowerCase())).map((l) => l.name);
    return have.filter((n) => list.includes(n)).slice(0, 3);
  }

  async function takeFiles(c, list, n) {
    const { kept, left } = await keepFiles({ db, blob, files: readFiles(list), who: c.device, net: c.net, n, now: now(), log });
    return { files: kept, left };
  }

  /** Once for each draft: a phone that didn't hear the answer asks again and must not file it twice. */
  async function once(c, id, work) {
    if (typeof id !== "string" || !/^[A-Za-z0-9_-]{8,64}$/.test(id)) throw new Refusal(400, "invalid_field", "The message has no id.", { field: "id" });
    const key = `on:${c.who}:${id}`;
    if ((await db.one("SET", key, "pending", "EX", 600, "NX")) !== "OK") {
      const v = await db.one("GET", key);
      if (v === "pending") throw new Refusal(409, "in_progress", "It is still being sent.", { retryAfter: 5 });
      return JSON.parse(v);
    }
    try {
      const out = await work();
      await db.one("SET", key, JSON.stringify(out), "EX", 30 * 86_400);
      return out;
    } catch (e) {
      await db.one("DEL", key).catch(() => {});
      throw e;
    }
  }

  /** A report from the app that may be shown. Numbers nobody was given never reach GitHub, whose calls are counted. */
  const known = async (n) => {
    if (!(await db.one("HGET", `th:${num(n)}`, "by")) && !(await hub.openReports(C.LABEL)).some((i) => i.n === n)) throw gone();
    const i = await hub.issue(n).catch((e) => { if (e.status === 404 || e.status === 410) return null; throw e; });
    if (!i || i.pull || !i.labels.includes(C.LABEL) || i.labels.includes(SPAM)) throw gone();
    return i;
  };
  const num = (n) => { if (!Number.isInteger(n) || n < 1 || n > 9_999_999) throw gone(); return n; };

  const ops = {
    async tags() {
      return { tags: (await hub.labels()).filter((l) => !NOT_TAGS.has(l.name.toLowerCase())).map((l) => ({ name: l.name, color: l.color })), files: { count: MAX_FILES, bytes: MAX_BYTES } };
    },

    /** The open reports by title, for "Is it one of these?". The phone looks through them; nothing typed is sent for it. */
    async titles() {
      const l = await hub.openReports(C.LABEL);
      const same = l.length ? await db.all(...l.map((i) => ["HGET", `th:${i.n}`, "same"])) : [];
      return { open: l.filter((i) => !i.labels.includes(SPAM)).map((i, k) => ({ n: i.n, title: i.title.replace(/\u200b/g, ""), tags: i.labels.filter((x) => !NOT_TAGS.has(x.toLowerCase())), people: Number(same[k] ?? 0) + 1 })) };
    },

    /** A name to show before anything is sent. Held for the phone for an hour, so that it is still theirs then. */
    async name(c, q) {
      const { draw } = await import("./names.mjs");
      for (let i = 0; i < 20; i++) {
        const name = draw();
        if ((await db.one("SET", `nh:${name.toLowerCase()}`, c.who, "EX", 3_600, "NX")) === "OK") return { name };
      }
      return { name: draw() };
    },

    report: (c, q) => once(c, q.id, async () => {
      if (!Object.hasOwn(KIND, q.kind)) throw new Refusal(400, "invalid_field", "Pick what it is.", { field: "kind" });
      if (q.sealed) return privately(c, q);
      const title = cleanLine(q.title);
      if (title.length < C.TITLE_MIN || title.length > C.TITLE_MAX) throw new Refusal(400, "invalid_field", `The title needs ${C.TITLE_MIN} to ${C.TITLE_MAX} letters.`, { field: "title" });
      const words = text(q.words, C.BODY_MAX, "words", C.BODY_MIN), steps = text(q.steps, C.BODY_MAX, "steps");
      const crash = typeof q.crash === "string" && /^[0-9a-f]{12,64}$/.test(q.crash) ? q.crash : null;
      const w = { op: "report", kind: q.kind, title, words, steps, tags: q.tags, crash, want: q.name, mid: newId(), who: c.who, device: c.device, dev: c.dev, as: c.as,
        phone: q.phone ? text(q.phone, C.DEVICE_MAX, "phone") : null, log: q.log ? keepTail(redact(cleanText(String(q.log))), C.LOG_MAX) : null };
      const j = await judge(c, `${title} ${words}`, crash);
      if (j.v === "stop") return aside(c, w, j);
      Object.assign(w, await takeFiles(c, q.files, `t${w.mid}`));
      return j.v === "wait" ? aside(c, w, j) : { state: "up", ...(await post(w)), left: w.left };
    }),

    reply: (c, q) => once(c, q.id, async () => {
      if (typeof q.n === "string") return privateReply(c, q);
      const i = await known(q.n);
      if (i.locked) throw new Refusal(409, "locked", "This conversation is closed for new messages.");
      const words = text(q.words, C.BODY_MAX, "words", q.files?.length ? 0 : 1);
      const w = { op: "reply", n: i.n, words, want: q.name, mid: newId(), who: c.who, device: c.device, dev: c.dev, as: c.as };
      const j = await judge(c, words, null);
      if (j.v === "stop") return aside(c, w, j);
      Object.assign(w, await takeFiles(c, q.files, `t${w.mid}`));
      return j.v === "wait" ? aside(c, w, j) : { state: "up", ...(await post(w)), left: w.left };
    }),

    async same(c, q) { const i = await known(q.n); return { n: i.n, people: (await joinIn(i.n, c)).people }; },

    async thread(c, q) {
      if (typeof q.n === "string") return privateThread(c, q.n);
      const i = await known(q.n);
      const [list, events, me, p, rows] = await Promise.all([hub.comments(i.n, i.comments), i.state === "closed" || i.why ? hub.events(i.n) : [], roleIn(i.n, c.who), person(c), db.one("HGETALL", `ms:${i.n}`)]);
      const mine = new Set(Object.entries(hash(rows)).filter(([, v]) => JSON.parse(v).who === c.who).map(([id]) => id));
      const one = (body, by, at, id) => { const m = read(i.n, body, by, salt, bot); return { ...m, key: String(id), at, mine: !!m.id && mine.has(m.id) }; };
      const first = one(i.body, i.by, i.at, 0);
      const [people, name, times] = await db.all(["HGET", `th:${i.n}`, "same"], ["GET", `nm:${i.n}:of:${c.who}`], ["HGET", `th:${i.n}:times`, c.who]);
      const said = events.map((e) => ({ role: "event", what: e.what, by: e.bot ? null : e.by, at: e.at, key: `e${e.at}` }));
      return { n: i.n, title: i.title.replace(/\u200b/g, ""), state: i.state, tags: i.labels.filter((x) => !NOT_TAGS.has(x.toLowerCase())), url: i.url, locked: i.locked, me, name: p.login ?? name, people: Number(people ?? 0) + 1, times: Number(times ?? 0) + (me === "reporter" && times ? 1 : 0),
        messages: [first, ...list.map((x) => one(x.body, x.by, x.at, x.id)), ...said].sort((a, b) => (a.at < b.at ? -1 : a.at > b.at ? 1 : 0)) };
    },

    /** Solved, or back: only by who reported it. Anybody else gets the answer of something that isn't there. */
    async state(c, q) {
      if (typeof q.n === "string") return privateState(c, q);
      const i = await known(q.n);
      if ((await roleIn(i.n, c.who)) !== "reporter" && !c.dev) throw gone();
      await hub.change(i.n, q.open ? { state: "open" } : { state: "closed", state_reason: "completed" });
      return { n: i.n, state: q.open ? "open" : "closed" };
    },

    async mine(c) {
      const [ids, waits, pr] = await db.all(["ZRANGE", `ph:${c.who}:th`, 0, 39, "REV"], ["ZRANGE", `ph:${c.who}:w`, 0, 19, "REV"], ["ZRANGE", `ph:${c.who}:pr`, 0, 39, "REV"]);
      const open = (await Promise.all(ids.map((n) => summary(c, Number(n)).catch(() => null)))).filter(Boolean);
      const wait = (waits.length ? await db.all(...waits.map((id) => ["GET", `w:${id}`])) : []).filter(Boolean).map((x) => JSON.parse(x)).filter((w) => w.op === "report")
        .map((w) => ({ n: `w${w.id}`, title: w.title, state: "waiting", tags: [], kind: w.kind, last: { mine: true, words: w.words.slice(0, 160) }, at: new Date(w.at).toISOString() }));
      const priv = (await Promise.all(pr.map((id) => privateSummary(c, id).catch(() => null)))).filter(Boolean);
      return { list: [...open, ...wait, ...priv].sort((a, b) => (a.at < b.at ? 1 : -1)) };
    },
  };

  async function summary(c, n) {
    const i = await known(n);
    const last = i.comments ? (await hub.comments(n, i.comments)).at(-1) : null;
    const m = last ? read(n, last.body, last.by, salt, bot) : read(n, i.body, i.by, salt, bot);
    const row = m.id ? JSON.parse((await db.one("HGET", `ms:${n}`, m.id)) || "null") : null;
    return { n, title: i.title.replace(/\u200b/g, ""), state: i.state, tags: i.labels.filter((x) => !NOT_TAGS.has(x.toLowerCase())), count: i.comments, me: await roleIn(n, c.who), at: last?.at ?? i.at,
      last: { name: m.name, role: m.role, words: m.words.slice(0, 160), mine: row?.who === c.who } };
  }

  // ---------------------------------------------------------------- private ones: sealed on the phone, opaque here

  const pid = (n) => { if (!/^p[A-Za-z0-9_-]{12}$/.test(n)) throw gone(); return n; };
  async function ownPrivate(c, n) {
    const h = hash(await db.one("HGETALL", `pt:${pid(n)}`));
    if (!h.by || (h.by !== c.who && !c.isDev)) throw gone();
    return h;
  }
  const sealedFiles = async (c, list, n) => {
    if (list == null) return [];
    if (!Array.isArray(list) || list.length > MAX_FILES || list.reduce((a, f) => a + String(f).length, 0) > MAX_BYTES * 1.4) throw new Refusal(413, "files_too_large", "Up to 3 MB fit in one message.", { limit: MAX_BYTES });
    const files = list.map((f) => ({ name: "sealed", ext: "bin", type: "application/octet-stream", bytes: Buffer.from(box64(f, MAX_BYTES * 1.4, "files"), "base64") }));
    return (await keepFiles({ db, blob, files, who: c.device, net: c.net, n, now: now(), log })).kept.map((f) => f.url);
  };
  async function privately(c, q) {
    const n = `p${newId()}`, sealedText = box64(q.sealed, SEALED, "sealed");
    const j = await judge(c, "", null);
    // Blocked: it hears what everybody hears whose message waits, and nothing is kept.
    if (j.blocked) return { state: "waiting", n, name: await nameIn(n, c, q.name) };
    await room(c, sealedText.length);
    const name = c.dev && !c.as ? owner.login : await nameIn(n, c, q.name);
    await db.all(["HSET", `pt:${n}`, "by", c.who, "kind", q.kind, "at", now(), "last", now(), "state", "open", "name", name, "held", j.v === "up" ? "" : "1", "box", c.box ?? ""],
      ["HSET", `pm:${n}`, newId(), JSON.stringify({ i: 0, by: "phone", at: now(), sealed: sealedText, files: await sealedFiles(c, q.files, n) })], ["ZADD", `ph:${c.who}:pr`, now(), n], ["ZADD", "private", now(), n], ...lasts(n));
    return { state: "up", n, name };
  }
  /** A year after its last message a private conversation is let go: the store is small, and it is nobody's archive. */
  const lasts = (n) => [["EXPIRE", `pt:${n}`, 400 * 86_400], ["EXPIRE", `pm:${n}`, 400 * 86_400]];
  /** Sealed words can't be judged by what they say, so what one network and everybody together may store in a day has an end. */
  async function room(c, size) {
    if (c.isDev) return;
    const d = Math.floor(now() / DAY), [, mine, , all] = await db.all(["SET", `pd:${c.net}:${d}`, 0, "EX", 90_000, "NX"], ["INCRBY", `pd:${c.net}:${d}`, size], ["SET", `pd:all:${d}`, 0, "EX", 90_000, "NX"], ["INCRBY", `pd:all:${d}`, size]);
    if (mine > 1_500_000 || all > 8_000_000) throw new Refusal(429, "slow_down", "Too much for today. It is sent tomorrow.", { retryAfter: 6 * 3600 });
  }
  async function privateReply(c, q) {
    const h = await ownPrivate(c, q.n);
    const dev = c.isDev && h.by !== c.who, sealedText = box64(q.sealed, SEALED, "sealed");
    if (!dev) {
      if ((await judge(c, "", null)).blocked) return { state: "waiting", n: q.n };
      await room(c, sealedText.length);
    }
    const have = await db.one("HGETALL", `pm:${q.n}`);
    if (have.length / 2 >= 500) throw new Refusal(409, "locked", "This conversation is full.");
    await db.all(["HSET", `pm:${q.n}`, newId(), JSON.stringify({ i: have.length / 2, by: dev ? "developer" : "phone", at: now(), sealed: sealedText, files: await sealedFiles(c, q.files, q.n) })],
      ["HSET", `pt:${q.n}`, "last", now()], ["ZADD", `ph:${h.by}:pr`, now(), q.n], ["ZADD", "private", now(), q.n], ...lasts(q.n));
    return { state: "up", n: q.n };
  }
  async function privateThread(c, n) {
    const h = await ownPrivate(c, n);
    const p = await person({ who: h.by, device: "" });
    const list = Object.entries(hash(await db.one("HGETALL", `pm:${n}`))).map(([key, v]) => ({ key, ...JSON.parse(v) })).sort((a, b) => a.i - b.i || a.at - b.at);
    return { n, private: true, state: h.state, kind: h.kind, name: h.name, login: p.login ?? null, face: p.face ?? null, held: c.isDev && h.held === "1" ? true : undefined, box: c.isDev ? p.box ?? h.box : undefined, me: h.by === c.who ? "reporter" : "developer",
      messages: list.map((m) => ({ key: m.key, role: m.by === "developer" ? "developer" : "reporter", mine: (m.by === "phone") === (h.by === c.who), sealed: m.sealed, files: m.files, at: new Date(m.at).toISOString() })) };
  }
  async function privateState(c, q) {
    await ownPrivate(c, q.n);
    await db.one("HSET", `pt:${q.n}`, "state", q.open ? "open" : "closed", "last", now());
    return { n: q.n, state: q.open ? "open" : "closed" };
  }
  async function privateSummary(c, n) {
    const h = await ownPrivate(c, n);
    const l = Object.values(hash(await db.one("HGETALL", `pm:${n}`))).map((v) => JSON.parse(v)).sort((a, b) => a.i - b.i).at(-1);
    return { n, private: true, state: h.state, kind: h.kind, name: h.name, count: l?.i ?? 0, at: new Date(Number(h.last)).toISOString(), last: { role: l?.by === "developer" ? "developer" : "reporter", mine: (l?.by === "phone") === (h.by === c.who), sealed: l?.sealed } };
  }

  // ---------------------------------------------------------------- files

  /** Everything that holds files, with its size and state. A "t" one is of a message that waits or never went up. */
  async function fileRows() {
    const ns = await db.one("ZRANGE", "ff:all", 0, 299);
    if (!ns.length) return [];
    const [keep, bin] = await db.all(["HGETALL", "ff:keep"], ["ZRANGE", "ff:bin", 0, -1]);
    const kept = hash(keep), sizes = await db.all(...ns.map((n) => ["HGETALL", `ff:${n}`]));
    return Promise.all(ns.map(async (n, k) => {
      const flat = sizes[k] ?? [], row = { n, count: flat.length / 2, bytes: flat.reduce((a, v, i) => a + (i % 2 ? Number(v) : 0), 0), keep: kept[n] === "1", bin: bin.includes(n) };
      if (/^\d+$/.test(n)) {
        const i = await hub.issue(Number(n)).catch((e) => ({ state: e.status === 404 || e.status === 410 ? "gone" : "unknown", title: "", at: null }));
        return { ...row, title: i.title.replace(/\u200b/g, ""), state: i.state, at: Date.parse(i.closed ?? i.at) || now() };
      }
      if (n[0] === "p") { const h = hash(await db.one("HGETALL", `pt:${n}`)); return { ...row, title: h.name ?? "", private: true, state: h.state ?? "gone", at: Number(h.last ?? 0) }; }
      return { ...row, title: "", state: "waiting", at: now() };
    }));
  }

  /** Takes a thread's files for good and says so where they were. The words stay. */
  async function wipe(n) {
    const urls = ((await db.one("HGETALL", `ff:${n}`)) ?? []).filter((_, i) => i % 2 === 0);
    if (!urls.length) return 0;
    if (/^\d+$/.test(n)) {
      const i = await hub.issue(Number(n)).catch(() => null);
      const all = i ? [{ id: 0, body: i.body, by: i.by }, ...(await hub.comments(i.n, i.comments))] : [];
      for (const m of all) if (m.by.login === bot && urls.some((u) => m.body.includes(u))) await hub.rewrite(i.n, m.id, m.body.split("\n").map((l) => (urls.some((u) => l.includes(`(${u}`)) ? "_A file that was here has been removed to save space._" : l)).join("\n"));
    }
    return dropFiles({ db, blob, n });
  }

  /** Once a day: files whose day in the bin is over, and those of reports closed for a month. */
  async function sweep() {
    let gone = 0;
    for (const r of await fileRows()) {
      const due = r.bin ? Number(await db.one("HGET", "ff:due", r.n)) <= now() : false;
      const month = !r.keep && (r.state === "closed" || r.state === "gone") && now() - r.at > KEEP_CLOSED_DAYS * DAY;
      const lost = r.n[0] === "t" && !(await waitsFor(r.n));
      if (due || month || lost) { gone += await wipe(r.n); await db.one("HDEL", "ff:due", r.n); }
    }
    return { gone };
  }
  const waitsFor = async (t) => { for (const id of await db.one("ZRANGE", "waiting", 0, -1)) if ((await db.one("GET", `w:${id}`))?.includes(`"mid":"${t.slice(1)}"`)) return true; return false; };
  const toBin = (n) => db.all(["ZADD", "ff:bin", now(), n], ["HSET", "ff:due", n, now() + BIN_DAYS * DAY]);
  const fromBin = (n) => db.all(["ZREM", "ff:bin", n], ["HDEL", "ff:due", n]);

  /** The person's earlier messages under the name they have now. Asked for by them, since it ties their reports together. */
  async function rename(c) {
    const p = await person(c);
    let done = 0;
    for (const n of await db.one("ZRANGE", `ph:${c.who}:th`, 0, 99, "REV")) {
      const rows = Object.entries(hash(await db.one("HGETALL", `ms:${n}`))).map(([id, v]) => [id, JSON.parse(v)]).filter(([, v]) => v.who === c.who);
      if (!rows.length) continue;
      const i = await hub.issue(Number(n)).catch(() => null);
      if (!i) continue;
      const list = await hub.comments(i.n, i.comments), name = await nameIn(i.n, { who: c.who });
      for (const [id, v] of rows) {
        const body = v.c === 0 ? i.body : list.find((x) => x.id === v.c)?.body;
        const was = body && read(i.n, body, v.c === 0 ? i.by : list.find((x) => x.id === v.c).by, salt, bot);
        if (!was?.id || was.id !== id || (was.login ?? null) === (p.login ?? null)) continue;
        await hub.rewrite(i.n, v.c, reface(i.n, body, { id, name, role: was.role, ...label(p) }, put));
        done++;
      }
    }
    return { changed: done };
  }

  return { ops, tidy, release, forgetWaiting, rename, person, judge, aside, count, nameIn, summary, privateSummary, fileRows, wipe, sweep, toBin, fromBin, tagsOf, plain, day };
}
