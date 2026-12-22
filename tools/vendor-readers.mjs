#!/usr/bin/env node
/**
 * Brings the three reader engines and two fonts into the app's assets, pinned, with only the files used.
 *
 *   silurus-ooxml  Word, PowerPoint, Excel and CSV drawn as pages (MIT)
 *   foliate-js     books: EPUB, MOBI, AZW3, FB2, CBZ (MIT)
 *   pdf.js         the words in a PDF and where they stand; Android draws the pages (Apache-2.0)
 *   Carlito, Caladea   as wide, letter for letter, as Calibri and Cambria (OFL-1.1, Apache-2.0)
 *
 * They are copied as published, never edited: a patched copy is a fork nobody can update. What
 * Filet needs on top lives in its own files beside them (assets/readers/filet-*). The files kept
 * are the ones reachable from the entry points below, followed through their own imports, so a
 * file nothing asks for never costs an install a byte.
 *
 *   node tools/vendor-readers.mjs <folder>   copy from unpacked releases in <folder>
 *                                            (silurus-ooxml-<version>/, foliate-js-<commit>/, pdfjs-dist-<version>/,
 *                                            google-fonts/carlito/, crosextrafonts-20130214/)
 *
 * tools/check-readers.mjs then holds every file to the SHA-256 written here.
 */
import { createHash } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, readdirSync, rmSync, statSync, writeFileSync } from "node:fs";
import { dirname, join, posix, relative } from "node:path";

const OUT = join(import.meta.dirname, "..", "app/src/main/assets/readers");

export const ENGINES = {
  silurus: {
    release: "silurus-ooxml-0.91.2",
    from: "https://registry.npmjs.org/@silurus/ooxml/-/ooxml-0.91.2.tgz",
    // Building it from source instead: this commit is tag v0.91.2; Rust with wasm-pack for the three
    // parsers, then pnpm 12.21.0: `pnpm install`, `pnpm build:wasm`, `pnpm build`; the result is dist/.
    source: "https://github.com/yukiyokotani/office-open-xml-viewer",
    commit: "9edc5c738df26f100c2fd2679a9de92d4e7d4a78",
    root: "dist",
    entries: ["docx.mjs", "pptx.mjs", "xlsx.mjs", "math.mjs"],
    // Each a second copy of an engine for drawing in a background worker. Word's is kept.
    leaveOut: ["assets/render-worker-Cpp5_MeT.js", "assets/render-worker-BloaYi5G.js"],
    notices: ["LICENSE", "THIRD_PARTY_NOTICES.md"],
  },
  foliate: {
    release: "foliate-js-78914ae",
    from: "https://codeload.github.com/johnfactotum/foliate-js/tar.gz/78914aef4466eb960965702401634c2cb348e9b1",
    // Plain modules, used as they are in the repository; only vendor/ is packed (its rollup.config.js).
    source: "https://github.com/johnfactotum/foliate-js",
    commit: "78914aef4466eb960965702401634c2cb348e9b1",
    root: ".",
    entries: ["view.js"],
    // Asked for by name only when used, and Filet has its own: PDFs, speech, catalogues, dictionaries.
    leaveOut: ["pdf.js", "tts.js", "opds.js", "dict.js"],
    notices: ["LICENSE"],
  },
  /*
   * STAYS ON 5.4. Every later release asks for a newer WebView than phones may have: 5.5 to 5.7 for
   * Chromium 118, 6.0 and later for 125, and one still sold runs on 114. Raise it only when that has changed.
   *
   * An older line gets no fixes, so look before each release of the app:
   *   - https://github.com/mozilla/pdf.js/security/advisories : on 2026-12-23 none names 5.4.624.
   *     CVE-2026-16633 begins at 5.6.83, and needs scripting on and no policy against scripts; here
   *     it is off, and ReaderOrigin.POLICY refuses them.
   *   - CVE-2026-16377, a "mitigation bypass" in Firefox's PDF viewer, is published without a description:
   *     whether it is in this library at all is NOT RULED OUT.
   *   - Later releases also end some endless loops on damaged files. A file that takes too long is
   *     given up on and counted as having no words (filet-pdf.js, readers/pdf/PdfText.kt).
   */
  pdfjs: {
    release: "pdfjs-dist-5.4.624",
    from: "https://registry.npmjs.org/pdfjs-dist/-/pdfjs-dist-5.4.624.tgz",
    // Building it from source instead: tag v5.4.624, `npm ci`, `npx gulp dist-legacy`.
    source: "https://github.com/mozilla/pdf.js",
    commit: "tag v5.4.624",
    root: ".",
    entries: ["legacy/build/pdf.min.mjs", "legacy/build/pdf.worker.min.mjs"],
    // The tables that turn the codes of Chinese, Japanese and Korean fonts into letters.
    also: /^cmaps\/[\w-]+\.bcmap$/,
    // Its picture decoders and stand-in fonts are for drawing, which it never does here.
    notices: ["LICENSE", "cmaps/LICENSE"],
  },
};

