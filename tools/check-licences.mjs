#!/usr/bin/env node
/**
 * Every dependency is compatible with GPL-3.0, and the README says what they are.
 *
 * This is not paperwork. Filet is GPL-3.0 on a public repo published under a personal handle, and GPL-3
 * cannot take a dependency with a field-of-use restriction. The one that nearly got in this
 * round is RAR: every Java decoder for it descends from the UnRAR source, whose licence
 * forbids using it to build an archiver. Shipping one would have been an actual violation
 * rather than an oversight, and the gap it leaves is documented instead.
 *
 * The check is deliberately a known-list rather than a scan of published metadata. A scanner
 * reports what a POM claims; a list records what somebody looked up and decided.
 *
 *   node tools/check-licences.mjs              check
 *   node tools/check-licences.mjs --selftest   prove it fails on an incompatible one
 *
 * Prints "LICENCES OK" / "LICENCES SELFTEST OK" only after every assertion passes.
 */
import { readFileSync, writeFileSync, mkdtempSync, rmSync, existsSync } from "node:fs";
import { join } from "node:path";
import { tmpdir } from "node:os";

/**
 * What each third-party library is under, and whether GPL-3 may link it.
 *
 * `ok: false` entries are here on purpose: they are the ones somebody will be tempted to add,
 * and the reason not to should be written down where the temptation is.
 */
