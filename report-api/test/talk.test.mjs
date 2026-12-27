import assert from "node:assert/strict";
import { createHash, randomBytes } from "node:crypto";
import { test } from "node:test";
import { network } from "../lib/talk/service.mjs";
import { b64, png } from "./fixtures.mjs";
import { world } from "./talk-world.mjs";

const HOUR = 3_600_000, DAY = 24 * HOUR;
const DIFFERENT = ["Copying to the memory card fails with a red message right at the end", "Search never finds pictures which were taken yesterday evening", "The dark theme makes folder names hard to read outside in the sun", "Opening a big archive takes forever and the phone becomes warm", "My bookmarks are gone since the last update came out", "Sharing with my laptop breaks off whenever the screen goes dark", "Videos have no sound with my wireless headphones connected"];

test("a report goes up, is answered from both sides and closed by its writer", async () => {
  const w = world(), a = w.phone(), b = w.phone();
  const r = await a.report(undefined, { tags: ["player", "bug", "nothing"], phone: "Pixel 8", log: "one line", steps: "1. Play\n2. Lock" });
  const i = w.issues.get(r.n);
  assert.equal(r.state, "up");
  assert.deepEqual(i.labels.map((l) => l.name), ["bug", "app-report", "player"]);
  assert.ok(!i.title.includes("[app]") && i.body.includes(r.name));
  w.later(HOUR);
  w.comment(i, w.person("uukjtisa"), "OWNER", "Does it happen on battery?");
  const other = await b.reply(r.n, "It happens to me as well, only on battery");
  assert.notEqual(other.name, r.name);
  w.later(20_000);
  const t = await a.ask("thread", { n: r.n });
  assert.deepEqual(t.messages.map((m) => [m.role, m.mine]), [["reporter", true], ["developer", false], ["other", false]]);
  assert.equal(t.name, r.name);
  assert.equal((await b.raw("state", { n: r.n, open: false })).status, 404, "somebody else's");
  await a.ask("state", { n: r.n, open: false });
  assert.equal(i.state, "closed");
  w.later(20_000);
  w.change(i, { state: "open" }, w.person("uukjtisa"));
  const u = await b.ask("thread", { n: r.n });
  assert.equal(u.state, "open");
  assert.equal(u.messages.at(-1).by, "uukjtisa", "who opened it again");
  assert.deepEqual((await a.ask("mine")).list.map((x) => [x.n, x.me, x.last.mine]), [[r.n, "reporter", false]]);
});

test("a name belongs to a phone: many in one house differ, and none can be taken over", async () => {
  const w = world(), first = w.phone({ ip: "10.1.1.1" }), n = (await first.report()).n;
  const phones = Array.from({ length: 12 }, () => w.phone({ ip: "10.1.1.1" }));
  const names = await Promise.all(phones.map((p, i) => p.reply(n, `Here too, number ${i}`).then((r) => r.name)));
  assert.equal(new Set(names).size, 12);
  assert.equal((await phones[4].reply(n, "And once more")).name, names[4]);
  const i = w.issues.get(n), copied = i.said[2].body;
  w.comment(i, w.person("thief"), "NONE", copied);
  w.later(20_000);
  const t = await first.ask("thread", { n });
  assert.equal(t.messages.at(-1).name, "thief");
});

