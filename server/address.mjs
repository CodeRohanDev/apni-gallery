// The address of your live server: APNI_URL, or the one line in server-url.txt (not in git)
import { readFileSync } from "node:fs";
export function live() {
  try { return (process.env.APNI_URL ?? readFileSync(new URL("server-url.txt", import.meta.url), "utf8")).trim().replace(/\/+$/, ""); }
  catch { throw new Error("Put your server's address (https://...workers.dev) in server/server-url.txt"); }
}
