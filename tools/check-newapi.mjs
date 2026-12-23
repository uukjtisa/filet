#!/usr/bin/env node
/**
 * No call to a Java library method that Android only gained after Filet's minSdk.
 *
 * The unit tests run on a desktop JVM, which has every one of these, so a test passes while the
 * same line throws NoSuchMethodError on an older phone. The bin crashed that way on Android 12:
 * BinRules.head called `LocalDate.ofInstant`, which Android added in 14. Kotlin's own versions
 * (`readBytes`, `toList`, `kotlin.collections.ArrayDeque`) are safe; these Java members are not.
 *
 *   node tools/check-newapi.mjs              check
 *   node tools/check-newapi.mjs --selftest   prove it catches each pattern
 *
 * Prints "NEWAPI OK" only when nothing in app/src/main matches. A line that is safe for a reason
 * the pattern can't see (inside an SDK_INT check) carries `NEWAPI OK: <reason>`.
 */
import { readFileSync, readdirSync, statSync } from "node:fs";
import { join } from "node:path";

const SOURCE = "app/src/main/java";

/** [pattern, the safe form]. Each is a Java 9+ member Android added at API 33 or later. */
export const BANNED = [
  [/\bLocalDate\.ofInstant\(/, "Instant.atZone(zone).toLocalDate()"],
  [/\bLocalTime\.ofInstant\(/, "Instant.atZone(zone).toLocalTime()"],
  [/\.datesUntil\(/, "a loop over plusDays"],
  [/\.toEpochSecond\(\s*LocalTime/, "atStartOfDay(zone).toEpochSecond()"],
  [/\.to(Days|Hours|Minutes|Seconds|Millis|Nanos)Part\(\)/, "arithmetic on toMillis()"],
  [/\.readAllBytes\(\)/, "Kotlin's readBytes()"],
  [/\.readNBytes\(/, "a read loop"],
  [/\.transferTo\(\s*\w+\s*\)/, "Kotlin's copyTo()"],
  [/\bStream\.toList\(|\.stream\(\)[^;]*\.toList\(\)/, "Kotlin's toList() on a Sequence"],
];

/** Every banned line in [text] as { line, at, fix }, skipping comments and marked lines. */
export function hitsIn(text) {
  const out = [];
  text.split(/\r?\n/).forEach((line, i) => {
    const code = line.trim();
    if (code.startsWith("//") || code.startsWith("*") || code.startsWith("/*")) return;
    if (line.includes("NEWAPI OK:")) return;
    for (const [re, fix] of BANNED) if (re.test(line)) out.push({ line: i + 1, at: code, fix });
  });
  return out;
}

function kotlinFiles(dir, out = []) {
  for (const name of readdirSync(dir)) {
    const p = join(dir, name);
    if (statSync(p).isDirectory()) kotlinFiles(p, out);
    else if (name.endsWith(".kt")) out.push(p);
  }
  return out;
}

function selftest() {
  const must = [
    "val d = LocalDate.ofInstant(Instant.ofEpochMilli(at), zone)",
    "val t = LocalTime.ofInstant(i, z)",
    "val b = input.readAllBytes()",
    "input.transferTo(out)",
    "val h = d.toHoursPart()",
  ];
  const mustNot = [
    "val d = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()",
    "// LocalDate.ofInstant is Android 14's",
    "val b = input.readBytes()",
    "val l = seq.toList()",
    "val d = LocalDate.ofInstant(i, z) // NEWAPI OK: inside SDK_INT >= 34",
  ];
  for (const s of must) if (hitsIn(s).length !== 1) throw new Error(`selftest: missed: ${s}`);
  for (const s of mustNot) if (hitsIn(s).length !== 0) throw new Error(`selftest: flagged: ${s}`);
  console.log("NEWAPI SELFTEST OK");
}

if (process.argv.includes("--selftest")) {
  selftest();
} else {
  let bad = 0;
  for (const f of kotlinFiles(SOURCE)) {
    // java 21 methods crash old phones. learned that live
    for (const h of hitsIn(readFileSync(f, "utf8"))) {
      console.log(`${f.replace(/\\/g, "/")}:${h.line}: newer than minSdk; use ${h.fix}\n    ${h.at}`);
      bad++;
    }
  }
  if (bad) {
    console.log(`NEWAPI FAILED: ${bad} call(s) Android lacks below API 33`);
    process.exit(1);
  }
  console.log("NEWAPI OK");
}
