import assert from "node:assert/strict";
import { createHash, generateKeyPairSync, randomBytes, sign } from "node:crypto";
import { test } from "node:test";
import { hash, memoryDb } from "../lib/talk/db.mjs";
import { NEAR, NUMBERS, apart, gist, numbers, signs, verdict } from "../lib/talk/guard.mjs";
import { mark, readSigned, seal, sealed, sha256, signedText } from "../lib/talk/keys.mjs";
import { PAIRS, claimName, draw, face, looksGiven, pretends } from "../lib/talk/names.mjs";

const NOW = 1_800_000_000_000;
export function phone() {
  const { publicKey, privateKey } = generateKeyPairSync("ec", { namedCurve: "P-256" });
  const key = publicKey.export({ format: "der", type: "spki" }).toString("base64url");
  return {
    key,
    headers(op, body, { time = NOW, nonce = randomBytes(16).toString("base64url") } = {}) {
      const sig = sign("sha256", Buffer.from(signedText(op, time, nonce, sha256(body))), privateKey).toString("base64url");
      return new Headers({ "x-filet-key": key, "x-filet-time": String(time), "x-filet-nonce": nonce, "x-filet-sig": sig });
    },
  };
}
const read = (op, headers, body, now = NOW) => readSigned({ op, headers, body, now });

test("only the phone's own fresh signature counts, on this operation and this body", () => {
  const p = phone(), h = p.headers("reply", "{}");
  assert.ok(read("reply", h, "{}"));
  assert.equal(read("reply", h, '{"a":1}'), null, "another body");
  assert.equal(read("close", h, "{}"), null, "another operation");
  assert.equal(read("reply", h, "{}", NOW + 6 * 60_000), null, "an old one");
  const other = phone().headers("reply", "{}");
  other.set("x-filet-key", p.key);
  assert.equal(read("reply", other, "{}"), null, "signed by somebody else");
  for (const k of ["x-filet-key", "x-filet-sig"]) { const g = p.headers("reply", "{}"); g.set(k, "AAAA"); assert.equal(read("reply", g, "{}"), null); }
  const rsa = generateKeyPairSync("rsa", { modulusLength: 1024 }).publicKey.export({ format: "der", type: "spki" }).toString("base64url");
  const r = p.headers("reply", "{}"); r.set("x-filet-key", rsa);
  assert.equal(read("reply", r, "{}"), null, "another kind of key");
});

test("one key is one phone, and what is stored tells nobody which", () => {
  const p = phone(), a = read("x", p.headers("x", ""), ""), b = read("x", p.headers("x", ""), "");
  assert.equal(a.key, b.key);
  assert.notEqual(a.key, read("x", phone().headers("x", ""), "").key);
  assert.ok(!mark("salt", "phone", a.key).includes(a.key.slice(0, 8)));
  assert.notEqual(mark("salt", "phone", a.key), mark("pepper", "phone", a.key));
  assert.notEqual(mark("salt", "phone", "1.2.3.4"), mark("salt", "net", "1.2.3.4"));
});

test("a line copied from the bot is not believed", () => {
  const s = seal("salt", "128:Red Finch");
  assert.ok(sealed("salt", "128:Red Finch", s));
  for (const [t, g] of [["129:Red Finch", s], ["128:Blue Otter", s], ["128:Red Finch", s.slice(1)], ["128:Red Finch", undefined]]) assert.ok(!sealed("salt", t, g));
});

test("no two names alike in one report, not even asked for in the same instant", async () => {
  const db = memoryDb();
  let i = 0;
  const few = (n) => (n > 1_000 ? Math.floor(Math.random() * n) : [0, 0, 0, 0, 0, 1][i++ % 6]); // the same few again and again
  const names = await Promise.all(Array.from({ length: 40 }, (_, k) => claimName(db, "128", `phone${k}`, { pick: few })));
  assert.equal(new Set(names.map((n) => n.toLowerCase())).size, 40);
  assert.ok(names.every(looksGiven));
  assert.equal(await claimName(db, "128", "phone3"), names[3], "the same phone keeps its own");
  assert.equal(await claimName(db, "128", "x", { want: names[3] }) === names[3], false, "a taken one isn't given twice");
  assert.equal(await claimName(db, "129", "x", { want: names[3] }), names[3], "another report is another place");
  const twice = await Promise.all([claimName(db, "7", "me"), claimName(db, "7", "me")]);
  assert.equal(twice[0], twice[1], "one phone asking twice at once has one name");
  assert.ok(PAIRS > 8_000);
});

