#!/usr/bin/env node
/**
 * The Portal hosts are written down in three places that cannot share code: the app
 * (`portal/PortalHost.kt`), the page a link opens in a browser (`site/l/index.html`, its DOMAINS,
 * READS and Content-Security-Policy) and the relay the page reads through (`site/relay/hosts.js`).
 * This fails when they disagree.
 *
 * Each disagreement is a quiet failure on one side only. A host the app sends to and the page
 * does not list is a link whose list opens and whose files the page refuses as "somewhere Portal
 * does not use". A host missing from the Content-Security-Policy is one the page's own rules
 * forbid it to fetch. A host missing from the relay is a piece the relay refuses. A host the page
 * reads directly although it refuses cross-site reads is a piece that never arrives. None of these
 * shows on the phone, where Filet reads every host itself.
 *
 * The relay also carries only sealed Portal pieces, told apart by their first bytes. Its MAGIC is
 * checked against the app's (`portal/PortalCrypto.kt`): a format change on one side alone would
 * have the relay refuse every piece.
 *
 *   node tools/check-portal-hosts.mjs              check
 *   node tools/check-portal-hosts.mjs --selftest   prove it fails on each known violation
 */
import { readFileSync } from "node:fs";

const ROOT = new URL("..", import.meta.url);
const read = (p) => readFileSync(new URL(p, ROOT), "utf8").replace(/\r\n/g, "\n");

const HOST_KT = "app/src/main/java/dev/niccc2007/filet/portal/PortalHost.kt";
const PAGE = "site/l/index.html";
const RELAY_HOSTS = "site/relay/hosts.js";
const CRYPTO_KT = "app/src/main/java/dev/niccc2007/filet/portal/PortalCrypto.kt";

function strings(list) {
  return [...list.matchAll(/"([^"]*)"/g)].map((m) => m[1]);
}

/** Each enum entry's domains and whether a page may read it directly. */
function appHosts(kt) {
  const out = [];
  for (const m of kt.matchAll(/\n {4}([A-Z][A-Z0-9_]*)\(\n([\s\S]*?)\n {4}\)[,;]/g)) {
    const domains = m[2].match(/listOf\(([^)]*)\)/);
    const reads = m[2].match(/browserReads = (true|false)/);
    if (!domains || !reads) continue;
    out.push({ name: m[1], domains: strings(domains[1]), reads: reads[1] === "true" });
  }
  return out;
}