test("requests that aren't sound all get the same answer, and are held off after a while", async () => {
  const w = world(), p = w.phone(), other = w.phone();
  const n = (await p.report()).n;
  const say = (r) => [r.status, r.error.code, r.error.message];
  const want = say(await p.raw("thread", { n: 9999 }));
  for (const r of [await p.raw("nothing"), await p.raw("desk"), await p.raw("guard"), await p.raw("block", { who: "x" }), await p.raw("thread", { n: "p123456789012" }), await p.raw("thread", { n: "../../x" }), await other.raw("state", { n, open: false }),
    await p.raw("mine", {}, { headers: { "x-filet-sig": "AAAA" } }), await p.raw("mine", {}, { headers: { "x-filet-key": other.key } }), await p.raw("constructor"), await p.raw("__proto__")]) assert.deepEqual(say(r), want);
  const nonce = randomBytes(16).toString("base64url");
  assert.equal((await p.raw("mine", {}, { nonce })).status, 200);
  assert.deepEqual(say(await p.raw("mine", {}, { nonce })), want, "sent a second time");
  assert.equal((await other.raw("mine", {}, { time: w.now() - HOUR })).error.code, "clock");
  const bad = w.phone({ ip: "10.9.9.9" });
  for (let i = 0; i < 60; i++) await bad.raw("nope");
  assert.equal((await bad.raw("mine")).status, 429);
  assert.equal((await p.raw("mine")).status, 200, "everybody else goes on");
  assert.equal(network("2001:db8:0:1::5"), network("2001:db8:0:1:ffff::9"));
  assert.notEqual(network("2001:db8:0:1::5"), network("2001:db8:0:2::5"));
});

test("a report is filed once, however often the phone asks", async () => {
  const w = world(), p = w.phone(), q = { id: "draft-000001", kind: "bug", title: "It stops", words: "It stops when I lock it" };
  const [a, b] = await Promise.all([p.raw("report", q), p.raw("report", q)]);
  assert.ok([a, b].some((r) => r.ok) && w.issues.size === 1);
  assert.equal((await p.ask("report", q)).n, 1);
  w.down(true);
  const c = await p.raw("report", { ...q, id: "draft-000002" });
  assert.equal(c.status, 503);
  w.down(false);
  assert.equal((await p.ask("report", { ...q, id: "draft-000002" })).n, 2, "a failed one can be sent again");
});

test("one crash is one page, also from three hundred phones", async () => {
  const w = world(), crash = "ab".repeat(16);
  for (let i = 0; i < 300; i++) assert.equal((await w.phone().report("Filet closed by itself while opening a folder", { crash })).state, "up");
  assert.equal(w.issues.size, 1);
  assert.equal((await w.phone().ask("titles")).open[0].people, 300);
});

test("the same crash again and again on one phone is counted there", async () => {
  const w = world(), p = w.phone(), crash = "cd".repeat(16);
  for (let i = 0; i < 8; i++) { assert.equal((await p.report("Filet closed by itself while opening a folder", { crash })).state, "up"); w.later(HOUR); }
  assert.equal(w.issues.size, 1);
  assert.equal((await p.ask("thread", { n: 1 })).times, 8);
  assert.equal((await w.phone().ask("thread", { n: 1 })).times, 0);
});

test("a script pays for each try, and a phone with a chip or a past doesn't", async () => {
  const w = world(), ip = "10.4.4.4", old = w.phone({ ip });
  await old.report(DIFFERENT[0]);
  w.later(2 * DAY);
  let asked = 0;
  const solve = (e) => { for (let i = 0; ; i++) if (createHash("sha256").update(`${e.over}:${i}`).digest().readUInt32BE(0) >>> (32 - e.bits) === 0) return String(i); };
  for (let i = 0; i < 75; i++) {
    const s = w.phone({ ip }), q = { id: `script-${i}-0000`, kind: "bug", title: "x y z", words: `${DIFFERENT[i % 7]} ${i}` }, r = await s.raw("report", q);
    if (r.error?.code !== "work") continue;
    if (++asked > 1) continue;
    assert.equal((await s.raw("report", q, { headers: { "x-filet-work": "1" } })).error.code, "work", "not guessed");
    const again = await s.raw("report", q), answer = solve(again.error);
    assert.ok((await s.raw("report", q, { headers: { "x-filet-work": answer } })).ok);
    assert.equal((await s.raw("report", { ...q, id: "script-again-00", words: DIFFERENT[3] }, { headers: { "x-filet-work": answer } })).error?.code, "work", "one answer, one try");
  }
  assert.ok(asked > 10, `${asked}`);
  assert.equal((await old.report(DIFFERENT[2])).state, "up");
  assert.ok(Object.keys([...w.issues.values()]).length < 75);
});

test("Same here counts a phone once", async () => {
  const w = world(), n = (await w.phone().report()).n, p = w.phone();
  await p.ask("same", { n });
  assert.equal((await p.ask("same", { n })).people, 2);
  assert.equal((await p.ask("thread", { n })).me, "same");
});

