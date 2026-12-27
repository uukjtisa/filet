/**
 * What happens to a message: it goes up, it waits for a look, or it costs too much to go on trying.
 *
 * Six signs are looked at: the phone's key, a proof from its chip, whether the phone was seen before, the
 * network, the words, and the pace. ONE bad sign never holds anything, whichever it is: a neighbour on the
 * same Wi-Fi, an old phone without the proof and a person who writes a lot have one each. Two that have
 * nothing to do with each other do. Nothing is refused for good, and nobody is told which sign it was.
 *
 * The numbers aren't here. This file is public and a limit that can be read can be stayed under, so they
 * come from the settings of the deployment, and each is moved a little for every phone and every day.
 */
export const NUMBERS = Object.freeze({ burst: 6, perDay: 20, alike: 4, spamNet: 2, net: 60, stop: 4 });
const STRICT = { gentle: 1.6, normal: 1, strict: 0.6 };

/** The numbers in force: the settings' over these, for [strict], moved by up to a quarter by [wobble], 0 to 1. */
export function numbers(raw, strict = "normal", wobble = 0.5) {
  let own = {};
  try { own = JSON.parse(raw || "{}"); } catch { /* the ones above */ }
  const by = (STRICT[strict] ?? 1) * (0.75 + wobble / 2);
  const out = {};
  for (const [k, v] of Object.entries(NUMBERS)) {
    const n = Number(own[k]);
    const base = Number.isFinite(n) && n > 0 ? n : v;
    out[k] = k === "stop" || k === "spamNet" ? base : Math.max(2, Math.round(base * by));
  }
  return out;
}

/**
 * [seen] is what the store counted for this message. A sign is "good", "bad" or "none", which says nothing.
 * `trust` is how often this phone's messages turned out fine; it buys pace and never anything else.
 */
export function signs(seen, n) {
  const room = 1 + Math.min(seen.trust, 10) / 5;
  return {
    key: seen.known ? "good" : "none",
    // The proof can only help. A phone that can't give one isn't a script; a script at a script's pace is.
    chip: seen.proof ? "good" : seen.fresh && seen.netHour > n.net ? "bad" : "none",
    phone: seen.spam > 0 ? "bad" : seen.known ? "good" : "none",
    net: seen.netSpam >= n.spamNet ? "bad" : "none",
    // The same crash from many phones is what a broken version looks like, and is counted on one page instead.
    words: seen.crash ? "none" : seen.alike >= n.alike ? "bad" : "good",
    pace: seen.hour > n.burst * room || seen.day > n.perDay * room ? "bad" : "good",
  };
}

/**
 * What a try costs when it looks like a script's: finding a number that gives a hash with this many zero bits
 * in front. A phone does eighteen in a moment, once. A script does it for each of its tries, and each costs twice the
 * last few.
 */
export const workBits = (seen, n) => (seen.known || seen.proof || seen.netHour <= n.net ? 0 : Math.min(22, 18 + Math.floor((seen.netHour - n.net) / 20)));

/** "up", "wait" (goes up by itself after a day) or "stop" (only with the developer's yes). */
export function verdict(s, n = NUMBERS) {
  const bad = Object.values(s).filter((x) => x === "bad").length;
  if (bad >= n.stop) return "stop";
  // A phone whose messages were called spam before needs one more sign and gets no release by itself.
  if (bad >= 2) return s.phone === "bad" || bad > 2 ? "stop" : "wait";
  return "up";
}

/**
 * What a text is about, for telling like ones apart: its words without order, numbers and case, as 64 bits
 * of which like texts share most. Two that differ in [NEAR] bits or fewer are taken for the same.
 */
export const NEAR = 6;
export function gist(text) {
  const words = String(text).normalize("NFKD").toLowerCase().replace(/[\u0300-\u036f]/g, "").replace(/https?:\/\/\S+/g, " link ").match(/\p{L}{2,}/gu) ?? [];
  const parts = words.length > 3 ? words.slice(0, -1).map((w, i) => `${w} ${words[i + 1]}`).concat(words) : words;
  const sum = new Array(64).fill(0);
  for (const p of new Set(parts)) {
    let h = 0xcbf29ce484222325n;
    for (const c of p) h = BigInt.asUintN(64, (h ^ BigInt(c.codePointAt(0))) * 0x100000001b3n);
    h ^= h >> 29n;
    for (let i = 0; i < 64; i++) sum[i] += (h >> BigInt(i)) & 1n ? 1 : -1;
  }
  return sum.reduce((a, v, i) => (v > 0 ? a | (1n << BigInt(i)) : a), 0n).toString(16).padStart(16, "0");
}
export function apart(a, b) {
  let x = BigInt(`0x${a}`) ^ BigInt(`0x${b}`), n = 0;
  for (; x; x &= x - 1n) n++;
  return n;
}
/** Too short to be told apart by its words: "it crashes" from two people is not a sign. */
export const telling = (text) => (String(text).match(/\p{L}{2,}/gu) ?? []).length >= 6;
