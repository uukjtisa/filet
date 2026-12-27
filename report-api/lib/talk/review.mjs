import { cleanLine, cleanText, redact } from "../sanitize.mjs";
import { Refusal } from "../validate.mjs";
import { hash } from "./db.mjs";
import { looksGiven, pretends } from "./names.mjs";
import { write } from "./post.mjs";

/**
 * Reviews: one for each phone, to change or take back at any time. The stars count for everybody; the words
 * are sealed for the developer alone unless the person said that others may read them, and even then they
 * show only once the developer has picked them. A changed text is a new one and has to be picked again.
 */
export const SHOW = ["github", "typed", "given", "no"];
const WORDS = 1_200;
const TYPED = 24;

export function reviewsOf({ env, db, hub, talk, host, now = () => Date.now() }) {
  const put = { salt: env.REPORT_KEY_SALT, host };
  const of = async (who) => hash(await db.one("HGETALL", `rv:${who}`));
  const whoIs = (c) => (c.dev && c.as ? `as:${c.as.toLowerCase()}` : c.who);

  /** The sums, kept beside the reviews: [by] is 1 for one that comes and -1 for one that goes. A test never counts, nor one that was held, until the developer shows it. */
  const sum = (r, by) => (r.test || r.counts !== "1" ? [] : [["HINCRBY", "rv:sum", r.stars, by], ["HINCRBY", `rv:ver`, `${r.ver}|n`, by], ["HINCRBY", `rv:ver`, `${r.ver}|s`, by * Number(r.stars)]]);

  async function hide(who, r) {
    if (r.cid) { const n = await db.one("GET", "rv:page"); if (n) await hub.unsay(Number(n), Number(r.cid)); }
    await db.all(["HDEL", `rv:${who}`, "cid"], ["ZREM", "rv:shown", who]);
  }

  const words = (v, field) => {
    const s = redact(cleanText(typeof v === "string" ? v : "")).trim();
    if (s.length > WORDS) throw new Refusal(400, "invalid_field", `Up to ${WORDS} letters fit.`, { field, limit: WORDS });
    return s;
  };

  async function typedName(v) {
    const s = cleanLine(v);
    if (!s || s.length > TYPED) throw new Refusal(400, "invalid_field", `A name has up to ${TYPED} letters.`, { field: "typed", limit: TYPED });
    if (looksGiven(s) || pretends(s) || !/\p{L}/u.test(s) || /[./:@]/.test(s)) throw new Refusal(400, "invalid_field", "Take another name.", { field: "typed" });
    return s;
  }

  const ops = {
    async review(c, q) {
      if (!Number.isInteger(q.stars) || q.stars < 1 || q.stars > 5) throw new Refusal(400, "invalid_field", "Tap a star.", { field: "stars" });
      if (!SHOW.includes(q.show)) throw new Refusal(400, "invalid_field", "Say if others may read it.", { field: "show" });
      const who = whoIs(c);
      // One at a time for each phone: two at once would both find no earlier one, and both count.
      if ((await db.one("SET", `rvl:${who}`, 1, "EX", 15, "NX")) !== "OK") throw new Refusal(409, "in_progress", "It is still being sent.", { retryAfter: 3 });
      try { return await put_(c, q, who); } finally { await db.one("DEL", `rvl:${who}`); }
    },
    async myreview(c) { const r = await of(whoIs(c)); return r.at ? own(r) : { none: true }; },
    async unreview(c) {
      const who = whoIs(c), r = await of(who);
      if (!r.at) return { none: true };
      await hide(who, r);
      await db.all(...sum(r, -1), ["DEL", `rv:${who}`], ["ZREM", "rv:all", who]);
      return { none: true };
    },
  };
  async function put_(c, q, who) {
      const was = await of(who), p = await talk.person(c), open = q.show !== "no";
      if (q.show === "github" && !p.login) throw new Refusal(409, "not_linked", "Link your GitHub account first.", { field: "show" });
      const like = open ? words(q.like, "like") : "", wish = open ? words(q.wish, "wish") : "";
      const sealed = !open && q.sealed ? String(q.sealed).slice(0, 20_000) : "";
      const ver = /^\d+\.\d+(\.\d+)?$/.test(q.ver) ? q.ver : "?";
      const j = c.dev ? { v: "up", s: {} } : await talk.judge(c, `${like} ${wish}`, null);
      // Stars are cheap to make up, a new key each: a network that suddenly has many opinions is looked at first.
      if (j.v === "up" && !was.at && !c.dev) { const k = `rn:${c.net}:${Math.floor(now() / 86_400_000)}`, [, n] = await db.all(["SET", k, 0, "EX", 90_000, "NX"], ["INCRBY", k, 1]); if (n > 6) Object.assign(j, { v: "wait", s: { ...j.s, net: "bad" } }); }
      const name = await talk.nameIn("reviews", c, q.name), typed = q.show === "typed" ? await typedName(q.typed) : "";
      const same = was.at && was.like === like && was.wish === wish && was.show === q.show && was.typed === typed;
      const next = { stars: q.stars, show: q.show, like, wish, sealed, typed, name, ver, model: q.model ? cleanLine(String(q.model)).slice(0, 40) : "", at: was.at || now(), changed: was.at ? now() : "",
        was: was.at && Number(was.stars) !== q.stars ? was.stars : was.was ?? "", state: j.v !== "up" ? "waiting" : same ? was.state : open ? "new" : "private", test: c.dev && c.as ? 1 : "", counts: j.v === "up" || (same && was.counts === "1") ? 1 : 0, signs: j.v === "up" ? "" : JSON.stringify(j.s), box: c.box ?? was.box ?? "", asked: "" };
      if (was.at && !same) await hide(who, was);
      await db.all(...(was.at ? sum(was, -1) : []), ["HSET", `rv:${who}`, ...Object.entries(next).flat()], ["ZADD", "rv:all", now(), who], ...sum({ ...next, counts: String(next.counts) }, 1));
      if (same && was.cid && Number(was.stars) !== q.stars) await show(who);
      return own({ ...was, ...next, cid: same ? was.cid : "" });
  }
  const own = (r) => ({ stars: Number(r.stars), show: r.show, like: r.like, wish: r.wish, sealed: r.sealed, typed: r.typed, name: r.name, at: Number(r.at), changed: Number(r.changed) || null, was: Number(r.was) || null,
    // Not that it was held, and never why: "waiting" is said for every open one that isn't shown yet.
    shown: !!r.cid, waiting: r.show !== "no" && !r.cid, asked: r.asked === "1", said: r.said || null });

  /** Puts a review where others read it: a comment on one page of all of them, written anew when it changed. */
  async function show(who) {
    const r = await of(who);
    if (!r.at || r.show === "no") throw new Refusal(409, "not_allowed", "They haven’t said that others may read it.");
    if (r.test) throw new Refusal(409, "a_test", "A review written as somebody else stays a test.");
    let page = Number(await db.one("GET", "rv:page"));
    if (!page) {
      page = (await hub.create({ title: "What people say about Filet", body: "Reviews sent from inside the app, by people who said that others may read them. Write one yourself: the three dots, then “Send a report, request or review”.", labels: ["reviews"] })).n;
      await db.one("SET", "rv:page", page);
    }
    const p = await talk.person({ who, device: "" });
    const body = write(page, { id: `r${who.slice(0, 11)}`, name: r.name, role: "review", typed: r.show === "typed" ? r.typed : "", stars: Number(r.stars), words: [r.like, r.wish && `Missing: ${r.wish}`].filter(Boolean).join("\n\n"),
      ...(r.show === "github" ? { login: p.login, face: p.face } : {}) }, put);
    if (r.cid) await hub.rewrite(page, Number(r.cid), body);
    else await db.one("HSET", `rv:${who}`, "cid", await hub.say(page, body));
    if (r.counts !== "1") { await db.one("HSET", `rv:${who}`, "counts", 1); await db.all(...sum({ ...r, counts: "1" }, 1)); }
    await db.all(["HSET", `rv:${who}`, "state", "shown"], ["ZADD", "rv:shown", now(), who]);
  }

  /** The average of all, and what is shown. For the card in the README, the introduction and "What people say". */
  async function open(limit = 60) {
    const [sums, ids, page] = await db.all(["HGETALL", "rv:sum"], ["ZRANGE", "rv:shown", 0, limit - 1, "REV"], ["GET", "rv:page"]);
    const s = hash(sums), stars = [1, 2, 3, 4, 5].map((i) => Number(s[i] ?? 0)), n = stars.reduce((a, b) => a + b, 0);
    const rows = await Promise.all(ids.map(async (who) => {
      const r = await of(who), p = r.show === "github" ? await talk.person({ who, device: "" }) : {};
      return r.cid ? { stars: Number(r.stars), words: r.like || r.wish, by: r.show === "github" && p.login ? p.login : r.typed ? `${r.typed} · ${r.name}` : r.name, given: r.name, face: p.face ?? null } : null;
    }));
    return { count: n, average: n ? Math.round((stars.reduce((a, b, i) => a + b * (i + 1), 0) / n) * 10) / 10 : null, stars, page: Number(page) || null, shown: rows.filter(Boolean) };
  }
  /** The account was taken off: a review under it goes on under the name that was given out. */
  async function unlinked(who) {
    const r = await of(who);
    if (r.show !== "github") return;
    await db.one("HSET", `rv:${who}`, "show", "given");
    if (r.cid) await show(who);
  }
  return { ops, of, show, hide, open, unlinked };
}