function pageParts(html) {
  const arr = (name) => {
    const m = html.match(new RegExp(`var ${name} = \\[([^\\]]*)\\]`));
    return m ? strings(m[1]) : null;
  };
  const relay = html.match(/var RELAY = "([^"]*)"/);
  const csp = html.match(/connect-src ([^;"]*)/);
  return {
    domains: arr("DOMAINS"),
    reads: arr("READS"),
    relay: relay ? relay[1] : null,
    connect: csp ? csp[1].trim().split(/\s+/) : null,
  };
}

function relayHosts(js) {
  const m = js.match(/export const HOSTS = \[([^\]]*)\]/);
  return m ? strings(m[1]) : null;
}

const same = (a, b) => a.length === b.length && [...a].sort().join() === [...b].sort().join();

export function check({ kt, html, relayJs }) {
  const problems = [];
  const hosts = appHosts(kt);
  if (!hosts.length) return ["no hosts found in PortalHost.kt; the checker's reading of it is out of date"];
  const appDomains = hosts.flatMap((h) => h.domains);
  const appReads = hosts.filter((h) => h.reads).flatMap((h) => h.domains);
  const page = pageParts(html);
  const relay = relayHosts(relayJs);

  if (!page.domains) problems.push("the page has no DOMAINS list");
  else if (!same(page.domains, appDomains)) {
    problems.push(`the page's DOMAINS [${page.domains}] are not the app's hosts [${appDomains}]`);
  }
  if (!page.reads) problems.push("the page has no READS list");
  else if (!same(page.reads, appReads)) {
    problems.push(`the page reads [${page.reads}] directly, the app says only [${appReads}] allow it`);
  }
  if (!relay) problems.push("site/relay/hosts.js has no HOSTS list");
  else if (!same(relay, appDomains)) problems.push(`the relay's HOSTS [${relay}] are not the app's hosts [${appDomains}]`);

  if (!page.connect) problems.push("the page's Content-Security-Policy has no connect-src");
  else {
    for (const d of appDomains) {
      if (!page.connect.includes(`https://${d}`)) problems.push(`connect-src does not allow https://${d}, so the page may not fetch from it`);
    }
    const relayOrigin = page.relay ? page.relay.replace(/\/+$/, "") : null;
    for (const src of page.connect) {
      const host = src.replace(/^https:\/\//, "").replace(/^\*\./, "");
      const ours = src.startsWith("https://") && appDomains.some((d) => host === d || host.endsWith("." + d));
      if (!ours && src !== relayOrigin) problems.push(`connect-src allows ${src}, which is neither a Portal host nor the relay`);
    }
    if (page.relay === null) problems.push("the page has no RELAY");
    else if (page.relay) {
      if (!/^https:\/\/[a-z0-9.-]+$/i.test(relayOrigin)) problems.push(`RELAY "${page.relay}" is not an https origin`);
      if (!page.connect.includes(relayOrigin)) problems.push(`connect-src does not allow the relay ${relayOrigin}`);
    }
  }
  return problems;
}

/** The relay's own rule, run as the Worker runs it. */
async function relayRule() {
  const { allowed, sealed, MAGIC, mayMove, methodFor, noticeFirst } = await import(new URL(RELAY_HOSTS, ROOT).href);
  const problems = [];
  const app = read(CRYPTO_KT).match(/val MAGIC = byteArrayOf\(([^)]*)\)/);
  const appMagic = app ? app[1].split(",").map((s) => Number(s.trim())) : null;
  if (!appMagic) problems.push("no MAGIC found in PortalCrypto.kt; the checker's reading of it is out of date");
  else if (!MAGIC || appMagic.join() !== MAGIC.join()) {
    problems.push(`the relay's MAGIC [${MAGIC}] is not the app's [${appMagic}], so it would refuse every piece`);
  }
  const piece = Uint8Array.from([...(appMagic || []), 1, 2, 3, 4, 5, 6, 7, 8]);
  if (!sealed(piece)) problems.push("the relay refuses a sealed piece");
  for (const [name, head] of [["a zip", [0x50, 0x4b, 3, 4, 0, 0]], ["a page", [...Buffer.from("<html>")]], ["nothing", []], ["three bytes", (appMagic || []).slice(0, 3)]]) {
    if (sealed(Uint8Array.from(head))) problems.push(`the relay would carry ${name}, which is not a sealed piece`);
  }
  const yes = ["https://x0.at/a.bin", "https://n.uguu.se/x.bin", "https://litter.catbox.moe/x.bin", "https://tmpfiles.org/dl/1/x.bin",
    "https://pomf2.lain.la/f/ab12cd34.bin", "https://d3.tfdl.net/public/2026-12-02/abc/x.enc", "https://d.tmpfile.link/public/x.enc",
    "https://curl.by/h-I-z/x.bin", "https://filebin.net/abc123/x.bin", "https://temp.sh/AbCdE/x.bin", "https://files.catbox.moe/ko3nyw.bin",
    "https://easysend.co/api/v1/download/48988"];
  const no = [
    "http://x0.at/a.bin", "https://x0.at.evil.example/a", "https://user@x0.at/a", "https://x0.at:8443/a",
    "https://example.com/", "https://evilx0.at/a", "", "javascript:alert(1)", "https://lain.la/f/x.bin", "https://tfdl.net.evil.example/x",
    // A host's file store is reached only by following that host's redirect, never asked for directly.
    "https://abc.r2.cloudflarestorage.com/x", "https://catbox.moe/user/api.php",
  ];
  for (const u of yes) if (!allowed(u)) problems.push(`the relay refuses ${u}, a Portal address`);
  for (const u of no) if (allowed(u)) problems.push(`the relay would fetch ${JSON.stringify(u)}, which is not a Portal address`);
  // Where a redirect may take the relay: a host's own store, from that host alone, over https.
  const store = "https://abc.r2.cloudflarestorage.com/bucket/x?X-Amz-Signature=1";
  const moves = [
    ["https://easysend.co/api/v1/download/1", store, true],
    ["https://curl.by/a/x.bin", store, false],
    ["https://easysend.co/api/v1/download/1", "http://abc.r2.cloudflarestorage.com/x", false],
    ["https://easysend.co/api/v1/download/1", "https://abc.r2.cloudflarestorage.com.evil.example/x", false],
    ["https://easysend.co/api/v1/download/1", "https://example.com/x", false],
    ["https://x0.at/a.bin", "https://x0.at/b.bin", true],
  ];
  for (const [from, to, ok] of moves) {
    if (mayMove(from, to) !== ok) problems.push(`the relay ${ok ? "refuses" : "would follow"} a redirect from ${from} to ${to}`);
  }
  if (methodFor("https://temp.sh/AbCdE/x.bin") !== "POST") problems.push("the relay reads temp.sh by GET, which answers its web page, not the file");
  if (methodFor("https://curl.by/a/x.bin") !== "GET") problems.push("the relay reads curl.by by POST; only temp.sh is read that way");
  if (!noticeFirst("https://filebin.net/abc/x.bin")) problems.push("the relay does not pass filebin.net's notice page, so it would carry the notice");
  if (noticeFirst("https://x0.at/a.bin")) problems.push("the relay treats x0.at as a host with a notice page");
  return problems;
}

/** [html] with its connect-src list rewritten by [f]. */
function withConnect(html, f) {
  return html.replace(/connect-src ([^;"]*)/, (_, list) => "connect-src " + f(list.trim().split(/\s+/)).join(" "));
}

/** [html] with RELAY set to [origin], whatever it was. */
function withRelay(html, origin) {
  return html.replace(/var RELAY = "[^"]*"/, `var RELAY = "${origin}"`);
}

async function selftest() {
  const base = { kt: read(HOST_KT), html: read(PAGE), relayJs: read(RELAY_HOSTS) };
  const mustFail = {
    "a host missing from the page": { ...base, html: base.html.replace(', "x0.at"', "") },
    "the page reading a host directly that refuses it": { ...base, html: base.html.replace(/var READS = \[/, 'var READS = ["uguu.se", ') },
    "a host missing from connect-src": { ...base, html: withConnect(base.html, (srcs) => srcs.filter((s) => s !== "https://x0.at")) },
    "a stranger in connect-src": { ...base, html: base.html.replace("connect-src ", "connect-src https://example.com ") },
    "a relay not allowed by connect-src": { ...base, html: withRelay(base.html, "https://relay.example.workers.dev") },
    "a host missing from the relay": { ...base, relayJs: base.relayJs.replace(', "x0.at"', "") },
  };
  let bad = 0;
  if (check(base).length) { console.log("SELFTEST: the real files fail:", check(base)); bad++; }
  for (const [name, input] of Object.entries(mustFail)) {
    const p = check(input);
    if (!p.length) { console.log(`SELFTEST: not caught - ${name}`); bad++; }
  }
  // Another relay, allowed by connect-src in place of the page's own, passes.
  const own = pageParts(base.html).relay;
  const other = "https://relay.example.workers.dev";
  const fixed = {
    ...base,
    html: withConnect(withRelay(base.html, other), (srcs) => [...srcs.filter((s) => s !== own), other]),
  };
  if (check(fixed).length) { console.log("SELFTEST: a relay allowed by connect-src fails:", check(fixed)); bad++; }
  if (bad) process.exit(1);
  console.log("SELFTEST OK");
}

if (process.argv.includes("--selftest")) {
  await selftest();
} else {
  const problems = [...check({ kt: read(HOST_KT), html: read(PAGE), relayJs: read(RELAY_HOSTS) }), ...(await relayRule())];
  if (problems.length) {
    for (const p of problems) console.log("PORTAL HOSTS: " + p);
    process.exit(1);
  }
  console.log("PORTAL HOSTS OK  (the app, the page and the relay list the same hosts; the page reads directly only where a host allows it)");
}
