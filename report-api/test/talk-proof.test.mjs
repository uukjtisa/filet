import assert from "node:assert/strict";
import { createHash, generateKeyPairSync, sign } from "node:crypto";
import { test } from "node:test";
import { ROOTS, proofOf } from "../lib/talk/proof.mjs";

// Certificates written by hand, as small as they may be: the chip's own can't be made on a PC.
const der = (tag, ...parts) => { const b = Buffer.concat(parts.map((p) => Buffer.from(p))); const l = b.length; return Buffer.concat([Buffer.from(l < 128 ? [tag, l] : l < 256 ? [tag, 0x81, l] : [tag, 0x82, l >> 8, l & 255]), b]); };
const seq = (...p) => der(0x30, ...p), int = (n) => der(2, [n]), hex = (h) => Buffer.from(h, "hex");
const ALG = seq(hex("06082a8648ce3d040302")), name = (n) => seq(der(0x31, seq(hex("0603550403"), der(0x0c, Buffer.from(n)))));
const pair = () => generateKeyPairSync("ec", { namedCurve: "P-256" });
function cert(subject, key, issuer, by, ext) {
  const tbs = seq(der(0xa0, int(2)), int(7), ALG, name(issuer), seq(der(0x17, Buffer.from("200101000000Z")), der(0x17, Buffer.from("400101000000Z"))), name(subject), key.export({ format: "der", type: "spki" }), ...(ext ? [der(0xa3, seq(ext))] : []));
  return seq(tbs, ALG, der(3, [0], sign("sha256", tbs, by))).toString("base64");
}
const said = (word, level) => seq(hex("060a2b06010401d679020111"), der(4, seq(int(100), der(0x0a, [level]), int(100), der(0x0a, [level]), der(4, Buffer.from(word)), der(4), seq(), seq())));
const root = pair(), mid = pair(), leaf = pair();
const id = (k) => createHash("sha256").update(k.publicKey.export({ format: "der", type: "spki" })).digest("hex");
const top = cert("root", root.publicKey, "root", root.privateKey), between = cert("mid", mid.publicKey, "root", root.privateKey);
const chain = (word = "it is me", level = 1) => [cert("leaf", leaf.publicKey, "mid", mid.privateKey, said(word, level)), between, top];
const ok = (c, more = {}) => proofOf({ chain: c, challenge: "it is me", roots: [id(root)], ...more });

test("a chip's certificate over the right word counts, and nothing else does", () => {
  assert.equal(ok(chain()), true);
  assert.equal(ok(chain("it is me", 2)), true);
  assert.equal(ok(chain("it is me", 0)), false, "made in software");
  assert.equal(ok(chain("it is you")), false, "for another phone");
  assert.equal(ok(chain(), { roots: ROOTS }), false, "not one of Google's");
  assert.equal(ok([chain()[0], top]), false, "a link is missing");
  assert.equal(ok([cert("leaf", leaf.publicKey, "mid", leaf.privateKey, said("it is me", 1)), between, top]), false, "signed by itself");
  const own = pair();
  assert.equal(ok([cert("x", own.publicKey, "leaf", leaf.privateKey, said("it is me", 1)), ...chain("another")]), false, "below a real one");
  for (const c of [null, [], ["x", "y"], [top], Array(9).fill(top)]) assert.equal(ok(c), false);
});
