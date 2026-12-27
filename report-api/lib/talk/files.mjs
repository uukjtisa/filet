import { randomBytes } from "node:crypto";
import { cleanLine } from "../sanitize.mjs";
import { sniff, stripMetadata } from "../sniff.mjs";
import { Refusal } from "../validate.mjs";

/**
 * What may come with a message: pictures, text and logs, PDF, Office, EPUB, ZIP, short sound and video. No
 * programs. The type is read from the bytes, never from the name, and the name only picks among what the
 * bytes allow. Everything but a picture is served as a download and as no kind a browser would open.
 */
export const MAX_FILES = 3;
export const MAX_BYTES = 3_000_000;
export const PHONE_MONTH = 10_000_000;
/** A phone is easily made up and a network isn't. Room for a household or a class, not for filling the storage. */
export const NET_MONTH = 60_000_000;
/** The free storage locks for a month once it is over its limit, so files pause well before that. */
export const STORE_MAX = 800_000_000;
export const UPLOADS_MONTH = 1_600;
export const KEEP_CLOSED_DAYS = 30;

const TEXT = new Set("txt log md csv tsv json xml yaml yml ini conf cfg toml srt vtt lrc m3u m3u8 cue".split(" "));
const IN_ZIP = { "word/document.xml": "docx", "xl/workbook.xml": "xlsx", "ppt/presentation.xml": "pptx", "META-INF/container.xml": "epub" };
const PROGRAM = /\.(apk|apks|apkm|xapk|aab|dex|jar|exe|msi|dll|so|bat|cmd|com|scr|ps1|vbs|js|sh|html?|svg|lnk|iso)$/i;

/** The extension [bytes] really are, or null for what isn't taken. */
export function kindOf(bytes, name) {
  const at = (i, s) => bytes.subarray(i, i + s.length).equals(Buffer.from(s, "latin1"));
  const ext = /\.([a-z0-9]{1,5})$/i.exec(name)?.[1].toLowerCase() ?? "";
  const pic = sniff(bytes);
  if (pic) return pic === "image/png" ? "png" : "jpg";
  if (at(0, "%PDF-")) return "pdf";
  if (at(0, "PK\x03\x04")) return zipKind(bytes);
  if (at(4, "ftyp")) return at(8, "M4A") ? "m4a" : "mp4";
  if (at(0, "\x1aE\xdf\xa3")) return "webm";
  if (at(0, "OggS")) return ext === "opus" ? "opus" : "ogg";
  if (at(0, "fLaC")) return "flac";
  if (at(0, "RIFF") && at(8, "WAVE")) return "wav";
  if (at(0, "ID3") || (bytes.length > 4 && bytes[0] === 0xff && (bytes[1] & 0xe6) === 0xe2)) return "mp3";
  return TEXT.has(ext) && isText(bytes) ? ext : null;
}

function isText(b) {
  if (b.includes(0)) return false;
  try { new TextDecoder("utf-8", { fatal: true }).decode(b); return true; } catch { return false; }
}

/** From the list at a ZIP's end: what it is, and null when a program lies in it or the list can't be read. */
function zipKind(b) {
  const end = b.lastIndexOf(Buffer.from("PK\x05\x06", "latin1"));
  if (end < 0 || end + 22 > b.length) return null;
  let kind = "zip", p = b.readUInt32LE(end + 16);
  const n = b.readUInt16LE(end + 10);
  if (n > 5_000) return null;
  for (let i = 0; i < n; i++) {
    if (p + 46 > b.length || b.readUInt32LE(p) !== 0x02014b50) return null;
    const len = b.readUInt16LE(p + 28), name = b.toString("utf8", p + 46, p + 46 + len);
    if (IN_ZIP[name]) kind = IN_ZIP[name];
    // Pages and pictures inside a book are its own; a program is one wherever it lies.
    if (PROGRAM.test(name) && !(kind === "epub" && /\.(x?html?|svg|js)$/i.test(name)) && !/\.(x?html?|svg)$/i.test(name)) return null;
    p += 46 + len + b.readUInt16LE(p + 30) + b.readUInt16LE(p + 32);
  }
  return kind;
}

const TYPE = { png: "image/png", jpg: "image/jpeg", mp4: "video/mp4", webm: "video/webm" };

