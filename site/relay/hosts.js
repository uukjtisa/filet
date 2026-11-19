/**
 * The Portal hosts the relay will fetch from, and the one rule for whether a URL is on them.
 *
 * The same list as PortalHost.kt and the page's DOMAINS; tools/check-portal-hosts.mjs fails the
 * build when the three disagree. Kept apart from worker.js so the checker can load the rule
 * without loading the Worker.
 */
export const HOSTS = ["litter.catbox.moe", "0x0.st", "uguu.se", "tmpfiles.org", "x0.at"];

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
  return HOSTS.some((d) => host === d || host.endsWith("." + d));
}
