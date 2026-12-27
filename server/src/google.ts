/** Checks a "Continue with Google" token: signed by Google, for this app, and still valid. */
export type GoogleEnv = Env & { GOOGLE_CLIENT_ID?: string; GOOGLE_KEYS?: string }; // GOOGLE_KEYS: only for tests
type Jwk = JsonWebKey & { kid: string };
let keys: { list: Jwk[]; at: number } | undefined; // Google's public keys, the same for every request

const bytes = (s: string) => Uint8Array.from(atob(s.replace(/-/g, "+").replace(/_/g, "/")), (c) => c.charCodeAt(0));
const json = (s: string) => JSON.parse(new TextDecoder().decode(bytes(s))) as Record<string, unknown>;

async function keyFor(env: GoogleEnv, kid: unknown): Promise<Jwk | undefined> {
  const age = keys ? Date.now() - keys.at : Infinity;
  // An unknown key may be a new one, but made-up tokens must not make us ask Google each time
  if (age > 3_600_000 || (age > 60_000 && !keys!.list.some((k) => k.kid === kid))) {
    const r = await fetch(env.GOOGLE_KEYS ?? "https://www.googleapis.com/oauth2/v3/certs");
    if (!r.ok) throw new Error(`Google keys ${r.status}`);
    keys = { list: (await r.json<{ keys: Jwk[] }>()).keys, at: Date.now() };
  }
  return keys!.list.find((k) => k.kid === kid);
}

/** Who this is, or null when the token is not good. */
export async function whoIs(env: GoogleEnv, token: string): Promise<{ id: string; name: string } | null> {
  const [head, claims, signature, extra] = token.split(".");
  if (!signature || extra !== undefined) return null;
  let h, c, sig;
  try { h = json(head); c = json(claims); sig = bytes(signature); } catch { return null; }
  if (h.alg !== "RS256") return null;
  const jwk = await keyFor(env, h.kid);
  if (!jwk) return null;
  const rsa = { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" };
  const key = await crypto.subtle.importKey("jwk", jwk, rsa, false, ["verify"]);
  if (!(await crypto.subtle.verify(rsa, key, sig, new TextEncoder().encode(`${head}.${claims}`)))) return null;
  const now = Date.now() / 1000;
  if (c.aud !== env.GOOGLE_CLIENT_ID || (c.iss !== "https://accounts.google.com" && c.iss !== "accounts.google.com")) return null;
  if (typeof c.exp !== "number" || c.exp < now || typeof c.iat !== "number" || c.iat > now + 300) return null;
  if (typeof c.sub !== "string" || !c.sub) return null;
  return { id: c.sub, name: typeof c.given_name === "string" ? c.given_name : typeof c.name === "string" ? c.name : "" };
}
