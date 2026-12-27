import { X509Certificate, createHash, timingSafeEqual } from "node:crypto";

/**
 * The proof that a request comes from a real phone: a certificate made by its security chip, over a word
 * that names the phone's key here, signed up to one of Google's roots. It can only help somebody. A phone
 * without one is as welcome as any other, which is why no list of withdrawn chips is asked for either.
 *
 * Roots: the SHA-256 of the public keys at https://android.googleapis.com/attestation/root.
 */
export const ROOTS = ["feb2ea7551ee316ed4bb443c8293b884dbfdea40b603ee3e4f4a897e4580fbae", "3ee44512a1af2beb39c889490c60ea3f82e43f5d5a5532f5ab9419f676cd07ec", "448683040b314116a2de8d318812da1d14ee2102a661859d8a8750ab1e4234c1"];
/** 1.3.6.1.4.1.11129.2.1.17, as it stands in a certificate. */
const OID = Buffer.from("060a2b06010401d679020111", "hex");

export function proofOf({ chain, challenge, roots = ROOTS }) {
  try {
    if (!Array.isArray(chain) || chain.length < 2 || chain.length > 8 || chain.some((c) => typeof c !== "string" || c.length > 8_000)) return false;
    const certs = chain.map((c) => new X509Certificate(Buffer.from(c, "base64")));
    for (let i = 0; i < certs.length - 1; i++) if (!certs[i].verify(certs[i + 1].publicKey)) return false;
    const root = createHash("sha256").update(certs.at(-1).publicKey.export({ format: "der", type: "spki" })).digest("hex");
    if (!roots.includes(root)) return false;
    // A key made in the chip could sign a certificate of its own below its own. Only the first one counts.
    if (certs.slice(1).some((c) => c.raw.includes(OID))) return false;
    const at = certs[0].raw.indexOf(OID);
    if (at < 0) return false;
    let v = tlv(certs[0].raw, at + OID.length);
    if (v.tag === 0x01) v = tlv(certs[0].raw, v.end);
    const parts = list(list(v.value, 0)[0].value, 0);
    const [, level, , , said] = parts, want = Buffer.from(challenge);
    // 0 is software, which anybody can make; 1 and 2 are the chip.
    return level.value[0] >= 1 && level.value[0] <= 2 && said.value.length === want.length && timingSafeEqual(said.value, want);
  } catch { return false; }
}

function tlv(b, at) {
  let len = b[at + 1], from = at + 2;
  if (len & 0x80) { const n = len & 0x7f; if (n > 3) throw new Error("length"); len = b.readUIntBE(from, n); from += n; }
  if (from + len > b.length) throw new Error("short");
  return { tag: b[at], value: b.subarray(from, from + len), end: from + len };
}
function list(b, at) { const out = []; while (at < b.length) { const t = tlv(b, at); out.push(t); at = t.end; } return out; }
