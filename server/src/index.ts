import { type GoogleEnv, whoIs } from "./google";
import { wake } from "./push";
import { attach, RELATIONS, type Relation } from "./tree";

const PART_SIZE = 8 * 1024 * 1024;
const DAY = 86_400_000;
const PAGE = 300;
const CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // 32 chars, no 0/O/1/I

type Member = { id: string; name: string; is_admin: number; family_id: string };
type Media = {
  id: string; owner_id: string; album_id: string | null; sha256: string; name: string; mime: string;
  size: number; taken_at: number; upload_id: string | null; uploaded_at: number | null; deleted_at: number | null; viewers: string | null;
};
/** SQL: may member [who] see this photo? Only in their own family, whatever else is true. Ids are UUIDs, so finding one inside the list is exact. */
const visible = (who: string, m = "media") => `(${m}.family_id=(SELECT family_id FROM members WHERE id=${who}) AND (${m}.viewers IS NULL OR ${m}.owner_id=${who} OR instr(${m}.viewers,${who})>0))`;

class HttpError extends Error {
  constructor(readonly status: number, message: string) { super(message); }
}
const fail = (status: number, message: string): never => { throw new HttpError(status, message); };
const hex = (b: ArrayBuffer) => [...new Uint8Array(b)].map((x) => x.toString(16).padStart(2, "0")).join("");
const sha256 = async (s: string) => hex(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s)));
const ok = (data: object = {}) => Response.json(data);

async function body(req: Request): Promise<Record<string, unknown>> {
  if (Number(req.headers.get("content-length") ?? 0) > 20_000) fail(413, "Request too large");
  const data = await req.json().catch(() => null);
  return data && typeof data === "object" && !Array.isArray(data) ? (data as Record<string, unknown>) : fail(400, "Bad JSON");
}
function text(v: unknown, field: string, max: number): string {
  const s = typeof v === "string" ? v.trim() : "";
  return s && s.length <= max ? s : fail(400, `Invalid ${field}`);
}
function int(v: unknown, field: string, min = 0): number {
  return Number.isSafeInteger(v) && (v as number) >= min ? (v as number) : fail(400, `Invalid ${field}`);
}

/** Everyone chosen besides the sender, or null for the whole family. */
async function readViewers(v: unknown, env: Env, me: Member): Promise<string | null> {
  if (v == null) return null;
  if (!Array.isArray(v) || v.length > 50 || !v.every((x) => typeof x === "string")) return fail(400, "Invalid viewers");
  const ids = [...new Set(v as string[])].filter((x) => x !== me.id).sort();
  if (!ids.length) return fail(400, "Choose at least one person");
  const known = await env.DB.prepare("SELECT COUNT(*) n FROM members WHERE family_id=? AND token_hash IS NOT NULL AND id IN (SELECT value FROM json_each(?))").bind(me.family_id, JSON.stringify(ids)).first<number>("n");
  return known === ids.length ? JSON.stringify(ids) : fail(400, "Someone you chose is no longer in the family");
}

/** Is a birthday or anniversary today? ponytail: India's date for everyone; per-member zones if someone moves abroad. */
function todayKeys(now: number): string[] {
  const d = new Date(now + 5.5 * 3_600_000);
  const key = d.toISOString().slice(5, 10);
  const leap = new Date(Date.UTC(d.getUTCFullYear(), 1, 29)).getUTCMonth() === 1;
  return key === "02-28" && !leap ? [key, "02-29"] : [key];
}

const newToken = () => hex(crypto.getRandomValues(new Uint8Array(32)).buffer);
const readCode = (v: unknown) => sha256(text(v, "code", 40).toUpperCase().replace(/[^A-Z0-9]/g, ""));

/** Uses up an invite: a new member, or an existing one on a new phone. [google] is their account where families sign up with Google. */
async function useCode(env: Env, codeHash: string, readName: () => string, google: string | null) {
  const invite = await env.DB.prepare("SELECT member_id FROM invites WHERE code_hash=? AND expires_at>?")
    .bind(codeHash, Date.now()).first<{ member_id: string | null }>();
  if (!invite) return fail(403, "Code is wrong or expired");
  const name = invite.member_id ? "" : readName();

  // DELETE..RETURNING makes the code single-use even if two phones race.
  const used = await env.DB.prepare("DELETE FROM invites WHERE code_hash=? RETURNING member_id, is_admin, family_id")
    .bind(codeHash).first<{ member_id: string | null; is_admin: number; family_id: string }>();
  if (!used) return fail(403, "Code is wrong or expired");
  const token = newToken();
  const hash = await sha256(token);
  if (used.member_id) {
    await env.DB.prepare("UPDATE members SET token_hash=?, push_id=NULL, google_id=COALESCE(?,google_id) WHERE id=?").bind(hash, google, used.member_id).run();
  } else {
    await env.DB.prepare("INSERT INTO members(id,name,is_admin,token_hash,created_at,family_id,google_id) VALUES(?,?,?,?,?,?,?)")
      .bind(crypto.randomUUID(), name, used.is_admin, hash, Date.now(), used.family_id, google).run();
  }
  return ok({ token });
}

