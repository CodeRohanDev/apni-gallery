// End-to-end check against a local Worker: node test.mjs (needs `wrangler dev` on :8787)
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { createHash, randomBytes } from "node:crypto";
import { mkdtempSync, readdirSync, readFileSync, rmSync, statSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
const BASE = process.env.BASE ?? "http://localhost:8787";
const call = async (method, path, { token, json, raw, headers = {} } = {}) => {
  const r = await fetch(BASE + path, { method, body: raw ?? (json && JSON.stringify(json)), headers: { ...(token && { authorization: `Bearer ${token}` }), ...headers } });
  const buf = Buffer.from(await r.arrayBuffer());
  let data; try { data = JSON.parse(buf); } catch {}
  return { s: r.status, d: data, buf, h: r.headers };
};
const code = execFileSync("node", ["admin-code.mjs", "--local"], { encoding: "utf8" }).trim();
const admin = (await call("POST", "/join", { json: { code: code.toLowerCase(), name: "Papa" } })).d.token;
assert(admin);
assert.equal((await call("POST", "/join", { json: { code, name: "X" } })).s, 403, "code is single-use");
assert.equal((await call("GET", "/media")).s, 401);
const inv = (await call("POST", "/invites", { token: admin, json: {} })).d.code;
const kid = (await call("POST", "/join", { json: { code: inv, name: "Beta" } })).d.token;
assert.equal((await call("POST", "/invites", { token: kid, json: {} })).s, 403, "only admin invites");

const file = randomBytes(8 * 1024 * 1024 + 1234);
const meta = { sha256: createHash("sha256").update(file).digest("hex"), name: "a.mp4", mime: "video/mp4", size: file.length, taken_at: Date.now() };
assert.equal((await call("POST", "/media", { token: kid, json: { ...meta, mime: "text/html" } })).s, 415);
assert.equal((await call("POST", "/media", { token: kid, json: { ...meta, size: 1e15 } })).s, 507, "storage cap");
const up = (await call("POST", "/media", { token: kid, json: meta })).d;
const P = up.part_size;
assert.equal((await call("PUT", `/media/${up.id}/part/1`, { token: kid, raw: file.subarray(0, 99) })).s, 400);
assert.equal((await call("PUT", `/media/${up.id}/part/1`, { token: kid, raw: file.subarray(0, P) })).s, 200);
assert.equal((await call("POST", `/media/${up.id}/complete`, { token: kid })).s, 409);
const again = (await call("POST", "/media", { token: kid, json: meta })).d;
assert.deepEqual([again.id, again.done], [up.id, [1]], "resumes");
assert.equal((await call("PUT", `/media/${up.id}/part/2`, { token: kid, raw: file.subarray(P) })).s, 200);
assert.equal((await call("PUT", `/media/${up.id}/thumb`, { token: kid, raw: Buffer.from("jpg") })).s, 200);
assert.equal((await call("POST", `/media/${up.id}/complete`, { token: kid })).s, 200);
assert.equal((await call("POST", "/media", { token: admin, json: meta })).d.complete, true, "dedupes");

const full = await call("GET", `/media/${up.id}/file`, { token: admin });
assert(full.buf.equals(file), "round-trips");
for (const [range, a, b] of [["bytes=10-19", 10, 20], [`bytes=${P}-`, P, file.length], ["bytes=-5", file.length - 5, file.length]]) {
  const r = await call("GET", `/media/${up.id}/file`, { token: admin, headers: { range } });
  assert.equal(r.s, 206); assert(r.buf.equals(file.subarray(a, b)), range);
  assert.equal(r.h.get("content-range"), `bytes ${a}-${b - 1}/${file.length}`);
}
const album = (await call("POST", "/albums", { token: kid, json: { name: "Diwali" } })).d;
await call("PATCH", `/media/${up.id}`, { token: kid, json: { album_id: album.id } });
const ids = async (q) => (await call("GET", `/media${q}`, { token: admin })).d.items.map((x) => x.id);
assert((await ids(`?album=${album.id}`)).includes(up.id));
assert(!(await ids(`?before=${meta.taken_at}_${up.id}`)).includes(up.id));

const mine = (await call("POST", "/media", { token: admin, json: { ...meta, sha256: "a".repeat(64), size: 3 } })).d;
assert.equal((await call("DELETE", `/media/${mine.id}`, { token: kid })).s, 403, "can't delete others' photos");
await call("DELETE", `/media/${up.id}`, { token: kid });
assert(!(await ids("")).includes(up.id)); assert((await ids("?trash=1")).includes(up.id));
await call("POST", `/media/${up.id}/restore`, { token: kid });
assert((await ids("")).includes(up.id));

const t0 = Date.now() - 60_000;
await call("POST", `/media/${up.id}/like`, { token: admin, json: { on: true } });
await call("POST", `/media/${up.id}/like`, { token: admin, json: { on: true } });
assert.equal((await call("POST", `/media/${up.id}/comments`, { token: admin, json: { text: "" } })).s, 400);
await call("POST", `/media/${up.id}/comments`, { token: admin, json: { text: "Wah!" } });
const seen = (await call("GET", "/media", { token: admin })).d.items.find((x) => x.id === up.id);
assert.deepEqual([seen.likes, seen.comments, seen.liked], [1, 1, 1], "liking twice counts once");
const talk = (await call("GET", `/media/${up.id}/talk`, { token: kid })).d;
assert.equal(talk.comments[0].text, "Wah!");
const kidNews = (await call("GET", `/news?since=${t0}`, { token: kid })).d;
assert.deepEqual([kidNews.comments.length, kidNews.likes.length, kidNews.uploads.length], [1, 1, 0], "owner hears about replies, not own upload");
const papaNews = (await call("GET", `/news?since=${t0}`, { token: admin })).d;
assert.deepEqual([papaNews.uploads[0].n, papaNews.comments.length], [1, 0]);
assert.equal((await call("GET", `/news?since=${papaNews.now}`, { token: admin })).d.uploads.length, 0, "news only once");
assert.equal((await call("PUT", "/push", { token: kid, json: { id: "" } })).s, 400);
assert.equal((await call("PUT", "/push", { token: kid, json: { id: "test-phone" } })).s, 200);
assert.equal((await call("POST", "/ring", { token: admin })).s, 200);
assert.equal((await call("DELETE", `/comments/${talk.comments[0].id}`, { token: kid })).s, 403);
assert.equal((await call("DELETE", `/comments/${talk.comments[0].id}`, { token: admin })).s, 200);

// Sent to one person only
const inv3 = (await call("POST", "/invites", { token: admin, json: {} })).d.code;
const aunt = (await call("POST", "/join", { json: { code: inv3, name: "Bua" } })).d.token;
const auntId = (await call("GET", "/family", { token: aunt })).d.me;
const small = randomBytes(500);
const smeta = { sha256: createHash("sha256").update(small).digest("hex"), name: "s.jpg", mime: "image/jpeg", size: 500, taken_at: Date.now() };
const send = async (token, extra) => {
  const u = (await call("POST", "/media", { token, json: { ...smeta, ...extra } })).d;
  if (!u.complete) { await call("PUT", `/media/${u.id}/part/1`, { token, raw: small }); await call("PUT", `/media/${u.id}/thumb`, { token, raw: Buffer.from("jpg") }); await call("POST", `/media/${u.id}/complete`, { token }); }
  return u;
};
assert.equal((await call("POST", "/media", { token: kid, json: { ...smeta, viewers: [] } })).s, 400);
assert.equal((await call("POST", "/media", { token: kid, json: { ...smeta, viewers: ["nobody"] } })).s, 400);
const secret = await send(kid, { viewers: [auntId] });
assert.equal((await send(kid, { viewers: [auntId] })).id, secret.id, "same audience dedupes");
const lists = async (token, q = "") => (await call("GET", `/media${q}`, { token })).d.items.map((x) => x.id);
assert((await lists(kid)).includes(secret.id)); assert((await lists(aunt)).includes(secret.id)); assert(!(await lists(admin)).includes(secret.id), "admin is not told either");
assert(!(await lists(admin, `?owner=${(await call("GET", "/family", { token: kid })).d.me}`)).includes(secret.id));
for (const [method, path, json] of [["GET", "file"], ["GET", "thumb"], ["GET", "talk"], ["POST", "like", { on: true }], ["POST", "comments", { text: "x" }], ["POST", "restore"]])
  assert.equal((await call(method, `/media/${secret.id}/${path}`, { token: admin, json })).s, 404, path);
assert.equal((await call("DELETE", `/media/${secret.id}`, { token: admin })).s, 404);
assert.equal((await call("PATCH", `/media/${secret.id}`, { token: admin, json: { album_id: null } })).s, 404);
assert((await call("GET", `/media/${secret.id}/file`, { token: aunt })).buf.equals(small));
assert.equal((await call("GET", `/news?since=${t0}`, { token: admin })).d.uploads[0].n, 1, "no hint of it in the news");
const open = await send(admin, {});
assert.notEqual(open.id, secret.id, "same file for everyone is a separate copy");
assert.equal((await send(aunt, {})).id, open.id);

assert.equal((await call("GET", "/media?latest=1", { token: aunt })).d.items[0].id, open.id);
assert((await call("GET", "/media?latest=1", { token: aunt })).d.items[0].taken_at > 0);

// Voice comments
const sound = randomBytes(3000);
assert.equal((await call("POST", `/media/${secret.id}/voice?ms=0`, { token: aunt, raw: sound })).s, 400);
assert.equal((await call("POST", `/media/${secret.id}/voice?ms=2100`, { token: admin, raw: sound })).s, 404);
assert.equal((await call("POST", `/media/${secret.id}/voice?ms=2100`, { token: aunt, raw: sound })).s, 200);
const said = (await call("GET", `/media/${secret.id}/talk`, { token: kid })).d.comments[0];
assert.equal(said.voice, 2100);
assert((await call("GET", `/comments/${said.id}/voice`, { token: kid })).buf.equals(sound));
assert.equal((await call("GET", `/comments/${said.id}/voice`, { token: admin })).s, 404);
assert.equal((await call("DELETE", `/comments/${said.id}`, { token: admin })).s, 403);
assert.equal((await call("DELETE", `/comments/${said.id}`, { token: aunt })).s, 200);
assert.equal((await call("GET", `/comments/${said.id}/voice`, { token: kid })).s, 404);

// Pictures of members
assert.equal((await call("PUT", `/members/${auntId}/photo`, { token: kid, raw: small })).s, 403);
assert.equal((await call("PUT", `/members/${auntId}/photo`, { token: aunt, raw: small })).s, 200);
assert.equal((await call("PUT", `/members/${auntId}/photo`, { token: admin, raw: small })).s, 200);
assert.equal((await call("PUT", "/members/nobody/photo", { token: admin, raw: small })).s, 404);
assert((await call("GET", `/members/${auntId}/photo`, { token: kid })).buf.equals(small));
assert((await call("GET", "/family", { token: kid })).d.members.find((m) => m.id === auntId).photo > 0);

// Albums and special days
assert.equal((await call("PATCH", `/albums/${album.id}`, { token: aunt, json: { name: "Diwali 2026" } })).s, 200);
assert.equal((await call("DELETE", `/albums/${album.id}`, { token: aunt })).s, 403);
assert.equal((await call("DELETE", `/albums/${album.id}`, { token: kid })).s, 200);
assert((await ids("")).includes(up.id), "photos outlive their album");
for (const date of ["02-30", "13-01", "1-1", "ab-cd"]) assert.equal((await call("POST", "/days", { token: kid, json: { kind: "birthday", name: "Dadi", date } })).s, 400, date);
const bday = (await call("POST", "/days", { token: kid, json: { kind: "birthday", name: "Dadi", date: "02-29" } })).d.id;
assert((await call("GET", "/family", { token: aunt })).d.days.some((d) => d.id === bday && d.year === null));
assert.equal((await call("DELETE", `/days/${bday}`, { token: aunt })).s, 403);
assert.equal((await call("DELETE", `/days/${bday}`, { token: admin })).s, 200);

// Upload link: sends as its member, and can do nothing else
const page = await fetch(BASE + "/upload");
assert.equal(page.status, 200); assert.match(page.headers.get("content-security-policy") ?? "", /default-src 'none'/);
const linkOf = () => execFileSync("node", ["upload-link.mjs", "--local", "Beta"], { encoding: "utf8" }).trim().split("#")[1];
const old = linkOf(), link = linkOf();
assert.equal((await call("GET", "/link", { token: old })).s, 401, "a new link stops the old one");
assert.equal((await call("GET", "/link", { token: link })).d.name, "Beta");
for (const [m, p] of [["GET", "/media"], ["GET", "/family"], ["GET", `/media/${up.id}/file`], ["GET", `/media/${up.id}/thumb`], ["DELETE", `/media/${up.id}`], ["GET", "/news"], ["POST", "/invites"]])
  assert.equal((await call(m, p, { token: link, ...(m === "POST" && { json: {} }) })).s, 403, `${m} ${p}`);
const web = randomBytes(500), trip = (await call("POST", "/albums", { token: link, json: { name: "iPhone" } })).d;
const sent = (await call("POST", "/media", { token: link, json: { sha256: createHash("sha256").update(web).digest("hex"), name: "IMG_1.HEIC", mime: "image/heic", size: 500, taken_at: 5, album_id: trip.id } })).d;
assert.equal((await call("PUT", `/media/${sent.id}/part/1`, { token: link, raw: web })).s, 200);
assert.equal((await call("PUT", `/media/${sent.id}/thumb`, { token: link, raw: small })).s, 200);
assert.equal((await call("POST", `/media/${sent.id}/complete`, { token: link })).s, 200);
assert((await ids(`?album=${trip.id}`)).includes(sent.id));

// Backup: copies everything into album folders, once
const bdir = mkdtempSync(join(tmpdir(), "backup-"));
const backup = () => execFileSync("node", ["backup.mjs", "--local", bdir, "Beta"], { encoding: "utf8" });
backup();
const files = () => readdirSync(bdir, { recursive: true }).filter((f) => !f.includes(".apni") && statSync(join(bdir, f)).isFile());
const sentFile = files().find((f) => f.startsWith("iPhone/"));
assert(readFileSync(join(bdir, sentFile)).equals(web), "backed up in its album");
const before = files().length;
await call("PATCH", `/albums/${trip.id}`, { token: kid, json: { name: "Goa: 2026" } });
assert.match(backup(), /0 new/); assert.equal(files().length, before); assert(files().some((f) => f.startsWith("Goa_ 2026/")), "follows a renamed album");
rmSync(bdir, { recursive: true });

// Family tree
const T = async (json, token = kid) => (await call("POST", "/tree", { token, json }));
const self = (await T({ name: "Beta", born: 2000, member_id: (await call("GET", "/family", { token: kid })).d.me })).d.id;
assert.equal((await T({ name: "Nobody" })).s, 400, "must be someone's relative");
assert.equal((await T({ name: "Bhai", of: self, relation: "sibling" })).s, 409, "a sibling needs a parent");
const mum = (await T({ name: "Mummy", of: self, relation: "parent" })).d.id;
const bro = (await T({ name: "Bhai", of: self, relation: "sibling" })).d.id;
const dad = (await T({ name: "Papa", of: self, relation: "parent" })).d.id;
assert.equal((await T({ name: "X", of: self, relation: "parent" })).s, 409);
const child = (await T({ name: "Chhotu", of: self, relation: "child" })).d.id;
const wife = (await T({ name: "Patni", of: self, relation: "partner" })).d.id;
let tree = Object.fromEntries((await call("GET", "/family", { token: admin })).d.tree.map((p) => [p.id, p]));
assert.deepEqual([tree[bro].parent1, tree[bro].parent2, tree[self].parent2], [mum, dad, dad], "both children get the second parent");
assert.deepEqual([tree[mum].partner, tree[dad].partner, tree[self].partner, tree[wife].partner], [dad, mum, wife, self]);
assert.deepEqual([tree[child].parent1, tree[child].parent2], [self, wife]);
assert.equal((await call("PATCH", `/tree/${mum}`, { token: aunt, json: { name: "Mummy", born: 1970, died: 1960 } })).s, 400);
assert.equal((await call("PATCH", `/tree/${mum}`, { token: aunt, json: { name: "Maa", born: 1970 } })).s, 200);
assert.equal((await call("PUT", `/tree/${mum}/photo`, { token: aunt, raw: small })).s, 200);
assert((await call("GET", `/tree/${mum}/photo`, { token: kid })).buf.equals(small));
assert.equal((await call("DELETE", `/tree/${mum}`, { token: aunt })).s, 403);
assert.equal((await call("DELETE", `/tree/${mum}`, { token: kid })).s, 200);
tree = Object.fromEntries((await call("GET", "/family", { token: admin })).d.tree.map((p) => [p.id, p]));
assert.deepEqual([tree[self].parent1, tree[self].parent2, tree[dad].partner], [null, dad, null], "links to them go too");

const fam = (await call("GET", "/family", { token: kid })).d;
const re = (await call("POST", "/invites", { token: admin, json: { member_id: fam.me } })).d.code;
const kid2 = (await call("POST", "/join", { json: { code: re } })).d.token;
assert.equal((await call("GET", "/family", { token: kid })).s, 401, "old phone signed out");
assert.equal((await call("GET", "/family", { token: kid2 })).d.me, fam.me);
await call("DELETE", `/members/${fam.me}`, { token: admin });
assert.equal((await call("GET", "/family", { token: kid2 })).s, 401, "removed member locked out");
assert.equal((await call("GET", "/link", { token: link })).s, 401, "and so is their link");

// What the page does to a photo before sending it
const { Sha256, clean } = await import("./public/photo.js");
for (const n of [0, 1, 55, 56, 63, 64, 65, 1000, 200_003]) {
  const b = randomBytes(n), h = new Sha256(); h.add(b.subarray(0, n >> 1)); h.add(b.subarray(n >> 1));
  assert.equal(h.hex(), createHash("sha256").update(b).digest("hex"), `sha256 of ${n}`);
}
{ // a small TIFF block with a date, a time zone and a place, as phones write it
  const t = Buffer.alloc(200); t.write("MM\0*", 0, "latin1"); t.writeUInt32BE(8, 4);
  const put = (at, tag, type, n, v) => { t.writeUInt16BE(tag, at); t.writeUInt16BE(type, at + 2); t.writeUInt32BE(n, at + 4); t.writeUInt32BE(v, at + 8); };
  t.writeUInt16BE(2, 8); put(10, 0x8769, 4, 1, 40); put(22, 0x8825, 4, 1, 110);
  t.writeUInt16BE(2, 40); put(42, 0x9003, 2, 20, 70); put(54, 0x9011, 2, 7, 92); t.write("2024:05:01 10:20:30\0", 70, "latin1"); t.write("+05:30\0", 92, "latin1");
  t.writeUInt16BE(1, 110); put(112, 2, 5, 3, 130); t.fill(0x77, 130, 154);
  const jpg = Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xe1, 0, 208]), Buffer.from("Exif\0\0", "latin1"), t, Buffer.from("rest")]);
  const r = await clean(new File([jpg], "a.jpg", { type: "image/jpeg", lastModified: 7 }));
  const out = Buffer.from(await r.blob.arrayBuffer());
  assert.equal(r.taken, Date.parse("2024-05-01T10:20:30+05:30")); assert.equal(out.length, jpg.length); assert(!out.includes(0x77), "place removed"); assert(out.includes("2024:05:01") && out.subarray(-4).equals(Buffer.from("rest")));
}
{ // a video with its place and date after the pictures
  const box = (name, data) => { const h = Buffer.alloc(8); h.writeUInt32BE(data.length + 8); h.write(name, 4); return Buffer.concat([h, data]); };
  const mov = Buffer.concat([box("ftyp", Buffer.from("qt  ")), box("mdat", randomBytes(3000)), box("moov", Buffer.from("..+28.6139+077.2090+216.000/..2024-05-01T10:20:30+0530.."))]);
  const r = await clean(new File([mov], "a.mov", { type: "video/quicktime", lastModified: 7 }));
  const out = Buffer.from(await r.blob.arrayBuffer());
  assert.equal(r.taken, Date.parse("2024-05-01T10:20:30+05:30")); assert.equal(out.length, mov.length); assert(!out.includes("28.6139") && out.includes("+00.0000+000.0000")); assert(out.subarray(0, 3020).equals(mov.subarray(0, 3020)));
}
console.log("server ok");
