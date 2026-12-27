// Copies every family photo and video to this computer, in a folder for each album: npm run backup [-- folder] [member name]
// Run it again any time: only what is new is fetched. Nothing is ever deleted here, even when it is deleted in the app.
// Photos sent to chosen people are copied only if this member may see them.
import { execFileSync } from "node:child_process";
import { createHash, randomBytes } from "node:crypto";
import { createWriteStream, existsSync, mkdirSync, readFileSync, renameSync, rmSync, statSync, utimesSync, writeFileSync } from "node:fs";
import { homedir } from "node:os";
import { dirname, extname, join } from "node:path";
import { Readable, Transform } from "node:stream";
import { pipeline } from "node:stream/promises";
import { live } from "./address.mjs";

const [where = "--local", folder = join(homedir(), "Pictures", "Apni Gallery backup"), name] = process.argv.slice(2);
const base = where === "--remote" ? live() : (process.env.BASE ?? "http://localhost:8787");
const d1 = (sql) => execFileSync("npx", ["wrangler", "d1", "execute", "apni-gallery", where, "-y", "--command", sql], { stdio: ["ignore", "ignore", "pipe"] });

// A key that can only read, for a day, and is taken back when done
const token = randomBytes(24).toString("base64url");
const hash = createHash("sha256").update(token).digest("hex");
const who = `(SELECT id FROM members WHERE token_hash IS NOT NULL AND ${name ? `name='${name.replaceAll("'", "''")}' COLLATE NOCASE` : "is_admin=1"} ORDER BY created_at LIMIT 1)`;
const get = async (path) => {
  for (let n = 1; ; n++) {
    try {
      const r = await fetch(base + path, { headers: { authorization: `Bearer ${token}` } });
      if (r.ok) return r;
      if (r.status < 500 && r.status !== 429) throw Object.assign(new Error(`${path}: ${r.status} ${await r.text()}`), { final: true });
      throw new Error(`${path}: ${r.status}`);
    } catch (e) { if (e.final || n === 5) throw e; await new Promise((r) => setTimeout(r, 1000 * 2 ** n)); }
  }
};
const safe = (s) => s.replace(/[/\\:*?"<>|\x00-\x1f]/g, "_").replace(/^\.+|[. ]+$/g, "").slice(0, 120) || "_";

mkdirSync(folder, { recursive: true });
const index = join(folder, ".apni.json"); // photo id -> where it is
const have = existsSync(index) ? JSON.parse(readFileSync(index, "utf8")) : {};
const keep = () => { writeFileSync(index + ".new", JSON.stringify(have)); renameSync(index + ".new", index); };
const failed = [];
let fresh = 0, bytes = 0;
d1(`INSERT INTO links(token_hash,member_id,expires_at,kind) VALUES('${hash}',${who},${Date.now() + 864e5},'read')`);
try {
  const albums = Object.fromEntries((await (await get("/family")).json()).albums.map((a) => [a.id, a.name]));
  const items = [];
  for (let next = ""; next !== null; ) { const p = await (await get(`/media?${next && `before=${next}`}`)).json(); items.push(...p.items); next = p.next; }
  const taken = new Set(Object.values(have));
  const place = (m) => {
    const dir = m.album_id && albums[m.album_id] ? safe(albums[m.album_id]) : join("No album", new Date(m.taken_at + 5.5 * 36e5).toISOString().slice(0, 7));
    const file = safe(m.name), ext = extname(file), stem = file.slice(0, file.length - ext.length);
    const now = have[m.id];
    if (now && dirname(now) === dir) return now;
    for (let n = 1; ; n++) { const p = join(dir, n === 1 ? file : `${stem} (${n})${ext}`); if (!taken.has(p) && !existsSync(join(folder, p))) return p; }
  };
  const one = async (m) => {
    const to = place(m), full = join(folder, to), old = have[m.id];
    taken.add(to);
    mkdirSync(dirname(full), { recursive: true });
    const there = old && existsSync(join(folder, old)) && statSync(join(folder, old)).size === m.size;
    if (there && old === to) return;
    if (there) renameSync(join(folder, old), full);
    else {
      const part = join(folder, `.apni-${m.id}.part`), sum = createHash("sha256");
      try {
        await pipeline(Readable.fromWeb((await get(`/media/${m.id}/file`)).body), new Transform({ transform(c, _, next) { sum.update(c); next(null, c); } }), createWriteStream(part));
        if (sum.digest("hex") !== m.sha256) throw new Error("arrived damaged");
        utimesSync(part, new Date(), new Date(m.taken_at));
        renameSync(part, full);
      } finally { rmSync(part, { force: true }); }
      fresh++; bytes += m.size;
      if (process.stdout.isTTY) process.stdout.write(`\r${fresh} new, ${(bytes / 1e9).toFixed(2)} GB `);
    }
    have[m.id] = to;
    keep();
  };
  const queue = [...items];
  await Promise.all([1, 2, 3, 4].map(async () => { for (let m; (m = queue.shift()); ) await one(m).catch((e) => failed.push(`${m.name}: ${e.message}`)); }));
  console.log(`\rBacked up to ${folder}: ${items.length} in the family, ${fresh} new (${(bytes / 1e9).toFixed(2)} GB).`);
} finally { d1(`DELETE FROM links WHERE token_hash='${hash}'`); }
if (failed.length) { console.error(`${failed.length} not copied, run it again:\n${failed.slice(0, 10).join("\n")}`); process.exitCode = 1; }