async function join(req: Request, env: Env) {
  const b = await body(req);
  return useCode(env, await readCode(b.code), () => text(b.name, "name", 40), null);
}

/**
 * Continue with Google. Someone we know is signed in on this phone; someone new joins with a [code] or starts a [family].
 * With neither, the answer is only that they are new, so the app can ask.
 */
async function google(req: Request, env: GoogleEnv) {
  const b = await body(req);
  const who = (await whoIs(env, text(b.id_token, "id_token", 5000))) ?? fail(401, "Google sign-in did not work, try again");
  const token = newToken();
  const hash = await sha256(token);
  const known = await env.DB.prepare("UPDATE members SET token_hash=?, push_id=NULL WHERE google_id=? RETURNING id").bind(hash, who.id).first();
  if (known) return ok({ token });
  const readName = () => text(b.name ?? who.name.slice(0, 40), "name", 40);
  if (b.code != null) return useCode(env, await readCode(b.code), readName, who.id);
  if (b.family == null) return ok({ new: true, name: who.name.slice(0, 40) });
  const id = crypto.randomUUID();
  await env.DB.batch([ // both or neither; two taps at once can't make two families, the account is unique
    env.DB.prepare("INSERT INTO families(id,name,created_at) VALUES(?,?,?)").bind(id, text(b.family, "family", 60), Date.now()),
    env.DB.prepare("INSERT INTO members(id,name,is_admin,token_hash,created_at,family_id,google_id) VALUES(?,?,1,?,?,?,?)")
      .bind(crypto.randomUUID(), readName(), hash, Date.now(), id, who.id),
  ]);
  return ok({ token });
}

async function createInvite(req: Request, env: Env, me: Member) {
  const memberId = (await body(req)).member_id;
  if (memberId != null) {
    const m = await env.DB.prepare("SELECT id FROM members WHERE id=? AND family_id=? AND token_hash IS NOT NULL").bind(text(memberId, "member_id", 40), me.family_id).first();
    if (!m) fail(404, "Member not found");
  }
  const chars = [...crypto.getRandomValues(new Uint8Array(12))].map((x) => CODE_CHARS[x % 32]).join("");
  await env.DB.prepare("INSERT INTO invites(code_hash,member_id,expires_at,family_id) VALUES(?,?,?,?)")
    .bind(await sha256(chars), memberId ?? null, Date.now() + 7 * DAY, me.family_id).run();
  return ok({ code: chars.match(/.{4}/g)!.join("-") });
}

async function listMedia(url: URL, env: Env, me: Member) {
  const q = url.searchParams;
  if (q.has("latest")) { // for the home screen, where anyone holding the phone can look: only what the whole family may see
    const { results } = await env.DB.prepare("SELECT id,owner_id,taken_at FROM media WHERE family_id=? AND uploaded_at IS NOT NULL AND deleted_at IS NULL AND viewers IS NULL ORDER BY uploaded_at DESC LIMIT 1").bind(me.family_id).all();
    return ok({ items: results });
  }
  const where = ["uploaded_at IS NOT NULL", q.has("trash") ? "deleted_at IS NOT NULL" : "deleted_at IS NULL"];
  const args: (string | number)[] = [me.id]; // ?1, used twice
  where.push(visible("?1"));
  if (q.get("album")) { args.push(q.get("album")!); where.push(`album_id=?${args.length}`); }
  if (q.get("owner")) { args.push(q.get("owner")!); where.push(`owner_id=?${args.length}`); }
  if (q.get("before")) {
    const [t, id] = q.get("before")!.split("_");
    args.push(int(Number(t), "before", Number.MIN_SAFE_INTEGER), id ?? "");
    where.push(`(taken_at,id)<(?${args.length - 1},?${args.length})`);
  }
  const { results } = await env.DB.prepare(
    `SELECT id,owner_id,album_id,sha256,name,mime,size,width,height,duration,taken_at,viewers,
       (SELECT COUNT(*) FROM likes l WHERE l.media_id=media.id) likes,
       (SELECT COUNT(*) FROM comments c WHERE c.media_id=media.id) comments,
       EXISTS(SELECT 1 FROM likes l WHERE l.media_id=media.id AND l.member_id=?1) liked
     FROM media
     WHERE ${where.join(" AND ")} ORDER BY taken_at DESC,id DESC LIMIT ${PAGE}`,
  ).bind(...args).all<Media>();
  const last = results.at(-1);
  return ok({ items: results, next: results.length === PAGE && last ? `${last.taken_at}_${last.id}` : null });
}

