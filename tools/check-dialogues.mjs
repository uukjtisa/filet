#!/usr/bin/env node
/**
 * The redesign still offers everything the app offers.
 *
 * The failure this exists for has now happened three times in one round, in the same shape
 * each time: a surface was redrawn from a memory of what it does rather than from what it
 * does, and the redraw quietly dropped an action. The icon row lost Move and gained a Cut and
 * a Paste the app has never had. The list repeated the row. The header lost the path.
 *
 * None of those are design disagreements - they are a redesign removing things nobody decided
 * to remove. A checker can catch exactly that class, and cannot catch anything about whether
 * the design is good, which is the right division of labour.
 *
 * So: pull every user-visible label out of the Kotlin, pull the labels out of the mock, and
 * report what the app has that the mock does not. Anything deliberately dropped is listed in
 * DROPPED with the reason, so a removal is a decision on the record rather than an omission.
 *
 *   node tools/check-dialogues.mjs              check
 *   node tools/check-dialogues.mjs --selftest   prove it catches a dropped action
 *
 * The mock lives on the desktop for iteration, so this exits 2 where it is absent.
 *
 * Prints "DIALOGUES OK" only after every assertion passes.
 */
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";

const MOCK = process.env.FILET_MOCK || join(import.meta.dirname, "..", "docs", "design", "mockups", "old", "filet-redesign-mock.html");
const ACTIONS = "app/src/main/java/dev/niccc2007/filet/browser/SelectionActions.kt";
const CTX = "app/src/main/java/dev/niccc2007/filet/browser/ContextMenu.kt";
/** The ways under Share, which SelectionActions builds from this list rather than spelling out. */
const SHARE = "app/src/main/java/dev/niccc2007/filet/handlers/ShareTarget.kt";

/**
 * Labels the redesign deliberately does not carry, each with the reason.
 *
 * A removal belongs here, in front of somebody, rather than in a diff nobody reads. If a
 * label is missing and is not in this list, it was dropped by accident.
 */
const DROPPED = {
  Select: "asked for explicitly: a check row that starts a multi-selection, judged not worth the space",
  Move: "relabelled Cut with a scissors glyph; the action id stays move, so nothing is removed",
};

/**
 * Actions the app grew AFTER the mock was drawn.
 *
 * Not the same thing as a drop, and the distinction is the whole point of this checker: a
 * label in the app and not in the mock is either something the redesign lost or something
 * that did not exist when the redesign was drawn, and only the first is a fault. The mock is
 * a record of one round, not a specification the app may never move past.
 */
const SINCE_THE_MOCK = {
  "Add to playlist": "playlists are later work; the mock predates them",
  "Merge into one APK…": "bundles came after the mock; drawn in the bundles mock",
  "Add to queue": "the queue could not be added to when the mock was drawn",
  "Change icon": "folder icons came after the mock; drawn in the legacy icons and folder colour mocks",
  "Copy as path": "came after the mock; drawn in the selection bar picker",
  "Invert selection": "came after the mock; drawn in the selection bar picker",
  "Fast share": "came after the mock; drawn in the share page mock's ways in",
  "Move to Locker": "the Locker came after the mock; drawn in the Locker mock",
  Release: "the Locker came after the mock; drawn in the Locker mock",
  "Filet Portal": "Portal came after the mock; drawn in the submenus mock, under Share",
  "Add to nearby share": "Nearby renamed when it went under Share; drawn in the submenus mock",
  "PDF password": "came after the mock; the file list's way to the PDF reader's own Lock, Change and Remove rows",
  "Hidden from gallery by this folder": "came after the mock; drawn in the viewer menu mock's gate table (docs/design/mockups/filet-viewer-menu-mock.html, row hiddenby)",
  "Make a link…": "link files came after the mock; drawn in the links mock (docs/design/mockups/filet-links-mock.html)",
  "Send to…": "Send, moved under Share as its last way, under Other, so Share is every way to share; drawn in the menus survey mock",
  "Merge parts": "split archive tools came after the mock; drawn in the archive tools mock (docs/design/mockups/filet-archive-tools-mock.html)",
  "Split into parts…": "split archive tools came after the mock; drawn in the archive tools mock (docs/design/mockups/filet-archive-tools-mock.html)",
};

/**
 * Icon-row places that changed hands after the mock, each with the reason. The row is QUICK_IDS
 * and the mock's row is the record of one round, so a new verb in a place is a decision to write
 * down, as a drop is.
 */
const QUICK_SINCE_THE_MOCK = {
  share: "took Send's place when Send went under Share as Send to; a Share pressed in the row opens its submenu beside the menu",
};

/** Things the redesign adds that the app has no action for yet. Not failures; new work. */
const ADDED = ["Copy path", "Edit metadata"];

