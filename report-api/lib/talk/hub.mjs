import { appAuth } from "../app-auth.mjs";

/**
 * GitHub, as the bot: the public conversations live there and nowhere else. What was read is kept for a few
 * seconds and then asked for again with its ETag, which GitHub answers with "unchanged" and doesn't count.
 */
const FRESH_S = 8;

export function hubOf({ env, db, repo, fetchImpl = fetch, now = () => Date.now(), log = () => {} }) {
  const api = env.VERCEL_ENV !== "production" && env.REPORT_GITHUB_API ? env.REPORT_GITHUB_API.replace(/\/+$/, "") : "https://api.github.com";
  const app = env.REPORT_APP_ID && env.REPORT_APP_KEY ? appAuth({ appId: env.REPORT_APP_ID, key: env.REPORT_APP_KEY, repo, api, fetchImpl, now }) : null;
  const token = async () => {
    if (app) try { return await app.token(); } catch (e) { log("app_sign_in_failed", { status: e?.status ?? null }); }
    return env.REPORT_GITHUB_TOKEN;
  };

  async function ask(method, path, body, etag) {
    const res = await fetchImpl(`${api}/repos/${repo}${path}`, {
      method,
      headers: {
        authorization: `Bearer ${await token()}`, accept: "application/vnd.github+json", "x-github-api-version": "2022-11-28", "user-agent": "filet-report-api",
        ...(body ? { "content-type": "application/json" } : {}), ...(etag ? { "if-none-match": etag } : {}),
      },
      ...(body ? { body: JSON.stringify(body) } : {}),
    });
    if (res.status === 304) return { status: 304 };
    const json = await res.json().catch(() => null);
    if (res.status === 401) app?.forget();
    if (!res.ok) throw new HubError(res.status);
    return { status: res.status, json, etag: res.headers.get("etag"), link: res.headers.get("link") };
  }

  /** [path] as [take] makes it smaller, from the store while it is unchanged. */
  async function kept(path, take, freshS = FRESH_S) {
    const key = `gh:${path}`;
    const old = JSON.parse((await db.one("GET", key)) || "null");
    if (old && now() - old.at < freshS * 1000) return old.v;
    const r = await ask("GET", path, null, old?.etag);
    const v = r.status === 304 ? old.v : take(r.json, r);
    await db.one("SET", key, JSON.stringify({ at: now(), etag: r.status === 304 ? old.etag : r.etag, v }), "EX", 7 * 86_400);
    return v;
  }
  const forget = (n) => db.one("DEL", `gh:/issues/${n}`, `gh:/issues/${n}/events?per_page=100`, ...[1, 2, 3, 4, 5].map((p) => `gh:${commentsPath(n, p)}`));
  const commentsPath = (n, p) => `/issues/${n}/comments?per_page=100&page=${p}`;
  const person = (u, a) => ({ login: u?.login ?? "ghost", bot: u?.type === "Bot", face: u?.avatar_url ?? null, as: a ?? "NONE" });

  return {
    async issue(n) {
      return kept(`/issues/${n}`, (i) => ({ n: i.number, title: i.title, body: i.body ?? "", state: i.state, why: i.state_reason, by: person(i.user, i.author_association), at: i.created_at,
        closed: i.closed_at, closer: i.closed_by?.login ?? null, labels: i.labels.map((l) => l.name), locked: i.locked, comments: i.comments, pull: !!i.pull_request, url: i.html_url }));
    },
    async comments(n, count) {
      const pages = Math.min(5, Math.max(1, Math.ceil(count / 100)));
      const all = [];
      for (let p = 1; p <= pages; p++) all.push(...(await kept(commentsPath(n, p), (l) => l.map((c) => ({ id: c.id, body: c.body ?? "", by: person(c.user, c.author_association), at: c.created_at })))));
      return all;
    },
    /** Who closed it and who opened it again, in order. */
    events: (n) => kept(`/issues/${n}/events?per_page=100`, (l) => l.filter((e) => e.event === "closed" || e.event === "reopened").map((e) => ({ what: e.event, by: e.actor?.login ?? "ghost", bot: e.actor?.type === "Bot", at: e.created_at }))),
    /** The repository's own labels, for an hour. */
    labels: () => kept("/labels?per_page=100", (l) => l.map((x) => ({ name: x.name, color: x.color, about: x.description ?? "" })), 3600),
    openReports: (label) => kept(`/issues?state=open&labels=${encodeURIComponent(label)}&per_page=100&sort=updated`, (l) => l.filter((i) => !i.pull_request).map((i) => ({ n: i.number, title: i.title, labels: i.labels.map((x) => x.name) })), 300),
    async create({ title, body, labels }) {
      const j = (await ask("POST", "/issues", { title, body, labels })).json;
      return { n: j.number, url: j.html_url };
    },
    async say(n, body) { const j = (await ask("POST", `/issues/${n}/comments`, { body })).json; await forget(n); return j.id; },
    async rewrite(n, id, body) { await ask("PATCH", id === 0 ? `/issues/${n}` : `/issues/comments/${id}`, { body }); await forget(n); },
    async unsay(n, id) { try { await ask("DELETE", `/issues/comments/${id}`); } catch (e) { if (e.status !== 404 && e.status !== 204) throw e; } await forget(n); },
    async change(n, patch) { await ask("PATCH", `/issues/${n}`, patch); await forget(n); },
    forget,
  };
}

export class HubError extends Error {
  constructor(status) { super("github said no"); this.status = status; }
}