const KNOWN = {
  "commons-compress": { licence: "Apache-2.0", ok: true },
  // Round 9. `java.util.zip` cannot encrypt a zip at all and cannot write a volume set,
  // so both zip requirements are outside it. Apache-2.0 and pure Java, unlike every
  // RAR decoder, which is the comparison worth keeping in mind here.
  zip4j: { licence: "Apache-2.0", ok: true },
  xz: { licence: "Public domain", ok: true },
  /**
   * `org.json:json` — **Public Domain**, and the old note here was wrong twice over.
   *
   * It said "JSON License" and "test-only, never shipped". Both were true once and neither is
   * now. Looked up in the POM for 20250517, which declares `Public Domain`: the JSON
   * License's "shall be used for Good, not Evil" clause - a field-of-use restriction GPL-3
   * cannot take, and the reason the test-only note mattered - was dropped upstream in 2025.
   *
   * And it IS shipped now, in the desktop tool. `android.jar` carries `org.json` on the
   * platform so `:core-dav` takes it `compileOnly`, but a desktop JVM has none and the
   * `:desktop` module declares it for real. Which is only allowed because of the relicence
   * above; under the old terms the share codec would have had to be rewritten instead.
   */
  json: {
    licence: "Public Domain",
    ok: true,
    note: "shipped in the desktop build; android.jar provides it on the phone",
  },

  /**
   * mDNS for the desktop tool. Apache-2.0, read off the 3.6.3 POM.
   *
   * Needed because Android has `NsdManager` and a desktop JVM has no service-discovery API at
   * all, so the one platform without one is the one that takes a library.
   */
  jmdns: { licence: "Apache-2.0", ok: true },

  /**
   * FFmpeg's decoders for Media3, GitHub build only. GPL-3.0, read off the 1.11.1-0.18.0 POM,
   * which is Filet's own licence. The FFmpeg inside is built with GPL parts enabled, which is
   * also why the F-Droid flavour leaves it out for now: its native libraries come prebuilt from
   * Maven rather than from source.
   */
  "nextlib-media3ext": {
    licence: "GPL-3.0 (FFmpeg, libass and their dependencies inside)",
    ok: true,
    note: "GitHub flavour only; prebuilt native libraries",
  },

  /**
   * JNA, for the mount calls - `WNetAddConnection2`, `mount.davfs`, `NetFSMountURLSync`.
   *
   * Dual-licensed Apache-2.0 **or** LGPL-2.1-or-later, at the recipient's choice. GPL-3 takes
   * it under Apache-2.0, which is the option recorded here deliberately: LGPL-2.1 alone is not
   * GPL-3 compatible without its "or later" clause, so the dual licence is what makes this
   * dependency safe rather than a thing to argue about later.
   */
  jna: { licence: "Apache-2.0 (dual with LGPL-2.1+; taken under Apache-2.0)", ok: true },
  "jna-platform": {
    licence: "Apache-2.0 (dual with LGPL-2.1+; taken under Apache-2.0)",
    ok: true,
    note: "the pre-mapped Win32 bindings, so none of the mount calls is hand-written",
  },
  "sora-editor": { licence: "LGPL-2.1", ok: true, note: "linked unmodified, never vendored" },
  editor: { licence: "LGPL-2.1", ok: true, note: "sora-editor; linked unmodified, never vendored" },
  "luaj-jse": { licence: "MIT", ok: true },

  /**
   * commonmark-java, for the Markdown reader.
   *
   * BSD-2-Clause, which is permissive and GPL-3 compatible. Taken as a dependency rather than
   * written here because CommonMark is a 60-page specification and a hand-rolled subset of it
   * gets lists-inside-lists, fenced code inside a list item, and reference links wrong in
   * ways that are discovered one bug report at a time.
   */
  commonmark: { licence: "BSD-2-Clause", ok: true },
  "commonmark-ext-gfm-tables": { licence: "BSD-2-Clause", ok: true, note: "commonmark tables" },
  "commonmark-ext-gfm-strikethrough": {
    licence: "BSD-2-Clause",
    ok: true,
    note: "commonmark strikethrough",
  },
  // The rest of commonmark-java's own extensions, same project and release (POMs checked 0.31.0).
  "commonmark-ext-gfm-alerts": { licence: "BSD-2-Clause", ok: true, note: "GitHub alerts" },
  "commonmark-ext-footnotes": { licence: "BSD-2-Clause", ok: true, note: "footnotes" },
  "commonmark-ext-task-list-items": { licence: "BSD-2-Clause", ok: true, note: "task lists" },
  "commonmark-ext-autolink": { licence: "BSD-2-Clause", ok: true, note: "bare URLs as links" },
  "commonmark-ext-yaml-front-matter": { licence: "BSD-2-Clause", ok: true, note: "front matter" },
  // Not in the catalogue - commonmark-ext-autolink pulls it - but recorded, because it ships.
  autolink: { licence: "MIT", ok: true, note: "org.nibor.autolink, via commonmark-ext-autolink" },

  /**
   * Coil 3, for pictures in documents. Apache-2.0 (POMs checked 3.3.0). The network module is
   * the core one, driven by Filet's own HttpURLConnection client, so no second HTTP stack ships.
   * coil-svg draws SVG with AndroidSVG, Apache-2.0.
   */
  "coil-compose": { licence: "Apache-2.0", ok: true },
  "coil-svg": { licence: "Apache-2.0", ok: true, note: "AndroidSVG underneath, Apache-2.0" },
  "coil-network-core": { licence: "Apache-2.0", ok: true },
  // Pulled by coil-svg, and named in the catalogue too since the picture viewer draws with it.
  "androidsvg-aar": { licence: "Apache-2.0", ok: true, note: "com.caverock AndroidSVG 1.4, used by coil-svg and the picture viewer" },
  /** Highlights (dev.snipme), syntax colours in code blocks. Apache-2.0 (POM checked 1.1.0). */
  highlights: { licence: "Apache-2.0", ok: true },
  smbj: { licence: "Apache-2.0", ok: true },
  sshj: { licence: "Apache-2.0", ok: true },
  "commons-net": { licence: "Apache-2.0", ok: true },
  "slf4j-nop": { licence: "MIT", ok: true },
  "smali-dexlib2": { licence: "BSD-3-Clause", ok: true },
  "smali-baksmali": { licence: "BSD-3-Clause", ok: true },
  smali: { licence: "BSD-3-Clause", ok: true },
  apksig: { licence: "Apache-2.0", ok: true },
  ARSCLib: { licence: "Apache-2.0", ok: true },
  core: { licence: "Apache-2.0", ok: true, note: "zxing core" },
  // io.github.zxing-cpp:android, the QR reader (qr/QrNative.kt). Apache-2.0 per its POM.
  android: { licence: "Apache-2.0", ok: true, note: "zxing-cpp" },
  io: { licence: "Apache-2.0", ok: true, note: "libsu io" },
  "sqlite-android": { licence: "Apache-2.0", ok: true },
  "work-runtime-ktx": { licence: "Apache-2.0", ok: true },
  documentfile: { licence: "Apache-2.0", ok: true },
  // Never. Kept here so the reason is where somebody would go looking - and note that
  // libarchive below is the reason RAR is readable anyway, WITHOUT any of these.
  junrar: {
    licence: "UnRAR",
    ok: false,
    why: "the UnRAR licence forbids using it to build an archiver, which is what Filet is",
  },
  unrar: { licence: "UnRAR", ok: false, why: "same restriction as junrar" },
  "sevenzipjbinding": {
    licence: "LGPL + UnRAR for the RAR codec",
    ok: false,
    why: "carries the UnRAR restriction inside it, and needs the NDK",
  },
};

