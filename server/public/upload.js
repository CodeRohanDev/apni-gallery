import { Sha256, clean } from "./photo.js";

const $ = (id) => document.getElementById(id);
const token = location.hash.slice(1);
const items = []; // { file, li, state: "new" | "wait" | "done" | "bad", part, thumb, width, height, length }
let sending = false, album = "", lock;

class Refused extends Error { constructor(status, message) { super(message); this.status = status; } }
/** XMLHttpRequest, because fetch can't tell how much of a file has gone. */
const once = (method, path, body, onPart) => new Promise((yes, no) => {
  const x = new XMLHttpRequest();
  x.open(method, path);
  x.setRequestHeader("Authorization", `Bearer ${token}`);
  x.timeout = 300_000;
  if (onPart) x.upload.onprogress = (e) => onPart(e.loaded);
  x.onload = () => {
    let d = {};
    try { d = JSON.parse(x.responseText); } catch { /* not ours; the status says enough */ }
    x.status < 300 ? yes(d) : no(new Refused(x.status, d.error ?? "Server problem, try again"));
  };
  x.onerror = x.ontimeout = () => no(new Error("No internet. Try again."));
  x.send(body instanceof Blob ? body : body && JSON.stringify(body));
});
async function call(...a) {
  for (let n = 1; ; n++) try { return await once(...a); } catch (e) {
    if (n === 5 || (e instanceof Refused && e.status < 500 && e.status !== 429) || e.status === 507) throw e;
    await new Promise((r) => setTimeout(r, 1000 * 2 ** n));
  }
}

function dead(message) {
  $("title").textContent = "This link doesn't work";
  $("intro").textContent = message;
  $("work").hidden = $("bar").hidden = true;
}

function addAlbum(a, on) {
  const label = document.createElement("label"), radio = document.createElement("input"), name = document.createElement("span");
  radio.type = "radio"; radio.name = "album"; radio.checked = on; name.textContent = a.name;
  radio.onchange = () => { album = a.id; $("naming").hidden = true; };
  if (on) album = a.id;
  label.append(radio, name);
  $("albums").insertBefore(label, $("albums").querySelector("button"));
}

async function start() {
  if (!token) return dead("Open the full link you were sent, including the part after #.");
  let me;
  try { me = await call("GET", "/link"); } catch (e) {
    return e.status === 401 ? dead("It has expired or was replaced by a newer one. Ask for a new link.") : ($("intro").textContent = `${e.message} Then reload this page.`);
  }
  $("intro").textContent = `You're sending as ${me.name}. Everyone in the family will see these in Apni Gallery. Where they were taken is removed first.`;
  const more = document.createElement("button");
  more.type = "button"; more.className = "new"; more.textContent = "New album";
  more.onclick = () => { $("naming").hidden = false; $("newname").focus(); };
  $("albums").append(more);
  addAlbum({ id: "", name: "No album" }, true);
  me.albums.forEach((a) => addAlbum(a, false));
  $("work").hidden = false;
}

$("naming").onsubmit = async (e) => {
  e.preventDefault();
  const name = $("newname").value.trim(), button = e.target.querySelector("button");
  if (!name) return $("newname").focus();
  button.disabled = true;
  try { addAlbum(await call("POST", "/albums", { name }), true); $("newname").value = ""; $("naming").hidden = true; } catch (x) { alert(x.message); }
  button.disabled = false;
};

const KINDS = { heic: "image/heic", heif: "image/heif", jpg: "image/jpeg", jpeg: "image/jpeg", png: "image/png", webp: "image/webp", gif: "image/gif", mov: "video/quicktime", mp4: "video/mp4", m4v: "video/mp4" };
const kind = (f) => f.type || KINDS[f.name.split(".").pop().toLowerCase()] || "";
const same = (a, b) => a.name === b.name && a.size === b.size && a.lastModified === b.lastModified;

