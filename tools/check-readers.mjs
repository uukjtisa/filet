#!/usr/bin/env node
/**
 * The reader engines in the app's assets are the published ones, and nothing in our own pages
 * reaches past them.
 *
 *  - every file under assets/readers/ is pinned in PINS.json by SHA-256, or is one of Filet's own
 *    (`filet-*`): a changed or added engine file fails, so an engine is never quietly patched
 *  - Filet's own pages have no inline script, no address on the network, and no eval: the page's
 *    policy would refuse them on the phone, where the only sign is a blank screen
 *  - none of them asks for a part of the document by a Range header, which a phone's WebView breaks
 *  - the licence of each engine and font is beside it: LICENSE, or OFL.txt as fonts come with
 *  - git keeps every one of them: a folder an engine calls `build` was once ignored like our own, and
 *    everything passed on the one machine that had it
 *  - a sheet that fills the screen never makes a column narrower than its longest number, and
 *    wrapped words get the lines they need (filet-pour.js, run here because it is a page's script)
 *  - a sheet's headings stand where its cells do at every zoom, and a text table is read as written:
 *    quotes, line ends, separators, codes with zeros in front (filet-grid.js)
 *
 *   node tools/check-readers.mjs             check
 *   node tools/check-readers.mjs --selftest  prove it can fail
 */
import { spawnSync } from "node:child_process";
import { createHash } from "node:crypto";
import { existsSync, readFileSync, readdirSync, statSync } from "node:fs";
import { join } from "node:path";

import { pathToFileURL } from "node:url";

const DIR = join(import.meta.dirname, "..", "app/src/main/assets/readers");
const sha = (b) => createHash("sha256").update(b).digest("hex");

/** Names of two ways a book's fonts are scrambled. They are written as addresses and only ever compared with. */
const NAMES = ["http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC"];

/** What Filet's own pages use of an engine beyond what it offers. One released without it would fail on the phone and nowhere before. */
const LEANS = { "filet-word.js": ["renderedScale", "_slots="], "filet-sheet.js": ["forWorksheetMeasured("], "filet-book.js": ["value !== 'fit-width' && value !== 'fit-page'"] };

