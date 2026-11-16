#!/usr/bin/env node
/**
 * A card that pops up and leaves on its own can also be swiped away.
 *
 * Bug identified here: of the cards that pop up over Filet - a job's started card, the message
 * at the bottom, the viewers' continue card, Carry on's Undo, a send from another phone - only the
 * last could be swiped off. It had a swipe written for it alone, so every card written after it
 * had nothing to copy and the ones that looked alike behaved differently. They now share
 * `Modifier.swipeAway` from `ui/SwipeAway.kt`, and this check keeps a new one from skipping it.
 *
 * The rule: a composable that waits (`delay(`) and then hides itself is a pop-up card, and it
 * calls `swipeAway(`, or it is listed in EXEMPT with the reason a swipe would be wrong there.
 *
 * "Hides itself" is read from the shapes this codebase uses for it: a `shown`/`visible` flag set
 * to false, `leaving = true`, `onDone()` or `clearDone(`. The limit, said plainly: a card whose
 * timer lives in its caller (Carry on's Undo is one) is not seen here, and a new way of hiding
 * would not be either. It sees the code, not the screen.
 *
 *   node tools/check-popups.mjs              check
 *   node tools/check-popups.mjs --selftest   prove it catches a card with no swipe
 *
 * Prints "POPUPS OK" only after every assertion passes.
 */
import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative, sep } from "node:path";

/**
 * Composables that hide themselves on a timer and are not pop-up cards, as `file:function`, and
 * why. A line here is a decision somebody has to defend; that is why it carries its reason.
 */
const EXEMPT = {};