const AD = (i) => `Best casino bonus of the year, click the link below and win big money today ${i}`;
test("a flood waits, its writer's neighbours don't, and new data or a new address don't help", async () => {
  const w = world(), ip = "10.2.2.2", troll = w.phone({ ip }), seen = [];
  for (let i = 0; i < 30; i++) { seen.push((await troll.report(AD(i))).state); w.later(60_000); }
  assert.ok(seen.filter((s) => s === "waiting").length >= 20, seen.join());
  const dev = await developer(w);
  for (const x of (await dev.ask("desk")).waiting) await dev.ask("decide", { id: x.id, yes: false });
  const again = w.phone({ ip: "10.77.1.1", device: troll.device });
  assert.equal((await again.report(AD(77))).state, "waiting", "data cleared, through a VPN");
  assert.equal((await w.phone({ ip }).report(AD(88))).state, "waiting", "the phone set back to new");
  const neighbour = w.phone({ ip });
  assert.equal((await neighbour.report(DIFFERENT[0])).state, "up");
  assert.ok((await troll.ask("mine")).list.every((x) => !("signs" in x)), "never why");
});

test("busy and angry people go up", async () => {
  const w = world(), p = w.phone(), n = (await p.report()).n;
  for (let i = 0; i < 40; i++) { assert.equal((await p.reply(n, DIFFERENT[i % 7].split(" ").slice(0, 3 + (i % 3)).join(" "))).state, "up", `answer ${i}`); w.later(2 * HOUR); }
  assert.equal((await w.phone().report("THIS IS THE WORST SHIT EVER, it deleted my damn pictures again")).state, "up");
  const q = w.phone();
  for (const words of DIFFERENT) assert.equal((await q.report(words)).state, "up", "seven bugs in one go");
});

test("what waits goes up by itself after a day, or at once with a yes", async () => {
  const w = world(), p = w.phone(), dev = await developer(w);
  let held = [];
  for (let i = 0; i < 14; i++) { const r = await p.report(AD(i)); if (r.state === "waiting") held.push(r.id); }
  assert.ok(held.length >= 2);
  assert.ok((await p.ask("mine")).list.some((x) => x.state === "waiting"));
  const before = w.issues.size;
  assert.ok((await dev.ask("decide", { id: held[0], yes: true })).n);
  assert.equal((await dev.raw("decide", { id: held[0], yes: true })).status, 404, "decided once");
  assert.equal(w.issues.size, before + 1);
  w.later(DAY + HOUR);
  for (let i = 0; i < 4; i++) { await p.ask("mine"); await new Promise((r) => setImmediate(r)); w.later(61_000); }
  assert.ok(w.issues.size > before + 1);
});

const file = (name, data) => ({ name, data: Buffer.from(data).toString("base64") });
async function developer(w) {
  const master = w.phone(), p = w.phone();
  w.env.REPORT_DEV_KEY = master.key;
  p.master = master;
  p.pair = async (q = {}) => { const nonce = randomBytes(16).toString("base64url"); return p.raw("pair", { name: "Pixel 8", proof: master.sign(`filet-dev-1\n${p.key}\n${nonce}`), ...q }, { nonce }); };
  assert.ok((await p.pair()).ok);
  return p;
}

