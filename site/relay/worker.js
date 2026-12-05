/**
 * Filet Portal relay: fetches a sealed Portal piece from its host and hands it to the page with
 * the header that lets a page read it.
 *
 * Why it exists: a browser reaches every Portal host, but it gives the page the bytes only when
 * the host answers a cross-site read, and of the hosts only Litterbox does. A scattered send keeps
 * pieces on the others, so without this the page in a browser could open a scattered link's list
 * and not its files. Filet on a phone reads every host directly and never uses this.
 *
 * What it can see: the piece's address and its sealed bytes. The key is in the link's # part,
 * which a browser never sends anywhere, so nothing passing through here can be opened, and a
 * changed byte fails the page's check on that piece rather than reaching the file.
 *
 * What it refuses: anything but GET, any address not on a Portal host (see hosts.js), a redirect
 * off them other than to the host's own storage (STORES), and any file that is not a sealed Portal
 * piece, so it is not a way to fetch the rest of the internet, nor anything else people keep on
 * those hosts. It keeps nothing and logs nothing beyond what the platform itself records for every
 * request.
 *
 * How it asks a host is the host's own way (hosts.js): temp.sh gives a file only to a POST, and
 * filebin.net shows a notice page with a cookie before its files. The page still asks the relay
 * with a GET; only the relay's own request to the host changes.
 *
 *   GET /?u=<address of a piece>
 */
import { allowed, sealed, mayMove, methodFor, noticeFirst } from "./hosts.js";

/** A Portal piece is at most 1 GiB sealed (the largest any host takes); a little over for slack. */
const MAX_BYTES = 1100 * 1024 * 1024;
const MAX_HOPS = 3;

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Expose-Headers": "Content-Length, Content-Range",
  "Cache-Control": "no-store",
  "Referrer-Policy": "no-referrer",
  "X-Content-Type-Options": "nosniff",
  "Content-Security-Policy": "default-src 'none'; sandbox",
};

function refuse(status, why) {
  return new Response(why + "\n", { status, headers: { ...CORS, "Content-Type": "text/plain; charset=utf-8" } });
}

export default {
  async fetch(request) {
    if (request.method === "OPTIONS") {
      return new Response(null, {
        status: 204,
        headers: { ...CORS, "Access-Control-Allow-Methods": "GET", "Access-Control-Allow-Headers": "Range", "Access-Control-Max-Age": "86400" },
      });
    }
    if (request.method !== "GET") return refuse(405, "GET only");

    let target = new URL(request.url).searchParams.get("u") || "";
    if (!allowed(target)) return refuse(403, "not a Filet Portal host");

    const headers = { "User-Agent": "Filet-Portal-relay" };
    const range = request.headers.get("Range");
    if (range) headers.Range = range;

    let up;
    for (let hop = 0; ; hop++) {
      up = await ask(target, headers);
      if (up.status < 300 || up.status >= 400) break;
      const next = up.headers.get("Location");
      if (!next || hop >= MAX_HOPS) return refuse(502, "the host sent it elsewhere too often");
      const moved = new URL(next, target).toString();
      // A host may move a file within itself or to its own storage; never anywhere else.
      if (!mayMove(target, moved)) return refuse(502, "the host sent it off the Portal hosts");
      target = moved;
    }

    if (up.status === 404 || up.status === 410) return refuse(404, "the host no longer has it");
    if (!up.ok) return refuse(502, "the host answered " + up.status);
    const length = Number(up.headers.get("Content-Length"));
    if (length > MAX_BYTES) return refuse(502, "larger than any Portal piece");

    // Only a sealed Portal piece passes. Its first bytes are asked for apart, so the piece itself
    // streams straight through: reading it here to look would cost the Worker CPU on every byte.
    if (!(await startsSealed(target))) {
      up.body?.cancel();
      return refuse(403, "not a Filet Portal piece");
    }

    const out = {
      ...CORS,
      // Always plain bytes and always a download, so nothing a host serves runs from this address.
      "Content-Type": "application/octet-stream",
      "Content-Disposition": "attachment",
    };
    for (const h of ["Content-Length", "Content-Range"]) {
      const v = up.headers.get(h);
      if (v) out[h] = v;
    }
    return new Response(up.body, { status: up.status, headers: out });
  },
};

/**
 * One request for the file at [url], made the way its host gives files back: a POST where a GET
 * gets a page ([methodFor]), and once more with the cookie when the answer is a host's notice page
 * ([noticeFirst]). Redirects are left to the caller, which checks each.
 */
async function ask(url, headers) {
  const init = { method: methodFor(url), headers: { ...headers }, redirect: "manual" };
  let r = await fetch(url, init);
  if (noticeFirst(url) && r.status === 200 && /^text\/html/i.test(r.headers.get("Content-Type") || "")) {
    const cookie = cookiesOf(r.headers);
    if (cookie) {
      r.body?.cancel();
      r = await fetch(url, { ...init, headers: { ...init.headers, Cookie: cookie } });
    }
  }
  return r;
}

/** The cookies an answer sets, as a Cookie header sends them back. */
function cookiesOf(h) {
  const all = typeof h.getSetCookie === "function" ? h.getSetCookie() : [h.get("Set-Cookie")].filter(Boolean);
  return all.map((c) => c.split(";")[0].trim()).filter((c) => c.includes("=")).join("; ");
}

/**
 * Whether the file at [url] begins as a sealed Portal piece does. Asks for its first bytes only; a
 * host that sends the whole file anyway (temp.sh's POST ignores a range) is read for its first
 * chunk and cut there. [url] is where the redirects ended, so it is asked directly.
 */
async function startsSealed(url) {
  let r;
  try {
    r = await ask(url, { "User-Agent": "Filet-Portal-relay", Range: "bytes=0-15" });
  } catch (e) {
    return false;
  }
  if (!r.ok || !r.body) return false;
  const reader = r.body.getReader();
  let head = new Uint8Array(0);
  try {
    while (head.length < 16) {
      const { done, value } = await reader.read();
      if (done) break;
      const joined = new Uint8Array(head.length + value.length);
      joined.set(head);
      joined.set(value, head.length);
      head = joined;
    }
  } finally {
    reader.cancel().catch(() => {});
  }
  return sealed(head);
}
