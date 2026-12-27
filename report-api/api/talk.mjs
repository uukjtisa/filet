import { blobFromEnv } from "../lib/blob.mjs";
import { dbFromEnv } from "../lib/talk/db.mjs";
import { serviceOf } from "../lib/talk/service.mjs";

/** `/api/talk/<operation>` for the app, and `/api/face`, `/api/card`, `/api/reviews`, `/api/tidy`. See vercel.json. */
let service;
const its = () => (service ??= serviceOf({ env: process.env, db: dbFromEnv(process.env), blob: blobFromEnv(process.env) }));
const ipOf = (r) => r.headers.get("x-real-ip") || "unknown";

const any = (request) => {
  const q = new URL(request.url).searchParams;
  return q.has("page") ? its().page(request, q.get("page")) : its().handle(request, ipOf(request), q.get("op"));
};
export { any as GET, any as POST, any as PUT, any as DELETE, any as PATCH };
