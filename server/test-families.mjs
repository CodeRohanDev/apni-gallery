// Two families on one server must never see each other, and Google sign-in must refuse bad tokens.
// Starts its own server with its own empty database: npm run test:families
import assert from "node:assert/strict";
import { execFileSync, spawn } from "node:child_process";
import { createHash, generateKeyPairSync, randomBytes, sign } from "node:crypto";
import { mkdtempSync, rmSync } from "node:fs";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { join } from "node:path";

const dir = mkdtempSync(join(tmpdir(), "families-")), B = "http://localhost:8799", AUD = "test-app";
const pair = generateKeyPairSync("rsa", { modulusLength: 2048 }), other = generateKeyPairSync("rsa", { modulusLength: 2048 });
const google = createServer((_, r) => r.end(JSON.stringify({ keys: [{ ...pair.publicKey.export({ format: "jwk" }), kid: "k1", alg: "RS256" }] }))).listen(8798);
execFileSync("npx", ["wrangler", "d1", "migrations", "apply", "apni-gallery", "--local", "--persist-to", dir], { stdio: "ignore" });
const server = spawn("npx", ["wrangler", "dev", "--port", "8799", "--inspector-port", "0", "--persist-to", dir, "--var", `GOOGLE_CLIENT_ID:${AUD}`, "--var", "GOOGLE_KEYS:http://localhost:8798/", "--var", "STORAGE_LIMIT_GB:0.00001"], { stdio: "ignore", detached: true });

const enc = (o) => Buffer.from(JSON.stringify(o)).toString("base64url");
const idToken = (sub, claims = {}, { key = pair.privateKey, head = {} } = {}) => {
  const now = Math.floor(Date.now() / 1000);
  const t = `${enc({ alg: "RS256", kid: "k1", ...head })}.${enc({ iss: "https://accounts.google.com", aud: AUD, sub, given_name: sub, iat: now, exp: now + 3600, ...claims })}`;
  return `${t}.${sign("RSA-SHA256", Buffer.from(t), key).toString("base64url")}`;
};
const call = async (method, path, token, json, raw) => {
  const r = await fetch(B + path, { method, body: raw ?? (json && JSON.stringify(json)), headers: token ? { authorization: `Bearer ${token}` } : {} });
  const b = Buffer.from(await r.arrayBuffer());
  let d; try { d = JSON.parse(b); } catch {}
  return { s: r.status, d, b };
};
const enter = (json) => call("POST", "/google", null, json);