/** [files] is name to bytes. Answers what is wrong, one line each. */
export function problems(files, pins, ignored = []) {
  const out = ignored.map((n) => `${n}: ignored by git, so no other copy of the repository has it`);
  for (const [name, bytes] of files) {
    if (name === "PINS.json") continue;
    if (/^filet-[\w-]+\.(html|js|css)$/.test(name)) {
      const s = bytes.toString("utf8");
      if (name.endsWith(".html") && /<script(?![^>]*\bsrc=)[^>]*>/i.test(s)) out.push(`${name}: inline script`);
      if (/\son\w+\s*=\s*["']/i.test(name.endsWith(".html") ? s : "")) out.push(`${name}: an inline handler`);
      if (/\beval\s*\(|new Function\s*\(/.test(s)) out.push(`${name}: eval`);
      // Android's WebView skips to a Range itself in what the app answers with, so a piece is skipped twice and
      // the read fails, on a phone only. A piece is named in the address: `cut` in filet-page.js.
      if (/["'`]?\bRange["'`]?\s*:|["'`]range["'`]/i.test(s.replace(/\/\*[\s\S]*?\*\/|\/\/.*$/gm, ""))) out.push(`${name}: a Range header, which the WebView applies a second time`);
      // Found only by running that page: the inner name hides the shared one, and is not there yet where that is called.
      for (const m of s.matchAll(/^import \{([^}]*)\} from/gm)) for (const n of m[1].split(",").map((x) => x.split(" as ").pop().trim()).filter(Boolean)) if (new RegExp(`\\b(?:const|let|var|function|class)\\s+${n}\\b|\\b(?:const|let)\\s[^;=]*,\\s*${n}\\s*=|, ${n} = (?:async )?(?:\\(|\\w+ =>)`).test(s)) out.push(`${name}: ${n} is imported and made again`);
      for (const m of NAMES.reduce((t, n) => t.replaceAll(`'${n}'`, "''"), s).matchAll(/["'(](?:https?:)?\/\/(?!www\.w3\.org\/)[\w.-]+/g)) out.push(`${name}: an address on the network, ${m[0].slice(1)}`);
      // a page that asks for a file by a name an engine no longer has opens nothing at all
      for (const m of s.matchAll(/(?:from |import\()'\.\/([^']+)'/g)) if (!files.has(m[1])) out.push(`${name}: asks for ${m[1]}, which is not here`);
      for (const n of LEANS[name] ?? []) if (![...files].some(([f, b]) => /^(silurus|foliate)\//.test(f) && b.includes(n))) out.push(`${name}: leans on ${n} of the engine, which no longer has it`);
    } else if (!pins[name]) out.push(`${name}: not pinned. Engine files come from tools/vendor-readers.mjs`);
    else if (pins[name] !== sha(bytes)) out.push(`${name}: changed since it was vendored`);
  }
  for (const name of Object.keys(pins)) if (!files.has(name)) out.push(`${name}: pinned and missing`);
  for (const e of new Set(Object.keys(pins).map((n) => n.split("/")[0]))) if (!files.has(`${e}/LICENSE`) && !files.has(`${e}/OFL.txt`)) out.push(`${e}: no licence beside it`);
  return out;
}

/** Which of [names] under [dir] git leaves out. One that is already kept isn't, whatever the rules say. */
export function leftOut(names, dir) {
  const r = spawnSync("git", ["check-ignore", "--stdin"], { cwd: dir, input: names.join("\n"), encoding: "utf8" });
  return r.status === 0 ? r.stdout.split("\n").filter(Boolean) : [];
}

if (process.argv.includes("--selftest")) {
  const b = (s) => Buffer.from(s);
  const good = new Map([["e/a.js", b("1")], ["filet-page.js", b("export const say = 1")], ["e/LICENSE", b("MIT")], ["filet-x.html", b('<script type="module" src="filet-x.js"></script>')], ["filet-x.js", b('const ns = "http://www.w3.org/2000/svg"')]]);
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
    ["a scheme's name", withFile("filet-x.js", "a === 'http://www.idpf.org/2008/embedding'"), pins, 0],
    ["an address on that name's site", withFile("filet-x.js", "fetch('http://www.idpf.org/2008/embedding/x')"), pins, 1],
    ["eval", withFile("filet-x.js", "eval(x)"), pins, 1],
    ["a Range header", withFile("filet-x.js", "fetch(u, { headers: { Range: `bytes=0-9` } })"), pins, 1],
    ["a Range header, set by name", withFile("filet-x.js", "h.set('range', 'bytes=0-9')"), pins, 1],
    ["a shared name made again", withFile("filet-x.js", "import { say, cut } from './filet-page.js'\nconst a = 1, cut = x => x"), pins, 1],
    ["a shared name used", withFile("filet-x.js", "import { say, cut } from './filet-page.js'\nconst a = cut(1), b = say"), pins, 0],
    ["a file that is gone", withFile("filet-x.js", "const g = await import('./e/gone.js')"), pins, 1],
    ["a file that is here", withFile("filet-x.js", "const g = await import('./e/a.js')"), pins, 0],
    ["an engine without what a page leans on", withFile("filet-word.js", "v._slots"), pins, 1],
    ["a range of text", withFile("filet-x.js", "const range = document.createRange() // no Range: header"), pins, 0],
  ];
  let bad = 0;
  for (const [what, f, p, want] of cases) { const got = problems(f, p); if ((got.length > 0) !== (want > 0)) { console.error(`  FAIL ${what}: ${got.join("; ") || "nothing found"}`); bad++; } }
  if (!problems(good, pins, ["e/build/a.js"]).length) { console.error("  FAIL a file git ignores passed"); bad++; }
  if (leftOut(["build/x.js"], join(import.meta.dirname, "..")).length !== 1) { console.error("  FAIL git was not asked what it ignores"); bad++; }
  const real = await import(pathToFileURL(join(DIR, "filet-pour.js")));
  if (!pouring({ ...real, pour: (nat, lo, room) => nat.map((n) => (n * room) / nat.reduce((a, b) => a + b, 0)) }).length) { console.error("  FAIL a pour that cuts numbers passed"); bad++; }
  if (!pouring({ ...real, lines: () => 1 }).length) { console.error("  FAIL wrapped words on one line passed"); bad++; }
  const grid = await import(pathToFileURL(join(DIR, "filet-grid.js")));
  if (!gridding({ ...grid, axis: (s, rest, z) => grid.axis(s.map((x) => x * 1.01), rest, z) }).length) { console.error("  FAIL headings beside their cells passed"); bad++; }
  if (!gridding({ ...grid, table: (t, d) => t.split("\n").map((l) => l.split(d)) }).length) { console.error("  FAIL a table cut inside its quotes passed"); bad++; }
  if (!gridding({ ...grid, block: (a, pin, k, room) => { const [f, t] = grid.block(a, pin, k, room); return [f, t - 1]; } }).length) { console.error("  FAIL pieces that leave a cell out passed"); bad++; }
  console.log(bad ? `READERS SELFTEST FAILED (${bad})` : `READERS SELFTEST OK  (${cases.length + 7} cases)`);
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

/** What is wrong with where cells are and how a text table is read, [m] being filet-grid.js. One line each. */
export function gridding(m) {
  const out = [];
  const say = (ok, what) => { if (!ok) out.push(`filet-grid.js: ${what}`); };
  const same = (a, b, what) => say(JSON.stringify(a) === JSON.stringify(b), `${what}: ${JSON.stringify(a)}`);
  for (const z of [0.45, 0.73, 1, 1.37, 2.5]) {
    const sizes = [63, 0, 87, 41, 70], a = m.axis(sizes, 64, z);
    let p = 0;
    sizes.forEach((s, i) => { say(a.pos(i) === p, `column ${i} is at ${a.pos(i)}, not ${p}, at ${z}`); if (s) say(a.find(p) === i && a.find(p + Math.round(s * z) - 1) === i, `the wrong column under a finger at ${z}`); p += Math.round(s * z); });
    say(a.pos(7) === p + 2 * Math.round(64 * z) && a.find(p + 1) === 5, `empty columns past the last are misplaced at ${z}`);
    for (const room of [250, 400]) { const least = sizes.map((s) => s * z * 0.3), w = m.whole(sizes.map((s) => (s * room) / 261), z, room, least), all = m.axis(w, 64, z).all; say(all <= room + 3 && all >= room - 3 && w[1] === 0, `${all} wide on a screen of ${room} at ${z}`); }
  }
  // the pieces a sheet is drawn in hold every cell once, whole, hidden and very wide ones too, and never a frozen one
  for (const sizes of [[63, 0, 87, 41, 0, 0, 70, 900, 20], Array(400).fill(27), [0, 0, 50]]) for (const pin of [0, 2]) for (const z of [0.45, 1, 2.5]) {
    const a = m.axis(sizes, 64, z), seen = []; let end = pin;
    for (let k = 0; end < sizes.length + 40; k++) { const [f, t] = m.block(a, pin, k, 240); if (t > f) say(f === end, `piece ${k} begins at cell ${f}, not ${end}, at ${z}`); for (let i = f; i < t; i++) seen.push(i); end = Math.max(end, t); if (k > 9999) break; }
    say(seen.length === new Set(seen).size && seen[0] === pin && seen.at(-1) === pin + seen.length - 1, `cells left out of the pieces or in two of them, at ${z}`);
  }
  same([5, 0.05, 0.45, 9.996, 12, 0].map(m.figures), [0, -2, -1, 0.5, 1, "none"], "how many figures");
  const from = m.axis([100, 50, 0, 20], 64, 1), to = m.axis([50, 100, 0, 20], 64, 1);
  same([0, 50, 100, 125, 150, 160].map((p) => m.carry(p, from, to)), [0, 25, 50, 100, 150, 160], "a chart isn't over the same cells");
  same([0, 25, 26, 701, 702, 16383].map(m.letters), ["A", "Z", "AA", "ZZ", "AAA", "XFD"], "column letters");
  same(m.table('a,"b, c",d\r\n1,"said ""yes""\nthen",\n', ","), [["a", "b, c", "d"], ["1", 'said "yes"\nthen', ""]], "a table with quotes");
  same(m.table('a,"never closed\nb,c', ","), [["a", '"never closed'], ["b", "c"]], "a quote never closed");
  same(m.table("a;b;", ";"), [["a", "b", ""]], "a last empty cell"); same(m.table("", ","), [], "an empty file"); same(m.table("a\n\nb", ","), [["a"], [""], ["b"]], "an empty line");
  same(m.table("sep=;\r\na;b", ";"), [["a", "b"]], "Excel's own first line");
  same(["a,b\n1,2", "a;b\n1,5;2,5", "a\tb\nc, d\te", '"x;y;z",b\n"1;2;3",c', "sep=|\na|b", "one"].map(m.between), [",", ";", "\t", ",", "|", ","], "the separator");
  same(["1,250.50", "-3", "50%", "€ 12", "(40)", "00123", "2026-04-02", "0.5", "1 200", "abc", "12 beds", ""].map(m.amount), [true, true, true, true, true, false, false, true, true, false, false, false], "amounts");
  const bytes = (...b) => new Uint8Array(b);
  same([bytes(0xef, 0xbb, 0xbf, 0x61), bytes(0xff, 0xfe, 0x61, 0), bytes(0x4b, 0xf6), bytes(0x4b, 0xc3, 0xb6)].map((b) => m.decode(b)), ["a", "a", "Kö", "Kö"], "letters");
  return out;
}

if (!existsSync(join(DIR, "PINS.json"))) { console.error("READERS FAILED: no PINS.json"); process.exit(1); }
const files = new Map(readdirSync(DIR, { recursive: true }).filter((f) => statSync(join(DIR, f)).isFile()).map((f) => [f.replace(/\\/g, "/"), readFileSync(join(DIR, f))]));
const out = files.has("filet-pour.js") ? pouring(await import(pathToFileURL(join(DIR, "filet-pour.js")))) : ["filet-pour.js: missing"];
out.push(...(files.has("filet-grid.js") ? gridding(await import(pathToFileURL(join(DIR, "filet-grid.js")))) : ["filet-grid.js: missing"]));
out.push(...problems(files, JSON.parse(files.get("PINS.json").toString("utf8")), leftOut([...files.keys()], DIR)));
if (out.length) { console.error("READERS FAILED:\n  - " + out.join("\n  - ")); process.exit(1); }
console.log(`READERS OK  (${files.size - 1} files, all as published)`);
