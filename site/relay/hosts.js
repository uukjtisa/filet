/**
 * The Portal hosts the relay will fetch from, and the one rule for whether a URL is on them.
 *
 * The same list as PortalHost.kt and the page's DOMAINS; tools/check-portal-hosts.mjs fails the
 * build when the three disagree. Kept apart from worker.js so the checker can load the rule
 * without loading the Worker.
 */
export const HOSTS = ["litter.catbox.moe", "0x0.st", "uguu.se", "tmpfiles.org", "x0.at", "pomf2.lain.la", "pomf.lain.la", "tmpfile.link", "tfdl.net", "curl.by", "filebin.net", "temp.sh", "files.catbox.moe", "easysend.co"];

/**
 * Where a host keeps its files when that is off its own domains, by the host: a redirect from the
 * host may go there, and nothing else may. EasySend answers a file's address with a redirect to
 * its Cloudflare R2 bucket. A link can never name these itself ([allowed] does not take them),
 * so they are not a way in for an address a page or a person chooses.
 */
export const STORES = { "easysend.co": ["r2.cloudflarestorage.com"] };

/**
 * How each host gives a file back where it is not a plain GET (PortalHost.Read in the app):
 * temp.sh only to a POST (a GET gets its page), and filebin.net after a notice page and the cookie
 * it sets with it, the flow its API describes.
 */
export const READ_BY_POST = ["temp.sh"];
export const READ_AFTER_NOTICE = ["filebin.net"];

/** Whether [host] is [d] or a subdomain of it. */
function on(host, d) {
  return host === d || host.endsWith("." + d);
}

/** The Portal domain [url] is on, or null. */
export function hostOf(url) {
  let u;
  try { u = new URL(url); } catch (e) { return null; }
  const host = u.hostname.toLowerCase();
  return HOSTS.find((d) => on(host, d)) || null;
}

/**
 * Whether [next], a redirect a host at [from] sent, may be followed: to a Portal host, or to the
 * store of the host [from] is on ([STORES]). https only, no user part, no port, as [allowed].
 */
export function mayMove(from, next) {
  if (allowed(next)) return true;
  const was = hostOf(from);
  if (!was || !STORES[was]) return false;
  let u;
  try { u = new URL(next); } catch (e) { return false; }
  if (u.protocol !== "https:" || u.username || u.password || u.port) return false;
  const host = u.hostname.toLowerCase();
  return STORES[was].some((d) => on(host, d));
}

/** How the relay asks [url]'s host for a file: "POST" for the hosts in [READ_BY_POST], else "GET". */
export function methodFor(url) {
  return READ_BY_POST.includes(hostOf(url)) ? "POST" : "GET";
}

/** Whether [url]'s host shows a notice page before its files ([READ_AFTER_NOTICE]). */
export function noticeFirst(url) {
  return READ_AFTER_NOTICE.includes(hostOf(url));
}

/** How every sealed Portal piece begins: "FPT1", PortalCrypto.MAGIC in the app. */
export const MAGIC = [0x46, 0x50, 0x54, 0x31];

/**
 * Whether [head], a file's first bytes, is how a sealed Portal piece begins. Anything else on the
 * hosts (other people's files) is refused, so the relay carries Filet's sealed pieces and nothing
 * more.
 */
export function sealed(head) {
  return !!head && head.length >= MAGIC.length && MAGIC.every((b, i) => head[i] === b);
}

/**
 * Whether [url] is an https link on a Portal host: no user part, no port, the host itself or a
 * subdomain of it. Anything else is refused, so the relay cannot be used to fetch the rest of the
 * internet.
 */
export function allowed(url) {
  if (typeof url !== "string" || !url.startsWith("https://")) return false;
  let u;
  try { u = new URL(url); } catch (e) { return false; }
  if (u.protocol !== "https:" || u.username || u.password || u.port) return false;
  const host = u.hostname.toLowerCase();
  return HOSTS.some((d) => on(host, d));
}
