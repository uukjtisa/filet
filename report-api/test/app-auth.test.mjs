import { test } from "node:test";
import assert from "node:assert/strict";
import { createPublicKey, generateKeyPairSync, verify } from "node:crypto";
import { createHandler } from "../lib/handler.mjs";
import { memoryStore } from "../lib/stores.mjs";

const { privateKey, publicKey } = generateKeyPairSync("rsa", { modulusLength: 2048 });
const PEM = privateKey.export({ type: "pkcs1", format: "pem" });
const PERSONAL = "personal-token-for-tests-0123456789";
const T0 = Date.UTC(2026, 11, 25);

/** GitHub as far as this service sees it. [say] answers one of its three questions differently. */
function github(say = {}) {
  const calls = [];
  let n = 0;
  const g = {
    calls, clock: T0,
    of: (kind) => calls.filter((c) => c.kind === kind),
    fetchImpl: async (url, init) => {
      const kind = url.endsWith("/installation") ? "where" : url.endsWith("/access_tokens") ? "token" : "issue";
      const bearer = init.headers.authorization.slice(7);
      calls.push({ kind, url, bearer, body: init.body && JSON.parse(init.body) });
      const status = say[kind]?.(bearer, g.of(kind).length);
      if (status) return new Response(JSON.stringify({ message: `echo ${bearer}` }), { status });
      if (kind === "where") return Response.json({ id: 77 });
      if (kind === "token") return Response.json({ token: "app-token-" + ++n, expires_at: new Date(g.clock + 3_600_000).toISOString() }, { status: 201 });
      return Response.json({ number: 5, html_url: "https://github.com/uukjtisa/filet/issues/5" }, { status: 201 });
    },
  };
  return g;
}

let seq = 0;
const send = (h) => {
  seq += 1;
  return h(new Request("http://x/api/report", { method: "POST", headers: { "content-type": "application/json" },
    body: JSON.stringify({ installId: "install-1" + String(seq).padStart(5, "0"), type: "bug", title: "Copy stalls app " + seq, body: `It stops at 99 percent, app run ${seq}.` }) }), "10.1.0." + seq);
};
const handler = (g, env, logs = []) => createHandler({ env: { REPORT_KEY_SALT: "salt-for-tests-only", ...env }, store: memoryStore(), blob: null, fetchImpl: g.fetchImpl, now: () => g.clock, log: (k, v) => logs.push([k, v]) });
const APP = { REPORT_APP_ID: "4242", REPORT_APP_KEY: PEM };

test("a report is filed with the app's token, asked for this repository's issues alone", async () => {
  const g = github();
  const res = await send(handler(g, { ...APP, REPORT_GITHUB_TOKEN: PERSONAL }));
  assert.equal(res.status, 201);
  assert.equal(g.of("where")[0].url, "https://api.github.com/repos/uukjtisa/filet/installation");
  assert.equal(g.of("token")[0].url, "https://api.github.com/app/installations/77/access_tokens");
  assert.deepEqual(g.of("token")[0].body, { repositories: ["filet"], permissions: { issues: "write" } });
  assert.deepEqual(g.of("issue").map((c) => c.bearer), ["app-token-1"]);
  const [head, body, signature] = g.of("where")[0].bearer.split(".");
  assert.ok(verify("RSA-SHA256", Buffer.from(`${head}.${body}`), createPublicKey(publicKey.export({ type: "spki", format: "pem" })), Buffer.from(signature, "base64url")));
  const claims = JSON.parse(Buffer.from(body, "base64url"));
  assert.equal(claims.iss, "4242");
  assert.ok(claims.exp * 1000 - T0 <= 600_000 && claims.iat * 1000 < T0);
});

test("the token is kept until shortly before it ends", async () => {
  const g = github();
  const h = handler(g, APP);
  await send(h); g.clock += 50 * 60_000; await send(h);
  assert.equal(g.of("token").length, 1);
  g.clock += 6 * 60_000; await send(h);
  assert.deepEqual(g.of("issue").map((c) => c.bearer), ["app-token-1", "app-token-1", "app-token-2"]);
});

test("a key pasted on one line works", async () => {
  const g = github();
  assert.equal((await send(handler(g, { ...APP, REPORT_APP_KEY: PEM.trim().replace(/\n/g, "\\n") }))).status, 201);
});

test("when the app can't sign in, the personal token files the report", async () => {
  for (const [name, say, env] of [
    ["a broken key", {}, { REPORT_APP_KEY: "not a key at all" }],
    ["not installed", { where: () => 404 }, {}],
    ["turned away", { issue: (b) => (b.startsWith("app-") ? 401 : 0) }, {}],
    ["no permission to see it", { issue: (b) => (b.startsWith("app-") ? 404 : 0) }, {}],
  ]) {
    const g = github(say);
    const logs = [];
    const res = await send(handler(g, { ...APP, REPORT_GITHUB_TOKEN: PERSONAL, ...env }, logs));
    assert.equal(res.status, 201, name);
    assert.equal(g.of("issue").at(-1).bearer, PERSONAL, name);
    assert.ok(!JSON.stringify(logs).includes("app-token") && !JSON.stringify(logs).includes("PRIVATE"), name);
  }
});

test("a busy GitHub is not asked twice, and nothing secret is answered", async () => {
  const g = github({ issue: () => 403 });
  const res = await send(handler(g, { ...APP, REPORT_GITHUB_TOKEN: PERSONAL }));
  assert.equal(res.status, 503);
  assert.equal(g.of("issue").length, 1);
  const text = await res.text();
  assert.ok(!text.includes("app-token") && !text.includes(PERSONAL));
});

test("with neither, and with a broken app alone, it says it isn't set up", async () => {
  const none = github();
  assert.equal((await send(handler(none, {}))).status, 503);
  assert.equal(none.calls.length, 0);
  assert.equal((await send(handler(github({ where: () => 404 }), APP))).status, 503);
});
