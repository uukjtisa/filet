#!/usr/bin/env node
/**
 * The mechanical half of the Filet standard (docs/design/FILET-STANDARD.md).
 *
 * The standard says how every dialogue, sheet, menu, card, bar and row is built, so a new screen
 * can follow it and be checked against it. Most of it needs eyes. What this checks is the part a
 * reader of the source can settle without running the app:
 *
 *   windows     no window of its own: Dialog, Popup, the date pickers, Material sheets and menus
 *               live in the kit (ui/dialogs, browser/SubMenu.kt) and nowhere else
 *   confirm     a dialogue whose main answer is destructive has the red header and no close cross
 *   footer      the filled button is the last one; a destructive alternative goes far left
 *   colours     no colour typed in as hex outside the theme and the generated icon art
 *   separators  no hairline filled with lineSoft, which is the raised colour in every dark palette
 *   stillness   anything that animates for ever asks reduceMotion() first
 *   endless     an animation with no end says when it runs (`// ENDLESS: <when>` on the line
 *               before) and is read while drawing, never with `by` while composing. One dot that
 *               breathed for ever kept Home drawing 120 frames a second
 *   material    no Material text field or card: DlgField, BasicTextField and the kit's cards
 *   fields      a text field in a dialogue is DlgField, which takes the focus itself (DlgFocus):
 *               no BasicTextField, FocusRequester or requestFocus inside a Dlg
 *   corners     corner radii come from the kit's ladder: up to 11 by role, then 12 14 18 20 22
 *   loading     an empty state is not a loading state: no EmptyTab that says "Looking…"
 *   quotes      a file name in a dialogue is in curly quotes, not straight ones
 *   verbs       a button says what it does: no OK, Yes or No
 *   qr          a QR outside the qr package is TappableQr, so every code opens its large view
 *   copy        a copy control that stays on screen answers with a check: DlgCopyBtn, DlgCopyBox,
 *               DlgCopyPick, or copied = on SmallBtn, SmallButton and DlgPick
 *   labels      a label is never cut to one line with an ellipsis: FitLabel shrinks it, then wraps
 *               it (a name of any length may be cut, with a STANDARD OK saying it is a name)
 *   titles      the one-handed band's header lines (its title, detail and drive line) are one line
 *               at any length: FittedLine, with no Text, maxLines or ellipsis inside the functions
 *               that draw them (TITLE_FUNS)
 *
 * Existing deviations are the debt listed in the standard, counted per file in
 * check-standard.baseline.json. The count can fall and never rise: a file that gains one fails,
 * and a file that pays one off is reported so the baseline can be lowered to lock it in.
 * A justified exception says so in place, with `// STANDARD OK: <reason>` on the line before.
 *
 *   node tools/check-standard.mjs                   check
 *   node tools/check-standard.mjs --selftest        prove every rule catches what it is for
 *   node tools/check-standard.mjs --write-baseline  record today's counts (after paying debt off)
 */
import { readFileSync, readdirSync, statSync, writeFileSync, existsSync } from "node:fs";
import { join, relative } from "node:path";

const ROOT = join(import.meta.dirname, "..");
const APP = join(ROOT, "app/src/main/java");
const BASELINE = join(import.meta.dirname, "check-standard.baseline.json");

// ── reading Kotlin ──

/**
 * Two views of a source file, the same length and line for line: [text] with comments blanked,
 * [code] with string and char literals blanked as well. A rule that looks for code reads [code],
 * so a URL or a word in a string is never a match; one that reads what a string says reads [text].
 */