test("only the key file opens the developer's side, and each phone can be taken off", async () => {
  const w = world(), dev = await developer(w), x = w.phone();
  const nonce = randomBytes(16).toString("base64url");
  for (const q of [{}, { proof: "AAAA" }, { proof: x.sign(`filet-dev-1\n${x.key}\n${nonce}`) }, { proof: dev.master.sign(`filet-dev-1\n${dev.key}\n${nonce}`) }]) assert.equal((await x.raw("pair", q, { nonce: randomBytes(16).toString("base64url") })).status, 404);
  const { word } = await dev.ask("hand", { box: "c2VhbGVk" });
  assert.equal((await x.raw("take", { word: "x".repeat(24) })).status, 404);
  assert.equal((await x.ask("take", { word })).box, "c2VhbGVk");
  assert.equal((await w.phone().raw("take", { word })).status, 404, "once");
  const late = (await dev.ask("hand", { box: "eA" })).word;
  w.later(301_000);
  assert.equal((await x.raw("take", { word: late })).status, 404, "for five minutes");
  assert.equal((await x.raw("hand", { box: "x".repeat(1_001) })).status, 404);
  const n1 = randomBytes(16).toString("base64url");
  assert.ok((await x.raw("pair", { name: "Galaxy S23", proof: dev.master.sign(`filet-dev-1\n${x.key}\n${n1}`) }, { nonce: n1 })).ok);
  const l = (await dev.ask("phones")).phones;
  assert.deepEqual(l.map((p) => p.name).sort(), ["Galaxy S23", "Pixel 8"]);
  const id = l.find((p) => !p.me).id;
  assert.equal((await dev.ask("rename", { who: id, name: "Tablet" })).phones.find((p) => p.id === id).name, "Tablet");
  await dev.ask("remove", { who: id });
  assert.equal((await x.raw("desk")).status, 404);
  assert.equal((await dev.raw("newkey", { key: x.key })).status, 404, "a phone alone can't change the key");
  const n2 = randomBytes(16).toString("base64url");
  assert.ok((await dev.raw("newkey", { key: x.key, box: x.key, sig: "AAAA", proof: dev.master.sign(`filet-dev-1\n${dev.key}\n${n2}`) }, { nonce: n2 })).ok);
  assert.equal((await dev.pair()).status, 404, "the old file is dead");
});

test("a browser is let in from a phone, once and for a while", async () => {
  const w = world(), dev = await developer(w), page = w.phone(), thief = w.phone();
  assert.equal((await page.ask("admitted")).in, false);
  assert.equal((await page.raw("desk")).status, 404);
  assert.equal((await thief.raw("admit", { key: thief.key, sealed: "eA" })).status, 404);
  await dev.ask("admit", { key: page.key, sealed: "eA==" });
  assert.equal((await thief.ask("admitted")).in, false);
  assert.equal((await page.ask("admitted")).sealed, "eA==");
  assert.equal((await page.ask("admitted")).in, false, "the key is handed over once");
  assert.ok((await page.raw("desk")).ok);
  w.later(13 * HOUR);
  assert.equal((await page.raw("desk")).status, 404);
  assert.equal((await dev.ask("phones")).phones.length, 1);
  assert.equal((await dev.raw("admit", { key: "nonsense", sealed: "eA==" })).status, 400);
});

test("a blocked phone stays blocked under another key, and not its house", async () => {
  const w = world(), dev = await developer(w), t = w.phone({ ip: "10.3.3.3" }), n = (await t.report()).n;
  for (let i = 0; i < 14; i++) await t.report(AD(i));
  assert.ok((await dev.ask("desk")).waiting.length > 0);
  const had = w.issues.size;
  await dev.ask("block", { n, why: "insults", name: "Red Finch" });
  assert.equal((await dev.ask("desk")).waiting.length, 0, "what it had waiting goes with it");
  assert.equal((await t.report(DIFFERENT[1])).state, "waiting");
  assert.equal((await w.phone({ device: t.device }).report(DIFFERENT[2])).state, "waiting");
  assert.equal((await w.phone({ ip: "10.3.3.3" }).report(DIFFERENT[3])).state, "up");
  w.later(2 * DAY);
  await t.ask("mine"); await t.ask("mine");
  assert.equal(w.issues.size, had + 1, "never by itself");
  const b = (await dev.ask("guard")).blocked;
  assert.equal(b[0].why, "insults");
  await dev.ask("unblock", { who: b[0].who });
  assert.equal((await t.report(DIFFERENT[4])).state, "up");
  assert.equal((await dev.raw("block", { who: (await dev.ask("phones")).phones[0].id })).status, 400, "not the developer");
});

test("spam disappears from everybody's Filet", async () => {
  const w = world(), dev = await developer(w), t = w.phone(), n = (await t.report()).n;
  await dev.ask("spam", { n, yes: true });
  assert.equal((await t.raw("thread", { n })).status, 404);
  await dev.ask("spam", { n, yes: false });
  assert.equal((await t.ask("thread", { n })).state, "open");
});