const SANCTIONED = "swipeAway";
const ROOTS = ["app/src/main/java"];
const HIDES = /\b(?:shown|visible|show)\s*=\s*false\b|\.leaving\s*=\s*true\b|\bonDone\(\)|\bclearDone\(/;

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

/** The index just past the bracket that closes the one at [open], or -1. */
function closing(text, open, a, b) {
  let depth = 0;
  for (let i = open; i < text.length; i++) {
    if (text[i] === a) depth++;
    else if (text[i] === b && --depth === 0) return i + 1;
  }
  return -1;
}

/** Every `@Composable` function with a block body, as { name, body }. */
export function composables(text) {
  const out = [];
  const re = /@Composable\b[^\n]*\n(?:\s*@[^\n]*\n)*\s*(?:(?:private|internal|public|inline|fun\s+[A-Za-z_.]+\.)\s+)*fun\s+(?:[A-Za-z_]+\.)?([A-Za-z_]\w*)\s*\(/g;
  for (const m of text.matchAll(re)) {
    const paren = m.index + m[0].length - 1;
    const afterParams = closing(text, paren, "(", ")");
    if (afterParams < 0) continue;
    // A block body opens with `{` before anything else that is not a return type; an expression
    // body (`=`) is not a card.
    const rest = text.slice(afterParams);
    const head = rest.match(/^\s*(?::\s*[^={]+)?\s*([{=])/);
    if (!head || head[1] !== "{") continue;
    const open = afterParams + head[0].length - 1;
    const end = closing(text, open, "{", "}");
    if (end < 0) continue;
    out.push({ name: m[1], body: text.slice(open, end) });
  }
  return out;
}

export function check(files, readFile, exempt) {
  const problems = [];
  let scanned = 0;
  let using = 0;
  const seen = new Set();

  for (const file of files) {
    const rel = file.split(sep).join("/");
    const text = readFile(file);
    scanned++;
    if (!text.includes("@Composable")) continue;
    for (const { name, body } of composables(text)) {
      const id = `${rel}:${name}`;
      if (body.includes(`${SANCTIONED}(`)) using++;
      if (!body.includes("delay(") || !HIDES.test(body)) continue;
      seen.add(id);
      if (body.includes(`${SANCTIONED}(`)) continue;
      if (Object.prototype.hasOwnProperty.call(exempt, id)) continue;
      problems.push(
        `${id} pops up and hides itself on a timer, but cannot be swiped away. Put ` +
          `Modifier.${SANCTIONED} from ui/SwipeAway.kt first on the card, or add "${id}" to ` +
          `EXEMPT in this checker with the reason a swipe would be wrong there.`,
      );
    }
  }

  if (scanned < 40) problems.push(`only scanned ${scanned} files; the source layout changed`);
  if (using === 0) problems.push(`nothing uses ${SANCTIONED}; the shared swipe is dead`);
  for (const id of Object.keys(exempt)) {
    if (!seen.has(id)) problems.push(`EXEMPT lists ${id}, which no longer hides itself on a timer`);
    if (!exempt[id] || exempt[id].length < 20) problems.push(`EXEMPT ${id} has no real reason`);
  }
  return { problems, scanned, using, cards: seen.size };
}

if (process.argv.includes("--selftest")) {
  const card = (name, extra) =>
    `@Composable\nprivate fun ${name}(onDone: () -> Unit) {\n  LaunchedEffect(Unit) { delay(1900); onDone() }\n` +
    `  Text("x", modifier = Modifier${extra})\n}\n`;
  const filler = Array.from({ length: 45 }, (_, i) => [`f/Filler${i}.kt`, "// nothing"]);
  const tree = (extra) => new Map([
    ["f/Good.kt", card("Good", `.swipeAway(SwipeEdge.EITHER, onDone).clip(shape)`)],
    ["f/Plain.kt", "@Composable\nfun Plain() {\n  Text(\"no timer here\")\n}\n"],
    ...filler,
    ...extra,
  ]);
  const run = (t, ex = {}) => check([...t.keys()], (f) => t.get(f), ex);

  const clean = run(tree([]));
  if (clean.problems.length || clean.cards !== 1) {
    console.error("SELFTEST FAIL: the good tree did not pass: " + (clean.problems.join("; ") || `cards=${clean.cards}`));
    process.exit(1);
  }

  const cases = [
    ["a new message with no swipe", tree([["f/Bare.kt", card("Bare", ".clip(shape)")]]), {}, /f\/Bare\.kt:Bare pops up/],
    [
      "a card that hides through its own flag",
      tree([["f/Flag.kt", "@Composable\ninternal fun Flag() {\n  var shown by remember { mutableStateOf(true) }\n  LaunchedEffect(Unit) { delay(3000)\n shown = false }\n}\n"]]),
      {},
      /f\/Flag\.kt:Flag pops up/,
    ],
    [
      "a card that leaves by its leaving mark",
      tree([["f/Leave.kt", "@Composable\nprivate fun Leave(c: Shown) {\n  LaunchedEffect(Unit) {\n    delay(lifeMs)\n    c.leaving = true\n  }\n}\n"]]),
      {},
      /f\/Leave\.kt:Leave pops up/,
    ],
    ["an exemption for a card that is gone", tree([]), { "f/Gone.kt:Gone": "a reason long enough to look real" }, /no longer hides itself/],
    ["an exemption with no reason", tree([["f/Bare.kt", card("Bare", "")]]), { "f/Bare.kt:Bare": "because" }, /no real reason/],
    ["the shared swipe falling out of use", new Map(filler), {}, /the shared swipe is dead/],
    ["looking in the wrong place", new Map([["f/Good.kt", card("Good", ".swipeAway(SwipeEdge.END) {}")]]), {}, /source layout changed/],
  ];

  let failures = 0;
  for (const [name, t, ex, expected] of cases) {
    const { problems } = run(t, ex);
    if (!problems.some((p) => expected.test(p))) {
      failures++;
      console.error(`SELFTEST FAIL: "${name}" not caught. Got: ${problems.join("; ") || "(nothing)"}`);
    }
  }
  if (failures) {
    console.error(`POPUPS SELFTEST: ${failures} case(s) not caught`);
    process.exit(1);
  }
  console.log(`POPUPS SELFTEST OK  (1 positive control, ${cases.length} negative controls all caught)`);
} else {
  const files = ROOTS.flatMap((r) => walk(r)).map((f) => relative(".", f));
  const { problems, scanned, using, cards } = check(files, (f) => readFileSync(f, "utf8"), EXEMPT);
  if (problems.length) {
    console.error("POPUPS PROBLEMS: " + problems.length);
    for (const p of problems) console.error("  " + p);
    process.exit(1);
  }
  console.log(`POPUPS OK  (${scanned} files, ${cards} cards that hide on a timer, ${using} using the shared swipe)`);
}
