#!/usr/bin/env node
/**
 * One wiring of a pane's actions, read by every menu that offers them.
 *
 * The rows a selection can have are one list (`selectionActions` in browser/SelectionActions.kt).
 * What was copied was the call that wires them: the selection bar and the hold menu each wrote
 * it out, ninety lines of icons, callbacks and gates, and the copies drifted. Make a link file
 * and Edit link were wired in the hold menu's copy only, so a selection's More never offered
 * them. The pane's list is built once now, by `paneSelectionActions` (browser/PaneActions.kt),
 * and a surface filters it (the bar's More drops what is on the bar); it never builds its own.
 * This keeps it so:
 *
 *   - `selectionActions(` is called only where the actions act on something other than a pane's
 *     selection, each named below with what it acts on; a new call anywhere else is a second
 *     copy of the wiring growing back;
 *   - `paneSelectionActions(` calls `selectionActions(` once, and the selection bar
 *     (BrowserScreen.kt) and the hold menu (PaneView.kt) each build their list through it.
 *
 *   node tools/check-one-action-list.mjs              check
 *   node tools/check-one-action-list.mjs --selftest   prove each rule catches what it is for
 *
 * Prints "ONE ACTION LIST OK" only after every assertion passes.
 */
import { readFileSync, readdirSync, statSync } from "node:fs";
import { join, relative } from "node:path";

const SRC = "app/src/main/java";
const B = "app/src/main/java/dev/niccc2007/filet/";
const PANE = B + "browser/PaneActions.kt";
const DEFINES = B + "browser/SelectionActions.kt";
/** Where the actions act on something other than a pane's selection, and what. */
const OTHER = {
  [B + "handlers/ViewerMenu.kt"]: "the one file open in a viewer",
  [B + "playback/PlaylistMenus.kt"]: "songs held in a playlist",
};
/** The surfaces that show a pane's selection actions, each through the one builder. */
const READERS = [B + "browser/BrowserScreen.kt", B + "browser/PaneView.kt"];

function count(code, re) {
  return (code.match(re) || []).length;
}

export function problems(files) {
  const found = [];
  const seen = new Set();
  for (const [path, text] of files) {
    seen.add(path);
    const code = text.replace(/\/\*[\s\S]*?\*\//g, "").replace(/\/\/.*$/gm, "");
    const builds = count(code, /(?<!fun\s)(?<![\w.])selectionActions\(/g);
    if (path === PANE) {
      if (builds !== 1) found.push(`${path}: calls selectionActions ${builds} times; once, the pane's one list`);
    } else if (path in OTHER || path === DEFINES) {
      // A list for something else, named in OTHER; or the definition itself.
    } else if (builds > 0) {
      found.push(`${path}: builds a pane's actions itself; use paneSelectionActions and filter what it returns`);
    }
    if (READERS.includes(path) && count(code, /(?<!fun\s)\bpaneSelectionActions\(/g) !== 1) {
      found.push(`${path}: does not build its list through paneSelectionActions exactly once`);
    }
  }
  for (const p of [PANE, ...READERS]) if (!seen.has(p)) found.push(`${p}: missing`);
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
  const one = "fun paneSelectionActions() = selectionActions(count = 1)";
  const read = "val a = paneSelectionActions(vm, { p }, s, 1, null)";
  const base = [[PANE, one], [READERS[0], read], [READERS[1], read]];
  const CASES = [
    ["the one builder and its two readers", base, false],
    ["a viewer's own list", [...base, [B + "handlers/ViewerMenu.kt", "selectionActions(count = 1)"]], false],
    ["a mention in a comment", [...base, ["a/Other.kt", "// selectionActions( was here"]], false],
    ["the definition", [...base, [DEFINES, "fun selectionActions(count: Int) = listOf()"]], false],
    ["a second copy in a surface", [...base, ["a/Other.kt", "val x = selectionActions(count = 2)"]], true],
    ["the bar building its own again", [[PANE, one], [READERS[0], "val a = selectionActions(count = 1)"], [READERS[1], read]], true],
    ["the builder calling it twice", [[PANE, one + "\nval b = selectionActions(count = 2)"], [READERS[0], read], [READERS[1], read]], true],
    ["a reader dropped", [[PANE, one], [READERS[0], read]], true],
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
  console.log(`ONE ACTION LIST SELFTEST OK  (${neg} negative controls, ${CASES.length - neg} positive)`);
  process.exit(0);
}

const files = walk(SRC).map((p) => [relative(".", p).replace(/\\/g, "/"), readFileSync(p, "utf8")]);
const found = problems(files);
if (found.length) {
  console.error("A pane's actions are wired somewhere other than paneSelectionActions:\n");
  for (const p of found) console.error("  " + p);
  process.exit(1);
}
console.log(`ONE ACTION LIST OK  (${files.length} files; one wiring for the bar, its More and the hold menu)`);
