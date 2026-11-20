#!/usr/bin/env node
/**
 * One engine behind every folder size, and nothing growing a second one beside it.
 *
 * Folder sizes had two engines once - the rows' walk queue and Disk map's walk - and they
 * disagreed on the same folder, walked the same trees twice, and each had its own staleness
 * bug. The size engine (`sizes/`) replaced the first; this keeps it the only one:
 *
 *   - nothing names the classes it replaced (FolderMeasure and the walk-state types);
 *   - only the places that are allowed to provide a folder-total source do so, so a list
 *     cannot quietly read a different figure from the row next to it.
 *
 *   node tools/check-sizes.mjs              check
 *   node tools/check-sizes.mjs --selftest   prove each rule catches what it is for
 *
 * Prints "SIZES OK" only after every assertion passes.
 */
import { readFileSync, readdirSync, statSync } from "node:fs";
import { join, relative } from "node:path";

const SRC = "app/src/main/java";

/** Names of what the engine replaced. A reference to any of them is a second engine growing back. */
const GONE = ["FolderMeasure", "WalkState", "TallySource", "CachedTally", "SizeView"];

/**
 * The files that may provide `LocalFolderBytes`, each for a reason.
 */
const PROVIDERS = new Map([
  // The engine, once, above every list.
  ["app/src/main/java/dev/niccc2007/filet/MainActivity.kt", "the engine"],
  // A fixed stand-in for the settings preview, which must not measure anything.
  ["app/src/main/java/dev/niccc2007/filet/settings/RowDetailCard.kt", "the settings sample"],
  // Disk map's walk, until the analyzer reads the engine too (plan step 9).
  ["app/src/main/java/dev/niccc2007/filet/browser/PaneView.kt", "Disk map, until step 9"],
]);

export function problems(files) {
  const found = [];
  for (const [path, text] of files) {
    const code = text.replace(/\/\*[\s\S]*?\*\//g, "").replace(/\/\/.*$/gm, "");
    for (const name of GONE) {
      if (new RegExp(`\\b${name}\\b`).test(code)) found.push(`${path}: names ${name}, which the size engine replaced`);
    }
    if (/LocalFolderBytes\s+provides/.test(code) && !PROVIDERS.has(path)) {
      found.push(`${path}: provides LocalFolderBytes; folder figures come from the size engine (see PROVIDERS)`);
    }
  }
  return found;
}

function walk(dir, out = []) {
  for (const name of readdirSync(dir)) {
    const p = join(dir, name);
    if (statSync(p).isDirectory()) walk(p, out);
    else if (p.endsWith(".kt")) out.push(p);
  }
  return out;
}

if (process.argv.includes("--selftest")) {
  const CASES = [
    ["an engine reader", [["a/Rows.kt", "val t = engine.total(path)"]], false],
    ["a mention in a comment", [["a/Rows.kt", "// FolderMeasure used to do this\nval x = 1"]], false],
    ["the old queue back", [["a/Rows.kt", "val m = FolderMeasure.of(graph)"]], true],
    ["a walk state", [["a/Sheet.kt", "is WalkState.Done -> 1"]], true],
    ["a second provider", [["a/Other.kt", "CompositionLocalProvider(LocalFolderBytes provides mine) {}"]], true],
    ["the allowed provider", [["app/src/main/java/dev/niccc2007/filet/MainActivity.kt", "LocalFolderBytes provides folderBytes"]], false],
  ];
  let bad = 0;
  for (const [name, files, expect] of CASES) {
    const got = problems(files).length > 0;
    if (got !== expect) {
      console.error(`SELFTEST FAILED: ${name} - expected ${expect ? "caught" : "clean"}`);
      bad++;
    }
  }
  if (bad) process.exit(1);
  const neg = CASES.filter((c) => c[2]).length;
  console.log(`SIZES SELFTEST OK  (${neg} negative controls, ${CASES.length - neg} positive)`);
  process.exit(0);
}

const files = walk(SRC).map((p) => [relative(".", p).replace(/\\/g, "/"), readFileSync(p, "utf8")]);
const found = problems(files);
if (found.length) {
  console.error("A second source of folder sizes:\n");
  for (const p of found) console.error("  " + p);
  process.exit(1);
}
console.log(`SIZES OK  (${files.length} files, ${GONE.length} replaced names absent, ${PROVIDERS.size} allowed providers)`);