/** What happened since the phone last asked: new photos, and replies to this person's own photos. */
async function news(url: URL, env: Env, me: Member) {
  const now = Date.now();
  const since = Math.max(int(Number(url.searchParams.get("since")), "since"), now - 7 * DAY);
  const [uploads, comments, likes] = await env.DB.batch([
    env.DB.prepare(`SELECT owner_id member_id, COUNT(*) n FROM media
      WHERE uploaded_at>?1 AND uploaded_at<=?2 AND owner_id<>?3 AND deleted_at IS NULL AND ${visible("?3")} GROUP BY owner_id`).bind(since, now, me.id),
    env.DB.prepare(`SELECT c.media_id, c.member_id, c.text, c.voice FROM comments c JOIN media m ON m.id=c.media_id
      WHERE c.created_at>?1 AND c.created_at<=?2 AND c.member_id<>?3 AND m.deleted_at IS NULL
        AND (m.owner_id=?3 OR EXISTS(SELECT 1 FROM comments x WHERE x.media_id=m.id AND x.member_id=?3))
      ORDER BY c.created_at DESC LIMIT 20`).bind(since, now, me.id),
    env.DB.prepare(`SELECT l.media_id, MIN(l.member_id) member_id, COUNT(*) n FROM likes l JOIN media m ON m.id=l.media_id
      WHERE l.created_at>? AND l.created_at<=? AND l.member_id<>? AND m.owner_id=? AND m.deleted_at IS NULL
      GROUP BY l.media_id LIMIT 20`).bind(since, now, me.id, me.id),
  ]);
  return ok({ now, uploads: uploads.results, comments: comments.results, likes: likes.results });
}

/** The family tree. Anyone in the family may add to it and correct it; taking someone out is for whoever added them, or the admin. */
async function family(req: Request, env: Env, me: Member, on: (method: string, path: string) => boolean, id: string) {
  type Entry = { id: string; parent1: string | null; parent2: string | null; partner: string | null; owner_id: string };
  const person = async () => {
    const b = await body(req);
    const year = (v: unknown, field: string) => { const y = v == null ? null : int(v, field, 1700); return y !== null && y > new Date().getUTCFullYear() + 1 ? fail(400, `Invalid ${field}`) : y; };
    const born = year(b.born, "born"), died = year(b.died, "died");
    if (born !== null && died !== null && died < born) fail(400, "Invalid died");
    const member = b.member_id == null ? null : text(b.member_id, "member_id", 40);
    if (member) {
      if (!(await env.DB.prepare("SELECT 1 FROM members WHERE id=? AND family_id=?").bind(member, me.family_id).first())) fail(404, "Member not found");
      if (await env.DB.prepare("SELECT 1 FROM tree WHERE member_id=? AND id<>?").bind(member, id ?? "").first()) fail(409, "Already in the tree");
    }
    return { b, values: [text(b.name, "name", 60), born, died, member] as const };
  };
  if (on("POST", "tree")) {
    const { b, values } = await person();
    const { results: all } = await env.DB.prepare("SELECT id,parent1,parent2,partner FROM tree WHERE family_id=?").bind(me.family_id).all<Entry>();
    if (all.length >= 1000) fail(400, "The tree is full");
    const fresh = crypto.randomUUID();
    let own: { parent1: string | null; parent2: string | null; partner: string | null } = { parent1: null, parent2: null, partner: null };
    const changes: D1PreparedStatement[] = [];
    if (b.of != null) {
      const of = all.find((p) => p.id === b.of) ?? fail(404, "Person not found");
      if (typeof b.relation !== "string" || !RELATIONS.includes(b.relation)) return fail(400, "Invalid relation");
      const plan = attach(fresh, of, b.relation as Relation, all);
      if (typeof plan === "string") return fail(409, plan);
      own = plan.own;
      for (const o of plan.others) for (const [column, v] of Object.entries(o.set)) changes.push(env.DB.prepare(`UPDATE tree SET ${column}=? WHERE id=?`).bind(v, o.id));
    } else if (all.length) fail(400, "Choose whose relative this is");
    await env.DB.batch([
      env.DB.prepare("INSERT INTO tree(id,name,born,died,member_id,parent1,parent2,partner,owner_id,created_at,family_id) VALUES(?,?,?,?,?,?,?,?,?,?,?)").bind(fresh, ...values, own.parent1, own.parent2, own.partner, me.id, Date.now(), me.family_id),
      ...changes,
    ]);
    return ok({ id: fresh });
  }
  const entry = await env.DB.prepare("SELECT * FROM tree WHERE id=? AND family_id=?").bind(id ?? "", me.family_id).first<Entry>();
  if (!entry) return fail(404, "Person not found");
  if (on("PATCH", "tree/:id")) {
    const { values } = await person();
    await env.DB.prepare("UPDATE tree SET name=?,born=?,died=?,member_id=? WHERE id=?").bind(...values, id).run();
    return ok();
  }
  if (on("DELETE", "tree/:id")) {
    if (entry.owner_id !== me.id && !me.is_admin) fail(403, "Only the person who added them or the admin can do this");
    await env.DB.prepare("DELETE FROM tree WHERE id=?").bind(id).run();
    await env.BUCKET.delete(`tree/${id}`);
    return ok();
  }
  if (on("GET", "tree/:id/photo")) return serve(req, env, `tree/${id}`);
  if (on("PUT", "tree/:id/photo")) {
    const len = Number(req.headers.get("content-length"));
    if (!(len > 0 && len <= 300_000) || !req.body) return fail(400, "Bad picture");
    await env.BUCKET.put(`tree/${id}`, req.body, { httpMetadata: { contentType: "image/jpeg" } });
    await env.DB.prepare("UPDATE tree SET photo=? WHERE id=?").bind(Date.now(), id).run();
    return ok();
  }
  return fail(404, "Not found");
}