try {
  for (let n = 0; ; n++) { try { await fetch(B + "/family"); break; } catch (e) { if (n > 60) throw e; await new Promise((r) => setTimeout(r, 500)); } }

  // Sign-in
  const good = idToken("x"), [h, c] = good.split(".");
  const now = Math.floor(Date.now() / 1000);
  for (const [why, t] of Object.entries({
    "another app": idToken("x", { aud: "other" }), "not Google": idToken("x", { iss: "https://evil.example" }), "too old": idToken("x", { exp: now - 5 }),
    "someone else's key": idToken("x", {}, { key: other.privateKey }), "unknown key": idToken("x", {}, { head: { kid: "k2" } }),
    "no signature": `${enc({ alg: "none", kid: "k1" })}.${c}.`, "other algorithm": idToken("x", {}, { head: { alg: "HS256" } }),
    "changed after signing": `${h}.${enc({ iss: "https://accounts.google.com", aud: AUD, sub: "victim", iat: now, exp: now + 3600 })}.${good.split(".")[2]}`,
    "nobody": idToken(""), "junk": "a.b.c", "more junk": "abc",
  })) assert.equal((await enter({ id_token: t, family: "F" })).s, 401, why);
  assert.equal((await call("POST", "/join", null, { code: "AAAA", name: "x" })).s, 401, "codes alone do not let anyone in here");
  assert.deepEqual((await enter({ id_token: idToken("asha") })).d, { new: true, name: "asha" }, "asks before making anything");

  // Two families, two people each
  const make = async (admin, second, name) => {
    const a = (await enter({ id_token: idToken(admin), family: name })).d.token;
    const code = (await call("POST", "/invites", a, {})).d.code;
    const b = (await enter({ id_token: idToken(second), code, name: second })).d.token;
    assert(a && b);
    assert.equal((await enter({ id_token: idToken("late"), code, name: "late" })).s, 403, "a code works once");
    const f = (await call("GET", "/family", a)).d;
    assert.equal(f.members.length, 2); assert.equal(f.family, name);
    const send = async (extra = {}, file = randomBytes(900)) => {
      const u = await call("POST", "/media", a, { sha256: createHash("sha256").update(file).digest("hex"), name: "a.jpg", mime: "image/jpeg", size: file.length, taken_at: Date.now(), ...extra });
      if (u.s !== 200 || u.d.complete) return u;
      for (const [m, p, raw] of [["PUT", "part/1", file], ["PUT", "thumb", file], ["POST", "complete"]]) assert.equal((await call(m, `/media/${u.d.id}/${p}`, a, null, raw)).s, 200);
      return u;
    };
    const album = (await call("POST", "/albums", a, { name: "Album " + name })).d.id;
    const file = Buffer.from("same photo in both families".padEnd(900));
    const media = (await send({ album_id: album }, file)).d;
    assert.equal(media.complete, false, "the same file in another family is not theirs");
    const day = (await call("POST", "/days", a, { kind: "birthday", name: "Dadi", date: "05-05" })).d.id;
    const person = (await call("POST", "/tree", a, { name: "Dadi", member_id: f.me })).d.id;
    assert.equal((await call("PUT", `/tree/${person}/photo`, a, null, file)).s, 200);
    assert.equal((await call("PUT", `/members/${f.me}/photo`, a, null, file)).s, 200);
    assert.equal((await call("POST", `/media/${media.id}/comments`, a, { text: "hello" })).s, 200);
    assert.equal((await call("POST", `/media/${media.id}/voice?ms=900`, a, null, file)).s, 200);
    const said = (await call("GET", `/media/${media.id}/talk`, b)).d.comments;
    return { a, b, name, send, me: f.me, second: f.members.find((m) => m.id !== f.me).id, album, media: media.id, day, person, voice: said.find((x) => x.voice).id, words: said.find((x) => !x.voice).id };
  };
  const A = await make("asha", "arun", "Sharma"), Z = await make("zoya", "zaid", "Khan");
  const picture = async (t) => JSON.stringify([(await call("GET", "/family", t)).d, (await call("GET", "/media", t)).d, (await call("GET", `/media/${(t === A.a ? A : Z).media}/talk`, t)).d]);
  const before = await picture(A.a);

  // The other family's admin knows every id and tries everything
  const raw = randomBytes(900), tries = [
    ["GET", `/members/${A.me}/photo`], ["PUT", `/members/${A.me}/photo`, null, raw], ["POST", "/invites", { member_id: A.second }],
    ["PATCH", `/albums/${A.album}`, { name: "mine" }], ["DELETE", `/albums/${A.album}`], ["DELETE", `/days/${A.day}`],
    ["PATCH", `/tree/${A.person}`, { name: "mine" }], ["DELETE", `/tree/${A.person}`], ["GET", `/tree/${A.person}/photo`], ["PUT", `/tree/${A.person}/photo`, null, raw],
    ["POST", "/tree", { name: "x", of: A.person, relation: "child" }], ["PATCH", `/tree/${Z.person}`, { name: "x", member_id: A.me }],
    ["GET", `/media/${A.media}/file`], ["GET", `/media/${A.media}/thumb`], ["GET", `/media/${A.media}/talk`], ["PATCH", `/media/${A.media}`, { album_id: null }],
    ["PATCH", `/media/${Z.media}`, { album_id: A.album }], ["POST", `/media/${A.media}/like`, { on: true }], ["POST", `/media/${A.media}/comments`, { text: "x" }],
    ["POST", `/media/${A.media}/voice?ms=900`, null, raw], ["PUT", `/media/${A.media}/part/1`, null, raw], ["PUT", `/media/${A.media}/thumb`, null, raw],
    ["POST", `/media/${A.media}/complete`], ["DELETE", `/media/${A.media}`], ["POST", `/media/${A.media}/restore`],
    ["DELETE", `/comments/${A.words}`], ["DELETE", `/comments/${A.voice}`], ["GET", `/comments/${A.voice}/voice`],
  ];
  for (const [m, p, json, body] of tries) { const r = await call(m, p, Z.a, json, body); assert([400, 403, 404].includes(r.s), `${m} ${p} answered ${r.s}`); }
  await call("DELETE", `/members/${A.second}`, Z.a);
  assert.equal((await call("GET", "/family", A.b)).s, 200, "an admin can't remove someone from another family");
  assert.equal((await Z.send({ viewers: [A.me] })).s, 400, "can't send to another family");
  assert.equal((await Z.send({ album_id: A.album })).s, 404);

  // Nothing of the first family shows up in any list of the second, and nothing changed
  const lists = ["/family", "/media", "/media?latest=1", `/media?owner=${A.me}`, `/media?album=${A.album}`, "/media?trash=1", "/news?since=0"];
  for (const p of lists) { const s = (await call("GET", p, Z.b)).b.toString(); for (const k of ["me", "second", "album", "media", "day", "person", "voice", "words", "name"]) assert(!s.includes(A[k]), `${p} shows ${k}`); }
  assert.equal(await picture(A.a), before, "the first family is untouched");

  // Space is counted for each family on its own
  for (let n = 0; n < 30; n++) if ((await Z.send()).s === 507) break; else assert(n < 29, "never full");
  assert.equal((await A.send()).s, 200, "one full family does not stop another");

  // A new phone, and someone who was removed
  const again = (await enter({ id_token: idToken("arun") })).d.token;
  assert.equal((await call("GET", "/family", again)).d.me, A.second); assert.equal((await call("GET", "/family", A.b)).s, 401, "old phone signed out");
  assert.equal((await call("DELETE", `/members/${A.second}`, A.a)).s, 200);
  assert.equal((await call("GET", "/family", again)).s, 401);
  assert.equal((await enter({ id_token: idToken("arun") })).d.new, true, "a removed person is not let back in, but may start again");
  console.log("families ok");
} finally { process.kill(-server.pid); google.close(); await new Promise((r) => setTimeout(r, 500)); rmSync(dir, { recursive: true, force: true }); }