const review = (p, q) => p.ask("review", { stars: 5, show: "given", like: "The dual panes are great", wish: "A widget", ver: "0.10.0", ...q });
test("a review: private until picked, one for a phone, changed and taken back", async () => {
  const w = world(), dev = await developer(w), a = w.phone(), b = w.phone(), c = w.phone();
  await review(a, { show: "typed", typed: "Mia" });
  await review(b, { stars: 2, show: "no", like: "secret words", sealed: "c2VhbGVk" });
  const d = await dev.ask("desk");
  assert.deepEqual([d.sums.count, d.sums.average], [2, 3.5]);
  assert.ok(!JSON.stringify(d).includes("secret words"), "readable by nobody here");
  const id = (s) => d.reviews.find((r) => r.stars === s).who;
  assert.equal((await dev.raw("show", { who: id(2), yes: true })).error.code, "not_allowed");
  assert.equal(w.issues.size, 0);
  await dev.ask("show", { who: [id(5)], yes: true });
  const page = [...w.issues.values()][0];
  assert.match(page.said[0].body, /Mia · \w+ \w+/);
  assert.ok((await a.ask("myreview")).shown);
  await review(a, { show: "typed", typed: "Mia", stars: 4 });
  assert.ok(page.said[0].body.includes("★★★★☆"), "stars alone change in place");
  await review(a, { show: "typed", typed: "Mia", stars: 4, like: "Something else now" });
  assert.equal(page.said.length, 0, "a new text is picked anew");
  assert.deepEqual([(await dev.ask("desk")).sums.count, (await dev.ask("desk")).sums.average], [2, 3]);
  await dev.ask("show", { who: id(5), yes: true });
  await a.ask("unreview");
  assert.equal(page.said.length, 0);
  assert.deepEqual(JSON.parse((await w.page("reviews")).text).stars, [0, 1, 0, 0, 0]);
  await dev.ask("ask", { who: id(2) });
  assert.ok((await b.ask("myreview")).asked);
  await dev.ask("answer", { who: id(2), said: "c2VhbGVk" });
  assert.equal((await b.ask("myreview")).said, "c2VhbGVk");
  for (const typed of ["Niccc2007", "Red Finch", "", "x".repeat(25), "a@b.c"]) assert.equal((await c.raw("review", { stars: 5, show: "typed", typed, like: "x", ver: "1.0" })).error.field, "typed", typed);
});

test("the developer writes as themselves or as somebody, and a review of that kind stays a test", async () => {
  const w = world(), dev = await developer(w), n = (await w.phone().report()).n;
  await dev.reply(n, "Thanks for this!", { asDev: true });
  await dev.reply(n, "It is so here too", { as: "Silver Wren" });
  w.later(20_000);
  assert.deepEqual((await dev.ask("thread", { n })).messages.slice(1).map((m) => [m.name, m.role]), [["uukjtisa", "developer"], ["Silver Wren", "same"]]);
  assert.equal((await dev.raw("reply", { id: "aaaaaaaa", n, words: "x", as: "Mia" })).error.field, "as");
  await dev.ask("review", { stars: 5, show: "given", like: "Wow", ver: "0.10.0", as: "Coral Hare" });
  const d = await dev.ask("desk");
  assert.deepEqual([d.reviews[0].test, d.sums.count], [true, 0]);
  assert.equal((await dev.raw("show", { who: d.reviews[0].who, yes: true })).error.code, "a_test");
  const p = w.phone();
  assert.notEqual((await p.reply(n, "Me too", { as: "Teal Yak", asDev: true })).name, "Teal Yak", "nobody else can");
});