/** Anything matching these is refused whatever the catalogue calls it. */
const FORBIDDEN_PATTERNS = [/unrar/i, /junrar/i, /sevenzipjbinding/i];

/**
 * Third-party source vendored into the tree, which a Gradle catalogue cannot see.
 *
 * A copied-in C library is exactly the kind of dependency that escapes a dependency check, and
 * this one is load-bearing: libarchive's BSD-2-Clause RAR readers are the entire reason RAR is
 * readable in a GPL-3 app. If its licence file ever goes missing, the claim goes with it.
 */
const VENDORED = {
  "core-native/src/main/cpp/libarchive": {
    what: "libarchive (RAR and RAR5 readers only)",
    licence: "BSD-2-Clause",
    licenceFile: "COPYING",
    // Proof it is the BSD tree and not something else dropped in with the same folder name.
    mustContain: ["archive_read_support_format_rar5.c", "archive_read_support_format_rar.c"],
    mustSay: /Redistribution and use in source and binary forms/,
    // And proof it is NOT the thing this project refused.
    mustNotSay: /unrar|RARLAB/i,
    credit: "libarchive",
  },
  // Elevated access's adb client, vendored rather than taken from JitPack (see core-adb's build file).
  "core-adb/src/main/java/io/github/muntashirakon/adb": {
    what: "libadb-android (the adb client Elevated access pairs and starts with)",
    licence: "GPL-3.0-or-later OR Apache-2.0",
    licenceFile: "COPYING",
    mustContain: ["AdbConnection.java", "PairingAuthCtx.java", "LICENSE-Apache-2.0"],
    mustSay: /GNU GENERAL PUBLIC LICENSE/,
    mustNotSay: /unrar|RARLAB/i,
    credit: "libadb-android",
  },
  "core-adb/src/main/java/io/github/muntashirakon/crypto": {
    what: "spake2-java (the pure Java SPAKE2 of Wireless debugging's pairing)",
    licence: "LGPL-3.0",
    licenceFile: "COPYING.LESSER",
    mustContain: ["spake2/Spake2Context.java", "ed25519/GroupElement.java", "COPYING"],
    mustSay: /GNU LESSER GENERAL PUBLIC LICENSE/,
    mustNotSay: /unrar|RARLAB/i,
    credit: "spake2-java",
  },
  // The reader engines, copied as published and pinned by hash (check-readers).
  "app/src/main/assets/readers/silurus": {
    what: "silurus-ooxml (Word, PowerPoint, Excel and CSV as pages)",
    licence: "MIT",
    licenceFile: "LICENSE",
    mustContain: ["docx.mjs", "pptx.mjs", "xlsx.mjs", "THIRD_PARTY_NOTICES.md"],
    mustSay: /MIT License/,
    mustNotSay: /unrar|RARLAB/i,
    credit: "silurus-ooxml",
  },
  "app/src/main/assets/readers/foliate": {
    what: "foliate-js (books)",
    licence: "MIT",
    licenceFile: "LICENSE",
    mustContain: ["view.js", "epub.js", "mobi.js", "vendor/zip.js"],
    mustSay: /Permission is hereby granted, free of charge/,
    mustNotSay: /unrar|RARLAB/i,
    credit: "foliate-js",
  },
  "app/src/main/assets/readers/pdfjs": {
    what: "PDF.js (the words in a PDF)",
    licence: "Apache-2.0",
    licenceFile: "LICENSE",
    mustContain: ["legacy/build/pdf.min.mjs", "legacy/build/pdf.worker.min.mjs", "cmaps/LICENSE", "cmaps/UniJIS-UTF16-H.bcmap"],
    mustSay: /Apache License/,
    mustNotSay: /unrar|RARLAB/i,
    credit: "PDF.js",
  },
  // Two fonts for those engines. OFL-1.1 is a font's own licence: it may be bundled with a GPL-3 app,
  // which stays GPL-3 around it, as long as a changed copy takes another name. Neither is changed.
  "app/src/main/assets/readers/carlito": {
    what: "Carlito (Calibri's widths, for Office files)",
    licence: "OFL-1.1",
    licenceFile: "OFL.txt",
    mustContain: ["Carlito-Regular.ttf", "Carlito-Bold.ttf", "Carlito-Italic.ttf", "Carlito-BoldItalic.ttf"],
    mustSay: /SIL Open Font License, Version 1\.1/,
    mustNotSay: /unrar|RARLAB/i,
    credit: "Carlito",
  },
  "app/src/main/assets/readers/caladea": {
    what: "Caladea (Cambria's widths, for Office files)",
    licence: "Apache-2.0",
    licenceFile: "LICENSE",
    mustContain: ["Caladea-Regular.ttf", "Caladea-Bold.ttf", "Caladea-Italic.ttf", "Caladea-BoldItalic.ttf"],
    mustSay: /Apache License/,
    mustNotSay: /unrar|RARLAB/i,
    credit: "Caladea",
  },
};