test("a typed name can't look like a given one or like the project", () => {
  for (const n of ["Red Finch", "red  finch", "Green Heron 12"]) assert.ok(looksGiven(n), n);
  for (const n of ["Mia", "Red", "Red Car", "Finch Red"]) assert.ok(!looksGiven(n), n);
  for (const n of ["Niccc2007", "N i c c c", "Dévéloper", "Filet Support", "uukjtisa!"]) assert.ok(pretends(n), n);
  assert.ok(!pretends("Mia"));
});

test("a face belongs to its name", () => {
  assert.deepEqual(face("Red Finch"), face("red finch"));
  const all = new Set(Array.from({ length: 300 }, () => draw()).map((n) => JSON.stringify(face(n))));
  assert.ok(all.size > 250);
  assert.equal(createHash("sha256").update("red finch").digest("hex").slice(0, 8), sha256("red finch").slice(0, 8));
});

const calm = { known: true, proof: true, fresh: false, trust: 0, spam: 0, netHour: 1, netSpam: 0, alike: 0, crash: false, hour: 1, day: 1 };
const go = (o) => verdict(signs({ ...calm, ...o }, NUMBERS));
test("who did nothing wrong goes up", () => {
  assert.equal(go({}), "up");
  assert.equal(go({ known: false, fresh: true, netSpam: 9 }), "up", "a spammer's neighbour");
  assert.equal(go({ proof: false }), "up", "an old phone without the proof");
  assert.equal(go({ crash: true, alike: 500, netSpam: 9 }), "up", "the crash everybody has");
  assert.equal(go({ known: false, fresh: true, proof: true, netHour: 5_000 }), "up", "a mobile network of thousands");
  assert.equal(go({ hour: 40, day: 90 }), "up", "somebody who writes a lot");
});
test("who tries to cheat doesn't", () => {
  assert.equal(go({ hour: 30, alike: 30 }), "wait", "thirty in a row");
  assert.equal(go({ known: false, spam: 1, alike: 9 }), "stop", "cleared data, the phone is known");
  assert.equal(go({ spam: 1, hour: 9 }), "stop", "through a VPN");
  assert.equal(go({ known: false, netSpam: 3, alike: 9 }), "wait", "a phone set back to new");
  assert.equal(go({ alike: 40, spam: 1 }), "stop", "just under every limit, for weeks");
  assert.equal(go({ known: false, proof: false, fresh: true, netHour: 400, netSpam: 5, alike: 90, hour: 200 }), "stop", "a script");
});

test("the limits differ for each phone and day, and follow the settings", () => {
  const a = numbers("", "normal", 0), b = numbers("", "normal", 1);
  assert.ok(a.perDay < b.perDay);
  assert.ok(numbers("", "strict").perDay < numbers("", "gentle").perDay);
  assert.equal(numbers('{"perDay":100}', "normal", 0.5).perDay, 100);
  assert.deepEqual(numbers("not json"), numbers(""));
  assert.equal(numbers('{"burst":-4}').burst, numbers("").burst);
});

test("like texts are found, different ones aren't", () => {
  const ad = "Best casino bonus of the year, click the link below and win big money today";
  assert.ok(apart(gist(ad), gist("BEST casino bonus of the year!! click the link below and win big money today 777")) <= NEAR);
  assert.ok(apart(gist(ad), gist("The song stops about ten seconds after I lock the phone, the notification still says playing")) > NEAR);
  assert.ok(apart(gist("The player stops when I lock the phone and plug it in"), gist("Copying to the memory card fails with a red message at the end")) > NEAR);
});

test("the store in memory answers as the real one does", async () => {
  let t = 0;
  const db = memoryDb(() => t);
  assert.deepEqual(await db.all(["SET", "a", 1, "EX", 10, "NX"], ["SET", "a", 2, "NX"], ["GET", "a"], ["INCRBY", "n", 2], ["INCRBY", "n", 3]), ["OK", null, "1", 2, 5]);
  t = 11_000;
  assert.equal(await db.one("GET", "a"), null);
  await db.all(["HSET", "h", "x", 1, "y", 2], ["HINCRBY", "h", "x", 4], ["HDEL", "h", "y"]);
  assert.deepEqual(hash(await db.one("HGETALL", "h")), { x: "5" });
  await db.all(["ZADD", "z", 3, "c"], ["ZADD", "z", 1, "a"], ["ZADD", "z", 2, "b"]);
  assert.deepEqual(await db.one("ZRANGE", "z", 0, 1, "REV"), ["c", "b"]);
  assert.equal(await db.one("ZREM", "z", "a", "q"), 1);
});
