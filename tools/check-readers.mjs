#!/usr/bin/env node
/**
 * The reader engines in the app's assets are the published ones, and nothing in our own pages
 * reaches past them.
 *
 *  - every file under assets/readers/ is pinned in PINS.json by SHA-256, or is one of Filet's own
 *    (`filet-*`): a changed or added engine file fails, so an engine is never quietly patched
 *  - Filet's own pages have no inline script, no address on the network, and no eval: the page's
 *    policy would refuse them on the phone, where the only sign is a blank screen
 *  - the licence of each engine is beside it
 *  - a sheet that fills the screen never makes a column narrower than its longest number, and
 *    wrapped words get the lines they need (filet-pour.js, run here because it is a page's script)
 *
 *   node tools/check-readers.mjs             check
 *   node tools/check-readers.mjs --selftest  prove it can fail
 */
import { createHash } from "node:crypto";
import { existsSync, readFileSync, readdirSync, statSync } from "node:fs";
import { join } from "node:path";

import { pathToFileURL } from "node:url";

const DIR = join(import.meta.dirname, "..", "app/src/main/assets/readers");
const sha = (b) => createHash("sha256").update(b).digest("hex");

/** [files] is name to bytes. Answers what is wrong, one line each. */
export function problems(files, pins) {
  const out = [];
  for (const [name, bytes] of files) {
    if (name === "PINS.json") continue;
    if (/^filet-[\w-]+\.(html|js|css)$/.test(name)) {
      const s = bytes.toString("utf8");
      if (name.endsWith(".html") && /<script(?![^>]*\bsrc=)[^>]*>/i.test(s)) out.push(`${name}: inline script`);
      if (/\son\w+\s*=\s*["']/i.test(name.endsWith(".html") ? s : "")) out.push(`${name}: an inline handler`);
      if (/\beval\s*\(|new Function\s*\(/.test(s)) out.push(`${name}: eval`);
      for (const m of s.matchAll(/["'(](?:https?:)?\/\/(?!www\.w3\.org\/)[\w.-]+/g)) out.push(`${name}: an address on the network, ${m[0].slice(1)}`);
    } else if (!pins[name]) out.push(`${name}: not pinned. Engine files come from tools/vendor-readers.mjs`);
    else if (pins[name] !== sha(bytes)) out.push(`${name}: changed since it was vendored`);
  }
  for (const name of Object.keys(pins)) if (!files.has(name)) out.push(`${name}: pinned and missing`);
  for (const e of new Set(Object.keys(pins).map((n) => n.split("/")[0]))) if (!files.has(`${e}/LICENSE`)) out.push(`${e}: no LICENSE beside it`);
  return out;
}

if (process.argv.includes("--selftest")) {
  const b = (s) => Buffer.from(s);
  const good = new Map([["e/a.js", b("1")], ["e/LICENSE", b("MIT")], ["filet-x.html", b('<script type="module" src="filet-x.js"></script>')], ["filet-x.js", b('const ns = "http://www.w3.org/2000/svg"')]]);
  const pins = { "e/a.js": sha(b("1")), "e/LICENSE": sha(b("MIT")) };
  const withFile = (n, s) => new Map([...good, [n, b(s)]]);
  const cases = [
    ["as published", good, pins, 0],
    ["a patched engine", withFile("e/a.js", "2"), pins, 1],
    ["an added file", withFile("e/b.js", "1"), pins, 1],
    ["a missing file", new Map([...good].filter(([n]) => n !== "e/a.js")), pins, 1],
    ["no licence", new Map([...good].filter(([n]) => n !== "e/LICENSE")), { "e/a.js": pins["e/a.js"] }, 1],
    ["an inline script", withFile("filet-x.html", "<script>go()</script>"), pins, 1],
    ["an inline handler", withFile("filet-x.html", '<b onclick="go()">x</b>'), pins, 1],
    ["a network address", withFile("filet-x.js", 'fetch("https://cdn.example/x")'), pins, 1],
    ["eval", withFile("filet-x.js", "eval(x)"), pins, 1],
  ];
  let bad = 0;
  for (const [what, f, p, want] of cases) { const got = problems(f, p); if ((got.length > 0) !== (want > 0)) { console.error(`  FAIL ${what}: ${got.join("; ") || "nothing found"}`); bad++; } }
  const real = await import(pathToFileURL(join(DIR, "filet-pour.js")));
  if (!pouring({ ...real, pour: (nat, lo, room) => nat.map((n) => (n * room) / nat.reduce((a, b) => a + b, 0)) }).length) { console.error("  FAIL a pour that cuts numbers passed"); bad++; }
  if (!pouring({ ...real, lines: () => 1 }).length) { console.error("  FAIL wrapped words on one line passed"); bad++; }
  console.log(bad ? `READERS SELFTEST FAILED (${bad})` : `READERS SELFTEST OK  (${cases.length + 2} cases)`);
  process.exit(bad ? 1 : 0);
}

/** What is wrong with the sheet's arithmetic [m], one line each. */
export function pouring(m) {
  const out = [];
  const say = (ok, what) => { if (!ok) out.push(`filet-pour.js: ${what}`); };
  const sum = (a) => a.reduce((x, y) => x + y, 0);
  const cases = [[[103, 79, 64, 64, 64, 173], [58, 86, 70, 70, 50, 118], 360], [[64, 64], [20, 20], 1000], [[64], [900], 360], [Array(30).fill(64), Array(30).fill(46), 360], [[0, 64], [5, 20], 360]];
  for (const [nat, lo, room] of cases) {
    const w = m.pour(nat, lo, room, 3.4);
    say(w.every((x, i) => x >= lo[i] - 1e-6), "a column narrower than its words");
    say(sum(w) <= Math.max(room, sum(lo)) + 0.5, "wider than the screen with room to spare");
    if (sum(lo) < room && nat.every((n) => n * 3.4 * nat.length > room * 1.1 && n > 0)) say(sum(w) > room - 1, "the screen isn't filled");
    for (const by of [-1, -0.5, -0.01, 0, 0.5, 1]) say(m.slide(w, lo, by).every((x, i) => x >= lo[i] - 1e-6), `cut by the slider at ${by}`);
    say(m.slide(w, lo, -1).every((x, i) => Math.abs(x - lo[i]) < 1e-6), "tightest isn't as tight as the words");
  }
  for (const [words, room, want] of [[[], 50, 1], [[40], 50, 1], [[30, 30], 50, 2], [[20, 20], 50, 1], [[120], 50, 3], [[20, 120, 20], 50, 4], [[20, 120, 30], 50, 5], [[50], 50, 1]]) say(m.lines(words, 5, room) === want, `[${words}] in ${room} took ${m.lines(words, 5, room)} lines, not ${want}`);
  say(m.start(300, 400, 360, 600) === 1.2, "a small sheet isn't shown whole");
  say(m.start(500, 200, 360, 600) === 0.72, "a wide sheet isn't fitted");
  say(m.start(6000, 90000, 360, 600) === 0.85, "a huge sheet isn't readable");
  return out;
}

if (!existsSync(join(DIR, "PINS.json"))) { console.error("READERS FAILED: no PINS.json"); process.exit(1); }
const files = new Map(readdirSync(DIR, { recursive: true }).filter((f) => statSync(join(DIR, f)).isFile()).map((f) => [f.replace(/\\/g, "/"), readFileSync(join(DIR, f))]));
const out = files.has("filet-pour.js") ? pouring(await import(pathToFileURL(join(DIR, "filet-pour.js")))) : ["filet-pour.js: missing"];
out.push(...problems(files, JSON.parse(files.get("PINS.json").toString("utf8"))));
if (out.length) { console.error("READERS FAILED:\n  - " + out.join("\n  - ")); process.exit(1); }
console.log(`READERS OK  (${files.size - 1} files, all as published)`);
