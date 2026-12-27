/**
 * Makes the GitHub App that files the reports, with GitHub's own form filled in.
 *
 *   node dev/make-app.mjs
 *
 * It serves one page on this computer and prints its address. The page sends the app's settings to
 * GitHub, where its owner presses Create; GitHub answers with the App ID and the key, and the page
 * hands them over to be pasted into Vercel. The key is held in memory until this program ends. It is
 * never written to a file, printed or logged, and the address holds a word nobody else can guess.
 */
import { createServer } from "node:http";
import { randomBytes } from "node:crypto";
import { fileURLToPath } from "node:url";
import { appAuth } from "../lib/app-auth.mjs";
import { REPO } from "../lib/config.mjs";

const GITHUB = "https://api.github.com";

/** What the app may do: issues of the places it is installed on, and nothing more. */
export function manifest(back, repo = REPO) {
  return {
    name: "filet-reports",
    url: `https://github.com/${repo}`,
    description: "Files the reports people send from inside Filet.",
    hook_attributes: { url: `https://github.com/${repo}`, active: false },
    redirect_url: back,
    public: false,
    default_permissions: { issues: "write" },
    default_events: [],
  };
}

const esc = (s) => String(s).replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
const vercel = (page) => `https://vercel.com/d?to=${encodeURIComponent(`/[team]/[project]/${page}`)}`;

const LOOK = `body{font:16px/1.55 system-ui,sans-serif;background:#141614;color:#e6e8e3;max-width:640px;margin:48px auto;padding:0 20px}
h1{font-size:24px;margin:0 0 6px}p{color:#aab0a8}ol{padding-left:22px}li{margin:0 0 20px}b{color:#fff}code{background:#232723;padding:2px 6px;border-radius:5px}
button,a.b{display:inline-block;font:inherit;font-weight:600;background:#86b0c4;color:#10181c;border:0;border-radius:9px;padding:9px 16px;margin:6px 8px 0 0;text-decoration:none;cursor:pointer}
button:hover,a.b:hover{background:#9cc3d6}button:focus-visible,a.b:focus-visible{outline:3px solid #fff;outline-offset:2px}#said{min-height:1.6em;color:#fff}`;
const page = (body) => `<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>Reports bot</title><style>${LOOK}</style>${body}</html>`;

/** [port] 0 picks a free one. Returns the server and the address to open. */
export async function serve({ port = 0, fetchImpl = fetch, api = GITHUB, repo = REPO } = {}) {
  const word = randomBytes(24).toString("hex");
  const state = randomBytes(24).toString("hex");
  let made = null;
  let at = "";

  const start = () => page(`<h1>A bot for the reports</h1>
<p>GitHub opens with everything filled in. Press <b>Create GitHub App</b> there, and you come back here.</p>
<form method="post" action="https://github.com/settings/apps/new?state=${state}">
<input type="hidden" name="manifest" value="${esc(JSON.stringify(manifest(`${at}made`, repo)))}"><button>Open GitHub</button></form>
<p>If the name is taken, type another one there. It is the name the reports are signed with.</p>`);

  const steps = () => page(`<h1>${esc(made.slug)}[bot] is made</h1><p>Three steps are left. Keep this page open until the last one.</p><ol>
<li><b>Install it.</b> Choose <b>Only select repositories</b> and pick <code>${esc(repo)}</code>.<br><a class="b" target="_blank" rel="noreferrer" href="https://github.com/apps/${encodeURIComponent(made.slug)}/installations/new">Install on GitHub</a><button id="check">Check it</button><div id="said" role="status"></div></li>
<li><b>Paste two values into Vercel</b>, for Production, the key marked Sensitive.<br>
<button data-copy="REPORT_APP_ID">Copy REPORT_APP_ID</button><button data-copy="REPORT_APP_KEY">Copy REPORT_APP_KEY</button><a class="b" target="_blank" rel="noreferrer" href="${vercel("settings/environment-variables")}">Open Vercel</a></li>
<li><b>Redeploy</b>, then send a report from the app. It carries the bot's name.<br><a class="b" target="_blank" rel="noreferrer" href="${vercel("deployments")}">Open the deployments</a></li></ol>
<script>const v=${JSON.stringify({ REPORT_APP_ID: String(made.id), REPORT_APP_KEY: made.pem }).replace(/</g, "\\u003c")};
for(const b of document.querySelectorAll("[data-copy]"))b.onclick=async()=>{const t=b.textContent;await navigator.clipboard.writeText(v[b.dataset.copy]);b.textContent="Copied";setTimeout(()=>b.textContent=t,1500)};
check.onclick=async()=>{said.textContent="Asking GitHub…";said.textContent=await(await fetch("check",{method:"POST"})).text()}</script>`);

  const server = createServer(async (req, res) => {
    const send = (code, body, type = "text/html") => {
      res.writeHead(code, { "content-type": `${type}; charset=utf-8`, "cache-control": "no-store", "referrer-policy": "no-referrer", "x-frame-options": "DENY" });
      res.end(body);
    };
    const url = new URL(req.url, at);
    // The host is checked too: another site could point a name of its own at this computer.
    if (req.headers.host !== new URL(at).host || !url.pathname.startsWith(`/${word}/`)) return send(404, "Not here", "text/plain");
    const what = url.pathname.slice(word.length + 2);
    if (req.method === "GET" && what === "") return send(200, made ? steps() : start());
    if (req.method === "GET" && what === "made") {
      const code = url.searchParams.get("code");
      if (url.searchParams.get("state") !== state || !code) return send(400, "That didn't come from this page", "text/plain");
      const answer = await fetchImpl(`${api}/app-manifests/${encodeURIComponent(code)}/conversions`, {
        method: "POST", headers: { accept: "application/vnd.github+json", "user-agent": "filet-report-api" },
      }).catch(() => null);
      if (!answer?.ok) return send(502, `GitHub answered ${answer?.status ?? "nothing"}. Start this program again.`, "text/plain");
      const { id, slug, pem } = await answer.json();
      made = { id, slug, pem };
      // Away from the address with the code in it.
      res.writeHead(303, { location: `/${word}/`, "cache-control": "no-store" });
      return res.end();
    }
    if (req.method === "POST" && what === "check" && made) {
      try {
        await appAuth({ appId: made.id, key: made.pem, repo, api, fetchImpl }).token();
        return send(200, "It works: the bot can file reports.", "text/plain");
      } catch (e) {
        return send(200, e.status === 404 ? "Not installed on the repository yet." : `GitHub said no (${e.status || "no answer"}). Try again in a moment.`, "text/plain");
      }
    }
    return send(404, "Not here", "text/plain");
  });
  await new Promise((ok) => server.listen(port, "127.0.0.1", ok));
  at = `http://127.0.0.1:${server.address().port}/${word}/`;
  return { server, at };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const { at } = await serve();
  console.log(`Open this in a browser that is signed in to GitHub:\n${at}\nCtrl+C ends it, and forgets the key.`);
}