export function views(src) {
  let code = "";
  let text = "";
  const n = src.length;
  let i = 0;
  const blank = (s) => s.replace(/[^\n]/g, " ");
  while (i < n) {
    const c = src[i];
    const d = src[i + 1];
    if (c === "/" && d === "/") {
      let j = src.indexOf("\n", i);
      if (j < 0) j = n;
      const b = blank(src.slice(i, j));
      code += b; text += b; i = j;
      continue;
    }
    if (c === "/" && d === "*") {
      let j = src.indexOf("*/", i + 2);
      j = j < 0 ? n : j + 2;
      const b = blank(src.slice(i, j));
      code += b; text += b; i = j;
      continue;
    }
    if (src.startsWith('"""', i)) {
      let j = src.indexOf('"""', i + 3);
      j = j < 0 ? n : j + 3;
      const s = src.slice(i, j);
      code += '"' + blank(s.slice(1, -1)) + '"'; text += s; i = j;
      continue;
    }
    if (c === '"') {
      let j = i + 1;
      let depth = 0;
      while (j < n) {
        const e = src[j];
        if (depth === 0) {
          if (e === "\\") { j += 2; continue; }
          if (e === '"' || e === "\n") break;
          if (e === "$" && src[j + 1] === "{") { depth = 1; j += 2; continue; }
        } else if (e === "{") depth++;
        else if (e === "}") depth--;
        else if (e === '"') {
          // A string inside a template: run to its own end.
          j++;
          while (j < n && src[j] !== '"' && src[j] !== "\n") j += src[j] === "\\" ? 2 : 1;
        }
        j++;
      }
      const s = src.slice(i, Math.min(j + 1, n));
      code += s.length >= 2 ? '"' + blank(s.slice(1, -1)) + '"' : s; text += s; i += s.length;
      continue;
    }
    if (c === "'") {
      const m = /^'(?:\\u[0-9a-fA-F]{4}|\\.|[^'\\\n])'/.exec(src.slice(i, i + 9));
      if (m) {
        code += "'" + " ".repeat(m[0].length - 2) + "'"; text += m[0]; i += m[0].length;
        continue;
      }
    }
    code += c; text += c; i++;
  }
  return { code, text };
}

/** The index just past the bracket that closes the one at [open], in [code]. */
function closing(code, open) {
  const pair = { "(": ")", "{": "}", "[": "]" }[code[open]];
  let depth = 0;
  for (let i = open; i < code.length; i++) {
    if (code[i] === code[open]) depth++;
    else if (code[i] === pair && --depth === 0) return i + 1;
  }
  return code.length;
}

/**
 * Each call of [name] in [code]: its arguments and, when a trailing lambda follows, its block.
 * A preceding letter or digit makes it a different name (`ConfirmDialog(` is not `Dialog(`); a
 * preceding dot does not (`androidx.compose.ui.window.Dialog(` is the same call). A call with only
 * a trailing lambda, `DlgFooter { ... }`, has no arguments and a block.
 */
function calls(code, name) {
  const out = [];
  const re = new RegExp(`(?<![A-Za-z0-9_])${name}\\s*[({]`, "g");
  for (const m of code.matchAll(re)) {
    const open = m.index + m[0].length - 1;
    if (code[open] === "{") {
      out.push({ at: m.index, args: [open, open], block: [open, closing(code, open)] });
      continue;
    }
    const end = closing(code, open);
    let k = end;
    while (k < code.length && /\s/.test(code[k])) k++;
    const block = code[k] === "{" ? [k, closing(code, k)] : null;
    out.push({ at: m.index, args: [open + 1, end - 1], block });
  }
  return out;
}

const lineOf = (src, at) => src.slice(0, at).split("\n").length;

/** Whether the line before [line] carries a `// STANDARD OK:` with a reason. */
function excused(lines, line) {
  const above = lines[line - 2] ?? "";
  return /\/\/\s*STANDARD OK:\s*\S/.test(above) || /\/\/\s*STANDARD OK:\s*\S/.test(lines[line - 1] ?? "");
}

// ── the rules ──
// Each takes { short, code, text } and returns the 0-based offsets of what it found, with a note.

/** The kit: the only files that may open a window of their own. */
const KIT = (short) => short.startsWith("ui/dialogs/") || short === "browser/SubMenu.kt";