/**
 * Office files name Calibri and Cambria, which a phone doesn't have. These two were drawn to the same
 * widths, so lines and pages break where they did. Whole and unchanged: Carlito's name is reserved, so
 * a copy cut down to fewer letters could not be called that.
 *
 * Caladea is the 2013 release and not the one on Google Fonts, whose letters were redrawn: most of
 * them are no longer as wide as Cambria's, its lines are lower, and a nine page file came out as eight.
 */
export const FONTS = {
  carlito: {
    root: "google-fonts/carlito",
    from: "https://raw.githubusercontent.com/google/fonts/ba5b6e57f9ba58c967fbe54dafb5eaa12fcc77c9/ofl/carlito",
    files: ["Regular", "Bold", "Italic", "BoldItalic"].map((s) => `Carlito-${s}.ttf`), licence: "OFL.txt",
  },
  caladea: {
    // The licence is named in the fonts themselves; its text is https://www.apache.org/licenses/LICENSE-2.0.txt
    root: "crosextrafonts-20130214",
    from: "https://commondatastorage.googleapis.com/chromeos-localmirror/distfiles/crosextrafonts-20130214.tar.gz",
    files: ["Regular", "Bold", "Italic", "BoldItalic"].map((s) => `Caladea-${s}.ttf`), licence: "LICENSE",
  },
};

/** The files a script names in its imports, workers and wasm addresses, that exist beside it. */
export function named(source, file, exists) {
  const out = new Set();
  for (const m of source.matchAll(/["'`]((?:\.\.?\/)*(?:[\w@.-]+\/)*[\w.-]+\.(?:m?js|wasm))["'`]/g)) {
    for (const c of [posix.normalize(posix.join(posix.dirname(file), m[1])), posix.normalize(m[1])]) if (!c.startsWith("..") && exists(c)) { out.add(c); break; }
  }
  return out;
}

export function reach(entries, read, exists, leaveOut = []) {
  const seen = new Set();
  const queue = [...entries];
  while (queue.length) {
    const f = queue.pop();
    if (seen.has(f) || leaveOut.includes(f)) continue;
    seen.add(f);
    if (!f.endsWith(".wasm")) queue.push(...named(read(f), f, exists));
  }
  return [...seen].sort();
}

const files = (d) => (existsSync(d) ? readdirSync(d, { recursive: true }).filter((f) => statSync(join(d, f)).isFile()) : []);

if (process.argv[1] === import.meta.filename) {
  const lib = process.argv[2];
  if (!lib) { console.error("usage: node tools/vendor-readers.mjs <folder with the unpacked releases>"); process.exit(2); }
  const pins = {};
  for (const [name, e] of Object.entries(ENGINES)) {
    const top = join(lib, e.release);
    const root = join(top, e.root);
    if (!existsSync(root)) { console.error(`${e.release} is not in ${lib}. It comes from ${e.from}`); process.exit(2); }
    const has = (f) => existsSync(join(root, f)) && statSync(join(root, f)).isFile();
    const keep = [...reach(e.entries, (f) => readFileSync(join(root, f), "utf8"), has, e.leaveOut), ...(e.also ? files(root).map((f) => f.replaceAll("\\", "/")).filter((f) => e.also.test(f)).sort() : [])];
    const to = join(OUT, name);
    // Only this engine's own folder, and only files this script put there.
    for (const f of files(to)) rmSync(join(to, f));
    const put = (f, bytes) => {
      mkdirSync(dirname(join(to, f)), { recursive: true });
      writeFileSync(join(to, f), bytes);
      pins[`${name}/${f}`] = createHash("sha256").update(bytes).digest("hex");
    };
    for (const f of keep) put(f, readFileSync(join(root, f)));
    for (const f of e.notices) put(f, readFileSync(join(top, f)));
    console.log(`${name}: ${keep.length} files, ${(keep.reduce((a, f) => a + statSync(join(root, f)).size, 0) / 1048576).toFixed(1)} MB`);
  }
  for (const [name, f] of Object.entries(FONTS)) {
    const root = join(lib, f.root);
    if (!existsSync(root)) { console.error(`${f.root} is not in ${lib}. It comes from ${f.from}`); process.exit(2); }
    const to = join(OUT, name);
    mkdirSync(to, { recursive: true });
    for (const file of [...f.files, f.licence]) {
      const bytes = readFileSync(join(root, file));
      writeFileSync(join(to, file), bytes);
      pins[`${name}/${file}`] = createHash("sha256").update(bytes).digest("hex");
    }
    console.log(`${name}: ${f.files.length} fonts`);
  }
  writeFileSync(join(OUT, "PINS.json"), JSON.stringify(pins, null, 1) + "\n");
}
