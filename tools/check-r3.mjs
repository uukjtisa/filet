#!/usr/bin/env node
/**
 * PLAN.md R3 — "Everything above L0 talks only to the VFS."
 *
 * Storage APIs are allowed ONLY inside the providers, plus a short, reasoned allow-list of
 * files where an Android API genuinely accepts nothing else. Anywhere else they are an
 * architecture violation, and this is the difference between R3 being a rule and R3 being a
 * code review nobody does.
 *
 *   node tools/check-r3.mjs              scan the repo
 *   node tools/check-r3.mjs --selftest   prove the scanner fails on known violations
 *
 * Prints "R3 OK" / "R3 SELFTEST OK" only after every assertion passes.
 */
import { readdirSync, readFileSync, statSync, mkdtempSync, writeFileSync, rmSync, mkdirSync } from "node:fs";
import { join, sep, relative } from "node:path";
import { tmpdir } from "node:os";

/** Symbols that mean "this file touches storage directly". */
const FORBIDDEN = [
  "java.io.File",
  "java.io.RandomAccessFile",
  "java.nio.file.",
  "android.provider.DocumentsContract",
  "android.provider.MediaStore",
  "androidx.documentfile",
  "android.os.Environment",
  "android.os.storage.StorageManager",
];

/**
 * Files that may use the above, and why. Each entry is a design decision, not a fix.
 *
 * Keeping this list short is the point: if it grows, the layering has drifted.
 */