async function startUpload(req: Request, env: Env, me: Member) {
  const b = await body(req);
  const hash = text(b.sha256, "sha256", 64);
  if (!/^[0-9a-f]{64}$/.test(hash)) fail(400, "Invalid sha256");
  const mime = text(b.mime, "mime", 100);
  if (!/^(image|video)\/[\w.+-]+$/.test(mime)) fail(415, "Only photos and videos");
  const size = int(b.size, "size", 1);
  const albumId = b.album_id == null ? null : text(b.album_id, "album_id", 40);
  if (albumId && !(await env.DB.prepare("SELECT 1 FROM albums WHERE id=? AND family_id=?").bind(albumId, me.family_id).first())) fail(404, "Album not found");

  const viewers = await readViewers(b.viewers, env, me);

  // Only a copy with the same audience counts: a photo meant for two people must not surface, or hide, one meant for all.
  // Same file already in the family space: don't store it twice. Same unfinished upload: resume it.
  const existing = await env.DB.prepare(
    "SELECT * FROM media WHERE family_id=?5 AND sha256=?1 AND size=?2 AND viewers IS ?4 AND (owner_id=?3 OR uploaded_at IS NOT NULL AND viewers IS NULL) ORDER BY uploaded_at IS NULL LIMIT 1",
  ).bind(hash, size, me.id, viewers, me.family_id).first<Media>();
  if (existing?.uploaded_at) {
    await env.DB.prepare("UPDATE media SET deleted_at=NULL, album_id=COALESCE(?,album_id) WHERE id=?").bind(albumId, existing.id).run();
    return ok({ id: existing.id, complete: true, part_size: PART_SIZE, done: [] });
  }
  if (existing) {
    const { results } = await env.DB.prepare("SELECT n FROM parts WHERE media_id=?").bind(existing.id).all<{ n: number }>();
    return ok({ id: existing.id, complete: false, part_size: PART_SIZE, done: results.map((r) => r.n) });
  }

  const space = await env.DB.prepare("SELECT limit_gb,(SELECT COALESCE(SUM(size),0) FROM media WHERE family_id=families.id) used FROM families WHERE id=?").bind(me.family_id).first<{ limit_gb: number | null; used: number }>();
  if (!space || space.used + size > (space.limit_gb ?? env.STORAGE_LIMIT_GB) * 1e9) fail(507, "Family storage is full");
  const id = crypto.randomUUID();
  const up = await env.BUCKET.createMultipartUpload(`media/${id}`, { httpMetadata: { contentType: mime } });
  await env.DB.prepare(
    `INSERT INTO media(id,owner_id,album_id,sha256,name,mime,size,width,height,duration,taken_at,created_at,upload_id,viewers,family_id)
     VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)`,
  ).bind(id, me.id, albumId, hash, text(b.name, "name", 255), mime, size, int(b.width ?? 0, "width"), int(b.height ?? 0, "height"),
    int(b.duration ?? 0, "duration"), int(b.taken_at, "taken_at", Number.MIN_SAFE_INTEGER), Date.now(), up.uploadId, viewers, me.family_id).run();
  return ok({ id, complete: false, part_size: PART_SIZE, done: [] });
}