export function readFiles(list) {
  if (list == null) return [];
  if (!Array.isArray(list) || list.length > MAX_FILES) throw new Refusal(413, "too_many_files", `Up to ${MAX_FILES} files fit in one message.`, { limit: MAX_FILES });
  let total = 0;
  return list.map((f, index) => {
    const data = typeof f?.data === "string" ? f.data : "";
    total += Math.floor((data.length * 3) / 4);
    if (total > MAX_BYTES + 8) throw new Refusal(413, "files_too_large", "Up to 3 MB fit in one message.", { index, limit: MAX_BYTES });
    if (!data || !/^[A-Za-z0-9+/]+={0,2}$/.test(data)) throw new Refusal(400, "invalid_field", "A file could not be read.", { field: `files[${index}]` });
    let bytes = Buffer.from(data, "base64");
    const name = (cleanLine(f.name).replace(/[\\/:*?"<>|`[\]()]/g, "_").replace(/^\.+/, "") || "file").slice(-80);
    const ext = kindOf(bytes, name);
    if (!ext) throw new Refusal(415, "file_type", "This kind of file can’t be sent.", { index });
    if (ext === "png" || ext === "jpg") {
      try { bytes = stripMetadata(bytes, TYPE[ext]); } catch { throw new Refusal(415, "file_type", "A picture could not be read.", { index }); }
    }
    const base = name.replace(/\.[A-Za-z0-9]{1,5}$/, "") || "file";
    return { name: `${base}.${ext}`, ext, type: TYPE[ext] ?? "application/octet-stream", bytes };
  });
}

const month = (t) => new Date(t).toISOString().slice(0, 7);

/** Stores [files] of [who] for thread [n]. What doesn't fit any more is left out and said; the words always go. */
export async function keepFiles({ db, blob, files, who, net = "?", n, now, log = () => {} }) {
  const kept = [], left = [];
  for (const f of files) {
    const m = month(now);
    if (!blob) { left.push(f.name); continue; }
    const [mine, uploads, size, theirs] = (await db.all(["GET", `fq:${who}:${m}`], ["GET", `fu:${m}`], ["GET", "fs"], ["GET", `fn:${net}:${m}`])).map(Number);
    if (mine + f.bytes.length > PHONE_MONTH || theirs + f.bytes.length > NET_MONTH || uploads >= UPLOADS_MONTH || size + f.bytes.length > STORE_MAX) { left.push(f.name); continue; }
    try {
      const url = await blob.putFile(`talk/${m}/${randomBytes(12).toString("hex")}.${f.ext}`, f.bytes, f.type);
      kept.push({ name: f.name, url, size: f.bytes.length, picture: f.type.startsWith("image/") });
      await db.all(["INCRBY", `fq:${who}:${m}`, f.bytes.length], ["EXPIRE", `fq:${who}:${m}`, 40 * 86_400], ["INCRBY", `fn:${net}:${m}`, f.bytes.length], ["EXPIRE", `fn:${net}:${m}`, 40 * 86_400], ["INCRBY", `fu:${m}`, 1], ["EXPIRE", `fu:${m}`, 40 * 86_400],
        ["INCRBY", "fs", f.bytes.length], ["HSET", `ff:${n}`, url, f.bytes.length], ["ZADD", "ff:all", now, n]);
    } catch { left.push(f.name); log("file_failed", {}); }
  }
  return { kept, left };
}

/** Takes the files of thread [n] out of the storage, for good. */
export async function dropFiles({ db, blob, n }) {
  const flat = await db.one("HGETALL", `ff:${n}`);
  if (!flat?.length) return 0;
  const urls = flat.filter((_, i) => i % 2 === 0), size = flat.reduce((a, v, i) => a + (i % 2 ? Number(v) : 0), 0);
  await blob?.remove(urls);
  await db.all(["DEL", `ff:${n}`], ["INCRBY", "fs", -size], ["ZREM", "ff:all", n], ["ZREM", "ff:bin", n], ["HDEL", "ff:keep", n]);
  return urls.length;
}

/** What came with a message that waited belongs to thread [n] once it is up. */
export async function moveFiles({ db, from, n, now }) {
  const flat = await db.one("HGETALL", `ff:${from}`);
  if (!flat?.length) return;
  await db.all(["HSET", `ff:${n}`, ...flat], ["ZADD", "ff:all", now, n], ["DEL", `ff:${from}`], ["ZREM", "ff:all", from]);
}

export const BIN_DAYS = 1;
export const OLD_DAYS = 90;

/** Which of [rows] a sweep takes. Open ones only when that was asked for, and kept ones never. */
export function chosen(rows, what, picked, now) {
  const old = (r) => now - r.at > OLD_DAYS * 86_400_000;
  return rows.filter((r) => !r.keep && (what === "picked" ? picked.includes(r.n) : what === "closed" ? r.state === "closed" : what === "old" ? r.state !== "open" && old(r) : what === "all"));
}