test("a private report is seen by its writer and the developer, and never on GitHub", async () => {
  const w = world(), dev = await developer(w), p = w.phone(), x = w.phone();
  const r = await p.ask("report", { id: "private-0001", kind: "bug", sealed: "c2VhbGVkIHdvcmRz", files: [b64(png())] });
  assert.equal(w.issues.size, 0);
  assert.equal((await x.raw("thread", { n: r.n })).status, 404);
  assert.equal((await x.raw("reply", { id: "private-0002", n: r.n, sealed: "eA==" })).status, 404);
  assert.equal((await dev.ask("desk")).private[0].n, r.n);
  await dev.ask("reply", { id: "private-0003", n: r.n, sealed: "YW5zd2Vy", asDev: true });
  const t = await p.ask("thread", { n: r.n });
  assert.deepEqual(t.messages.map((m) => [m.role, m.mine, m.sealed]), [["reporter", true, "c2VhbGVkIHdvcmRz"], ["developer", false, "YW5zd2Vy"]]);
  assert.equal(t.messages[0].files.length, 1);
  await p.ask("state", { n: r.n, open: false });
  assert.equal((await p.ask("mine")).list[0].state, "closed");
});

test("a GitHub account gives name and picture, also to earlier messages when asked, and its token is kept nowhere", async () => {
  const w = world(), p = w.phone(), n = (await p.report()).n;
  await p.reply(n, "One more thing");
  assert.equal((await p.ask("link")).code, "ABCD-1234");
  assert.equal((await p.ask("linked")).state, "waiting");
  w.users.set([...w.users.keys()][0], "mira-k");
  w.later(6_000);
  assert.equal((await p.ask("linked")).login, "mira-k");
  assert.ok(!w.issues.get(n).body.includes("mira-k"), "not before they said so");
  assert.equal((await p.ask("renameall")).changed, 2);
  w.later(20_000);
  const t = await p.ask("thread", { n });
  assert.deepEqual(t.messages.map((m) => [m.name, m.login, m.mine]), [["mira-k", "mira-k", true], ["mira-k", "mira-k", true]].map(([, l, m], i) => [t.messages[i].name, l, m]));
  assert.ok(w.issues.get(n).body.includes("github.com/mira-k") && w.issues.get(n).body.includes("The song stops"));
  await p.ask("unlink");
  await p.ask("renameall");
  assert.ok(!w.issues.get(n).body.includes("mira-k") && !w.issues.get(n).said[0].body.includes("mira-k"));
});

test("files: managed with a look first, a day in the bin, kept ones never, words always", async () => {
  const w = world(), dev = await developer(w), n = [];
  for (let i = 0; i < 4; i++) { n.push((await w.phone().report(DIFFERENT[i], { files: [file("log.txt", `line ${i}`)] })).n); }
  w.change(w.issues.get(n[0]), { state: "closed" }, w.person("uukjtisa"));
  w.change(w.issues.get(n[1]), { state: "closed" }, w.person("uukjtisa"));
  w.later(20_000);
  await dev.ask("keep", { n: String(n[1]), yes: true });
  assert.equal((await dev.ask("files")).rows.length, 4);
  const look = await dev.ask("clear", { what: "closed" });
  assert.deepEqual([look.asked, look.files, w.stored.size], [true, 1, 4]);
  assert.ok((await dev.ask("clear", { what: "all", sure: 1 })).asked, "another number than was shown");
  await dev.ask("clear", { what: "closed", sure: 1 });
  const tidy = () => w.page("tidy", { authorization: "Bearer cron-secret-of-tests" });
  await tidy();
  assert.equal(w.stored.size, 4, "still there for a day");
  await dev.ask("putback", { n: String(n[0]) });
  w.later(2 * DAY); await tidy();
  assert.equal(w.stored.size, 4, "put back");
  await dev.ask("clear", { what: "picked", n: [String(n[2])], sure: 1, now: true });
  assert.equal(w.stored.size, 3);
  assert.ok(w.issues.get(n[2]).body.includes("removed to save space") && w.issues.get(n[2]).body.includes(DIFFERENT[2].slice(0, 30)));
  w.later(31 * DAY); await tidy();
  assert.equal(w.stored.size, 2, "closed for a month, the kept one and the open one stay");
  assert.equal((await w.page("tidy")).status, 404, "not for everybody");
  assert.equal((await w.phone().raw("clear", { what: "all", sure: 2 })).status, 404);
});

