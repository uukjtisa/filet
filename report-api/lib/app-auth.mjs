import { createPrivateKey, sign } from "node:crypto";

/**
 * Signs in as a GitHub App, so that reports are filed by the app's own bot and not by a person.
 *
 * The app's key never leaves this function's memory: it signs a pass good for nine minutes, and the
 * pass is exchanged for a token of the app's installation. That token is asked for with less than the
 * app may have (one repository, issues only) and dies within the hour, so a leaked one is worth
 * little and not for long. It is kept until five minutes before that, in this instance's memory alone.
 *
 * A failure is thrown with a status code and nothing else. GitHub's answer is never passed on.
 */
export function appAuth({ appId, key, repo, api, fetchImpl = fetch, now = () => Date.now() }) {
  let held = null;
  const [, name] = repo.split("/");

  function pass() {
    const t = Math.floor(now() / 1000);
    const part = (o) => Buffer.from(JSON.stringify(o)).toString("base64url");
    // A minute back, because a clock ahead of GitHub's makes a pass that isn't valid yet.
    const text = `${part({ alg: "RS256", typ: "JWT" })}.${part({ iat: t - 60, exp: t + 540, iss: String(appId).trim() })}`;
    // An environment variable pasted on one line carries its line breaks as the two letters \n.
    const pem = createPrivateKey(key.includes("\\n") ? key.replace(/\\n/g, "\n") : key);
    return `${text}.${sign("RSA-SHA256", Buffer.from(text), pem).toString("base64url")}`;
  }

  async function ask(method, path, bearer, body) {
    const res = await fetchImpl(api + path, {
      method,
      headers: {
        authorization: `Bearer ${bearer}`,
        accept: "application/vnd.github+json",
        "x-github-api-version": "2022-11-28",
        "user-agent": "filet-report-api",
        ...(body ? { "content-type": "application/json" } : {}),
      },
      ...(body ? { body: JSON.stringify(body) } : {}),
    });
    if (!res.ok) {
      await res.arrayBuffer().catch(() => {});
      throw new AppAuthError(res.status);
    }
    return res.json();
  }

  return {
    async token() {
      if (held && held.until > now()) return held.token;
      let jwt;
      try { jwt = pass(); } catch { throw new AppAuthError(0); }
      // Looked up rather than configured: one number less to copy wrong.
      const where = await ask("GET", `/repos/${repo}/installation`, jwt);
      const made = await ask("POST", `/app/installations/${where.id}/access_tokens`, jwt, { repositories: [name], permissions: { issues: "write" } });
      held = { token: made.token, until: Date.parse(made.expires_at) - 5 * 60_000 };
      return held.token;
    },
    /** GitHub turned the token away: the next report asks for another. */
    forget() { held = null; },
  };
}

/** [status] is GitHub's, or 0 when the key itself can't be read. */
export class AppAuthError extends Error {
  constructor(status) {
    super("app sign-in failed");
    this.status = status;
  }
}
