#!/usr/bin/env node
/**
 * G8 - the palettes Filet draws with are whole and in order (TEMPLATE.md §3).
 *
 * Reads `ui/theme/Palette.kt`, where every palette the app uses is defined. Bug identified here:
 * this read `ui/theme/Slate.kt`, which nothing imports, so it checked a file that could drift
 * from what is on screen without anything noticing, and never looked at the palettes in use.
 *
 *  - every palette defines its light side first, then its dark one, and each says which it is;
 *  - Slate's dark ground, the default, is warm-neutral: a grey with a little warmth in it
 *    (r >= g >= b), never a pure neutral;
 *  - the seam is `fg3` at 28%, the one hairline (FILET-STANDARD.md, rule 5). It exists because
 *    `lineSoft` is the raised colour in every dark palette, so a rule drawn in it vanishes.
 *
 *   node tools/check-theme.mjs              check
 *   node tools/check-theme.mjs --selftest   prove it fails on each fault
 *
 * Prints "THEME OK" / "THEME SELFTEST OK" only after every assertion passes.
 */
import { readFileSync, existsSync } from "node:fs";

const FILE = "app/src/main/java/dev/niccc2007/filet/ui/theme/Palette.kt";

/** Every fault in [src], and what was checked. Pure, so the selftest can feed it anything. */
function check(src) {
  const s = src.replace(/\r\n/g, "\n");
  const faults = [];
  const start = s.indexOf("enum class PaletteSpec");
  if (start < 0) return { faults: ["enum class PaletteSpec not found"], palettes: [] };
  const body = s.slice(start, s.indexOf("\n    );", start) + 1 || undefined);
  const heads = [...body.matchAll(/^ {4}([A-Z][A-Z0-9_]*)\($/gm)];
  if (heads.length === 0) faults.push("no palettes found in PaletteSpec");
  const palettes = [];
  heads.forEach((h, i) => {
    const name = h[1];
    const block = body.slice(h.index, i + 1 < heads.length ? heads[i + 1].index : body.length);
    const light = block.indexOf("light = side(");
    const dark = block.indexOf("dark = side(");
    if (light < 0 || dark < 0) { faults.push(`${name}: needs both a light and a dark side`); return; }
    if (light > dark) faults.push(`${name}: the dark side is defined before the light one; light comes first`);
    const lightSide = block.slice(light, dark > light ? dark : block.length);
    const darkSide = block.slice(dark, light > dark ? light : block.length);
    if (!/isLight = true/.test(lightSide)) faults.push(`${name}: its light side does not say isLight = true`);
    if (!/isLight = false/.test(darkSide)) faults.push(`${name}: its dark side does not say isLight = false`);
    const bg = darkSide.match(/\bbg = 0xFF([0-9A-Fa-f]{6})/);
    if (!bg) { faults.push(`${name}: no dark ground (bg) found`); return; }
    palettes.push({ name, ground: bg[1].toUpperCase() });
  });
  const slate = palettes.find((p) => p.name === "SLATE");
  if (!slate) {
    faults.push("SLATE, the default palette, is missing");
  } else {
    const [r, g, b] = [0, 2, 4].map((i) => parseInt(slate.ground.slice(i, i + 2), 16));
    if (r === g && g === b) faults.push(`SLATE's dark ground #${slate.ground} is a pure neutral; it is warm-neutral by design`);
    else if (!(r >= g && g >= b)) faults.push(`SLATE's dark ground #${slate.ground} is not warm (expected r >= g >= b)`);
  }
  if (!/val FiletColors\.seam: Color get\(\) = fg3\.copy\(alpha = SEAM_ALPHA\)/.test(s)) {
    faults.push("the seam is missing: val FiletColors.seam = fg3 at SEAM_ALPHA");
  }
  const alpha = s.match(/const val SEAM_ALPHA = ([0-9.]+)f/);
  if (!alpha || Number(alpha[1]) !== 0.28) faults.push(`the seam is fg3 at 28%, not ${alpha ? alpha[1] : "undefined"}`);
  return { faults, palettes, slate };
}

function selftest() {
  const side = (light, bg) =>
    `side(\n            bg = 0xFF${bg}, surface = 0xFFFFFFFF,\n            isLight = ${light},\n        )`;
  const palette = (name, bg, order = "ld", flip = false) => {
    const l = `        light = ${side(!flip, "F5F4F0")},`;
    const d = `        dark = ${side(flip, bg)},`;
    return `    ${name}(\n${order === "ld" ? l + "\n" + d : d + "\n" + l}\n    ),`;
  };
  const seam = "val FiletColors.seam: Color get() = fg3.copy(alpha = SEAM_ALPHA)\nconst val SEAM_ALPHA = 0.28f\n";
  const file = (entries, tail = seam) => `enum class PaletteSpec(val light: PaletteSide, val dark: PaletteSide) {\n${entries.join("\n")}\n    );\n}\n${tail}`;
  const good = file([palette("SLATE", "161614"), palette("MOSS", "141613")]);
  const cases = [
    ["the palettes as they are, CRLF and all", good.replace(/\n/g, "\r\n"), null],
    ["a dark side defined first", file([palette("SLATE", "161614"), palette("MOSS", "141613", "dl")]), "light comes first"],
    ["a side that says the wrong thing", file([palette("SLATE", "161614", "ld", true)]), "isLight = true"],
    ["a pure grey ground", file([palette("SLATE", "1A1A1A")]), "pure neutral"],
    ["a cool ground", file([palette("SLATE", "14161A")]), "not warm"],
    ["no Slate", file([palette("MOSS", "141613")]), "SLATE, the default palette, is missing"],
    ["no seam", file([palette("SLATE", "161614")], ""), "the seam is missing"],
    ["a seam at another strength", file([palette("SLATE", "161614")], seam.replace("0.28f", "0.2f")), "not 0.2"],
  ];
  let bad = 0;
  for (const [what, src, expect] of cases) {
    const { faults } = check(src);
    const ok = expect === null ? faults.length === 0 : faults.some((f) => f.includes(expect));
    if (!ok) {
      bad++;
      console.error(`SELFTEST FAIL: ${what}: expected ${expect === null ? "no faults" : `"${expect}"`}, got ${JSON.stringify(faults)}`);
    }
  }
  if (bad) process.exit(1);
  console.log(`THEME SELFTEST OK  (${cases.length} cases)`);
}

if (process.argv.includes("--selftest")) {
  selftest();
} else {
  if (!existsSync(FILE)) { console.error(`FAIL: ${FILE} missing`); process.exit(1); }
  const { faults, palettes, slate } = check(readFileSync(FILE, "utf8"));
  if (faults.length) {
    for (const f of faults) console.error("FAIL: " + f);
    process.exit(1);
  }
  console.log(`THEME OK  (${palettes.length} palettes light first, SLATE's dark ground #${slate.ground} warm-neutral, the seam fg3 at 28%)`);
}
