// Memuat MediaPipe Hand Landmarker dan menjaga identitas tiap tangan antar-frame.
import { HandLandmarker } from "../vendor/mediapipe/vision_bundle.mjs";
import { readHand, nameGesture } from "./gestures.js";

const BASE = new URL("../vendor/mediapipe/", import.meta.url).href;
const FILES = { wasm: ["vision_wasm_internal.wasm", 13793926], model: ["hand_landmarker.task", 7819105] };

async function download(onProgress) {
  const total = FILES.wasm[1] + FILES.model[1];
  let done = 0;
  const get = async ([name]) => {
    const res = await fetch(BASE + name);
    if (!res.ok) throw new Error(`Gagal memuat ${name} (${res.status})`);
    const chunks = [];
    for (const reader = res.body.getReader(); ;) {
      const { done: end, value } = await reader.read();
      if (end) break;
      chunks.push(value);
      done += value.length;
      onProgress(Math.min(1, done / total));
    }
    return new Blob(chunks, { type: "application/wasm" });
  };
  const [wasm, model] = await Promise.all([get(FILES.wasm), get(FILES.model)]);
  return { wasm: URL.createObjectURL(wasm), model: new Uint8Array(await model.arrayBuffer()) };
}

/** Filter One Euro: halus saat tangan diam, tetap sigap saat bergerak cepat. */
class Smooth {
  constructor() { this.x = null; this.dx = 0; }
  next(v, dt) {
    if (this.x === null) return (this.x = v);
    const a = (hz) => 1 / (1 + 1 / (2 * Math.PI * hz * dt));
    this.dx += a(1) * ((v - this.x) / dt - this.dx);
    this.x += a(1.6 + 9 * Math.abs(this.dx)) * (v - this.x);
    return this.x;
  }
}

const HOLD_MS = 140;   // tangan yang hilang sekejap tetap ditampilkan
const STABLE_MS = 90;  // gestur baru harus bertahan selama ini

export class HandTracker {
  tracks = [];
  #lm; #files; #cpu = false; #last = 0;

  async load(onProgress = () => {}) {
    if (this.#lm) return;
    this.#files ??= await download(onProgress);
    try { await this.#create("GPU"); }
    catch (e) { console.warn("GPU tidak bisa dipakai, pindah ke CPU", e); await this.#create("CPU"); }
  }

  async #create(delegate) {
    this.#cpu = delegate === "CPU";
    this.#lm = await HandLandmarker.createFromOptions(
      { wasmLoaderPath: BASE + "vision_wasm_internal.js", wasmBinaryPath: this.#files.wasm },
      {
        baseOptions: { modelAssetBuffer: this.#files.model.slice(), delegate },
        runningMode: "VIDEO", numHands: 2,
        minHandDetectionConfidence: 0.55, minHandPresenceConfidence: 0.55, minTrackingConfidence: 0.5,
      });
  }

  reset() { this.tracks = []; }

  /** Proses satu frame. Mengembalikan daftar tangan yang sedang terlihat. */
  update(video, now) {
    if (!this.#lm) return this.tracks;
    now = Math.max(now, this.#last + 1); // MediaPipe menuntut waktu yang selalu naik
    let res;
    try { res = this.#lm.detectForVideo(video, now); }
    catch (e) {
      if (this.#cpu) throw e;
      console.warn("Deteksi GPU gagal, pindah ke CPU", e);
      this.#lm = null;
      this.#create("CPU").catch((err) => console.error(err));
      return this.tracks;
    }
    const dt = Math.min(0.2, (now - this.#last) / 1000);
    this.#last = now;

    // Pasangkan tiap tangan baru dengan tangan lama yang paling dekat.
    const pairs = [];
    res.landmarks.forEach((lm, n) => this.tracks.forEach((t) =>
      pairs.push({ n, t, d: Math.hypot(lm[9].x - t.points[9].x, lm[9].y - t.points[9].y) })));
    pairs.sort((a, b) => a.d - b.d);
    const owner = new Map(), used = new Set();
    for (const { n, t, d } of pairs) {
      if (d < 0.25 && !owner.has(n) && !used.has(t)) { owner.set(n, t); used.add(t); }
    }

    res.landmarks.forEach((lm, n) => {
      let t = owner.get(n);
      if (!t) {
        t = { filters: Array.from({ length: 42 }, () => new Smooth()), side: 0, pinching: false, pinchAt: -1e9, born: now };
        this.tracks.push(t);
      }
      t.points = lm.map((p, i) => ({ x: t.filters[i * 2].next(p.x, dt), y: t.filters[i * 2 + 1].next(p.y, dt) }));
      const h = res.handedness[n][0];
      t.side = t.side * 0.85 + (h.categoryName === "Right" ? 1 : -1) * h.score;
      t.right = t.side > 0;

      const shape = readHand(res.worldLandmarks[n], t.pinching);
      if (shape.pinching && !t.pinching) t.pinchAt = now;
      Object.assign(t, shape);
      const name = nameGesture(shape, lm);
      if (name !== t.nextName) { t.nextName = name; t.nextAt = now; }
      if (!t.gesture || now - t.nextAt >= STABLE_MS) { t.gesture = name; t.fingers = shape.count; }
      t.seen = now;
    });
    this.tracks = this.tracks.filter((t) => now - t.seen < HOLD_MS);
    if (this.tracks.length > 2) this.tracks = this.tracks.sort((a, b) => b.seen - a.seen).slice(0, 2);
    return this.tracks;
  }
}