/**
 * Pull every `SelectionAction("id", "Label"` out of the Kotlin, and every way under Share out
 * of ShareTarget's entries, `NAME("id", "Label"`, which are rows of the same menus.
 */
export function appLabels(actionsSrc, shareSrc = "") {
  const out = [];
  for (const m of actionsSrc.matchAll(/SelectionAction\(\s*"([a-z_]+)"\s*,\s*"([^"]+)"/g)) {
    out.push({ id: m[1], label: m[2].replace(/\\u2026/g, "…") });
  }
  for (const m of shareSrc.matchAll(/^\s*[A-Z]+\(\s*"([a-z_]+)"\s*,\s*"([^"]+)"/gm)) {
    out.push({ id: m[1], label: m[2].replace(/\\u2026/g, "…") });
  }
  return out;
}

/** The five that go in the icon row, read from the source rather than assumed. */
export function quickIds(ctxSrc) {
  const m = /val QUICK_IDS = listOf\(([^)]*)\)/.exec(ctxSrc);
  if (!m) return [];
  return [...m[1].matchAll(/"([a-z_]+)"/g)].map((x) => x[1]);
}

/** Text the mock renders, with markup and escapes flattened so a label can be matched. */
export function mockText(html) {
  return html
    .replace(/<[^>]+>/g, " ")
    .replace(/\\u2026/g, "…")
    .replace(/\\u00b7/g, "·")
    .replace(/&amp;/g, "&");
}