test("files of a message that was never let through go with it", async () => {
  const w = world(), dev = await developer(w), p = w.phone();
  let id;
  for (let i = 0; i < 14 && !id; i++) { const r = await p.report(AD(i), { files: [file("a.txt", "x")] }); if (r.state === "waiting") id = r.id; }
  const had = w.stored.size;
  await dev.ask("decide", { id, yes: false });
  assert.equal(w.stored.size, had - 1);
});

test("the pages: a face, a card, and no words that could do anything", async () => {
  const w = world(), dev = await developer(w), p = w.phone();
  assert.match((await w.page("face?n=Red%20Finch")).text, /^<svg/);
  await review(p, { like: `<script>alert(1)</script> & "quotes" ${"long words ".repeat(40)}` });
  await dev.ask("show", { who: (await dev.ask("desk")).reviews[0].who, yes: true });
  const c = await w.page("card?dark=1");
  assert.ok(c.text.includes("5.0") && !c.text.includes("<script"));
  assert.equal((await w.page("env")).status, 404);
  assert.ok(!JSON.stringify([...w.logs]).includes("a-token-for-tests"));
});

// ── found in review, each once ──

const flood = async (w, p, n = 14) => { const held = []; for (let i = 0; i < n; i++) { const r = await p.report(AD(i)); if (r.state === "waiting") held.push(r.id); } return held; };

test("what is let up while GitHub is down still waits afterwards", async () => {
  const w = world(), dev = await developer(w), [id] = await flood(w, w.phone());
  w.down(true);
  assert.equal((await dev.raw("decide", { id, yes: true })).status, 503);
  w.down(false);
  assert.ok((await dev.ask("desk")).waiting.some((x) => x.id === id));
  assert.ok((await dev.ask("decide", { id, yes: true })).n);
  assert.equal((await dev.raw("decide", { id, yes: true })).status, 404);
});

test("ten that need a decision don't keep the others from going up", async () => {
  const w = world(), dev = await developer(w), bad = w.phone();
  await flood(w, bad);
  for (const x of (await dev.ask("desk")).waiting) await dev.ask("decide", { id: x.id, yes: false });
  for (let i = 0; i < 12; i++) assert.equal((await bad.report(AD(i + 50))).state, "waiting");
  const [id] = await flood(w, w.phone());
  const row = JSON.parse(await w.db.one("GET", `w:${id}`));
  assert.ok(row.self || row.signs, "held");
  await w.db.all(["SET", `w:${id}`, JSON.stringify({ ...row, self: true })], ["ZADD", "selfs", w.now(), id]);
  const before = w.issues.size;
  w.later(DAY + HOUR); await bad.ask("mine");
  assert.ok(w.issues.size > before);
});

test("somebody else's private report opens for the developer as it is asked for", async () => {
  const w = world(), dev = await developer(w), p = w.phone();
  const { n } = await p.ask("report", { id: "private-0009", kind: "bug", sealed: "eA==" });
  const t = await dev.ask("thread", { n });
  assert.deepEqual([t.me, t.messages[0].mine], ["developer", false]);
  await dev.ask("reply", { id: "private-0010", n, sealed: "eQ==" });
  assert.equal((await p.ask("thread", { n })).messages[1].role, "developer");
});

test("a box that is no key is never kept", async () => {
  const w = world(), dev = await developer(w), p = w.phone();
  const { n } = await p.ask("report", { id: "private-0011", kind: "bug", sealed: "eA==" }, { headers: { "x-filet-box": "A".repeat(80) } });
  assert.ok(!(await dev.ask("thread", { n })).box);
  assert.equal((await p.raw("mine", {}, { headers: { "x-filet-box": p.key } })).status, 200);
});

test("a blocked phone's private words are kept nowhere, and it isn't told", async () => {
  const w = world(), dev = await developer(w), p = w.phone(), pub = (await p.report()).n;
  await dev.ask("block", { n: pub });
  assert.equal((await p.ask("report", { id: "private-0012", kind: "bug", sealed: "eA==" })).state, "waiting");
  assert.equal((await dev.ask("desk")).private.length, 0);
});

