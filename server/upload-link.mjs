// Prints a web address for sending photos from an iPhone or computer: node upload-link.mjs --remote [member name]
// Works for 30 days. A new one stops that person's old one.
import { execFileSync } from "node:child_process";
import { createHash, randomBytes } from "node:crypto";
import { live } from "./address.mjs";
const [where = "--local", name] = process.argv.slice(2);
const token = randomBytes(24).toString("base64url");
const hash = createHash("sha256").update(token).digest("hex");
const who = `(SELECT id FROM members WHERE token_hash IS NOT NULL AND ${name ? `name='${name.replaceAll("'", "''")}' COLLATE NOCASE` : "is_admin=1"} ORDER BY created_at LIMIT 1)`;
const sql = `DELETE FROM links WHERE kind='send' AND member_id=${who}; INSERT INTO links(token_hash,member_id,expires_at) VALUES('${hash}',${who},${Date.now() + 30 * 864e5})`;
execFileSync("npx", ["wrangler", "d1", "execute", "apni-gallery", where, "-y", "--command", sql], { stdio: ["ignore", "ignore", "inherit"] });
console.log(`${where === "--remote" ? live() : "http://localhost:8787"}/upload#${token}`);