function parseCatalogue(toml) {
  const out = [];
  const section = toml.slice(toml.indexOf("[libraries]"), toml.indexOf("[plugins]") >>> 0 || toml.length);
  for (const line of section.split("\n")) {
    const m = line.match(/^\s*([A-Za-z0-9_.-]+)\s*=\s*\{(.*)\}\s*$/);
    if (!m) continue;
    const name = (m[2].match(/name\s*=\s*"([^"]+)"/) || [])[1];
    const group = (m[2].match(/group\s*=\s*"([^"]+)"/) || [])[1];
    if (name) out.push({ alias: m[1], name, group: group || "" });
  }
  return out;
}

function check(toml, readme) {
  const problems = [];
  const libs = parseCatalogue(toml);
  if (libs.length < 10) problems.push(`only parsed ${libs.length} libraries; the catalogue format changed`);

  for (const lib of libs) {
    const coordinate = `${lib.group}:${lib.name}`;
    if (FORBIDDEN_PATTERNS.some((p) => p.test(coordinate))) {
      problems.push(`${coordinate} is refused outright: it carries the UnRAR restriction`);
      continue;
    }
    // androidx and the Kotlin/JetBrains stack are Apache-2.0 across the board.
    if (/^androidx\./.test(lib.group) || /^org\.jetbrains/.test(lib.group)) continue;
    if (/^junit$/.test(lib.group) || /^com\.android\.tools/.test(lib.group)) continue;

    const known = KNOWN[lib.name];
    if (!known) {
      problems.push(`${coordinate} has no recorded licence — look it up and add it to KNOWN`);
      continue;
    }
    if (!known.ok) {
      problems.push(`${coordinate} is ${known.licence}: ${known.why}`);
    }
  }

  // The vendored C tree, which no dependency list mentions.
  for (const [dir, rule] of Object.entries(VENDORED)) {
    // no licence, no library
    if (!existsSync(dir)) {
      problems.push(`${rule.what} is recorded as vendored at ${dir}, which does not exist`);
      continue;
    }
    const licencePath = join(dir, rule.licenceFile);
    if (!existsSync(licencePath)) {
      problems.push(`${dir} has no ${rule.licenceFile}; vendored source must keep its licence`);
    } else {
      const text = readFileSync(licencePath, "utf8");
      if (!rule.mustSay.test(text)) {
        problems.push(`${licencePath} does not read like ${rule.licence} any more`);
      }
    }
    for (const file of rule.mustContain) {
      if (!existsSync(join(dir, file))) {
        problems.push(`${dir} is missing ${file}; this is not the tree that was audited`);
      } else if (rule.mustNotSay.test(readFileSync(join(dir, file), "utf8"))) {
        problems.push(
          `${file} mentions UnRAR. The whole reason this tree is usable is that its RAR ` +
            `readers are independent of RARLAB's source - check before shipping it.`,
        );
      }
    }
    if (!readme.includes(rule.credit)) {
      problems.push(`the README does not credit ${rule.credit}, which is vendored into the APK`);
    }
  }

  // The archive formats are the user-visible ones, so the README has to name them.
  for (const needed of ["commons-compress", "XZ"]) {
    if (!readme.includes(needed)) {
      problems.push(`the README does not credit ${needed}`);
    }
  }
  // RAR is now READ but never WRITTEN, and the README has to be straight about which.
  if (!/RAR/.test(readme)) {
    problems.push("the README does not mention RAR at all");
  }
  if (!/cannot create|not create|no RAR creation|does not create/i.test(readme)) {
    problems.push(
      "the README does not say Filet cannot CREATE a RAR. Reading is fine under BSD; " +
        "creating a RAR-compatible archive is the part RARLAB's licence protects.",
    );
  }
  return problems;
}

