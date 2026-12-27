import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import { createServer } from "node:http";
import { extname, join, normalize } from "node:path";
import { world } from "../test/talk-world.mjs";

/**
 * The conversations on a laptop, with a made-up GitHub, storage and a few people: nothing leaves it.
 *
 *   node dev/talk-server.mjs
 *
 * `PORT` (3010), `REPORT_DEV_KEY` and `REPORT_DEV_BOX` for the developer's public keys, `STATIC` for a folder to
 * serve beside it, `EMPTY=1` for nobody in it. `POST /-/say?n=1&as=uukjtisa&text=…` writes on the made-up GitHub, and
 * `POST /-/state?n=1&open=0` closes there, as the page of the real one would.
 */
const port = Number(process.env.PORT || 3010), at = `http://127.0.0.1:${port}`;
const w = world({ REPORT_HOST: at, REPORT_DEV_KEY: process.env.REPORT_DEV_KEY, REPORT_DEV_BOX: process.env.REPORT_DEV_BOX }, { clock: () => Date.now(), store: at + "/blob" });
const HOUR = 3_600_000;

if (process.env.EMPTY !== "1") {
  w.later(-40 * HOUR);
  const file = (name, text) => ({ name, data: Buffer.from(text).toString("base64") });
  const a = w.phone(), b = w.phone(), c = w.phone(), troll = w.phone();
  const n = (await a.report("It plays for about ten seconds after locking, then goes quiet. The notification still says playing.", { title: "The song stops when I lock the phone", tags: ["player"], steps: "1. Play any song\n2. Lock the phone\n3. Wait ten seconds", phone: "Phone: Pixel 8\nAndroid: 16", files: [file("crash.txt", "one line\n".repeat(900))] })).n;
  w.later(2 * HOUR); w.comment(w.issues.get(n), w.person("uukjtisa"), "OWNER", "Thanks for this! Does it also happen when the phone is charging?");
  w.later(HOUR); await b.reply(n, "It stopped for me after the last update."); await c.ask("same", { n });
  w.later(HOUR); w.comment(w.issues.get(n), w.person("mira-k"), "CONTRIBUTOR", "Same here on a Galaxy S23, only on battery.");
  const m = (await b.report("A colour for each folder would help me find things faster.", { kind: "request", title: "Let me pick the colour of a folder", tags: ["look"], files: [file("idea.md", "# Idea\n")] })).n;
  w.later(5 * HOUR); w.change(w.issues.get(m), { state: "closed" }, w.person("uukjtisa"));
  const review = (p, q) => p.ask("review", { stars: 5, show: "given", like: "", wish: "", ver: "0.10.0", model: "Pixel 8", ...q });
  const said = ["The dual panes and Disk map. I moved everything over from my old file manager.", "Fast, and no ads. Finally.", "Sharing to my PC just works.", "I found files I had lost for years.", "It opens every book I have.", "The terminal is a dream.", "Calm to look at, and it never nags.", "Search finds things at once.", "My network drive finally behaves.", "The locker is what I was missing.", "Best music player that is also a file manager."];
  for (const [i, like] of said.entries()) { await review(w.phone(), { like, stars: i % 4 === 1 ? 4 : 5, wish: i % 3 ? "" : "A widget for my home screen.", ...(i % 3 === 0 ? { show: "typed", typed: ["Mia", "Jonas", "Aiko", "Sam"][(i / 3) % 4] } : {}) }); w.later(HOUR / 2); }
  await review(w.phone(), { stars: 2, show: "no", like: "", wish: "" });
  await review(w.phone(), { stars: 3, like: "Good, but the first start took a while.", ver: "0.9.0" });
  w.later(-(w.now() - Date.now()) - 3 * HOUR);
  for (let i = 0; i < 12; i++) { await troll.report(`Best casino bonus of the year, click the link below and win big money today ${i}`); w.later(60_000); }
  w.later(-(w.now() - Date.now()));
}

const TYPE = { ".html": "text/html; charset=utf-8", ".js": "text/javascript", ".css": "text/css", ".svg": "image/svg+xml" };
const csp = process.env.STATIC ? JSON.parse(readFileSync(join(process.env.STATIC, "../vercel.json"), "utf8")).headers[0].headers : [];
createServer(async (req, res) => {
  const u = new URL(req.url, at), parts = [];
  for await (const p of req) parts.push(p);
  const send = async (r) => { res.writeHead(r.status, Object.fromEntries(r.headers)); res.end(Buffer.from(await r.arrayBuffer())); };
  const page = /^\/api\/(face|card|reviews|tidy)$/.exec(u.pathname), op = /^\/api\/talk\/(\w+)$/.exec(u.pathname);
  if (op) { console.log(op[1]); return send(await w.service.handle(new Request(u, { method: req.method, headers: req.headers, ...(req.method === "GET" ? {} : { body: Buffer.concat(parts) }) }), req.socket.remoteAddress, op[1])); }
  if (page) return send(await w.service.page(new Request(u, { headers: req.headers }), page[1]));
  if (u.pathname.startsWith("/blob/")) { const b = w.stored.get(at + u.pathname); res.writeHead(b ? 200 : 404, { "content-type": "application/octet-stream", etag: b ? createHash("md5").update(b).digest("hex") : "" }); return res.end(b); }
  const i = w.issues.get(Number(u.searchParams.get("n")));
  if (u.pathname === "/-/say" && i) { w.comment(i, w.person(u.searchParams.get("as")), u.searchParams.get("as") === "uukjtisa" ? "OWNER" : "NONE", u.searchParams.get("text")); return res.end("said"); }
  if (u.pathname === "/-/state" && i) { w.change(i, { state: u.searchParams.get("open") === "1" ? "open" : "closed" }, w.person("uukjtisa")); return res.end("done"); }
  if (u.pathname === "/-/issue" && i) return res.end(JSON.stringify(i, null, 1));
  if (process.env.STATIC) {
    const f = normalize(join(process.env.STATIC, u.pathname === "/" ? "index.html" : u.pathname));
    try { if (!f.startsWith(normalize(process.env.STATIC))) throw 0; const b = readFileSync(f); for (const { key, value } of csp) res.setHeader(key, value); res.writeHead(200, { "content-type": TYPE[extname(f)] ?? "application/octet-stream" }); return res.end(b); } catch { /* 404 */ }
  }
  res.writeHead(404).end();
}).listen(port, "127.0.0.1", () => console.log(`made-up GitHub, ${w.issues.size} issues, on ${at}`));