const ALLOWED = [
  // L0 itself. This is what the whole rule exists to contain.
  "core-vfs/src/main/java/dev/niccc2007/filet/vfs/provider/",
  // SQLite opens a database by file handle and nothing else; it is the index's own private
  // file under the app data directory, never a user path.
  "core-index/src/main/java/dev/niccc2007/filet/index/IndexDb.kt",
  // The file memory's database, for the same reason as the index: SQLite opens by file handle
  // and nothing else. Its folder comes from FiletStore (Area.MEMORY) as a path string, never
  // from a location somebody browsed to, and the handle stops in this file.
  "core-index/src/main/java/dev/niccc2007/filet/index/MemoryDb.kt",
  // The same: a database of its own beside the index, opened by file handle in the app's database folder.
  "core-index/src/main/java/dev/niccc2007/filet/index/HiveDb.kt",
  // The size engine's kept records, for the same reason as the index: SQLite opens by file
  // handle and nothing else. The file is getDatabasePath's, a fixed name in the app's own
  // database folder; a broken one is renamed aside here. No user path reaches it.
  "app/src/main/java/dev/niccc2007/filet/sizes/SizeDb.kt",
  // Disk map's files and kept walks, for the same reason as the size records: SQLite opens by
  // file handle and nothing else. getDatabasePath's fixed name in the app's own database folder;
  // a broken one is renamed aside here. No user path reaches it.
  "app/src/main/java/dev/niccc2007/filet/storage/MapDb.kt",
  // inotify is a kernel facility that takes a real path. The path comes from the PROVIDER
  // via Vfs.osPath - the watcher never builds one.
  "core-index/src/main/java/dev/niccc2007/filet/index/Watchers.kt",
  // The app layer's single documented bridge: app-private working storage, and the
  // FileProvider hand-off that Android requires for anything leaving the process.
  "app/src/main/java/dev/niccc2007/filet/data/AppFiles.kt",
  // The one folder the app keeps its own working files in, and the only place that decides
  // where that is. It owns a directory under shared storage - never a path somebody browsed
  // to - so that beat maps survive the system emptying cacheDir and so that a cache in a FILE
  // MANAGER is something its user can actually open and delete. Paths stop here: callers ask
  // for an Area and get a folder.
  "app/src/main/java/dev/niccc2007/filet/data/FiletStore.kt",
  // The pages of the comic being read, taken out of its archive for a while. The folder is one
  // FiletStore makes in the app's own cache, the files in it are numbers and never a name out of
  // the archive, and all of it is deleted when the comic closes.
  "app/src/main/java/dev/niccc2007/filet/readers/book/comic/ComicShelf.kt",
  // Chapters put into a film where it lies: a new index after everything, and four bytes that retire the
  // old one. The Vfs has no call for changing a file in its middle, and copying gigabytes to name a few
  // places is no substitute. Only for a path the Vfs itself gives as the phone's own (osPath); a drive's
  // file or a Locker's goes through SafeReplace like every other save.
  "app/src/main/java/dev/niccc2007/filet/playback/parts/PartPad.kt",
  // The Locker's own folder in app-private storage: its sealed key, its sealed index and its
  // sealed files under random names. Never a path somebody browsed to, and no handle leaves the
  // file - the provider above it hands out streams of plain bytes and nothing else.
  "app/src/main/java/dev/niccc2007/filet/locker/LockerVault.kt",
  // The Locker's backup file, packed from and unpacked into that same app-private folder: the
  // sealed files it copies are the vault's own, under their random names, and what it reads is
  // a stream the caller opened. Every File it touches is one LockerVault handed it.
  "app/src/main/java/dev/niccc2007/filet/locker/LockerBackup.kt",
  // A Locker file as a descriptor for Android's media and PDF readers, which take a path or a
  // descriptor and never a stream. StorageManager.openProxyFileDescriptor answers each read from
  // the vault's sealed reader: no path goes in, no file backs it, and no plain byte reaches disk.
  "app/src/main/java/dev/niccc2007/filet/locker/LockerFd.kt",
  // A drive's file as a descriptor for an add-on engine, which takes a descriptor and never a
  // stream: a real one from the provider's Vfs.osPath, else StorageManager.openProxyFileDescriptor
  // answering each read from the Vfs. No path is built here; every path comes from the provider.
  "app/src/main/java/dev/niccc2007/filet/stream/VfsFd.kt",
  // Filet's places inside Android's file picker, which is asked for through DocumentsContract and
  // answered in descriptors. Every file is reached through the Vfs by the VPath its id names; the
  // only Files here are the copy an app writes before it is sent to a drive that takes a stream,
  // and Download, where that copy is kept when the drive refuses it.
  "app/src/main/java/dev/niccc2007/filet/pick/FiletDocuments.kt",
  "app/src/main/java/dev/niccc2007/filet/pick/PickerPlaces.kt",
  "app/src/main/java/dev/niccc2007/filet/pick/PickerPlace.kt",
  "app/src/main/java/dev/niccc2007/filet/pick/DocFds.kt",
  // Filet answering as the phone's picker: the names it hands out are its own provider's, and the
  // folder an app asks to open in comes as a document name.
  "app/src/main/java/dev/niccc2007/filet/pick/PickActivity.kt",
  "app/src/main/java/dev/niccc2007/filet/pick/PickStart.kt",
  // A Locker backup read where it lies, read only: a zip's directory is at its end, so looking
  // inside one means reading it at random, which ZipFile does from a file and nothing else. The
  // backup is a file on this phone the person opened; its key, list and record are copied into
  // the folder FiletStore names for it, and no handle leaves this file - the vault above it reads
  // sealed entries through a BlobSource.
  "app/src/main/java/dev/niccc2007/filet/locker/LockerLook.kt",
  // Filet's configuration, kept where an uninstall cannot reach it. It copies SharedPreferences
  // files - Android's own XML, whole, so no store and no key type can be missed - between the
  // app's private directory and one folder under Filet/. Both ends are decided here; it never
  // sees a path somebody browsed to, and handles stop at this file: callers get a timestamp and
  // a count. It exists because the alternative lost every playlist on the phone.
  "app/src/main/java/dev/niccc2007/filet/data/SettingsHome.kt",
  // filet.json and the two list files beside it: three fixed names in the root of the Filet
  // folder, which FiletStore decides. It reads and renames them whole, and watches that one
  // folder with a FileObserver, which takes a path and nothing else. It never sees a path
  // somebody browsed to, and handles stop here: callers get the settings file's path as a
  // string, to open it in the editor like any other file.
  "app/src/main/java/dev/niccc2007/filet/data/ConfigSync.kt",
  // The decoded-audio cache. A four-minute track is a second of decoding and another of
  // spectrum, and both answers are identical every time - so they are written down. It is
  // cacheDir, hashed filenames derived from a URI, size-capped and evicted here; it never
  // builds a user path and never reads one. What goes in came out of MediaCodec, which was
  // handed a Uri, not a File.
  "app/src/main/java/dev/niccc2007/filet/playback/AudioCache.kt",
  // Debug-only diagnostics. Huawei and Honor phones drop application logging unless it is
  // enabled through a hidden dialer menu, so `adb logcat` returns nothing at all from this
  // app on one - which left a real bug on a real device with no way to see what the code
  // was doing. One file, in the app's own files directory, written only in a debug build,
  // never a user path and never read by the app.
  "app/src/main/java/dev/niccc2007/filet/data/Diag.kt",
  // The package installer takes a FileProvider URI over a real file and accepts nothing
  // else, so an update has to land on disk before it can be installed. App-private
  // external storage, one filename, never a user path - and the handle stops here rather
  // than travelling up into the view model.
  "app/src/main/java/dev/niccc2007/filet/update/Updater.kt",
  // The release notes' screenshot cache. BitmapFactory decodes from a path or a stream and
  // nothing else, and the two-pass decode that keeps a 4000px screenshot from becoming an OOM
  // has to read the same bytes twice. cacheDir, hashed filenames, never a user path, and the
  // handles stop here - the composable above it only ever sees an ImageBitmap.
  "app/src/main/java/dev/niccc2007/filet/update/NoteImages.kt",
  // The previews' disk cache. A preview decoded from a file is written down so it is never
  // decoded from that file again; what goes in came out of Thumbnails, which read the source
  // through the VFS or an OS path the VFS answered. cacheDir, hashed folder and file names,
  // size-capped and evicted here; it never builds a user path, and the handles stop here -
  // callers get a Bitmap.
  "app/src/main/java/dev/niccc2007/filet/media/ThumbDisk.kt",
  // apksig, smali and ARSCLib all take java.io.File and refuse streams. Every path this
  // package touches came from Vfs.osPath or from AppFiles.
  "app/src/main/java/dev/niccc2007/filet/apk/",
  // Local copies of remote files, for the three things that take a path and refuse a stream:
  // the zip reader, getPackageArchiveInfo, and the package installer. Everything it reads
  // comes THROUGH the VFS - `vfs.openRead` - and what it writes is a hashed filename under
  // cacheDir that it evicts itself. It never builds a user path and never reads one directly,
  // which is the distinction R3 is about rather than the presence of java.io.File.
  "app/src/main/java/dev/niccc2007/filet/ops/RemoteStaging.kt",
  // The stand-ins for zips on a share read in place, step 2 of REMOTE-FILES.md. The archive
  // code addresses an archive by a file path, so a zip read through ranges needs a small file
  // standing for it. What it writes is a hashed folder under the same cache as RemoteStaging,
  // holding a note of where the zip is; it trims them itself. The zip's bytes come THROUGH the
  // VFS - `vfs.readRange` - and it never builds or reads a user path.
  "app/src/main/java/dev/niccc2007/filet/ops/RangedArchives.kt",
  // The same thing for the document readers: a local copy of whatever is being read, for the
  // one API that cannot take a stream. `PdfRenderer` opens a ParcelFileDescriptor and seeks -
  // it has to, because a PDF is read from its trailer backwards - so an archive entry or a
  // file on a share has to be a real file first. Everything it reads comes through
  // `vfs.openRead`, what it writes is a hashed name under cacheDir that it evicts itself, and
  // the handle stops at the reader.
  "app/src/main/java/dev/niccc2007/filet/ops/LocalCopy.kt",
  // PdfRenderer's constructor takes a ParcelFileDescriptor over a real file and refuses
  // anything else, so the PDF reader holds one. The file it is given came from LocalCopy
  // above; this file never builds a path, never lists a directory and never writes.
  "app/src/main/java/dev/niccc2007/filet/docs/PdfDoc.kt",
  // The session log cannot go through the VFS, because it has to exist BEFORE the VFS does.
  // It opens at process start - ahead of the graph - for the reason it was built: the graph
  // build is itself on the path being timed, and a logger that starts after it cannot measure
  // it. Routing it through the VFS would also make the one record of a failure depend on the
  // subsystem most likely to be failing. It writes exactly one file, whose name it generates,
  // in one folder it owns, and reads nothing.
  "app/src/main/java/dev/niccc2007/filet/log/FiletLog.kt",
  // Reconciling the gallery means asking MediaStore what it already holds, and MediaStore is
  // the media index rather than a filesystem - it is asked which rows exist, never used to
  // read or write a file. The paths it returns are compared against what the VFS reported and
  // handed straight to the platform scanner; no file is opened here.
  "app/src/main/java/dev/niccc2007/filet/media/MediaCatchUp.kt",
  // Asks only whether a path EXISTS, for the few top-level paths of an operation that the
  // announcer has already passed as local, real and not private. Nothing is opened, read,
  // written or listed. It runs on the announcer's thread, which is not a coroutine, so the VFS's
  // suspend `exists` would mean blocking that thread for the same stat.
  "app/src/main/java/dev/niccc2007/filet/media/JustRemoved.kt",
  // The phone's own previews, read through MediaStore's `loadThumbnail` instead of decoding the
  // file again. MediaStore is asked which rows a folder holds and for the preview it already
  // made; no user file is opened. `File` only splits the OS path the VFS handed over into folder
  // and name and reads the folder's time, to know when its rows are stale.
  "app/src/main/java/dev/niccc2007/filet/media/SystemThumbs.kt",
  // The whole-phone categories, which are a QUERY against MediaStore and nothing else.
  // MediaStore is the media index rather than a filesystem: it is asked which rows exist and
  // what they are called, and the paths it answers with are turned into VPaths that go back
  // through the VFS like any other. No file is opened here, nothing is written, and no path is
  // built - which is the distinction R3 is about rather than the presence of the import. The
  // alternative was Filet's own index, and that is a SETTING: a headline feature that is empty
  // until somebody switches on a database is a feature most people conclude is broken.
  "app/src/main/java/dev/niccc2007/filet/home/MediaCategory.kt",
  // The report form's own picture cache, in the app-private cacheDir. Kept as files rather
  // than in memory so a half-written report survives a process death, and every path is
  // checked to be inside that one folder. Its one reach outside it is a delete, once: the
  // report pictures 0.2.0 left in Filet/Reports, by their exact name (picture-<ms>-<n>.jpg),
  // directly inside that folder and nothing else. It never reads user storage or writes to it.
  "app/src/main/java/dev/niccc2007/filet/report/Collect.kt",
  // A debug-only diagnostic for the share server, and it cannot use the VFS because the VFS
  // is part of what it exists to watch. Compiles to nothing in a release build, writes a few
  // hundred lines to app-private external storage, one filename, never a user path. It exists
  // because some devices drop an app's own logcat output while carrying the system's, so a
  // fault that reproduces every time can otherwise leave no trace anywhere.
  "app/src/main/java/dev/niccc2007/filet/nearby/ShareTrace.kt",
  // The crash reporter runs when the graph may be the thing that died, so it cannot go
  // through the VFS to save a report. App-private storage, its own directory, text only.
  "app/src/main/java/dev/niccc2007/filet/crash/CrashReport.kt",
  // Reading a zip's central directory needs random access, which a stream cannot give. The
  // path comes from Vfs.osPath and the file is only ever read, never written.
  "app/src/main/java/dev/niccc2007/filet/index/ArchiveFacts.kt",
  // Tests construct temp trees on purpose: that is how the providers get tested at all.
  "core-vfs/src/test/",
  "core-vfs/src/androidTest/",
  "core-index/src/test/",
  "core-index/src/androidTest/",
  "app/src/test/",
  "app/src/androidTest/",
];

