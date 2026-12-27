import assert from "node:assert/strict";
import { generateKeyPairSync } from "node:crypto";
import { request } from "node:http";
import { test } from "node:test";
import { manifest, serve } from "../dev/make-app.mjs";

const pem = generateKeyPairSync("rsa", { modulusLength: 2048 }).privateKey.export({ type: "pkcs1", format: "pem" });
const json = (o, status = 200) => new Response(JSON.stringify(o), { status, headers: { "content-type": "application/json" } });

test("the app asks for issues and nothing else, and listens to nothing", () => {
  const m = manifest("http://127.0.0.1:1/x/made", "a/b");
  assert.deepEqual(m.default_permissions, { issues: "write" });
  assert.deepEqual(m.default_events, []);
  assert.equal(m.hook_attributes.active, false);
  assert.equal(m.public, false);
});

test("from GitHub's form to a bot that is checked", async () => {
  let installed = false;
  const asked = [];
  const fetchImpl = async (url, o) => {
    asked.push(`${o.method} ${url}`);
    if (url.endsWith("/app-manifests/abc/conversions")) return json({ id: 7, slug: "filet-reports", pem, webhook_secret: "never-shown" }, 201);
    if (url.endsWith("/installation")) return installed ? json({ id: 9 }) : json({}, 404);
    return json({ token: "short-lived", expires_at: new Date(Date.now() + 3_600_000).toISOString() }, 201);
  };
  const { server, at } = await serve({ fetchImpl, api: "https://github.test", repo: "a/b" });
  try {
    const first = await (await fetch(at)).text();
    const state = /state=([0-9a-f]+)/.exec(first)[1];
    assert.equal((await fetch(`${at}made?code=abc&state=wrong`)).status, 400);
    assert.equal(asked.length, 0, "a code that came from elsewhere is not used");
    const page = await (await fetch(`${at}made?code=abc&state=${state}`)).text();
    assert.match(page, /filet-reports\[bot\] is made/);
    assert.doesNotMatch(page, /never-shown/);
    assert.match(await (await fetch(`${at}check`, { method: "POST" })).text(), /Not installed/);
    installed = true;
    const said = await (await fetch(`${at}check`, { method: "POST" })).text();
    assert.match(said, /It works/);
    assert.doesNotMatch(said, /short-lived/);
  } finally { server.close(); server.closeAllConnections(); }
});

test("nobody without the address gets the page, by another path or another name", async () => {
  const { server, at } = await serve({ fetchImpl: async () => json({}, 500) });
  try {
    const u = new URL(at);
    assert.equal((await fetch(u.origin)).status, 404);
    const code = await new Promise((ok) => request({ host: "127.0.0.1", port: u.port, path: u.pathname, headers: { host: "elsewhere.test" } }, (r) => { r.resume(); ok(r.statusCode); }).end());
    assert.equal(code, 404);
  } finally { server.close(); server.closeAllConnections(); }
});
