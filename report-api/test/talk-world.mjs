import { createHash, generateKeyPairSync, randomBytes, sign } from "node:crypto";
import { memoryDb } from "../lib/talk/db.mjs";
import { signedText } from "../lib/talk/keys.mjs";
import { serviceOf } from "../lib/talk/service.mjs";

/** The whole service with a GitHub, a storage and a clock of its own, and as many phones as a test wants. */
export function world(extra = {}, { clock = null, store = "https://blob.test" } = {}) {
  let time = 1_800_000_000_000;
  const now = () => (clock ? clock() + time - 1_800_000_000_000 : time), db = memoryDb(now), issues = new Map(), stored = new Map(), logs = [], calls = [];
  let ids = 1000, last = 0, down = false;
  const iso = () => new Date(now()).toISOString();
  const BOT = { login: "filet-reports[bot]", type: "Bot", avatar_url: "https://avatars.githubusercontent.com/in/1" };
  const labels = [["app-report", "0"], ["player", "d876a3"], ["search", "7a6fb0"], ["look", "e0785c"], ["bug", "f"], ["enhancement", "a"], ["reviews", "e"], ["spam", "0"]].map(([name, color]) => ({ name, color, description: "" }));
  const json = (o, status = 200) => new Response(status === 204 ? null : JSON.stringify(o), { status });
  const users = new Map();
  async function fetchImpl(url, init = {}) {
    const u = new URL(url), body = init.body ? JSON.parse(init.body) : null, m = init.method ?? "GET";
    if (u.host === "github.com") {
      if (u.pathname === "/login/device/code") { const code = `dc${ids++}`; users.set(code, null); return json({ device_code: code, user_code: "ABCD-1234", interval: 5, expires_in: 900 }); }
      const l = users.get(body.device_code);
      return json(l ? { access_token: `tok-${l}` } : { error: "authorization_pending" });
    }
    if (u.pathname === "/user") { const l = init.headers.authorization.slice(11); return json({ login: l, avatar_url: `https://avatars.githubusercontent.com/u/${l}` }); }
    calls.push(`${m} ${u.pathname}`);
    if (down) return json({ message: "no" }, 502);
    const p = u.pathname.replace("/repos/uukjtisa/filet", "");
    if (p === "/labels") return json(labels);
    if (p === "/issues" && m === "GET") return json([...issues.values()].filter((i) => i.state === "open" && i.labels.some((l) => l.name === u.searchParams.get("labels"))));
    if (p === "/issues") {
      const i = { number: ++last, title: body.title, body: body.body, state: "open", state_reason: null, user: BOT, author_association: "NONE", created_at: iso(), closed_at: null, closed_by: null, labels: body.labels.map((name) => ({ name })), locked: false, comments: 0, html_url: `https://github.com/uukjtisa/filet/issues/${last}`, said: [], events: [] };
      issues.set(last, i);
      return json(i, 201);
    }
    const c = /^\/issues\/comments\/(\d+)$/.exec(p);
    if (c) {
      for (const i of issues.values()) {
        const at = i.said.findIndex((x) => x.id === Number(c[1]));
        if (at < 0) continue;
        if (m === "DELETE") { i.said.splice(at, 1); i.comments--; return json(null, 204); }
        i.said[at].body = body.body;
        return json(i.said[at]);
      }
      return json({}, 404);
    }
    const [, n, sub] = /^\/issues\/(\d+)(?:\/(\w+))?$/.exec(p) ?? [], i = issues.get(Number(n));
    if (!i) return json({}, 404);
    if (sub === "events") return json(i.events);
    if (sub === "comments" && m === "POST") return json(comment(i, BOT, "NONE", body.body), 201);
    if (sub === "comments") return json(i.said);
    if (m === "PATCH") change(i, body, BOT);
    return json(i);
  }
  function comment(i, user, as, text) { const c = { id: ids++, body: text, user, author_association: as, created_at: iso() }; i.said.push(c); i.comments++; return c; }
  function change(i, b, by) {
    if (b.labels) b = { ...b, labels: b.labels.map((name) => ({ name })) };
    if (b.state && b.state !== i.state) { i.events.push({ event: b.state === "open" ? "reopened" : "closed", actor: by, created_at: iso() }); i.closed_at = b.state === "closed" ? iso() : null; }
    Object.assign(i, b);
  }
  const person = (login) => ({ login, type: "User", avatar_url: `https://avatars.githubusercontent.com/u/${login}` });
  const blob = { putFile: async (n, b) => { const url = `${store}/${n}`; stored.set(url, b); return url; }, remove: async (l) => l.forEach((x) => stored.delete(x)) };
  const env = { REPORT_KEY_SALT: "a salt for tests", REPORT_GITHUB_TOKEN: "a-token-for-tests-1", REPORT_APP_CLIENT: "client", CRON_SECRET: "cron-secret-of-tests", ...extra };
  const s = serviceOf({ env, db, blob, fetchImpl, now, log: (e, f) => logs.push([e, f]) });

  function phone({ ip = `10.0.0.${(ids++ % 200) + 1}`, device = randomBytes(12).toString("base64url") } = {}) {
    const { publicKey, privateKey } = generateKeyPairSync("ec", { namedCurve: "P-256" });
    const key = publicKey.export({ format: "der", type: "spki" }).toString("base64url");
    const p = {
      ip, device, key, name: null,
      sign: (text) => sign("sha256", Buffer.from(text), privateKey).toString("base64url"),
      async raw(op, q = {}, o = {}) {
        const body = JSON.stringify(q), nonce = o.nonce ?? randomBytes(16).toString("base64url"), t = o.time ?? now();
        const res = await s.handle(new Request(`http://x/api/talk/${op}`, { method: "POST", body, headers: { "content-type": "application/json", "x-filet-key": key, "x-filet-time": String(t), "x-filet-nonce": nonce, "x-filet-device": p.device, "x-filet-sig": p.sign(signedText(op, t, nonce, createHash("sha256").update(body).digest("hex"))), ...o.headers } }), p.ip, op);
        return { status: res.status, ...(await res.json()) };
      },
      async ask(op, q, o) { const r = await p.raw(op, q, o); if (!r.ok) throw new Error(`${op}: ${r.error.code} ${r.error.field ?? ""}`); return r; },
      report: (words = `The song stops when I lock the phone, number ${ids}`, more = {}) => p.ask("report", { id: randomBytes(8).toString("hex"), kind: "bug", title: words.slice(0, 60), words, ...more }),
      reply: (n, words, more = {}) => p.ask("reply", { id: randomBytes(8).toString("hex"), n, words, ...more }),
    };
    return p;
  }
  const page = async (name, headers = {}) => { const r = await s.page(new Request(`http://x/api/${name}`, { headers }), name.split("?")[0]); return { status: r.status, text: await r.text() }; };
  return { db, issues, stored, logs, calls, users, env, phone, page, person, comment, change, service: s, later: (ms) => { time += ms; }, now, down: (v) => { down = v; } };
}
