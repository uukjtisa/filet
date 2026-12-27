import { Refusal } from "../validate.mjs";

/**
 * A GitHub account for name and picture. The person types a short code on GitHub; the token that comes of
 * it is used once, to ask who they are, and is in no store, no answer and no log.
 */
export function linkOf({ env, db, fetchImpl = fetch, now = () => Date.now() }) {
  const id = env.REPORT_APP_CLIENT;
  const post = async (path, body) => (await fetchImpl(`https://github.com/login/${path}`, { method: "POST", headers: { accept: "application/json", "content-type": "application/json" }, body: JSON.stringify(body) })).json();
  return {
    async link(c) {
      if (!id) throw new Refusal(503, "not_configured", "This isn’t set up yet.");
      const j = await post("device/code", { client_id: id });
      if (!j.device_code) throw new Refusal(503, "upstream_busy", "GitHub is busy. Try again shortly.", { retryAfter: 60 });
      await db.one("SET", `lk:${c.who}`, JSON.stringify({ code: j.device_code, every: j.interval ?? 5, at: 0 }), "EX", Math.min(900, j.expires_in ?? 900));
      return { code: j.user_code, page: "https://github.com/login/device", every: j.interval ?? 5, seconds: j.expires_in ?? 900 };
    },
    async linked(c) {
      const k = JSON.parse((await db.one("GET", `lk:${c.who}`)) || "null");
      if (!k) return { state: "none" };
      if (now() - k.at < k.every * 1000) return { state: "waiting" };
      await db.one("SET", `lk:${c.who}`, JSON.stringify({ ...k, at: now() }), "EX", 900);
      const j = await post("oauth/access_token", { client_id: id, device_code: k.code, grant_type: "urn:ietf:params:oauth:grant-type:device_code" });
      if (j.error === "authorization_pending") return { state: "waiting" };
      if (j.error === "slow_down") { await db.one("SET", `lk:${c.who}`, JSON.stringify({ ...k, every: k.every + 5, at: now() }), "EX", 900); return { state: "waiting" }; }
      await db.one("DEL", `lk:${c.who}`);
      if (!j.access_token) return { state: j.error === "access_denied" ? "refused" : "over" };
      const u = await (await fetchImpl("https://api.github.com/user", { headers: { authorization: `Bearer ${j.access_token}`, accept: "application/vnd.github+json", "user-agent": "filet-report-api" } })).json();
      if (!/^[A-Za-z0-9-]{1,39}$/.test(u?.login ?? "") || !/^https:\/\/avatars\.githubusercontent\.com\//.test(u.avatar_url ?? "")) return { state: "over" };
      await db.one("HSET", `ph:${c.who}`, "login", u.login, "face", u.avatar_url);
      return { state: "linked", login: u.login, face: u.avatar_url };
    },
    async unlink(c) { await db.one("HDEL", `ph:${c.who}`, "login", "face"); return { state: "none" }; },
  };
}