async function putPart(req: Request, env: Env, m: Media, n: number) {
  if (!m.upload_id) return fail(409, "Upload already finished");
  const count = Math.ceil(m.size / PART_SIZE);
  if (!Number.isInteger(n) || n < 1 || n > count) fail(400, "Invalid part");
  const expected = n < count ? PART_SIZE : m.size - PART_SIZE * (count - 1);
  if (Number(req.headers.get("content-length")) !== expected || !req.body) return fail(400, "Wrong part size");
  const part = await env.BUCKET.resumeMultipartUpload(`media/${m.id}`, m.upload_id).uploadPart(n, req.body);
  await env.DB.prepare("INSERT OR REPLACE INTO parts(media_id,n,etag) VALUES(?,?,?)").bind(m.id, n, part.etag).run();
  return ok();
}

async function complete(env: Env, m: Media) {
  if (m.uploaded_at || !m.upload_id) return ok();
  const { results } = await env.DB.prepare("SELECT n,etag FROM parts WHERE media_id=? ORDER BY n").bind(m.id).all<{ n: number; etag: string }>();
  if (results.length !== Math.ceil(m.size / PART_SIZE)) fail(409, "Upload is missing parts");
  // head(): a retry after R2 finished but D1 didn't must not fail forever.
  if (!(await env.BUCKET.head(`media/${m.id}`))) {
    await env.BUCKET.resumeMultipartUpload(`media/${m.id}`, m.upload_id)
      .complete(results.map((p) => ({ partNumber: p.n, etag: p.etag })));
  }
  await env.DB.batch([
    env.DB.prepare("UPDATE media SET uploaded_at=?, upload_id=NULL WHERE id=?").bind(Date.now(), m.id),
    env.DB.prepare("DELETE FROM parts WHERE media_id=?").bind(m.id),
  ]);
  return ok();
}

async function serve(req: Request, env: Env, key: string) {
  const ranged = req.headers.has("range");
  const obj = await env.BUCKET.get(key, ranged ? { range: req.headers } : {});
  if (!obj) return fail(404, "File not found");
  const h = new Headers({
    "accept-ranges": "bytes", "cache-control": "private, max-age=31536000, immutable",
    "x-content-type-options": "nosniff", etag: obj.httpEtag,
  });
  obj.writeHttpMetadata(h);
  const r = obj.range as { offset?: number; length?: number; suffix?: number } | undefined;
  if (!ranged || !r) return new Response(obj.body, { headers: h });
  const start = r.suffix != null ? Math.max(0, obj.size - r.suffix) : (r.offset ?? 0);
  const length = Math.min(r.length ?? obj.size - start, obj.size - start);
  h.set("content-range", `bytes ${start}-${start + length - 1}/${obj.size}`);
  h.set("content-length", String(length));
  return new Response(obj.body, { status: 206, headers: h });
}

