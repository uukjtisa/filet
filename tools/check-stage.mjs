#!/usr/bin/env node
/**
 * The Stage plays through the video engines, draws through TextureView, and has one gate.
 *
 * Three rules from docs/design/specs/filet-stage-spec.md, each one a failure that compiles and
 * looks fine in a quick try:
 *
 *  1. Nothing under `stage/` names `SurfaceView`. A SurfaceView is a separate layer that neither
 *     turns nor scales with the layout, so a turned or zoomed tile would draw its picture
 *     unturned, in the wrong place. Every engine a Stage opens asks for
 *     `VideoEngine.Output.TEXTURE`.
 *  2. Nothing under `stage/` builds its own player (`ExoPlayer.Builder`, `MediaPlayer(`). A
 *     tile gets its engine from `VideoEngines.open`, so the decoder choice, the fallbacks and
 *     the fixes the video player has had apply to the Stage too.
 *  3. `StageRules.addable` is called from one place outside the rules: `SelectionShape.of`.
 *     What a Stage takes is decided once, so the menus, the picker and the Stage itself agree.
 *
 * The limit, said plainly: this reads the source, not the behaviour.
 *
 *   node tools/check-stage.mjs              check
 *   node tools/check-stage.mjs --selftest   prove it catches each rule broken
 *
 * Prints "STAGE OK" only after every assertion passes.
 */
import { readdirSync, readFileSync, statSync, mkdtempSync, mkdirSync, writeFileSync, rmSync } from "node:fs";
import { join, sep } from "node:path";
import { tmpdir } from "node:os";

const PKG = "dev/niccc2007/filet";

function walk(dir, out = []) {
  let entries;
  try {
    entries = readdirSync(dir);
  } catch {
    return out;
  }
  for (const name of entries) {
    const full = join(dir, name);
    if (statSync(full).isDirectory()) walk(full, out);
    else if (name.endsWith(".kt")) out.push(full);
  }
  return out;
}

/** Comments out of the way, so a KDoc naming SurfaceView to explain the rule does not trip it. */
function code(text) {
  return text.replace(/\/\*[\s\S]*?\*\//g, "").replace(/\/\/[^\n]*/g, "");
}

function check(src) {
  const problems = [];
  const root = join(src, ...PKG.split("/"));
  const stageDir = join(root, "stage");
  for (const file of walk(stageDir)) {
    const name = file.split(sep).slice(-1)[0];
    const body = code(readFileSync(file, "utf8"));
    if (/\bSurfaceView\b/.test(body)) problems.push(`stage/${name} names SurfaceView: tiles draw through TextureView`);
    if (/ExoPlayer\.Builder|\bMediaPlayer\s*\(/.test(body)) problems.push(`stage/${name} builds its own player: use VideoEngines.open`);
    const opens = body.match(/VideoEngines\.open\([^\n]*/g) ?? [];
    for (const call of opens) {
      if (!call.includes("Output.TEXTURE")) problems.push(`stage/${name} opens an engine without VideoEngine.Output.TEXTURE`);
    }
  }
  const allowed = new Set([join(stageDir, "StageRules.kt"), join(root, "browser", "SelectionActions.kt")]);
  for (const file of walk(join(src, "dev"))) {
    if (allowed.has(file)) continue;
    const body = code(readFileSync(file, "utf8"));
    if (/StageRules\.addable\s*\(/.test(body)) {
      problems.push(`${file.split(sep).slice(-2).join("/")} calls StageRules.addable: the one gate is SelectionShape.of`);
    }
  }
  return problems;
}

function selftest() {
  const tmp = mkdtempSync(join(tmpdir(), "check-stage-"));
  const src = join(tmp, "src");
  const stage = join(src, ...PKG.split("/"), "stage");
  const browser = join(src, ...PKG.split("/"), "browser");
  mkdirSync(stage, { recursive: true });
  mkdirSync(browser, { recursive: true });
  const write = (dir, name, text) => writeFileSync(join(dir, name), text);
  let failures = 0;
  const expect = (label, wantProblems) => {
    const got = check(src).length > 0;
    if (got !== wantProblems) {
      console.error(`SELFTEST FAIL: ${label} (expected ${wantProblems ? "a problem" : "none"})`);
      failures++;
    }
  };
  try {
    write(stage, "StageRules.kt", "object StageRules { fun addable(x: List<Any>) = true }\n");
    write(browser, "SelectionActions.kt", "val ok = StageRules.addable(emptyList())\n");
    write(stage, "Tile.kt", "// A SurfaceView would not turn.\nval e = VideoEngines.open(ctx, uri, ev, rung, VideoEngine.Output.TEXTURE)\n");
    expect("a clean Stage", false);

    write(stage, "Bad.kt", "val v = SurfaceView(ctx)\n");
    expect("a SurfaceView under stage", true);
    write(stage, "Bad.kt", "val p = ExoPlayer.Builder(ctx).build()\n");
    expect("a player built by hand", true);
    write(stage, "Bad.kt", "val e = VideoEngines.open(ctx, uri, ev, rung)\n");
    expect("an engine opened for a surface", true);
    write(stage, "Bad.kt", "val x = 1\n");
    write(browser, "Other.kt", "val y = StageRules.addable(emptyList())\n");
    expect("a second gate", true);
  } finally {
    rmSync(tmp, { recursive: true, force: true });
  }
  if (failures) process.exit(1);
  console.log("STAGE SELFTEST OK");
}

if (process.argv.includes("--selftest")) {
  selftest();
} else {
  const problems = check("app/src/main/java");
  if (problems.length) {
    for (const p of problems) console.error("FAIL  " + p);
    process.exit(1);
  }
  console.log("STAGE OK");
}
