/**
 * Wakes phones through Firebase. The message only says "something is new"; the phone then asks
 * our own server what, so no names, words or photos pass through Google.
 */
type Key = { project_id: string; client_email: string; private_key: string; token_uri: string };
export type PushEnv = Env & { FCM_KEY?: string }; // secret: the whole service-account JSON

const b64 = (b: Uint8Array) => btoa(String.fromCharCode(...b)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
const utf8 = (s: string) => new TextEncoder().encode(s);
let access: { token: string; until: number } | undefined; // same for every request, valid for an hour

async function login(key: Key): Promise<string> {
  if (access && access.until > Date.now()) return access.token;
  const now = Math.floor(Date.now() / 1000);
  const part = (o: object) => b64(utf8(JSON.stringify(o)));
  const unsigned = `${part({ alg: "RS256", typ: "JWT" })}.${part({
    iss: key.client_email, scope: "https://www.googleapis.com/auth/firebase.messaging", aud: key.token_uri, iat: now, exp: now + 3600,
  })}`;
  const der = Uint8Array.from(atob(key.private_key.replace(/-----[^-]+-----|\s/g, "")), (c) => c.charCodeAt(0));
  const rsa = await crypto.subtle.importKey("pkcs8", der, { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"]);
  const signature = b64(new Uint8Array(await crypto.subtle.sign("RSASSA-PKCS1-v1_5", rsa, utf8(unsigned))));
  const r = await fetch(key.token_uri, {
    method: "POST", body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion: `${unsigned}.${signature}` }),
  });
  if (!r.ok) throw new Error(`Google sign-in ${r.status}`);
  const d = await r.json<{ access_token: string; expires_in: number }>();
  access = { token: d.access_token, until: Date.now() + (d.expires_in - 300) * 1000 };
  return access.token;
}

/** [who] is a query giving member ids. Never throws: a like must not fail because Google is down. */
export async function wake(env: PushEnv, who: string, ...args: string[]): Promise<void> {
  if (!env.FCM_KEY) return;
  try {
    const { results } = await env.DB.prepare(`SELECT DISTINCT push_id FROM members WHERE push_id IS NOT NULL AND token_hash IS NOT NULL AND id IN (${who})`)
      .bind(...args).all<{ push_id: string }>();
    if (!results.length) return;
    const key = JSON.parse(env.FCM_KEY) as Key;
    const token = await login(key);
    await Promise.all(results.map(async ({ push_id }) => {
      const r = await fetch(`https://fcm.googleapis.com/v1/projects/${key.project_id}/messages:send`, {
        method: "POST", headers: { authorization: `Bearer ${token}`, "content-type": "application/json" },
        body: JSON.stringify({ message: { fid: push_id, data: { news: "1" }, android: { priority: "HIGH", collapse_key: "news", ttl: "604800s" } } }),
      });
      if (r.ok) return void (await r.body?.cancel());
      const why = await r.text();
      if (r.status === 404) await env.DB.prepare("UPDATE members SET push_id=NULL WHERE push_id=?").bind(push_id).run(); // app was uninstalled
      else console.error(JSON.stringify({ push: r.status, why: why.slice(0, 300) }));
    }));
  } catch (e) {
    console.error(JSON.stringify({ push: "failed", error: String(e) }));
  }
}