for (const input of document.querySelectorAll("input[type=file]")) {
  // An iPhone gives us nothing until every chosen file is ready, so say why nothing is happening
  let follow = false; // opened while sending: goes too, even if the rest finished before the phone was ready
  input.onclick = () => { $("ready").hidden = false; follow = sending; };
  input.oncancel = () => { $("ready").hidden = true; };
  input.onchange = () => { $("ready").hidden = true; add(input); if (follow && !sending && items.some((i) => i.state === "new")) $("go").click(); };
}
function add(input) {
  for (let file of input.files) {
    const type = kind(file);
    if (!/^(image|video)\//.test(type) || !file.size || items.some((i) => same(i.source, file))) continue;
    const source = file;
    if (!file.type) file = new File([file], file.name, { type, lastModified: file.lastModified });
    const li = document.createElement("li"), name = document.createElement("span"), x = document.createElement("button");
    name.className = "name"; name.textContent = file.name;
    x.type = "button"; x.setAttribute("aria-label", `Leave out ${file.name}`);
    const item = { source, file, li, state: "new", part: 0 };
    x.onclick = () => { items.splice(items.indexOf(item), 1); li.remove(); show(); };
    li.append(name, x);
    $("grid").append(li);
    items.push(item);
    if (sending) queue(item);
  }
  input.value = "";
  show();
  look();
}

// One small picture at a time: a phone can't hold a hundred full photos open. The same picture is sent as the thumbnail.
let looking;
const look = () => (looking ??= (async () => {
  for (let i; (i = items.find((x) => !x.seen)); ) { i.seen = true; await small(i).catch(() => {}); i.ready?.(); }
  looking = null;
})());
async function small(i) {
  const url = URL.createObjectURL(i.file), film = i.file.type.startsWith("video/");
  const it = document.createElement(film ? "video" : "img");
  try {
    await new Promise((yes, no) => {
      const late = setTimeout(() => no(new Error("too slow")), 10_000);
      const ok = () => { clearTimeout(late); yes(); };
      it.onerror = () => { clearTimeout(late); no(new Error("can't be shown")); };
      if (film) {
        it.muted = it.playsInline = true; it.preload = "auto";
        it.onloadedmetadata = () => { i.length = Number.isFinite(it.duration) ? Math.round(it.duration * 1000) : 0; i.width = it.videoWidth; i.height = it.videoHeight; it.currentTime = Math.min(0.1, it.duration / 2 || 0); };
        it.onseeked = ok;
      } else it.onload = ok;
      it.src = url;
      if (film) it.load();
    });
    const w = film ? it.videoWidth : it.naturalWidth, h = film ? it.videoHeight : it.naturalHeight, k = Math.min(1, 1000 / Math.max(w, h));
    i.width = w; i.height = h;
    const c = document.createElement("canvas");
    c.width = Math.max(1, Math.round(w * k)); c.height = Math.max(1, Math.round(h * k));
    c.getContext("2d").drawImage(it, 0, 0, c.width, c.height);
    for (const q of [0.82, 0.6, 0.35]) {
      i.thumb = await new Promise((r) => c.toBlob(r, "image/jpeg", q));
      if (i.thumb?.size <= 490_000) break;
    }
    c.width = c.height = 0; // Safari keeps the memory otherwise
    const img = new Image();
    img.alt = i.file.name; img.src = URL.createObjectURL(i.thumb);
    i.li.querySelector(".name").replaceWith(img);
  } finally {
    if (film) { it.removeAttribute("src"); it.load(); }
    URL.revokeObjectURL(url);
  }
}

const plural = (n) => (n === 1 ? "1 item" : `${n} items`);
function show() {
  const left = items.filter((i) => i.state !== "done"), bad = items.filter((i) => i.state === "bad").length, done = items.length - left.length;
  $("first").hidden = items.length > 0; $("chosen").hidden = $("bar").hidden = !items.length;
  $("count").textContent = `${plural(items.length)} chosen`;
  const begun = sending || done + bad > 0;
  $("words").hidden = document.querySelector(".track").hidden = !begun;
  const all = items.reduce((s, i) => s + i.file.size, 0), gone = items.reduce((s, i) => s + i.file.size * (i.state === "done" ? 1 : i.part), 0);
  document.querySelector(".track i").style.width = `${all ? (100 * gone) / all : 0}%`;
  $("words").textContent = sending ? `${done} of ${items.length} sent. Keep this page open. Photos you add now are sent too.` : !left.length ? `All ${items.length} sent. You can find them in the Family tab.` : `${done} of ${items.length} sent, ${left.length} left.`;
  $("go").hidden = sending;
  $("go").textContent = !left.length ? "Send more photos" : bad ? `Try the other ${left.length} again` : `Send ${plural(left.length)}`;
}
function mark(i, state, why) {
  i.state = state;
  i.li.className = state;
  i.li.querySelector("button")?.remove();
  i.li.querySelector("p")?.remove();
  let ring = i.li.querySelector("svg");
  if (state === "wait" && !ring) {
    i.li.insertAdjacentHTML("beforeend", '<svg aria-hidden="true"><rect pathLength="1"/><rect pathLength="1"/></svg>');
  } else if (state !== "wait") ring?.remove();
  if (why) { const p = document.createElement("p"); p.textContent = why; i.li.append(p); }
}
function progress(i, part) {
  i.part = part;
  const r = i.li.querySelector("rect + rect");
  if (r) r.style.strokeDasharray = `${part} 1`;
  show();
}

async function send(i) {
  if (!i.seen) await new Promise((r) => { i.ready = r; look(); });
  const { blob, taken } = await clean(i.file);
  const sum = new Sha256();
  for (let at = 0; at < blob.size; at += 4 << 20) sum.add(new Uint8Array(await blob.slice(at, at + (4 << 20)).arrayBuffer()));
  const up = await call("POST", "/media", { sha256: sum.hex(), name: i.file.name.slice(-255), mime: i.file.type, size: blob.size, width: i.width ?? 0, height: i.height ?? 0, duration: i.length ?? 0, taken_at: taken, album_id: i.album || null });
  if (up.complete) return;
  if (i.thumb) await call("PUT", `/media/${up.id}/thumb`, i.thumb);
  for (let n = 1, at = 0; at < blob.size; n++, at += up.part_size) {
    if (!up.done.includes(n)) await call("PUT", `/media/${up.id}/part/${n}`, blob.slice(at, at + up.part_size), (sent) => progress(i, Math.min(1, (at + sent) / blob.size)));
  }
  await call("POST", `/media/${up.id}/complete`);
}

const awake = async () => { try { lock = await navigator.wakeLock?.request("screen"); } catch { /* low battery; the page says to keep it open */ } };
document.addEventListener("visibilitychange", () => { if (sending && !document.hidden) awake(); });
addEventListener("beforeunload", (e) => { if (sending) e.preventDefault(); });

const queue = (i) => { i.album = album; i.part = 0; mark(i, "wait"); };
$("go").onclick = async () => {
  if (items.every((i) => i.state === "done")) {
    for (const i of items) { const img = i.li.querySelector("img"); if (img) URL.revokeObjectURL(img.src); i.li.remove(); }
    items.length = 0; show(); scrollTo({ top: 0 });
    return;
  }
  sending = true; awake();
  items.filter((i) => i.state !== "done").forEach(queue);
  show();
  let sent = 0, stop = null;
  const next = () => items.find((i) => i.state === "wait" && !i.busy);
  while (next()) await Promise.all([1, 2, 3].map(async () => { // again if some were added as the last one finished
    for (let i; (i = next()); i.busy = false, show()) {
      i.busy = true;
      if (stop) { mark(i, "bad", stop); continue; }
      try { await send(i); mark(i, "done"); sent++; } catch (e) {
        i.part = 0;
        // What is wrong with one file doesn't stop the rest; a full or closed family does
        if (e.status === 507 || e.status === 401) stop = e.status === 401 ? "This link has expired" : e.message;
        mark(i, "bad", stop ?? (e.name === "NotReadableError" ? "Can't be read. Choose it again." : e.message));
      }
    }
  }));
  sending = false; lock?.release(); show();
  if (sent) await call("POST", "/ring").catch(() => {});
};

start();
