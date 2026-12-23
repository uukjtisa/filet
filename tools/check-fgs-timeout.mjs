#!/usr/bin/env node
/**
 * Every foreground service of a time-limited type answers `onTimeout`, and every service starts in
 * the foreground with a type its manifest entry declares.
 *
 * Android 15 gives an app's `dataSync` services six hours a day between them (`mediaProcessing`
 * gets the same treatment, `shortService` three minutes). When the time runs out the platform
 * calls `Service.onTimeout`, and a service that does not stop within seconds takes the whole
 * process down with ForegroundServiceDidNotStopInTimeException. NearbyService ran as `dataSync`
 * with no `onTimeout`, and a share left on overnight crashed the app while nobody touched it.
 *
 * Two rules:
 *
 *  1. A `<service>` whose `foregroundServiceType` includes a time-limited type overrides
 *     `onTimeout` in its class.
 *  2. Every `ServiceInfo.FOREGROUND_SERVICE_TYPE_*` a service passes to `startForeground` is one
 *     its manifest entry declares. A type changed in one place and not the other throws at
 *     `startForeground` on Android 14 and later, which is the five-second-fuse crash again.
 *
 *   node tools/check-fgs-timeout.mjs              check
 *   node tools/check-fgs-timeout.mjs --selftest   prove it fails on each way this breaks
 *
 * Prints "FGS TIMEOUT OK" only after every assertion passes.
 */
import { readFileSync, existsSync } from "node:fs";
import { join } from "node:path";

const MANIFEST = "app/src/main/AndroidManifest.xml";
const SOURCE = "app/src/main/java/dev/niccc2007/filet";
const PACKAGE = "dev.niccc2007.filet";

/** Types the platform stops on a clock, and so must be answered in `onTimeout`. */
const TIMED = new Set(["dataSync", "mediaProcessing", "shortService"]);

/** `connectedDevice` -> `CONNECTED_DEVICE`, the constant's suffix in ServiceInfo. */
export function constantOf(type) {
  return type.replace(/([a-z])([A-Z])/g, "$1_$2").toUpperCase();
}

/** Every `<service>` with a foreground type: [{ name, types }]. */
export function servicesIn(manifest) {
  const out = [];
  for (const m of manifest.matchAll(/<service\b([^>]*)>/gs)) {
    const attrs = m[1];
    const name = attrs.match(/android:name\s*=\s*"([^"]+)"/)?.[1];
    const types = attrs.match(/android:foregroundServiceType\s*=\s*"([^"]+)"/)?.[1];
    if (name && types) out.push({ name, types: types.split("|").map((t) => t.trim()) });
  }
  return out;
}

/** `.nearby.NearbyService` -> `nearby/NearbyService.kt` under SOURCE; null for another package. */
export function fileOf(name) {
  const full = name.startsWith(".") ? PACKAGE + name : name;
  if (!full.startsWith(PACKAGE + ".")) return null;
  return full.slice(PACKAGE.length + 1).replace(/\./g, "/") + ".kt";
}

/** services: [{ name, types, source }] where source is the class's text, or null when absent. */
export function check(services) {
  const problems = [];
  for (const { name, types, source } of services) {
    if (source == null) {
      problems.push(`${name} is declared with foregroundServiceType="${types.join("|")}" but its source was not found`);
      continue;
    }
    const timed = types.filter((t) => TIMED.has(t));
    // android kills you if you forget this one
    if (timed.length && !/override\s+fun\s+onTimeout\s*\(/.test(source)) {
      problems.push(
        `${name} runs as ${timed.join(", ")} and does not override onTimeout - ` +
          `when Android's limit for that type runs out it kills the app (ForegroundServiceDidNotStopInTimeException)`,
      );
    }
    const declared = new Set(types.map(constantOf));
    for (const m of source.matchAll(/FOREGROUND_SERVICE_TYPE_([A-Z_]+)/g)) {
      if (!declared.has(m[1])) {
        problems.push(
          `${name} starts in the foreground as ${m[1]}, which its manifest entry does not declare ` +
            `(${types.join("|")}) - startForeground throws on Android 14 and later`,
        );
      }
    }
  }
  return problems;
}

if (process.argv.includes("--selftest")) {
  const svc = (name, types, source) => ({ name, types, source });
  const answering = "class S : Service() { override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() } }";
  const cases = [
    ["a dataSync service with no onTimeout", [svc(".a.S", ["dataSync"], "class S : Service()")], /does not override onTimeout/],
    ["a mediaProcessing service with no onTimeout", [svc(".a.S", ["mediaProcessing"], "class S")], /does not override onTimeout/],
    ["a timed type among several", [svc(".a.S", ["connectedDevice", "dataSync"], "class S")], /does not override onTimeout/],
    [
      "the manifest changed and startForeground not",
      [svc(".a.S", ["connectedDevice"], "startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)")],
      /does not declare/,
    ],
    [
      "startForeground changed and the manifest not",
      [svc(".a.S", ["dataSync"], answering + " startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)")],
      /does not declare/,
    ],
    ["a declared service whose file is gone", [svc(".a.Gone", ["dataSync"], null)], /not found/],
  ];
  for (const [what, input, expect] of cases) {
    const found = check(input);
    if (!found.some((p) => expect.test(p))) {
      console.error(`SELFTEST FAILED: "${what}" was not caught. Problems: ${JSON.stringify(found)}`);
      process.exit(1);
    }
  }
  const positives = [
    [svc(".a.S", ["dataSync"], answering + " startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)")],
    [svc(".a.S", ["connectedDevice"], "startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)")],
    [svc(".a.S", ["mediaPlayback"], "class S : MediaSessionService()")],
  ];
  for (const input of positives) {
    const found = check(input);
    if (found.length) {
      console.error(`SELFTEST FAILED: a correct service was refused: ${JSON.stringify(found)}`);
      process.exit(1);
    }
  }
  const parsed = servicesIn(
    '<service\n  android:name=".nearby.NearbyService"\n  android:foregroundServiceType="connectedDevice|dataSync"\n  android:exported="false" />' +
      '<service android:name=".plain.Plain" android:exported="false" />',
  );
  if (parsed.length !== 1 || parsed[0].types.length !== 2 || fileOf(parsed[0].name) !== "nearby/NearbyService.kt") {
    console.error(`SELFTEST FAILED: the manifest was misread: ${JSON.stringify(parsed)}`);
    process.exit(1);
  }
  if (constantOf("connectedDevice") !== "CONNECTED_DEVICE" || constantOf("dataSync") !== "DATA_SYNC") {
    console.error("SELFTEST FAILED: a type was mapped to the wrong ServiceInfo constant");
    process.exit(1);
  }
  console.log(`FGS TIMEOUT SELFTEST OK  (${cases.length} negative controls, ${positives.length + 1} positive)`);
  process.exit(0);
}

const services = servicesIn(readFileSync(MANIFEST, "utf8")).map((s) => {
  const rel = fileOf(s.name);
  const path = rel && join(SOURCE, rel);
  return { ...s, source: path && existsSync(path) ? readFileSync(path, "utf8") : null };
});
const problems = check(services);
if (problems.length) {
  console.error("Foreground services that can crash the app:\n");
  for (const p of problems) console.error("  " + p);
  process.exit(1);
}
const timed = services.filter((s) => s.types.some((t) => TIMED.has(t))).length;
console.log(
  `FGS TIMEOUT OK  (${services.length} foreground services, ${timed} on a timed type and each answers onTimeout, every startForeground type declared)`,
);