const WINDOWS = /(?<![A-Za-z0-9_])(Dialog|Popup|DatePickerDialog|TimePickerDialog|ModalBottomSheet|BasicAlertDialog|DropdownMenu|BottomSheetScaffold)\s*\(/g;

/** Colours belong to the theme; the generated icon art carries its own. */
const COLOUR_HOME = (short) => short.startsWith("ui/theme/") || /^icons\/(AppIconSet|TabIconArt|TabIconColors)\.kt$/.test(short);

/**
 * The functions that draw a page's title where a name of any length must stay whole on one line:
 * FittedLine shrinks it, never wraps or cuts it (FILET-STANDARD §6, "The band's header").
 */
const TITLE_FUNS = ["BandTitle", "BandDriveLine"];

const RULES = {
  windows: {
    says: "a window of its own; dialogues and sheets are Dlg, menus PopMenu, PanelPopover or the hold menu",
    find({ short, code }) {
      if (KIT(short)) return [];
      return [...code.matchAll(WINDOWS)].map((m) => ({ at: m.index, note: m[1] }));
    },
  },
  confirm: {
    says: "a destructive confirmation has DlgTone.BAD and no close cross",
    find({ code }) {
      const out = [];
      for (const dlg of calls(code, "Dlg")) {
        if (!dlg.block) continue;
        const [s, e] = dlg.block;
        const body = code.slice(s, e);
        const footer = calls(body, "DlgFooter").find((f) => f.block);
        if (!footer) continue;
        const kinds = buttons(body.slice(footer.block[0], footer.block[1]));
        if (kinds.at(-1) !== "DANGER") continue;
        const header = calls(body, "DlgHeader")[0];
        if (!header) continue;
        const args = body.slice(header.args[0], header.args[1]);
        if (!/DlgTone\.BAD/.test(args)) out.push({ at: s + header.at, note: "no DlgTone.BAD" });
        else if (/\bonClose\s*=/.test(args)) out.push({ at: s + header.at, note: "has a close cross" });
      }
      return out;
    },
  },
  footer: {
    says: "the filled button is last; only a destructive alternative goes first",
    find({ code }) {
      const out = [];
      for (const f of calls(code, "DlgFooter")) {
        if (!f.block) continue;
        // One row per branch: the buttons of an if and its else are never on screen together.
        for (const kinds of branches(code.slice(f.block[0], f.block[1]))) {
          const rest = kinds[0] === "DANGER" && kinds.length > 1 && kinds.slice(1).some((k) => k !== "DANGER") ? kinds.slice(1) : kinds;
          const firstFilled = rest.findIndex((k) => k !== "PLAIN");
          if (firstFilled >= 0 && rest.slice(firstFilled).includes("PLAIN")) out.push({ at: f.at, note: kinds.join(", ") });
        }
      }
      return out;
    },
  },
  colours: {
    says: "a colour typed in as hex; use Filet.colors or the scheme",
    find({ short, code }) {
      if (COLOUR_HOME(short)) return [];
      return [...code.matchAll(/(?<![A-Za-z0-9_])Color\s*\(\s*0[xX][0-9A-Fa-f]+/g)].map((m) => ({ at: m.index, note: "" }));
    },
  },
  separators: {
    says: "a hairline filled with lineSoft, which is invisible on raised in dark; use the seam (fg3 at 28%)",
    find({ code }) {
      const out = [];
      for (const m of code.matchAll(/(?:\.background\(\s*(?:[A-Za-z.]*colors)\.lineSoft\s*\)|HorizontalDivider\s*\([^)]*lineSoft|VerticalDivider\s*\([^)]*lineSoft|drawLine\s*\(\s*(?:[A-Za-z.]*colors)\.lineSoft)/g)) {
        out.push({ at: m.index, note: "" });
      }
      return out;
    },
  },
  stillness: {
    says: "animates for ever without asking reduceMotion()",
    find({ code }) {
      if (!/rememberInfiniteTransition\s*\(|infiniteRepeatable\s*\(/.test(code)) return [];
      if (/reduceMotion\s*\(/.test(code)) return [];
      const m = /rememberInfiniteTransition\s*\(|infiniteRepeatable\s*\(/.exec(code);
      return [{ at: m.index, note: "" }];
    },
  },
  endless: {
    says: "an animation with no end: say when it runs with // ENDLESS: <when> on the line before, and read it while drawing, not with `by`",
    find({ code, src }) {
      const lines = src.split("\n");
      const told = (at) => {
        const n = lineOf(src, at);
        return [n - 2, n - 3].some((i) => /\/\/\s*ENDLESS:\s*\S/.test(lines[i] ?? ""));
      };
      const out = [];
      for (const m of code.matchAll(/rememberInfiniteTransition\s*\(/g)) if (!told(m.index)) out.push({ at: m.index, note: "no reason" });
      // A loop that asks for frames and has no way out of itself.
      for (const m of code.matchAll(/\bwhile\s*\(\s*(?:true|isActive)\s*\)\s*\{/g)) {
        const open = m.index + m[0].length - 1;
        const body = code.slice(open, closing(code, open));
        if (/\bwithFrame(?:Nanos|Millis)\b|\.animateTo\s*\(/.test(body) && !/\b(?:break|return)\b/.test(body) && !told(m.index)) out.push({ at: m.index, note: "no reason" });
      }
      for (const t of code.matchAll(/\bval\s+(\w+)\s*=\s*(?:[\w.]+\.)?rememberInfiniteTransition\s*\(/g)) {
        for (const m of code.matchAll(new RegExp(`\\bby\\s+${t[1]}\\s*\\.\\s*animate\\w+\\s*\\(`, "g"))) out.push({ at: m.index, note: "read with by" });
      }
      return out;
    },
  },
  material: {
    says: "a Material text field or card; use DlgField or BasicTextField, and the kit's cards",
    find({ code }) {
      return [...code.matchAll(/(?<![A-Za-z0-9_])(OutlinedTextField|TextField|Card|ElevatedCard|OutlinedCard)\s*\(/g)].map((m) => ({ at: m.index, note: m[1] }));
    },
  },
  fields: {
    says: "a raw text field or a focus request in a dialogue; DlgField takes the cursor and the keyboard itself (DlgFocus)",
    find({ short, code }) {
      if (KIT(short)) return [];
      const out = [];
      for (const dlg of calls(code, "Dlg")) {
        if (!dlg.block) continue;
        const [s, e] = dlg.block;
        for (const m of code.slice(s, e).matchAll(/(?<![A-Za-z0-9_])(BasicTextField|FocusRequester|requestFocus)\s*\(/g)) {
          out.push({ at: s + m.index, note: m[1] });
        }
      }
      return out;
    },
  },
  corners: {
    says: "a corner no role uses; the ladder is in the standard (up to 11 by role, then 12 14 18 20 22)",
    find({ code }) {
      // Every step is a role the kit already draws: marks, chips, controls, fields, buttons,
      // option rows, cards, menus, the pill, sheets, panels. 13, 15, 16 and 24 are none of them.
      const SCALE = new Set([6, 7, 8, 9, 10, 11, 12, 14, 18, 20, 22]);
      const out = [];
      for (const m of code.matchAll(/RoundedCornerShape\(\s*(\d+(?:\.\d+)?)\.dp\s*\)/g)) {
        const r = Number(m[1]);
        if (r <= 5 || SCALE.has(r)) continue;
        out.push({ at: m.index, note: m[1] + "dp" });
      }
      return out;
    },
  },
  loading: {
    says: "an EmptyTab used for waiting; say what is happening with a progress row instead",
    find({ code, text }) {
      return calls(code, "EmptyTab")
        .filter((c) => /"(?:Looking|Loading|Searching|Reading|Waiting)\b/.test(text.slice(c.args[0], c.args[1])))
        .map((c) => ({ at: c.at, note: "" }));
    },
  },
  quotes: {
    says: "a name in a dialogue in straight quotes; use “curly” ones",
    find({ code, text }) {
      const out = [];
      for (const d of calls(code, "Dlg")) {
        if (!d.block) continue;
        for (const m of text.slice(d.block[0], d.block[1]).matchAll(/\\"\$/g)) out.push({ at: d.block[0] + m.index, note: "" });
      }
      return out;
    },
  },
  verbs: {
    says: "a button that does not say what it does; name the action (Save, Delete, Close)",
    find({ code, text }) {
      return calls(code, "DlgBtn")
        .filter((c) => /^\s*"(?:OK|Ok|Okay|Yes|No)"/.test(text.slice(c.args[0], c.args[1])))
        .map((c) => ({ at: c.at, note: text.slice(c.args[0], c.args[1]).match(/"([^"]*)"/)[1] }));
    },
  },
  qr: {
    says: "a QR drawn as a picture only; TappableQr opens the large view with Save image",
    find({ short, code }) {
      if (short.startsWith("qr/")) return [];
      return [...code.matchAll(/(?<![A-Za-z0-9_.])(?:dev\.niccc2007\.filet\.qr\.)?FiletQr\s*\(/g)].map((m) => ({ at: m.index, note: "" }));
    },
  },
  copy: {
    says: "a copy with no check where it was tapped; DlgCopyBtn, DlgCopyBox, DlgCopyPick, or copied = from rememberCopied()",
    find({ short, code, text }) {
      if (KIT(short)) return [];
      const out = [];
      for (const name of ["DlgBtn", "SmallBtn", "SmallButton"]) {
        for (const c of calls(code, name)) {
          const args = text.slice(c.args[0], c.args[1]);
          if (/^\s*"Copy\b/.test(args) && !/\bcopied\s*=/.test(args)) out.push({ at: c.at, note: name });
        }
      }
      for (const c of calls(code, "DlgPick")) {
        const args = text.slice(c.args[0], c.args[1]);
        if (/FiletIcons\.Copy\b/.test(args) && !/\bcopied\s*=/.test(args)) out.push({ at: c.at, note: "DlgPick" });
      }
      return out;
    },
  },
  labels: {
    says: "a label cut to one line with an ellipsis; FitLabel shrinks it, then wraps it (a name of any length may be cut: say so with STANDARD OK)",
    find({ code }) {
      return calls(code, "Text")
        .filter((c) => {
          const args = code.slice(c.args[0], c.args[1]);
          return /^\s*label\s*[,)]/.test(args) && /\bmaxLines\s*=\s*1\b/.test(args) && /TextOverflow\.Ellipsis/.test(args);
        })
        .map((c) => ({ at: c.at, note: "" }));
    },
  },
  titles: {
    says: "a title in the band that can wrap or be cut; it is one FittedLine at any length (FILET-STANDARD §6)",
    find({ code }) {
      const out = [];
      for (const name of TITLE_FUNS) {
        for (const f of calls(code, `fun\\s+${name}`)) {
          if (!f.block) continue;
          const [s, e] = f.block;
          const body = code.slice(s, e);
          for (const t of calls(body, "Text")) out.push({ at: s + t.at, note: `Text in ${name}` });
          for (const m of body.matchAll(/TextOverflow\.Ellipsis|\bmaxLines\s*=/g)) out.push({ at: s + m.index, note: m[0] });
          if (!calls(body, "FittedLine").length) out.push({ at: f.at, note: `${name} draws no FittedLine` });
        }
      }
      return out;
    },
  },
};

/**
 * The footer's buttons as the rows that can be on screen: a new row starts at each `else` and each
 * `->` of a when, so the buttons of two branches are never read as one row.
 */
function branches(footer) {
  const rows = [[]];
  let last = 0;
  for (const b of calls(footer, "DlgBtn")) {
    if (/\belse\b|->/.test(footer.slice(last, b.at)) && rows.at(-1).length) rows.push([]);
    const args = footer.slice(b.args[0], b.args[1]);
    rows.at(-1).push(/BtnKind\.DANGER/.test(args) ? "DANGER" : /BtnKind\.PRIMARY/.test(args) ? "PRIMARY" : "PLAIN");
    last = b.args[1];
  }
  return rows.filter((r) => r.length);
}

/** The kinds of the DlgBtn calls in a footer, in source order: PLAIN, PRIMARY or DANGER. */
function buttons(footer) {
  return calls(footer, "DlgBtn").map((b) => {
    const args = footer.slice(b.args[0], b.args[1]);
    return /BtnKind\.DANGER/.test(args) ? "DANGER" : /BtnKind\.PRIMARY/.test(args) ? "PRIMARY" : "PLAIN";
  });
}

/** Everything every rule finds in one file, excused lines dropped. */
export function scan(short, src) {
  const { code, text } = views(src);
  const lines = src.split("\n");
  const found = [];
  for (const [rule, r] of Object.entries(RULES)) {
    for (const hit of r.find({ short, code, text, src })) {
      const line = lineOf(src, hit.at);
      if (excused(lines, line)) continue;
      found.push({ rule, line, note: hit.note });
    }
  }
  return found;
}

// ── selftest ──

if (process.argv.includes("--selftest")) {
  const dlg = (header, footer) => `Dlg(onDismiss = d) {\n  DlgHeader(${header})\n  DlgBody { }\n  DlgFooter {\n${footer}\n  }\n}`;
  const CONTROLS = [
    // [what, file, source, rule that must fire, or null for clean]
    ["a raw Dialog", "x/A.kt", "Dialog(onDismissRequest = {}) { }", "windows"],
    ["a fully-qualified Popup", "x/A.kt", "androidx.compose.ui.window.Popup(onDismissRequest = {}) { }", "windows"],
    ["a Material date picker", "x/A.kt", "DatePickerDialog(onDismissRequest = {}, confirmButton = {}) { }", "windows"],
    ["a Popup inside the kit", "ui/dialogs/PopMenu.kt", "Popup(onDismissRequest = {}) { }", null],
    ["the kit's own dialogue and a wrapper named like one", "x/A.kt", "ConfirmDialog(x)\nDlg(onDismiss = d) { }", null],
    ["a delete without the red header", "x/A.kt", dlg('FiletIcons.Delete, "Delete it?"', '    DlgBtn("Cancel", onClick = c)\n    DlgBtn("Delete", kind = BtnKind.DANGER, onClick = k)'), "confirm"],
    ["a delete with a close cross", "x/A.kt", dlg('FiletIcons.Delete, "Delete it?", tone = DlgTone.BAD, onClose = c', '    DlgBtn("Cancel", onClick = c)\n    DlgBtn("Delete", kind = BtnKind.DANGER, onClick = k)'), "confirm"],
    ["a delete done right", "x/A.kt", dlg('FiletIcons.Delete, "Delete it?", tone = DlgTone.BAD', '    DlgBtn("Cancel", onClick = c)\n    DlgBtn("Delete", kind = BtnKind.DANGER, onClick = k)'), null],
    ["the primary before Cancel", "x/A.kt", dlg('i, "Rename"', '    DlgBtn("Rename", kind = BtnKind.PRIMARY, onClick = r)\n    DlgBtn("Cancel", onClick = c)'), "footer"],
    ["Delete far left of an editor", "x/A.kt", dlg('i, "Edit"', '    DlgBtn("Delete", kind = BtnKind.DANGER, fill = false, onClick = k)\n    DlgSpacer()\n    DlgBtn("Cancel", onClick = c)\n    DlgBtn("Save", kind = BtnKind.PRIMARY, onClick = s)'), null],
    ["a primary chosen by an if, both last", "x/A.kt", dlg('i, "Go"', '    DlgBtn("Cancel", onClick = c)\n    if (a) DlgBtn("Open", kind = BtnKind.PRIMARY) { } else DlgBtn("Go", kind = BtnKind.PRIMARY) { }'), null],
    ["a hex colour", "x/A.kt", "val c = Color(0xFF22262A)", "colours"],
    ["a hex colour in the theme", "ui/theme/Palette.kt", "val c = Color(0xFF22262A)", null],
    ["a hex colour in a comment or a string", "x/A.kt", '// Color(0xFF22262A)\nval s = "Color(0xFF22262A)"', null],
    ["a lineSoft rule", "x/A.kt", "Box(Modifier.height(1.dp).background(colors.lineSoft))", "separators"],
    ["a lineSoft border is not a rule", "x/A.kt", "Modifier.border(1.dp, colors.lineSoft, shape)", null],
    ["a loop that never asks", "x/A.kt", 'val t = rememberInfiniteTransition(label = "x")', "stillness"],
    ["a loop that asks", "x/A.kt", 'if (!reduceMotion()) {\n// ENDLESS: only while copying\nval t = rememberInfiniteTransition(label = "x") }', null],
    ["an endless animation with no reason", "x/A.kt", 'if (!reduceMotion()) { val t = rememberInfiniteTransition(label = "x") }', "endless"],
    ["one that says when it runs", "x/A.kt", 'reduceMotion()\n// ENDLESS: only while copying\nval t = rememberInfiniteTransition(label = "x")\nval a = t.animateFloat(0f, 1f, s)', null],
    ["one read while composing", "x/A.kt", 'reduceMotion()\n// ENDLESS: only while copying\nval t = rememberInfiniteTransition(label = "x")\nval a by t.animateFloat(0f, 1f, s)', "endless"],
    ["a frame loop with no reason", "x/A.kt", "while (true) {\n  withFrameNanos { c.value = it }\n}", "endless"],
    ["a frame loop that ends, and a timer", "x/A.kt", "while (true) {\n  val t = withFrameNanos { it }\n  if (t > e) break\n}\nwhile (true) { delay(1000) }", null],
    ["a Material text field", "x/A.kt", "OutlinedTextField(value = v, onValueChange = f)", "material"],
    ["a basic text field and a card of the app's", "x/A.kt", "BasicTextField(v, f)\nStorageCard(x)", null],
    ["a raw field in a dialogue", "x/A.kt", "Dlg(onDismiss = d) {\n  androidx.compose.foundation.text.BasicTextField(v, f)\n}", "fields"],
    ["a dialogue asking for focus itself", "x/A.kt", "Dlg(onDismiss = d) {\n  LaunchedEffect(Unit) { r.requestFocus() }\n}", "fields"],
    ["a kit field in a dialogue, a raw one on a screen", "x/A.kt", "Dlg(onDismiss = d) {\n  DlgField(\"Name\", v, f)\n}\nBasicTextField(v, f)", null],
    ["a corner off the ladder", "x/A.kt", "RoundedCornerShape(16.dp)", "corners"],
    ["corners on the ladder, and a mark", "x/A.kt", "RoundedCornerShape(10.dp)\nRoundedCornerShape(9.dp)\nRoundedCornerShape(2.dp)\nRoundedCornerShape(50)", null],
    ["an empty state that is waiting", "x/A.kt", 'EmptyTab(FiletIcons.Search, "Looking…")', "loading"],
    ["an empty state that is empty", "x/A.kt", 'EmptyTab(FiletIcons.Star, "No bookmarks yet", "Tap the star in any folder")', null],
    ["straight quotes round a name", "x/A.kt", 'Dlg(onDismiss = d) {\n  Text("Make a copy of \\"${p.label}\\" here?")\n}', "quotes"],
    ["curly quotes round a name", "x/A.kt", 'Dlg(onDismiss = d) {\n  DlgHeader(FiletIcons.Delete, "Delete “$name”?")\n}', null],
    ["straight quotes round a name outside a dialogue are a log line", "x/A.kt", 'log("read \\"$path\\"")', null],
    ["two branches of a footer are two rows", "x/A.kt", dlg('i, "Add"', '    if (e) {\n      DlgBtn("Cancel", onClick = c)\n      DlgBtn("Save", kind = BtnKind.PRIMARY) { }\n    } else {\n      DlgBtn("Cancel", onClick = c)\n      DlgBtn("Add", kind = BtnKind.PRIMARY) { }\n    }'), null],
    ["an OK button", "x/A.kt", 'DlgBtn("OK", kind = BtnKind.PRIMARY, onClick = d)', "verbs"],
    ["a button that names its action, and a label that starts with No", "x/A.kt", 'DlgBtn("Close", onClick = d)\nDlgBtn("Not now", onClick = d)', null],
    ["a QR drawn as a picture only", "x/A.kt", "dev.niccc2007.filet.qr.FiletQr(link, Modifier.size(124.dp))", "qr"],
    ["a tappable QR, and the maker's own code", "qr/QrMakerScreen.kt", "FiletQr(raw, Modifier.fillMaxSize())\nTappableQr(link, Modifier.size(124.dp)) { }", null],
    ["a copy button with no check", "x/A.kt", 'DlgBtn("Copy link") { copy() }', "copy"],
    ["a copy row with no check", "x/A.kt", 'DlgPick(FiletIcons.Copy, "Copy link") { copy() }', "copy"],
    ["copies that answer, and a Copy that is not a button", "x/A.kt", 'DlgCopyBtn("Copy link") { copy() }\nSmallButton("Copy", copied = c.shown) { }\nDlgPick(FiletIcons.Copy, "Copy link", copied = c.shown) { }\nText("Copy")', null],
    ["a label cut to one line", "x/A.kt", "Text(label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)", "labels"],
    ["a label on two lines, a fitted one, and a name cut", "x/A.kt", "Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis)\nFitLabel(label, color = c)\nText(name, maxLines = 1, overflow = TextOverflow.Ellipsis)", null],
    ["a band title on two lines", "x/A.kt", "private fun BandTitle(t: String) {\n  Text(t, maxLines = 2, overflow = TextOverflow.Ellipsis)\n}", "titles"],
    ["a band title with no fitted line", "x/A.kt", "private fun BandTitle(t: String) {\n  Column { }\n}", "titles"],
    ["a drive line cut with an ellipsis", "x/A.kt", "private fun BandDriveLine(l: String) {\n  Text(l, maxLines = 1, overflow = TextOverflow.Ellipsis)\n  FittedLine(l, c, startSp = 12f, lineHeightSp = 20f)\n}", "titles"],
    ["a band title fitted, and a cut Text elsewhere", "x/A.kt", "private fun BandTitle(t: String) {\n  FittedLine(t, c, startSp = 32f, lineHeightSp = 37f)\n}\nfun Other() {\n  Text(name, maxLines = 2)\n}", null],
    ["an exception that says why", "x/A.kt", "// STANDARD OK: a QR code is black on white by definition\nval c = Color(0xFF000000)", null],
    ["a URL in a string is not a comment", "x/A.kt", 'val u = "https://x.org"; val c = Color(0xFF000000)', "colours"],
  ];
  let bad = 0;
  let negative = 0;
  for (const [what, short, src, want] of CONTROLS) {
    const got = scan(short, src).map((f) => f.rule);
    if (want) negative++;
    const ok = want ? got.includes(want) : got.length === 0;
    if (!ok) {
      console.error(`  FAIL  ${what}: wanted ${want ?? "nothing"}, got ${got.join(", ") || "nothing"}`);
      bad++;
    }
  }
  const ruled = new Set(CONTROLS.map((c) => c[3]).filter(Boolean));
  for (const r of Object.keys(RULES)) if (!ruled.has(r)) { console.error(`  FAIL  rule ${r} has no negative control`); bad++; }
  if (bad) {
    console.error(`STANDARD SELFTEST FAILED (${bad})`);
    process.exit(1);
  }
  console.log(`STANDARD SELFTEST OK  (${negative} negative controls, ${CONTROLS.length - negative} positive, ${Object.keys(RULES).length} rules)`);
  process.exit(0);
}

// ── the check ──

function walk(dir, out = []) {
  for (const e of readdirSync(dir)) {
    const p = join(dir, e);
    if (statSync(p).isDirectory()) walk(p, out);
    else if (e.endsWith(".kt")) out.push(p);
  }
  return out;
}

const counts = {};
const where = {};
let files = 0;
for (const file of walk(APP)) {
  const short = relative(APP, file).replace(/\\/g, "/").replace("dev/niccc2007/filet/", "");
  files++;
  for (const f of scan(short, readFileSync(file, "utf8"))) {
    ((counts[f.rule] ??= {})[short] ??= 0);
    counts[f.rule][short]++;
    ((where[f.rule] ??= {})[short] ??= []).push(f.line + (f.note ? ` (${f.note})` : ""));
  }
}

const sorted = (o) => Object.fromEntries(Object.keys(o).sort().map((k) => [k, typeof o[k] === "object" ? sorted(o[k]) : o[k]]));

if (process.argv.includes("--write-baseline")) {
  writeFileSync(BASELINE, JSON.stringify(sorted(counts), null, 2) + "\n");
  const total = Object.values(counts).reduce((a, r) => a + Object.values(r).reduce((x, y) => x + y, 0), 0);
  console.log(`STANDARD BASELINE written  (${total} known deviations in ${Object.keys(counts).length} rules)`);
  process.exit(0);
}

const base = existsSync(BASELINE) ? JSON.parse(readFileSync(BASELINE, "utf8")) : {};
const fails = [];
const paid = [];
let debt = 0;
for (const rule of Object.keys(RULES)) {
  const now = counts[rule] ?? {};
  const was = base[rule] ?? {};
  for (const [short, n] of Object.entries(now)) {
    const allowed = was[short] ?? 0;
    debt += Math.min(n, allowed);
    if (n > allowed) {
      fails.push(`${short}:${where[rule][short].join(", ")} — ${rule}: ${RULES[rule].says}` +
        (allowed ? `  [${n} here now, ${allowed} known]` : ""));
    }
  }
  for (const [short, n] of Object.entries(was)) {
    if ((now[short] ?? 0) < n) paid.push(`${rule} ${short} ${n} → ${now[short] ?? 0}`);
  }
}

if (fails.length) {
  console.error("STANDARD FAILED:");
  for (const f of fails) console.error("  - " + f);
  console.error("\nSee docs/design/FILET-STANDARD.md. A justified exception says why with `// STANDARD OK: <reason>` on the line before.");
  process.exit(1);
}
if (paid.length) {
  console.log(`  debt paid off, lock it in with --write-baseline: ${paid.join("; ")}`);
}
console.log(`STANDARD OK  (${files} files, ${Object.keys(RULES).length} rules, nothing new off the standard; ${debt} known deviations left to pay off)`);
