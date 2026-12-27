import { cleanLine, cleanText, defuseInline, fence } from "../sanitize.mjs";
import { seal, sealed } from "./keys.mjs";

/**
 * How a message from the app stands on GitHub, and how it is read back from there.
 *
 * On top the face and the name; then the words, fenced as every stranger's words are, so that nothing in
 * them can link, mention or draw. A fence doesn't wrap, so long lines are broken with an invisible mark at
 * the break, which is taken out again when the app reads them. At the end a hidden line says who it is, with
 * the server's seal: a comment that copies it is an ordinary comment of whoever wrote it.
 */
const SOFT = "\u2060";
const WIDE = 92;

export const wrap = (text) => text.split("\n").map((line) => {
  if (line.length <= WIDE) return line;
  const out = [];
  let rest = line;
  while (rest.length > WIDE) {
    const cut = rest.lastIndexOf(" ", WIDE);
    if (cut < 20) break;
    out.push(rest.slice(0, cut) + SOFT);
    rest = rest.slice(cut + 1);
  }
  return [...out, rest].join("\n");
}).join("\n");
export const unwrap = (text) => text.replaceAll(`${SOFT}\n`, " ");

const ROLE = { reporter: "reported this", same: "has the same problem", review: "wrote a review", developer: "answers", other: "writes" };
const attr = (s) => String(s).replace(/[&<>"]/g, (c) => `&#${c.charCodeAt(0)};`);
const sealText = (n, m) => `${n}|${m.id}|${m.name}|${m.role}|${m.login ?? ""}`;

/** [m]: id, name, role, words, files, left, login and its picture for a linked account, typed for a review's own name. */
const top = (m, host) => {
  const pic = m.login ? m.face : `${host}/api/face?n=${encodeURIComponent(m.name)}`;
  const shown = m.login ? `[**${m.login}**](https://github.com/${m.login})` : `**${m.typed ? `${defuseInline(m.typed)} · ` : ""}${m.name}**`;
  return `<img src="${attr(pic)}" width="22" height="22" align="top" alt=""> ${shown} · ${ROLE[m.role]}${m.role === "reporter" ? " from the Filet app" : ""}`;
};
/** Two dashes would end the comment early for some readers, so the second is written as JSON lets one write it. */
const hiddenLine = (n, m, salt) => `<!-- filet ${JSON.stringify({ id: m.id, name: m.name, role: m.role, ...(m.login ? { login: m.login, face: m.face } : {}), seal: seal(salt, sealText(n, m)) }).replace(/--/g, "-\\u002d")} -->`;

/** The same comment under another name: the first line and the hidden one, and not a word between them. */
export const reface = (n, body, m, { salt, host }) => `${top(m, host)}\n\n${body.slice(body.indexOf("\n\n") + 2).replace(/<!-- filet \{.*?\} -->\s*$/, () => hiddenLine(n, m, salt))}`;

export function write(n, m, { salt, host }) {
  const parts = [top(m, host)];
  if (m.stars) parts.push("★".repeat(m.stars) + "☆".repeat(5 - m.stars));
  if (m.words) parts.push(fence(wrap(m.words)));
  if (m.steps) parts.push("**Steps**", fence(wrap(m.steps)));
  for (const f of m.files ?? []) parts.push(f.picture ? `![${defuseInline(f.name)}](${f.url})` : `📎 [${defuseInline(f.name)}](${f.url}?download=1) · ${f.size < 100_000 ? `${Math.max(1, Math.round(f.size / 1000))} KB` : `${(f.size / 1e6).toFixed(1)} MB`}`);
  if (m.left?.length) parts.push(`_Not kept: ${m.left.map(defuseInline).join(", ")}_`);
  if (m.device) parts.push(`<details>\n<summary>Phone</summary>\n\n${fence(m.device)}\n\n</details>`);
  if (m.log) parts.push(`<details>\n<summary>Log</summary>\n\n${fence(m.log)}\n\n</details>`);
  parts.push(hiddenLine(n, m, salt));
  return parts.join("\n\n");
}

const FENCE = /^(`{3,})text\n([\s\S]*?)\n\1$/m;

/** A comment as the app shows it. [by] is who GitHub says wrote it; only the bot's own can carry a seal. */
export function read(n, body, by, salt, bot) {
  const h = by.bot && by.login === bot ? /<!-- filet (\{.*?\}) -->\s*$/.exec(body) : null;
  if (h) {
    try {
      const m = JSON.parse(h[1]);
      if (sealed(salt, sealText(n, m), m.seal)) {
        // Only what the bot wrote round the words: a picture's line typed into them is words.
        const around = body.replace(/^(`{3,})text\n[\s\S]*?\n\1$/gm, "");
        const files = [...around.matchAll(/^(!?|📎 )\[([^\]]*)\]\((https:\/\/[^\s)?]+)(?:\?download=1)?\)/gm)].map((f) => ({ name: f[2], url: f[3], picture: f[1] === "!" }));
        return { id: m.id, name: m.name, role: m.role, login: m.login ?? null, face: m.face ?? null, words: unwrap(FENCE.exec(body)?.[2] ?? ""), files };
      }
    } catch { /* an ordinary comment of the bot's */ }
  }
  return { name: by.login, login: by.login, face: by.face, role: badge(by), words: plain(body), files: [] };
}

const badge = (by) => (by.bot ? "bot" : { OWNER: "developer", MEMBER: "helper", COLLABORATOR: "helper", CONTRIBUTOR: "contributor" }[by.as] ?? "");

/** Somebody's Markdown as words: what the app shows is text and never a page. */
export const plain = (md) => cleanText(md).replace(/<!--[\s\S]*?-->/g, "").replace(/!\[([^\]]*)\]\([^)]*\)/g, "[$1]").replace(/\[([^\]]+)\]\((https?:[^)\s]+)[^)]*\)/g, "$1 ($2)").replace(/<[^>\n]{1,300}>/g, "").replace(/\n{3,}/g, "\n\n").trim().slice(0, 12_000);

export const titleOf = (s) => defuseInline(cleanLine(s));