async function route(req: Request, env: GoogleEnv, ctx: ExecutionContext): Promise<Response> {
  const url = new URL(req.url);
  const [root, id, sub, arg] = url.pathname.slice(1).split("/");
  const on = (method: string, path: string) => req.method === method && path === [root, id && ":id", sub, arg && ":n"].filter(Boolean).join("/");
  // Where families sign up with Google, that is the only way in; a self-hosted server has only codes
  if (on("POST", "google") && env.GOOGLE_CLIENT_ID) return google(req, env);
  if (on("POST", "join") && !env.GOOGLE_CLIENT_ID) return join(req, env);

  const token = req.headers.get("authorization")?.replace(/^Bearer /, "");
  const hash = token && (await sha256(token));
  let me = hash ? await env.DB.prepare("SELECT id,name,is_admin,family_id FROM members WHERE token_hash=?").bind(hash).first<Member>() : null;
  if (hash && !me) { // an upload link: that member, but only for sending
    const link = await env.DB.prepare("SELECT m.id,m.name,m.family_id,0 is_admin,l.kind FROM links l JOIN members m ON m.id=l.member_id WHERE l.token_hash=? AND l.expires_at>? AND m.token_hash IS NOT NULL")
      .bind(hash, Date.now()).first<Member & { kind: string }>();
    if (link?.kind === "read") {
      if (req.method !== "GET" || !(on("GET", "family") || on("GET", "media") || on("GET", "media/:id/file"))) fail(403, "This link can only read photos");
    } else if (link) {
      if (on("GET", "link")) return ok({ name: link.name, albums: (await env.DB.prepare("SELECT id,name FROM albums WHERE family_id=? ORDER BY created_at DESC").bind(link.family_id).all()).results });
      if (!(on("POST", "albums") || on("POST", "media") || on("PUT", "media/:id/part/:n") || on("PUT", "media/:id/thumb") || on("POST", "media/:id/complete") || on("POST", "ring"))) fail(403, "This link can only send photos");
    }
    me = link;
  }
  if (!me) return fail(401, "Sign in again with a new code");
  const admin = () => { if (!me.is_admin) fail(403, "Only the family admin can do this"); };

  if (on("GET", "family")) {
    const [members, albums, space, days, tree] = await env.DB.batch<Record<string, unknown>>([
      env.DB.prepare("SELECT id,name,is_admin,token_hash IS NOT NULL active,photo FROM members WHERE family_id=? ORDER BY created_at").bind(me.family_id),
      env.DB.prepare("SELECT id,name,owner_id FROM albums WHERE family_id=? ORDER BY created_at DESC").bind(me.family_id),
      env.DB.prepare("SELECT name,limit_gb,(SELECT COALESCE(SUM(size),0) FROM media WHERE family_id=families.id) used FROM families WHERE id=?").bind(me.family_id),
      env.DB.prepare("SELECT id,kind,name,date,year,owner_id FROM days WHERE family_id=? ORDER BY date").bind(me.family_id),
      env.DB.prepare("SELECT id,name,born,died,member_id,parent1,parent2,partner,photo,owner_id FROM tree WHERE family_id=? ORDER BY COALESCE(born,9999),created_at").bind(me.family_id),
    ]);
    return ok({ tree: tree.results, days: days.results, me: me.id, members: members.results, albums: albums.results, family: space.results[0].name, used: space.results[0].used, limit: ((space.results[0].limit_gb as number | null) ?? env.STORAGE_LIMIT_GB) * 1e9 });
  }
  if (on("POST", "invites")) { admin(); return createInvite(req, env, me); }
  if (on("DELETE", "members/:id")) {
    admin();
    if (id === me.id) fail(400, "You can't remove yourself");
    await env.DB.batch([
      env.DB.prepare("UPDATE members SET token_hash=NULL, push_id=NULL, is_admin=0, google_id=NULL WHERE id=? AND family_id=?").bind(id, me.family_id),
      env.DB.prepare("DELETE FROM invites WHERE member_id=? AND family_id=?").bind(id, me.family_id),
    ]);
    return ok();
  }
  const relative = async () => { if (!(await env.DB.prepare("SELECT 1 FROM members WHERE id=? AND family_id=?").bind(id, me.family_id).first())) fail(404, "Member not found"); };
  if (on("GET", "members/:id/photo")) { await relative(); return serve(req, env, `face/${id}`); }
  if (on("PUT", "members/:id/photo")) {
    if (id !== me.id) admin();
    const len = Number(req.headers.get("content-length"));
    if (!(len > 0 && len <= 300_000) || !req.body) return fail(400, "Bad picture");
    await relative();
    await env.BUCKET.put(`face/${id}`, req.body, { httpMetadata: { contentType: "image/jpeg" } });
    await env.DB.prepare("UPDATE members SET photo=? WHERE id=?").bind(Date.now(), id).run();
    return ok();
  }
  if (on("POST", "albums")) {
    const album = { id: crypto.randomUUID(), name: text((await body(req)).name, "name", 60) };
    await env.DB.prepare("INSERT INTO albums(id,name,created_at,owner_id,family_id) VALUES(?,?,?,?,?)").bind(album.id, album.name, Date.now(), me.id, me.family_id).run();
    return ok(album);
  }
  if (on("PATCH", "albums/:id")) {
    const name = text((await body(req)).name, "name", 60);
    const done = await env.DB.prepare("UPDATE albums SET name=? WHERE id=? AND family_id=?").bind(name, id, me.family_id).run();
    return done.meta.changes ? ok() : fail(404, "Album not found");
  }
  if (on("DELETE", "albums/:id")) { // photos stay in the timeline
    const gone = await env.DB.prepare("DELETE FROM albums WHERE id=? AND family_id=? AND (owner_id=? OR ?=1)").bind(id, me.family_id, me.id, me.is_admin).run();
    return gone.meta.changes ? ok() : fail(403, "Only the person who made it or the admin can delete it");
  }
  if (on("POST", "days")) {
    const b = await body(req);
    const kind = b.kind === "birthday" || b.kind === "anniversary" ? b.kind : fail(400, "Invalid kind");
    const date = text(b.date, "date", 5);
    const [mm, dd] = date.split("-").map(Number);
    const real = new Date(Date.UTC(2000, mm - 1, dd)); // 2000 has a 29 February
    if (!/^\d\d-\d\d$/.test(date) || real.getUTCMonth() !== mm - 1 || real.getUTCDate() !== dd) fail(400, "Invalid date");
    const year = b.year == null ? null : int(b.year, "year", 1850);
    const day = crypto.randomUUID();
    await env.DB.prepare("INSERT INTO days(id,kind,name,date,year,owner_id,family_id) VALUES(?,?,?,?,?,?,?)").bind(day, kind, text(b.name, "name", 60), date, year, me.id, me.family_id).run();
    return ok({ id: day });
  }
  if (on("DELETE", "days/:id")) {
    const gone = await env.DB.prepare("DELETE FROM days WHERE id=? AND family_id=? AND (owner_id=? OR ?=1)").bind(id, me.family_id, me.id, me.is_admin).run();
    return gone.meta.changes ? ok() : fail(403, "Only the person who added it or the admin can delete it");
  }
  if (root === "tree") return family(req, env, me, on, id);
  if (on("GET", "news")) return news(url, env, me);
  if (on("PUT", "push")) { // where to wake this person's phone
    const pushId = text((await body(req)).id, "id", 300);
    await env.DB.batch([ // one phone belongs to one person
      env.DB.prepare("UPDATE members SET push_id=NULL WHERE push_id=? AND id<>?").bind(pushId, me.id),
      env.DB.prepare("UPDATE members SET push_id=? WHERE id=?").bind(pushId, me.id),
    ]);
    return ok();
  }
  if (on("POST", "ring")) { // the phone finished sending a batch: one ring, not one per photo
    ctx.waitUntil(wake(env, "SELECT id FROM members WHERE family_id=? AND id<>?", me.family_id, me.id));
    return ok();
  }
  if (on("DELETE", "comments/:id")) {
    const gone = await env.DB.prepare(`DELETE FROM comments WHERE id=?1 AND (member_id=?2 OR ?3=1 AND media_id IN (SELECT id FROM media WHERE ${visible("?2")}))`).bind(id, me.id, me.is_admin).run();
    if (!gone.meta.changes) return fail(403, "Only the writer or admin can delete this");
    await env.BUCKET.delete(`voice/${id}`);
    return ok();
  }
  if (on("GET", "comments/:id/voice")) {
    const seen = await env.DB.prepare(`SELECT 1 FROM comments c JOIN media m ON m.id=c.media_id WHERE c.id=?1 AND c.voice IS NOT NULL AND ${visible("?2", "m")}`).bind(id, me.id).first();
    return seen ? serve(req, env, `voice/${id}`) : fail(404, "Voice not found");
  }
  if (on("GET", "media")) return listMedia(url, env, me);
  if (on("POST", "media")) return startUpload(req, env, me);
  if (root !== "media" || !id) return fail(404, "Not found");

  // Someone it wasn't sent to, the admin included, gets the same answer as for a photo that doesn't exist.
  const m = await env.DB.prepare(`SELECT * FROM media WHERE id=?1 AND ${visible("?2")}`).bind(id, me.id).first<Media>();
  if (!m) return fail(404, "Photo not found");
  if (on("GET", "media/:id/file")) return serve(req, env, `media/${id}`);
  if (on("GET", "media/:id/thumb")) return serve(req, env, `thumb/${id}`);
  const tellCommenters = () => ctx.waitUntil(wake(env, "SELECT id FROM members WHERE id<>?1 AND (id=?2 OR id IN (SELECT member_id FROM comments WHERE media_id=?3))", me.id, m.owner_id, m.id));
  if (on("PATCH", "media/:id")) { // anyone in the family can organise albums
    const v = (await body(req)).album_id;
    const albumId = v == null ? null : text(v, "album_id", 40);
    if (albumId && !(await env.DB.prepare("SELECT 1 FROM albums WHERE id=? AND family_id=?").bind(albumId, me.family_id).first())) fail(404, "Album not found");
    await env.DB.prepare("UPDATE media SET album_id=? WHERE id=?").bind(albumId, id).run();
    return ok();
  }
  if (on("GET", "media/:id/talk")) {
    const [likes, comments] = await env.DB.batch<Record<string, unknown>>([
      env.DB.prepare("SELECT member_id FROM likes WHERE media_id=? ORDER BY created_at").bind(id),
      env.DB.prepare("SELECT id,member_id,text,voice,created_at FROM comments WHERE media_id=? ORDER BY created_at DESC LIMIT 200").bind(id),
    ]);
    return ok({ likes: likes.results.map((l) => l.member_id), comments: comments.results.reverse() });
  }
  if (on("POST", "media/:id/like")) {
    const like = (await body(req)).on === true;
    await (like
      ? env.DB.prepare("INSERT OR IGNORE INTO likes(media_id,member_id,created_at) VALUES(?,?,?)").bind(id, me.id, Date.now())
      : env.DB.prepare("DELETE FROM likes WHERE media_id=? AND member_id=?").bind(id, me.id)
    ).run();
    if (like && m.owner_id !== me.id) ctx.waitUntil(wake(env, "?", m.owner_id));
    return ok();
  }
  if (on("POST", "media/:id/comments")) {
    const words = text((await body(req)).text, "comment", 500);
    await env.DB.prepare("INSERT INTO comments(id,media_id,member_id,text,created_at) VALUES(?,?,?,?,?)").bind(crypto.randomUUID(), id, me.id, words, Date.now()).run();
    tellCommenters();
    return ok();
  }
  if (on("POST", "media/:id/voice")) { // up to a minute of speech
    const ms = Number(url.searchParams.get("ms"));
    const len = Number(req.headers.get("content-length"));
    if (!(Number.isInteger(ms) && ms > 0 && ms <= 65_000)) fail(400, "Invalid length");
    if (!(len > 0 && len <= 1_000_000) || !req.body) return fail(400, "Bad recording");
    const cid = crypto.randomUUID();
    await env.BUCKET.put(`voice/${cid}`, req.body, { httpMetadata: { contentType: "audio/mp4" } });
    await env.DB.prepare("INSERT INTO comments(id,media_id,member_id,text,voice,created_at) VALUES(?,?,?,'',?,?)").bind(cid, id, me.id, ms, Date.now()).run();
    tellCommenters();
    return ok();
  }
  if (m.owner_id !== me.id && !me.is_admin) fail(403, "Only the person who shared it can do this");
  if (on("PUT", "media/:id/part/:n")) return putPart(req, env, m, Number(arg));
  if (on("PUT", "media/:id/thumb")) {
    const len = Number(req.headers.get("content-length"));
    if (!(len > 0 && len <= 500_000) || !req.body) return fail(400, "Bad thumbnail");
    await env.BUCKET.put(`thumb/${id}`, req.body, { httpMetadata: { contentType: "image/jpeg" } });
    return ok();
  }
  if (on("POST", "media/:id/complete")) return complete(env, m);
  if (on("DELETE", "media/:id")) {
    await env.DB.prepare("UPDATE media SET deleted_at=? WHERE id=?").bind(Date.now(), id).run();
    return ok();
  }
  if (on("POST", "media/:id/restore")) {
    await env.DB.prepare("UPDATE media SET deleted_at=NULL WHERE id=?").bind(id).run();
    return ok();
  }
  return fail(404, "Not found");
}

