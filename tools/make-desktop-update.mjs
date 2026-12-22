#!/usr/bin/env node
/**
 * The update.json a desktop release carries beside its installer: what the desktop tool's updater
 * reads instead of GitHub's API (Releases.detailsOf). Written next to the MSI.
 *
 *   node tools/make-desktop-update.mjs <installer.msi> <version> <notes.md>
 */
import { createHash } from "node:crypto";
import { readFileSync, writeFileSync } from "node:fs";
import { basename, dirname, join } from "node:path";

const [msi, version, notes] = process.argv.slice(2);
const stop = (why) => { console.error(why); process.exit(1); };
if (!msi || !version || !notes) stop("usage: make-desktop-update.mjs <installer.msi> <version> <notes.md>");
if (!/^\d+(\.\d+){1,2}$/.test(version)) stop(`"${version}" is not a version like 0.3.0`);
// The name every desktop release has used. Uploaded with its spaces, GitHub would turn them into
// dots, and the address is made from this name.
const installer = basename(msi).replace(/ /g, "-");
if (!/^[A-Za-z0-9][A-Za-z0-9._-]{0,120}\.msi$/.test(installer)) stop(`"${installer}" is not a name the updater takes`);
if (!installer.includes(version)) stop(`"${installer}" doesn't name version ${version}`);
const bytes = readFileSync(msi);
const to = join(dirname(msi), "update.json");
writeFileSync(to, JSON.stringify({
  version, installer, size: bytes.length,
  sha256: createHash("sha256").update(bytes).digest("hex"),
  notes: readFileSync(notes, "utf8").trim(),
}, null, 2) + "\n");
console.log(`${to}\nupload the installer as ${installer}`);