const SCAN_ROOTS = ["app/src", "core-vfs/src", "core-index/src"];

function kotlinFiles(dir, out = []) {
  let entries;
  try { entries = readdirSync(dir); } catch { return out; }
  for (const e of entries) {
    const p = join(dir, e);
    let st;
    try { st = statSync(p); } catch { continue; }
    if (st.isDirectory()) kotlinFiles(p, out);
    else if (e.endsWith(".kt") || e.endsWith(".java")) out.push(p);
  }
  return out;
}

/**
 * @returns {{file:string, line:number, symbol:string, how:string}[]}
 *
 * Both forms are checked. An import is the obvious one; a fully-qualified reference
 * (`java.io.File(...)` mid-expression) needs no import at all, and a scanner that only reads
 * import lines can be walked straight past. Ask how this rule would be broken, then check
 * for that.
 */
function scan(roots, root = ".") {
  const violations = [];
  for (const r of roots) {
    for (const file of kotlinFiles(join(root, r))) {
      const rel = relative(root, file).split(sep).join("/");
      if (ALLOWED.some((a) => rel.startsWith(a))) continue;
      const lines = readFileSync(file, "utf8").split(/\r?\n/);
      lines.forEach((text, i) => {
        // Comments may name a forbidden symbol while explaining why it is absent, so every
        // comment form is stripped before matching - line, block, and KDoc continuation.
        const code = text
          .replace(/\/\*.*?\*\//g, "")
          .replace(/\/\/.*$/, "")
          .replace(/^\s*\*.*$/, "")
          .replace(/^\s*\/\*.*$/, "");
        const hit = FORBIDDEN.find((f) => code.includes(f));
        if (!hit) return;
        violations.push({
          file: rel,
          line: i + 1,
          symbol: hit,
          how: code.trimStart().startsWith("import ") ? "imports" : "references",
        });
      });
    }
  }
  return violations;
}

function selftest() {
  // A negative assertion is worthless without a positive control: prove the scanner reports
  // the violations it is supposed to catch, in a throwaway tree.
  const tmp = mkdtempSync(join(tmpdir(), "r3-"));
  const fail = (m, extra) => {
    console.error("SELFTEST FAILED: " + m);
    if (extra) console.error(JSON.stringify(extra));
    rmSync(tmp, { recursive: true, force: true });
    process.exit(1);
  };
  try {
    const dir = join(tmp, "app", "src", "main", "java");
    mkdirSync(dir, { recursive: true });

    writeFileSync(join(dir, "Bad.kt"), "import java.io.File\n\nclass Bad\n");
    let found = scan(["app/src"], tmp);
    if (found.length !== 1 || found[0].how !== "imports") fail("did not flag a forbidden import", found);

    // The evasion the first version of this checker missed entirely.
    writeFileSync(join(dir, "Bad.kt"), "class Sneaky {\n  val f = java.io.File(\"/etc/passwd\")\n}\n");
    found = scan(["app/src"], tmp);
    if (found.length !== 1 || found[0].how !== "references") {
      fail("did not flag a fully-qualified reference", found);
    }

    // A comment explaining why a symbol is absent must not itself be a violation.
    writeFileSync(join(dir, "Bad.kt"), "// deliberately no java.io.File here\nclass Fine\n");
    if (scan(["app/src"], tmp).length !== 0) fail("flagged a comment");

    writeFileSync(join(dir, "Bad.kt"), "import kotlin.math.min\n\nclass Fine\n");
    if (scan(["app/src"], tmp).length !== 0) fail("flagged a clean file");

    console.log("R3 SELFTEST OK  (flags imports and fully-qualified uses, ignores comments and clean source)");
  } finally {
    rmSync(tmp, { recursive: true, force: true });
  }
}

if (process.argv.includes("--selftest")) {
  selftest();
} else {
  const v = scan(SCAN_ROOTS);
  if (v.length) {
    console.error(`R3 VIOLATIONS: ${v.length}`);
    for (const x of v) console.error(`  ${x.file}:${x.line}  ${x.how} ${x.symbol}`);
    console.error("\nStorage APIs belong in a provider, or in the allow-list with a stated reason. See PLAN.md R3.");
    process.exit(1);
  }
  const scanned = SCAN_ROOTS.flatMap((r) => kotlinFiles(r)).length;
  if (scanned === 0) {
    console.error("R3 INCONCLUSIVE: no source files found — the scan proved nothing.");
    process.exit(1);
  }
  console.log(`R3 OK  (${scanned} source files scanned, ${ALLOWED.length} allowed paths, 0 violations)`);
}