export function problems({ actionsSrc, ctxSrc, html, shareSrc = "" }) {
  const found = [];
  const labels = appLabels(actionsSrc, shareSrc);
  if (labels.length < 10) {
    found.push(`only ${labels.length} actions read out of ${ACTIONS}; the parser has gone stale`);
    return found;
  }

  const quick = quickIds(ctxSrc);
  if (quick.length === 0) found.push(`QUICK_IDS not found in ${CTX}`);

  const text = mockText(html);

  for (const { id, label } of labels) {
    if (DROPPED[label] || SINCE_THE_MOCK[label]) continue;
    if (!text.includes(label)) {
      found.push(
        `the app offers "${label}" (id ${id}) and the mock never shows it` +
          (quick.includes(id) ? " - and it is one of the five in the icon row" : ""),
      );
    }
  }

  // The row is built from QUICK_IDS, so every one of them has to be in it.
  const bar = /function ctxbarHTML[\s\S]{0,900}?\n}/.exec(html)?.[0] ?? "";
  const quickBlock = /const QUICK = \[[\s\S]*?\];/.exec(html)?.[0] ?? "";
  for (const id of quick) {
    if (QUICK_SINCE_THE_MOCK[id]) continue;
    if (!quickBlock.includes(`"${id}"`)) {
      found.push(`the icon row is missing ${id}, which QUICK_IDS says belongs in it`);
    }
  }
  if (bar === "") found.push("the menu has no icon row at all");

  // A label in the row must not also be a row in the list - splitForContextMenu returns the
  // quick ones AND the rest, and showing both is how Rename appeared twice.
  const ctxBlock = /context: \(\) =>[\s\S]*?`,\n/.exec(html)?.[0] ?? "";
  for (const id of quick) {
    const label = labels.find((l) => l.id === id)?.label;
    if (!label || DROPPED[label] || SINCE_THE_MOCK[label]) continue;
    const inList = new RegExp(`class="t">${label}<`).test(ctxBlock);
    if (inList) found.push(`"${label}" is in the icon row and repeated as a list entry`);
  }

  // The header names the file AND says where it is.
  if (!/class="ctxhead"/.test(html)) found.push("the context menu header is not the app's shape");
  if (!/class="pth2"/.test(html)) {
    found.push("the context menu header does not show the path, which is the half that says which file");
  }

  return found;
}

if (process.argv.includes("--selftest")) {
  const actionsSrc = [
    'SelectionAction("copy", "Copy", icons.copy)',
    'SelectionAction("move", "Move", icons.cut)',
    'SelectionAction("send", "Send", icons.share)',
    'SelectionAction("compress", "Compress", icons.zip)',
    'SelectionAction("extracthere", "Extract here", icons.zip)',
    'SelectionAction("rename", "Rename", icons.edit)',
    'SelectionAction("openwith", "Open with", icons.file)',
    'SelectionAction("details", "Details", icons.info)',
    'SelectionAction("bookmark", "Bookmark", icons.star)',
    'SelectionAction("nearby", "Nearby", icons.wifi)',
    'SelectionAction("shortcut", "Shortcut", icons.pin)',
    'SelectionAction("delete", "Delete", icons.trash)',
  ].join("\n");
  const ctxSrc = 'val QUICK_IDS = listOf("copy", "move", "rename", "send", "delete")';
  const quickBlock = 'const QUICK = [["copy","Copy"],["move","Cut"],["rename","Rename"],["send","Send"],["delete","Delete"]];';
  const good =
    quickBlock +
    "\nfunction ctxbarHTML() {\n return QUICK;\n}\n" +
    'context: () => `<div class="ctxhead"><b>n</b><span class="pth2">/p</span></div>' +
    "Compress Extract here Open with Details Bookmark Nearby Shortcut`,\n";
  const CASES = [
    ["a faithful mock", good, false],
    ["Compress dropped", good.replace("Compress ", ""), true],
    ["Open with dropped", good.replace("Open with ", ""), true],
    ["Details dropped", good.replace("Details ", ""), true],
    ["Extract dropped", good.replace("Extract here ", ""), true],
    ["the icon row gone", good.replace("function ctxbarHTML", "x"), true],
    ["move missing from the row", good.replace('["move","Cut"],', ""), true],
    ["the path dropped from the header", good.replace('<span class="pth2">/p</span>', ""), true],
    ["a quick action repeated in the list", good.replace("Compress ", 'class="t">Rename<'), true],
    ["an action grown since the mock", good, false, ' SelectionAction("invert", "Invert selection", icons.check)'],
    ["an unknown action the mock never shows", good, true, ' SelectionAction("teleport", "Teleport", icons.check)'],
  ];
  let bad = 0;
  for (const [name, html, expect, more = ""] of CASES) {
    const got = problems({ actionsSrc: actionsSrc + more, ctxSrc, html }).length > 0;
    if (got !== expect) {
      console.error(`SELFTEST FAILED: ${name} - expected ${expect ? "caught" : "clean"}`);
      bad++;
    }
  }
  // The ways under Share are read from ShareTarget, so one added there is held to the same rule.
  const SHARE_CASES = [
    ["a way recorded since the mock", '    APPS("send", "Send to\\u2026", "x", SHARE_OTHER),', false],
    ["an unknown way the mock never shows", '    BEAM("beam", "Beam it", "x", SHARE_OTHER),', true],
  ];
  for (const [name, shareSrc, expect] of SHARE_CASES) {
    const got = problems({ actionsSrc, ctxSrc, html: good, shareSrc }).length > 0;
    if (got !== expect) {
      console.error(`SELFTEST FAILED: ${name} - expected ${expect ? "caught" : "clean"}`);
      bad++;
    }
  }
  // Share in Send's place in the row is on the record; an unrecorded newcomer is not.
  for (const [name, row, expect] of [
    ["share in the row, recorded", '"copy", "move", "rename", "share", "delete"', false],
    ["an unrecorded verb in the row", '"copy", "move", "rename", "bookmark", "delete"', true],
  ]) {
    const got = problems({ actionsSrc, ctxSrc: `val QUICK_IDS = listOf(${row})`, html: good }).length > 0;
    if (got !== expect) {
      console.error(`SELFTEST FAILED: ${name} - expected ${expect ? "caught" : "clean"}`);
      bad++;
    }
  }
  if (bad) process.exit(1);
  const neg = CASES.filter((c) => c[2]).length + 2;
  const total = CASES.length + SHARE_CASES.length + 2;
  console.log(`DIALOGUES SELFTEST OK  (${neg} negative controls, ${total - neg} positive)`);
  process.exit(0);
}

if (!existsSync(MOCK)) {
  console.log(`SKIP: the working mock is not on this machine (${MOCK}). Set FILET_MOCK to point at it.`);
  process.exit(2);
}
for (const f of [ACTIONS, CTX, SHARE]) {
  if (!existsSync(f)) {
    console.error(`${f} is missing; this checker reads the app's own action list`);
    process.exit(1);
  }
}
const actionsSrc = readFileSync(ACTIONS, "utf8");
const ctxSrc = readFileSync(CTX, "utf8");
const shareSrc = readFileSync(SHARE, "utf8");
const html = readFileSync(MOCK, "utf8");

const found = problems({ actionsSrc, ctxSrc, html, shareSrc });
if (found.length) {
  console.error("The redesign drops something the app offers:\n");
  for (const p of found) console.error("  " + p);
  console.error(
    "\nIf one of these is deliberate, add it to DROPPED in this file with the reason.\n" +
      "A removal belongs on the record, not in a diff nobody reads.",
  );
  process.exit(1);
}
const n = appLabels(actionsSrc, shareSrc).length;
console.log(
  `DIALOGUES OK  (${n} actions in the app, every one shown or listed as dropped; ` +
    `${ADDED.length} added by the redesign, ` +
      `${Object.keys(SINCE_THE_MOCK).length} added since it)`,
);
