// Prints a one-time admin code. First run creates the admin; later runs sign the same admin in on a new phone.
import { execFileSync } from "node:child_process";
import { createHash, randomBytes } from "node:crypto";
const chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
const code = [...randomBytes(12)].map((x) => chars[x % 32]).join("");
const hash = createHash("sha256").update(code).digest("hex");
const sql = `INSERT INTO invites(code_hash,member_id,is_admin,expires_at) VALUES('${hash}',(SELECT id FROM members WHERE is_admin=1 ORDER BY created_at LIMIT 1),1,${Date.now() + 7 * 864e5})`;
execFileSync("npx", ["wrangler", "d1", "execute", "apni-gallery", process.argv[2] ?? "--local", "-y", "--command", sql], { stdio: ["ignore", "ignore", "inherit"] });
console.log(code.match(/.{4}/g).join("-"));
