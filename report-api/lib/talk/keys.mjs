import { createHash, createHmac, createPublicKey, timingSafeEqual, verify } from "node:crypto";

/**
 * Who sent a request: the phone's own key, a P-256 pair made in the app. Its public half comes along, and
 * everything that matters is signed with the other: the operation, the time, a word used once, the body.
 * No account and no name, and nobody can answer for somebody else.
 */
export const SKEW_MS = 5 * 60_000;
const B64 = /^[A-Za-z0-9_-]+$/;

export const signedText = (op, time, nonce, bodyHash) => `filet-talk-1\n${op}\n${time}\n${nonce}\n${bodyHash}`;
export const sha256 = (data) => createHash("sha256").update(data).digest("hex");

/** Null for anything that isn't a sound, fresh signature. The caller still has to claim [nonce]. */
export function readSigned({ op, headers, body, now }) {
  const [key, time, nonce, sig] = ["x-filet-key", "x-filet-time", "x-filet-nonce", "x-filet-sig"].map((h) => headers.get(h) || "");
  if (!B64.test(key) || key.length > 200 || !/^\d{13}$/.test(time) || !/^[A-Za-z0-9_-]{16,40}$/.test(nonce) || !B64.test(sig) || sig.length > 200) return null;
  if (Math.abs(now - Number(time)) > SKEW_MS) return null;
  try {
    const pub = createPublicKey({ key: Buffer.from(key, "base64url"), format: "der", type: "spki" });
    if (pub.asymmetricKeyType !== "ec" || pub.asymmetricKeyDetails?.namedCurve !== "prime256v1") return null;
    if (!verify("sha256", Buffer.from(signedText(op, time, nonce, sha256(body))), pub, Buffer.from(sig, "base64url"))) return null;
    // Of the key itself and not of how it was written: one key can be sent in more than one form.
    return { key: plain(pub), spki: key, nonce };
  } catch {
    return null;
  }
}

const plain = (pub) => { const { x, y } = pub.export({ format: "jwk" }); return `${x}.${y}`; };
/** A key as text, whichever way it was written, or null for anything that isn't one. */
export function keyOf(spki) {
  try {
    const pub = createPublicKey({ key: Buffer.from(String(spki), "base64url"), format: "der", type: "spki" });
    return pub.asymmetricKeyDetails?.namedCurve === "prime256v1" ? plain(pub) : null;
  } catch { return null; }
}

/** Everything stored about a phone, a network or a text is kept under one of these: salted, one way. */
export const mark = (salt, kind, value) => createHmac("sha256", salt).update(`${kind}\0${value}`).digest("base64url").slice(0, 22);

/** The server's own seal, on what it writes into a public comment and reads back from there. */
export const seal = (salt, text) => createHmac("sha256", salt).update(`seal\0${text}`).digest("base64url").slice(0, 27);
export function sealed(salt, text, given) {
  const a = Buffer.from(seal(salt, text)), b = Buffer.from(String(given ?? ""));
  return a.length === b.length && timingSafeEqual(a, b);
}

/** Whether [work] is a number that gives sha256(over:number) at least [bits] zero bits in front. */
export function worked(over, work, bits) {
  if (!/^\d{1,15}$/.test(work)) return false;
  const h = createHash("sha256").update(`${over}:${work}`).digest();
  return h.readUInt32BE(0) >>> (32 - bits) === 0;
}

/** Whether [sig] over [text] was made by the key [spki]. */
export function signedBy(spki, text, sig) {
  if (typeof sig !== "string" || !B64.test(sig) || sig.length > 200) return false;
  try { return verify("sha256", Buffer.from(text), createPublicKey({ key: Buffer.from(spki, "base64url"), format: "der", type: "spki" }), Buffer.from(sig, "base64url")); } catch { return false; }
}