export default {
  async fetch(req, env, ctx): Promise<Response> {
    try {
      return await route(req, env, ctx);
    } catch (e) {
      if (e instanceof HttpError) return Response.json({ error: e.message }, { status: e.status });
      console.error(JSON.stringify({ path: new URL(req.url).pathname, error: String(e) }));
      return Response.json({ error: "Server problem, try again" }, { status: 500 });
    }
  },

  // Daily at 8 in the morning, India: ring on birthdays and on the 1st (last month's video), empty trash older than 30 days, drop uploads abandoned for 6 days (R2 aborts them itself at 7).
  async scheduled(_event, env): Promise<void> {
    const now = Date.now();
    if (todayKeys(now)[0].endsWith("-01")) await wake(env, "SELECT id FROM members");
    else await wake(env, "SELECT id FROM members WHERE family_id IN (SELECT family_id FROM days WHERE date IN (SELECT value FROM json_each(?)))", JSON.stringify(todayKeys(now)));
    await env.DB.prepare("DELETE FROM invites WHERE expires_at<?").bind(now).run();
    await env.DB.prepare("DELETE FROM links WHERE expires_at<?").bind(now).run();
    const { results } = await env.DB.prepare(
      "SELECT id,upload_id FROM media WHERE deleted_at<? OR (uploaded_at IS NULL AND created_at<?) LIMIT 200",
    ).bind(now - 30 * DAY, now - 6 * DAY).all<{ id: string; upload_id: string | null }>();
    for (const m of results) {
      if (m.upload_id) await env.BUCKET.resumeMultipartUpload(`media/${m.id}`, m.upload_id).abort().catch(() => {});
      const { results: voices } = await env.DB.prepare("SELECT id FROM comments WHERE media_id=? AND voice IS NOT NULL").bind(m.id).all<{ id: string }>();
      await env.BUCKET.delete([`media/${m.id}`, `thumb/${m.id}`]);
      for (let i = 0; i < voices.length; i += 1000) await env.BUCKET.delete(voices.slice(i, i + 1000).map((v) => `voice/${v.id}`));
      await env.DB.prepare("DELETE FROM media WHERE id=?").bind(m.id).run();
    }
  },
} satisfies ExportedHandler<Env>;
