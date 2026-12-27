// What happens to a photo or video before it is sent. No page code here, so test.mjs can run it too.

const K = new Uint32Array(64), START = new Uint32Array(8);
for (let n = 2, i = 0; i < 64; n++) {
  let prime = true;
  for (let d = 2; d * d <= n; d++) if (n % d === 0) prime = false;
  if (!prime) continue;
  const part = (x) => (x - Math.floor(x)) * 2 ** 32;
  if (i < 8) START[i] = part(Math.sqrt(n));
  K[i++] = part(Math.cbrt(n));
}
/** Piece by piece, because the browser's own can only take a whole file, and a long video doesn't fit in memory. */
export class Sha256 {
  #h = START.slice(); #w = new Uint32Array(64); #rest = new Uint8Array(64); #n = 0; #size = 0;
  add(b) {
    this.#size += b.length;
    let i = 0;
    if (this.#n) {
      i = Math.min(64 - this.#n, b.length);
      this.#rest.set(b.subarray(0, i), this.#n); this.#n += i;
      if (this.#n < 64) return;
      this.#block(this.#rest, 0); this.#n = 0;
    }
    for (; i + 64 <= b.length; i += 64) this.#block(b, i);
    this.#rest.set(b.subarray(i)); this.#n = b.length - i;
  }
  hex() {
    const size = this.#size, end = new Uint8Array((this.#n < 56 ? 64 : 128) - this.#n);
    end[0] = 128;
    const v = new DataView(end.buffer);
    v.setUint32(end.length - 8, Math.floor(size / 2 ** 29)); v.setUint32(end.length - 4, (size * 8) >>> 0);
    this.add(end);
    return [...this.#h].map((x) => x.toString(16).padStart(8, "0")).join("");
  }
  #block(p, at) {
    const w = this.#w, s = this.#h;
    for (let i = 0; i < 16; i++, at += 4) w[i] = (p[at] << 24) | (p[at + 1] << 16) | (p[at + 2] << 8) | p[at + 3];
    for (let i = 16; i < 64; i++) {
      const x = w[i - 15], y = w[i - 2];
      w[i] = w[i - 16] + w[i - 7] + (((x >>> 7) | (x << 25)) ^ ((x >>> 18) | (x << 14)) ^ (x >>> 3)) + (((y >>> 17) | (y << 15)) ^ ((y >>> 19) | (y << 13)) ^ (y >>> 10));
    }
    let [a, b, c, d, e, f, g, h] = s;
    for (let i = 0; i < 64; i++) {
      const t = (h + (((e >>> 6) | (e << 26)) ^ ((e >>> 11) | (e << 21)) ^ ((e >>> 25) | (e << 7))) + ((e & f) ^ (~e & g)) + K[i] + w[i]) | 0;
      const u = ((((a >>> 2) | (a << 30)) ^ ((a >>> 13) | (a << 19)) ^ ((a >>> 22) | (a << 10))) + ((a & b) ^ (a & c) ^ (b & c))) | 0;
      h = g; g = f; f = e; e = (d + t) | 0; d = c; c = b; b = a; a = (t + u) | 0;
    }
    s[0] += a; s[1] += b; s[2] += c; s[3] += d; s[4] += e; s[5] += f; s[6] += g; s[7] += h;
  }
}

const letters = (b) => new TextDecoder("latin1").decode(b);
const time = (day, clock, zone) => Date.parse(`${day}T${clock}${zone ?? ""}`); // no zone: this device's

/** Takes out where it was taken, as the app does, without changing the length; and finds when. */
export async function clean(file) {
  const found = file.type.startsWith("video/") ? await video(file) : await photo(file);
  return { blob: found.blob, taken: Number.isFinite(found.taken) ? found.taken : file.lastModified };
}

async function photo(file) {
  const b = new Uint8Array(await file.arrayBuffer());
  let taken, changed = false;
  // JPEG and HEIC both keep the details behind this mark, HEIC anywhere in the file
  for (let i = b.indexOf(0x45); i >= 0 && i < b.length - 14; i = b.indexOf(0x45, i + 1)) {
    if (b[i + 1] !== 0x78 || b[i + 2] !== 0x69 || b[i + 3] !== 0x66 || b[i + 4] || b[i + 5]) continue;
    const t = b.subarray(i + 6), order = letters(t.subarray(0, 2));
    if (order !== "II" && order !== "MM") continue;
    try {
      const r = details(t, order === "II");
      taken ??= r.taken; changed ||= r.changed;
    } catch (e) { if (!(e instanceof RangeError)) throw e; } // cut short or damaged
  }
  return { blob: changed ? new Blob([b], { type: file.type }) : file, taken };
}
function details(t, little) {
  const v = new DataView(t.buffer, t.byteOffset, t.byteLength), sizes = [0, 1, 1, 2, 4, 8, 1, 1, 2, 4, 8, 4, 8];
  const list = (at) => Array.from({ length: v.getUint16(at, little) }, (_, i) => {
    const e = at + 2 + 12 * i, size = (sizes[v.getUint16(e + 2, little)] ?? 1) * v.getUint32(e + 4, little);
    return { e, tag: v.getUint16(e, little), size, at: size > 4 ? v.getUint32(e + 8, little) : e + 8, value: () => v.getUint32(e + 8, little) };
  });
  const first = list(v.getUint32(4, little)), get = (l, tag) => l.find((x) => x.tag === tag);
  const words = (x) => x && letters(t.subarray(x.at, x.at + x.size)).replace(/\0.*$/s, "");
  const more = get(first, 0x8769), exif = more ? list(more.value()) : [];
  const [, day, clock] = /^(\d{4}:\d\d:\d\d) (\d\d:\d\d:\d\d)/.exec(words(get(exif, 0x9003)) ?? words(get(first, 0x0132)) ?? "") ?? [];
  const zone = /^[+-]\d\d:\d\d$/.exec(words(get(exif, 0x9011)) ?? "")?.[0];
  const place = get(first, 0x8825);
  if (place) {
    const at = place.value();
    for (const x of list(at)) { t.fill(0, x.at, x.at + x.size); t.fill(0, x.e, x.e + 12); }
    v.setUint16(at, 0, little);
  }
  return { taken: day && time(day.replaceAll(":", "-"), clock, zone), changed: !!place };
}

async function video(file) {
  for (let at = 0; at + 8 <= file.size;) {
    const v = new DataView(await file.slice(at, at + 16).arrayBuffer());
    let size = v.getUint32(0);
    const name = String.fromCharCode(v.getUint8(4), v.getUint8(5), v.getUint8(6), v.getUint8(7));
    if (size === 1 && v.byteLength === 16) size = Number(v.getBigUint64(8)); else if (size === 0) size = file.size - at;
    if (size < 8) break; // not a video file we know
    if (name === "moov" && size < 100e6) {
      const b = new Uint8Array(await file.slice(at, at + size).arrayBuffer()), s = letters(b);
      let changed = false, taken;
      for (const m of s.matchAll(/[+-]\d\d\.\d{2,}[+-]\d{3}\.\d{2,}/g)) {
        changed = true;
        for (let i = m.index; i < m.index + m[0].length; i++) if (b[i] >= 48 && b[i] <= 57) b[i] = 48;
      }
      const d = /(\d{4}-\d\d-\d\d)T(\d\d:\d\d:\d\d)([+-]\d\d):?(\d\d)/.exec(s), head = s.indexOf("mvhd");
      if (d) taken = time(d[1], d[2], `${d[3]}:${d[4]}`);
      else if (head >= 0 && head + 16 <= b.length) {
        const h = new DataView(b.buffer, head + 4), since1904 = h.getUint8(0) === 1 ? Number(h.getBigUint64(4)) : h.getUint32(4);
        if (since1904 > 2_082_844_800) taken = (since1904 - 2_082_844_800) * 1000;
      }
      return { blob: changed ? new Blob([file.slice(0, at), b, file.slice(at + size)], { type: file.type }) : file, taken };
    }
    at += size;
  }
  return { blob: file };
}
