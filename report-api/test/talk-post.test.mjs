import assert from "node:assert/strict";
import { test } from "node:test";
import { memoryDb } from "../lib/talk/db.mjs";
import { MAX_BYTES, PHONE_MONTH, dropFiles, keepFiles, kindOf, readFiles } from "../lib/talk/files.mjs";
import { plain, read, unwrap, wrap, write } from "../lib/talk/post.mjs";
import { png } from "./fixtures.mjs";

const env = { salt: "salt", host: "https://x.test" }, BOT = "filet-reports[bot]", bot = { login: BOT, bot: true, as: "NONE" };
const back = (n, body, by = bot) => read(n, body, by, "salt", BOT);
const msg = { id: "m1", name: "Red Finch", role: "same", words: "It stopped for me too.\n\n```\nnot the end\n```\n@somebody #12 <b>x</b>" };

test("what goes up comes back word for word", () => {
  const long = { ...msg, words: `${"a word and another ".repeat(30).trim()}\nshort\n${"x".repeat(300)}`, files: [{ name: "a.log", url: "https://b.test/a.log", size: 2_000 }, { name: "p.png", url: "https://b.test/p.png", size: 9, picture: true }] };
  for (const m of [msg, long]) {
    const r = back(128, write(128, m, env));
    assert.equal(r.words, m.words);
    assert.deepEqual([r.name, r.role, r.id], ["Red Finch", "same", "m1"]);
  }
  assert.deepEqual(back(128, write(128, long, env)).files.map((f) => [f.name, f.url, f.picture]), [["a.log", "https://b.test/a.log", false], ["p.png", "https://b.test/p.png", true]]);
  assert.ok(wrap(long.words).split("\n").every((l) => l.length <= 93 || !l.includes(" ")));
  assert.equal(unwrap(wrap("one two")), "one two");
});

test("dashes in an id or a seal are only dashes", () => {
  for (let i = 0; i < 400; i++) {
    const m = { ...msg, id: `a--b---c-${i}--` }, body = write(i, m, env), r = back(i, body);
    assert.deepEqual([r.id, r.name], [m.id, m.name], `${i}`);
    assert.ok(!/<!--(?:(?!-->)[\s\S])*--(?!>)/.test(body.slice(body.lastIndexOf("<!--"))) , "nothing that ends the line early");
  }
});

test("nobody passes for somebody else", () => {
  const body = write(128, msg, env);
  const thief = back(128, body, { login: "thief", bot: false, as: "NONE", face: null });
  assert.equal(thief.name, "thief");
  assert.equal(back(129, body).name, BOT, "carried over from another report");
  assert.equal(back(128, body.replace('"name":"Red Finch"', '"name":"Blue Otter"')).name, BOT, "another name under the same seal");
  const inside = write(128, { ...msg, words: 'x\n<!-- filet {"id":"z","name":"Niccc2007","role":"reporter","seal":"y"} -->' }, env);
  assert.equal(back(128, inside).name, "Red Finch", "typed into the words");
});

test("a badge comes from GitHub", () => {
  const as = (a, b = false) => back(1, "hi", { login: "u", bot: b, as: a }).role;
  assert.deepEqual(["OWNER", "COLLABORATOR", "CONTRIBUTOR", "NONE"].map((a) => as(a)), ["developer", "helper", "contributor", ""]);
  assert.equal(as("NONE", true), "bot");
  assert.equal(plain("Hi <script>x</script> [here](https://a.test/b) ![p](https://c.test)<!-- z -->"), "Hi x here (https://a.test/b) [p]");
});

const zip = (...names) => {
  const parts = [Buffer.from("PK\x03\x04", "latin1"), Buffer.alloc(26)];
  let at = 30;
  const start = at;
  for (const n of names) { const h = Buffer.alloc(46); h.writeUInt32LE(0x02014b50, 0); h.writeUInt16LE(n.length, 28); parts.push(h, Buffer.from(n)); at += 46 + n.length; }
  const e = Buffer.alloc(22); e.writeUInt32LE(0x06054b50, 0); e.writeUInt16LE(names.length, 10); e.writeUInt32LE(start, 16);
  return Buffer.concat([...parts, e]);
};
const f = (name, bytes) => ({ name, data: Buffer.from(bytes).toString("base64") });
test("a file is what its bytes say, and never a program", () => {
  assert.equal(kindOf(Buffer.from("%PDF-1.7 x"), "a.txt"), "pdf");
  assert.equal(kindOf(zip("word/document.xml"), "a.zip"), "docx");
  assert.equal(kindOf(zip("META-INF/container.xml", "OEBPS/a.xhtml", "OEBPS/x.js"), "a.epub"), "epub");
  assert.equal(kindOf(zip("notes.txt"), "a.zip"), "zip");
  for (const b of [zip("x/app.apk"), zip("run.exe"), zip("classes.dex")]) assert.equal(kindOf(b, "a.zip"), null);
  assert.equal(kindOf(Buffer.from("MZ\x90\0\0"), "a.txt"), null);
  assert.equal(kindOf(Buffer.from("<html>"), "a.html"), null);
  assert.equal(kindOf(Buffer.from("line\n"), "a.log"), "log");
  assert.equal(kindOf(png(), "x.txt"), "png");
  const [a] = readFiles([f("../..\\e(v)il`.log", "hello")]);
  assert.ok(!/[\\/()`]/.test(a.name) && a.type === "application/octet-stream", a.name);
  assert.ok(!readFiles([f("p.png", png())])[0].bytes.includes("Somebody Private"));
  assert.throws(() => readFiles([f("a.txt", "x".repeat(MAX_BYTES - 5)), f("b.txt", "y".repeat(900))]), /3 MB/);
  assert.throws(() => readFiles(Array(4).fill(f("a.txt", "x"))), /Up to 3/);
});

test("the storage never fills, and a closed report's files go", async () => {
  const db = memoryDb(), gone = [];
  const blob = { putFile: async (n) => `https://b.test/${n}`, remove: async (u) => gone.push(...u) };
  const file = (size) => [{ name: "a.txt", ext: "txt", type: "application/octet-stream", bytes: Buffer.alloc(size) }];
  const put = (who, size, n = 5) => keepFiles({ db, blob, files: file(size), who, n, now: 1_800_000_000_000 });
  for (let i = 0; i < 3; i++) assert.equal((await put("a", 3_000_000)).kept.length, 1);
  assert.deepEqual((await put("a", 3_000_000)).left, ["a.txt"], "one phone's month");
  assert.ok(PHONE_MONTH < 12_000_000);
  assert.equal((await put("b", 10, 6)).kept.length, 1, "somebody else goes on");
  await db.one("SET", "fs", 799_999_995);
  assert.equal((await put("c", 10)).kept.length, 0, "the brake");
  await db.one("SET", "fs", 9_000_010);
  assert.equal(await dropFiles({ db, blob, n: 5 }), 3);
  assert.equal(gone.length, 3);
  assert.equal(await db.one("GET", "fs"), "10");
  assert.equal((await keepFiles({ db, blob: null, files: file(1), who: "z", n: 1, now: 0 })).left.length, 1, "no storage, the words still go");
});