/** The README's card. An SVG on GitHub loads nothing from outside, so faces are drawn in, and words are cut to fit. */
export function card(data, dark, drawFace) {
  const ink = dark ? ["#E6EDF3", "#9fb0b8", "#1a262c", "#34505c", "#0d1117", "#26333b"] : ["#1f2328", "#59636e", "#f3f8fa", "#c5d9e1", "#ffffff", "#d8e4e9"];
  const x = (s) => String(s).replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
  const star = (cx, cy, s, on) => `<path transform="translate(${cx} ${cy}) scale(${s})" d="M12 2.600l2.900 6.100 6.600.8-4.900 4.600 1.300 6.600L12 17.400l-5.900 3.300 1.300-6.600L2.500 9.500l6.600-.8z" fill="${on ? "#E3B341" : "none"}" stroke="${on ? "#E3B341" : ink[1]}" stroke-width="1.200"/>`;
  const lines = (text, wide, most) => {
    const out = [""];
    for (const w of String(text).replace(/\s+/g, " ").trim().split(" ")) {
      if ((out.at(-1) + " " + w).trim().length <= wide) out[out.length - 1] = (out.at(-1) + " " + w).trim();
      else if (out.length < most) out.push(w.slice(0, wide));
      else { out[most - 1] = out[most - 1].replace(/[ ,.;:]*$/, "") + "…"; break; }
    }
    return out;
  };
  const top = Math.max(1, ...data.stars), quotes = data.shown.filter((q) => q.words).slice(0, 2), tall = quotes.length ? 312 : 168;
  const bars = [5, 4, 3, 2, 1].map((s, i) => `<text x="372" y="${49 + i * 22}" font-size="12" fill="${ink[1]}">${s}</text><rect x="390" y="${41 + i * 22}" width="406" height="8" rx="4" fill="${ink[5]}"/><rect x="390" y="${41 + i * 22}" width="${data.stars[s - 1] ? Math.max(8, Math.round((data.stars[s - 1] / top) * 406)) : 0}" height="8" rx="4" fill="#E3B341"/>`).join("");
  const q = quotes.map((r, i) => {
    const w = quotes.length === 1 ? 772 : 380, left = 28 + i * 392;
    return `<rect x="${left}" y="166" width="${w}" height="122" rx="12" fill="${ink[4]}" stroke="${ink[5]}"/>${[0, 1, 2, 3, 4].map((k) => star(left + 14 + k * 17, 178, 0.62, k < r.stars)).join("")}${lines(r.words, quotes.length === 1 ? 104 : 50, 2).map((l, k) => `<text x="${left + 16}" y="${215 + k * 20}" font-size="14" fill="${ink[0]}">${x(l)}</text>`).join("")}<g transform="translate(${left + 16} 252) scale(.7)">${drawFace(r.given)}</g><text x="${left + 46}" y="268" font-size="12.500" font-weight="600" fill="${ink[1]}">${x(r.by.length > 40 ? r.by.slice(0, 39) + "…" : r.by)}</text>`;
  }).join("");
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 828 ${tall}" width="828" height="${tall}" font-family="-apple-system,'Segoe UI',Roboto,sans-serif" role="img" aria-label="${data.average} of 5 from ${data.count} reviews"><rect x=".5" y=".5" width="827" height="${tall - 1}" rx="18" fill="${ink[2]}" stroke="${ink[3]}"/><text x="28" y="88" font-size="62" font-weight="700" fill="${ink[0]}">${data.average?.toFixed(1)}</text>${[0, 1, 2, 3, 4].map((i) => star(27 + i * 27, 98, 1, i < Math.round(data.average))).join("")}<text x="29" y="146" font-size="13.500" fill="${ink[1]}">${data.count.toLocaleString("en")} reviews from inside the app</text>${bars}${q}</svg>`;
}