const TOML = "gradle/libs.versions.toml";
const README = "README.md";

if (process.argv.includes("--selftest")) {
  const toml = readFileSync(TOML, "utf8");
  const readme = readFileSync(README, "utf8");
  const cases = [
    [
      "a RAR decoder sneaks in",
      toml.replace("[plugins]", 'junrar = { group = "com.github.junrar", name = "junrar", version = "7.5.5" }\n\n[plugins]'),
      readme,
      /UnRAR/,
    ],
    [
      "a library with no recorded licence",
      toml.replace("[plugins]", 'mystery = { group = "com.example", name = "mystery", version = "1.0" }\n\n[plugins]'),
      readme,
      /no recorded licence/,
    ],
    ["the README stops crediting the archive libraries", toml, readme.replace(/commons-compress/g, "something"), /commons-compress/],
    ["the README stops mentioning RAR", toml, readme.replace(/RAR/g, "zip"), /does not mention RAR/],
    [
      "the README starts implying Filet can make a RAR",
      toml,
      readme.replace(/cannot create one/g, "makes one too"),
      /cannot CREATE a RAR/,
    ],
    [
      "the vendored tree loses its licence file",
      toml,
      readme.replace(/libarchive/g, "somelib"),
      /does not credit libarchive/,
    ],
  ];
  let failures = 0;
  for (const [name, t, r, expected] of cases) {
    const problems = check(t, r);
    if (!problems.some((p) => expected.test(p))) {
      failures++;
      console.error(`SELFTEST FAIL: "${name}" not caught. Got: ${problems.join("; ") || "(nothing)"}`);
    }
  }
  if (failures) {
    console.error(`LICENCES SELFTEST: ${failures} case(s) not caught`);
    process.exit(1);
  }
  console.log(`LICENCES SELFTEST OK  (${cases.length} negative controls all caught)`);
} else {
  const problems = check(readFileSync(TOML, "utf8"), readFileSync(README, "utf8"));
  if (problems.length) {
    console.error("LICENCE PROBLEMS: " + problems.length);
    for (const p of problems) console.error("  " + p);
    process.exit(1);
  }
  console.log("LICENCES OK  (every dependency is GPL-3 compatible and credited)");
}
