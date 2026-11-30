#!/usr/bin/env node
/**
 * One place makes a pane the active one: the press that enters it.
 *
 * In a split, every action that names no pane acts on the focused one. The focus was once moved
 * by each tap handler for itself, file rows only, so a tap on anything else in the other pane
 * (a drive on Home, a remote, a category) acted in the pane that had the focus before. The pane
 * now takes the focus at the root, on the press, before anything inside it runs
 * (browser/PaneActivation.kt). This keeps it there:
 *
 *   - `focusSide(` is called by the ViewModel, which owns the state, and by PaneView once, in the
 *     root's activation; a handler that moves the focus itself is the old patch growing back;
 *   - `activatesPane(` is applied in PaneView only, on the pane's root.
 *
 *   node tools/check-pane-focus.mjs              check
 *   node tools/check-pane-focus.mjs --selftest   prove each rule catches what it is for
 *
 * Prints "PANE FOCUS OK" only after every assertion passes.
 */
import { readFileSync, readdirSync, statSync } from "node:fs";
import { join, relative } from "node:path";

const SRC = "app/src/main/java";
const VM = "app/src/main/java/dev/niccc2007/filet/browser/BrowserViewModel.kt";
const VIEW = "app/src/main/java/dev/niccc2007/filet/browser/PaneView.kt";
const DEFINES = "app/src/main/java/dev/niccc2007/filet/browser/PaneActivation.kt";

function count(code, re) {
  return (code.match(re) || []).length;
}

export function problems(files) {
  const found = [];
  for (const [path, text] of files) {
    const code = text.replace(/\/\*[\s\S]*?\*\//g, "").replace(/\/\/.*$/gm, "");
    const focus = count(code, /(?<!fun\s)\bfocusSide\(/g);
    if (path === VIEW) {
      if (focus !== 1) found.push(`${path}: calls focusSide ${focus} times; once, in the root's activatesPane`);
      if (count(code, /\.activatesPane\(/g) !== 1) found.push(`${path}: applies activatesPane other than once, on the pane's root`);
    } else if (path !== VM && focus > 0) {
      found.push(`${path}: moves the focus itself; the press that enters a pane does it (PaneActivation)`);
    }
    if (path !== VIEW && path !== DEFINES && /\.activatesPane\(/.test(code)) {
      found.push(`${path}: applies activatesPane; only the pane's root in PaneView does`);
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
  const root = "Modifier.activatesPane(side, fromKeys = { false }) { vm.focusSide(side) }";
  const CASES = [
    ["the root alone", [[VIEW, root]], false],
    ["the state owner", [[VM, "fun focusSide(side: Side) = Unit\nfocusSide(Side.A)"]], false],
    ["a mention in a comment", [["a/Home.kt", "// vm.focusSide(side) was here\nval x = 1"]], false],
    ["a handler moving the focus", [["a/Home.kt", "onClick = { vm.focusSide(side); open() }"]], true],
    ["a second call in the pane", [[VIEW, root + "\nval tap = { vm.focusSide(side) }"]], true],
    ["the root gone", [[VIEW, "Modifier.clickable { vm.focusSide(side) }"]], true],
    ["activation elsewhere", [[VIEW, root], ["a/Other.kt", "Modifier.activatesPane(1, { false }) {}"]], true],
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
  console.log(`PANE FOCUS SELFTEST OK  (${neg} negative controls, ${CASES.length - neg} positive)`);
  process.exit(0);
}

const files = walk(SRC).map((p) => [relative(".", p).replace(/\\/g, "/"), readFileSync(p, "utf8")]);
const found = problems(files);
if (found.length) {
  console.error("The focus moved somewhere other than the press that enters a pane:\n");
  for (const p of found) console.error("  " + p);
  process.exit(1);
}
console.log(`PANE FOCUS OK  (${files.length} files; the focus moves at the pane's root and in the ViewModel only)`);