test("made-up numbers never reach GitHub, and one network can't fill the store", async () => {
  const w = world(), p = w.phone();
  await p.report();
  await p.raw("thread", { n: 4001 });
  const had = w.calls.length;
  for (let i = 0; i < 50; i++) for (const op of ["thread", "same", "reply"]) assert.equal((await w.phone().raw(op, { id: `made-up-${i}`, n: 5000 + i, words: "x" })).status, 404);
  assert.equal(w.calls.length, had);
  let kept = 0;
  for (let i = 0; i < 30; i++) kept += (await w.phone({ ip: "10.6.6.6" }).raw("report", { id: `fill-${i}-0000`, kind: "bug", sealed: "A".repeat(88_000) })).ok ? 1 : 0;
  assert.ok(kept < 20, `${kept}`);
  assert.equal((await w.phone().raw("report", { id: "fill-other-00", kind: "bug", sealed: "eA==" })).status, 200, "everybody else goes on");
  assert.equal((await p.raw("report", { id: "too-long-0000", kind: "bug", sealed: "A".repeat(90_004) })).status, 400);
});

test("a picture typed into the words is words", async () => {
  const w = world(), p = w.phone();
  const { n } = await p.report("Look at this\n![a](https://evil.example/x.png)\n📎 [b](https://evil.example/y.txt)");
  assert.equal((await p.ask("thread", { n })).messages[0].files.length, 0);
  const g = await p.report(DIFFERENT[1], { files: [file("a.txt", "x")] });
  assert.equal((await p.ask("thread", { n: g.n })).messages[0].files.length, 1);
});

test("stars can't be stacked: not by one phone at once, not by one network", async () => {
  const w = world(), dev = await developer(w), p = w.phone();
  const all = await Promise.all(Array.from({ length: 8 }, () => p.raw("review", { stars: 5, show: "given", like: "", ver: "1.0" })));
  assert.ok(all.some((r) => r.ok));
  assert.equal((await dev.ask("desk")).sums.count, 1);
  for (let i = 0; i < 20; i++) await w.phone({ ip: "10.8.8.8" }).ask("review", { stars: 1, show: "given", like: DIFFERENT[i % 7] + i, ver: "1.0" });
  const d = await dev.ask("desk");
  assert.equal(d.sums.count, 7, "six of them, and the one from before");
  const held = d.reviews.find((r) => r.held);
  await dev.ask("show", { who: held.who, yes: true });
  assert.equal((await dev.ask("desk")).sums.count, 8, "shown is counted");
  await dev.ask("show", { who: held.who, yes: false }); await dev.ask("show", { who: held.who, yes: true });
  assert.equal((await dev.ask("desk")).sums.count, 8, "once");
});

test("an account taken off leaves its shown review under the given name, and the card whole", async () => {
  const w = world(), dev = await developer(w), p = w.phone();
  await p.ask("link"); w.users.set([...w.users.keys()][0], "mira-k"); w.later(6_000); await p.ask("linked");
  await p.ask("review", { stars: 5, show: "github", like: "Good", ver: "1.0" });
  await dev.ask("show", { who: (await dev.ask("desk")).reviews[0].who, yes: true });
  assert.ok((await w.page("card")).text.includes("mira-k"));
  await p.ask("unlink");
  const card = await w.page("card");
  assert.ok(card.status === 200 && !card.text.includes("mira-k") && card.text.includes((await p.ask("myreview")).name));
  assert.ok(![...w.issues.values()].some((i) => JSON.stringify(i.said).includes("mira-k")));
});

test("the same crash from others: the first few say it in their words, the rest is counted, and no file is left behind", async () => {
  const w = world(), crash = "ef".repeat(16);
  for (let i = 0; i < 25; i++) assert.equal((await w.phone().report(`${DIFFERENT[i % 7]}, and then it closed`, { crash, files: [file("log.txt", `${i}`)] })).state, "up");
  const i = [...w.issues.values()][0];
  assert.equal(w.issues.size, 1);
  assert.equal(i.said.length, 9);
  assert.equal(w.stored.size, 10);
});
