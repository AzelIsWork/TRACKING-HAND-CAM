// Menggambar kamera dan HUD ke kanvas. Semua ada di kanvas supaya ikut terekam.
// Satuan di sini piksel CSS; app.js yang mengatur skala resolusinya.

const CYAN = "95,227,255", GOLD = "255,200,87", INK = "#e4f8ff", MUTED = "#a9d3e0";
const FONT = '"Chakra Petch", system-ui, sans-serif';
const TAU = Math.PI * 2;
const BONES = [[0, 1, 2, 3, 4], [0, 5, 6, 7, 8], [9, 10, 11, 12], [13, 14, 15, 16], [0, 17, 18, 19, 20], [5, 9, 13, 17]];
const TIPS = [4, 8, 12, 16, 20];

const rgba = (c, a) => `rgba(${c},${a})`;
const mid = (a, b) => ({ x: (a.x + b.x) / 2, y: (a.y + b.y) / 2 });
const gap = (a, b) => Math.hypot(a.x - b.x, a.y - b.y);

/** Pemetaan video -> layar: memenuhi layar, dipotong seperlunya, dicermin bila perlu. */
export function fit(vw, vh, W, H, mirror) {
  const s = Math.max(W / vw, H / vh), w = vw * s, h = vh * s, x = (W - w) / 2, y = (H - h) / 2;
  return { x, y, w, h, mirror, map: (p) => ({ x: mirror ? W - (x + p.x * w) : x + p.x * w, y: y + p.y * h }) };
}

export function drawCamera(c, video, f, W, H) {
  c.save();
  if (f.mirror) { c.translate(W, 0); c.scale(-1, 1); }
  c.drawImage(video, f.x, f.y, f.w, f.h);
  c.restore();
  c.fillStyle = "rgba(2,14,24,.34)"; // digelapkan agar garis HUD menonjol
  c.fillRect(0, 0, W, H);
}

function arc(c, o, r, from, to, color, width) {
  c.beginPath(); c.arc(o.x, o.y, r, from, to);
  c.strokeStyle = color; c.lineWidth = width; c.stroke();
}

function text(c, s, x, y, size, color, align = "left", weight = 500) {
  c.font = `${weight} ${size}px ${FONT}`;
  c.textAlign = align; c.textBaseline = "alphabetic"; c.fillStyle = color;
  c.fillText(s, x, y);
}

/** Kerangka, sendi, dan cincin telapak. `pts` sudah dalam koordinat layar. */
export function drawHand(c, pts, hand, now, still = false) {
  const palm = Math.max(gap(pts[0], pts[9]), gap(pts[5], pts[17]) * 1.2);
  const o = mid(pts[0], pts[9]);
  const line = Math.max(1.6, Math.min(4, palm / 38));
  c.save();
  c.lineCap = c.lineJoin = "round";

  // Cincin telapak: mengikuti arah tangan, busur tebalnya = seberapa terbuka tangan.
  const aim = Math.atan2(pts[9].y - pts[0].y, pts[9].x - pts[0].x);
  const R = palm * 0.62, spin = still ? 0 : now / 2600;
  arc(c, o, R, 0, TAU, rgba(CYAN, .22), 1);
  arc(c, o, R * .92, aim - Math.PI * hand.openness, aim + Math.PI * hand.openness, rgba(CYAN, .85), line * 1.1);
  for (let i = 0; i < 3; i++) arc(c, o, R * 1.12, spin + i * TAU / 3, spin + i * TAU / 3 + .9, rgba(CYAN, .55), line * .6);
  c.beginPath();
  for (let i = 0; i < 48; i++) {
    const a = aim + i * TAU / 48, r1 = R * 1.2, r2 = R * (i % 12 ? 1.25 : 1.34);
    c.moveTo(o.x + Math.cos(a) * r1, o.y + Math.sin(a) * r1);
    c.lineTo(o.x + Math.cos(a) * r2, o.y + Math.sin(a) * r2);
  }
  c.strokeStyle = rgba(CYAN, .4); c.lineWidth = 1; c.stroke();

  // Kerangka: garis lebar transparan jadi pendar, lalu garis inti yang tajam.
  c.beginPath();
  for (const b of BONES) b.forEach((i, n) => c[n ? "lineTo" : "moveTo"](pts[i].x, pts[i].y));
  for (const [w, col] of [[6, rgba(CYAN, .1)], [3, rgba(CYAN, .22)], [1, rgba(CYAN, 1)]]) {
    c.lineWidth = line * w; c.strokeStyle = col; c.stroke();
  }
  pts.forEach((p, i) => {
    const tip = TIPS.indexOf(i);
    c.beginPath(); c.arc(p.x, p.y, line * (tip < 0 ? 1.25 : 1.5), 0, TAU);
    c.fillStyle = "#fff"; c.fill();
    if (tip >= 0) {
      arc(c, p, line * 4, 0, TAU, rgba(CYAN, hand.up[tip] ? .95 : .3), line * .6);
      if (hand.up[tip]) arc(c, p, line * 5.6, spin * 3, spin * 3 + 1.6, rgba(CYAN, .7), line * .6);
    }
  });

  // Cubit: garis jempol-telunjuk menguat saat mendekat, emas saat bertemu.
  const near = Math.max(0, Math.min(1, (1.1 - hand.gap) / .78));
  if (hand.pinching || near > .2) {
    const m = mid(pts[4], pts[8]);
    c.setLineDash([line * 2, line * 2.4]);
    c.beginPath(); c.moveTo(pts[4].x, pts[4].y); c.lineTo(pts[8].x, pts[8].y);
    c.strokeStyle = rgba(GOLD, near); c.lineWidth = line * .8; c.stroke();
    c.setLineDash([]);
    if (hand.pinching) {
      const r = palm * .2;
      const g = c.createRadialGradient(m.x, m.y, 0, m.x, m.y, r * 1.5);
      g.addColorStop(0, rgba(GOLD, .75)); g.addColorStop(1, rgba(GOLD, 0));
      c.fillStyle = g; c.beginPath(); c.arc(m.x, m.y, r * 1.5, 0, TAU); c.fill();
      arc(c, m, r, 0, TAU, rgba(GOLD, 1), line);
      const age = (now - hand.pinchAt) / 420;
      if (age < 1 && !still) arc(c, m, r + age * palm * .7, 0, TAU, rgba(GOLD, 1 - age), line * (1.6 - age));
    }
  }
  c.restore();
  return { o, R: R * 1.34 };
}

/** Label info di dekat tangan. `taken` = kotak yang sudah terpakai. */
function drawTag(c, hand, pts, ring, xy, W, H, taken) {
  const w = 188, h = 76, pad = 12;
  const top = 64, bottom = H - 92 - h;
  const xs = pts.map((p) => p.x), ys = pts.map((p) => p.y);
  const L = Math.min(...xs, ring.o.x - ring.R), Rr = Math.max(...xs, ring.o.x + ring.R);
  const T = Math.min(...ys, ring.o.y - ring.R), B = Math.max(...ys, ring.o.y + ring.R);
  const cx = ring.o.x - w / 2;
  const clampX = (x) => Math.max(pad, Math.min(W - w - pad, x));
  const clampY = (y) => Math.max(top, Math.min(bottom, y));
  // Coba atas, bawah, lalu samping; ambil tempat yang paling sedikit menutupi.
  const cover = (x, y, b) => Math.max(0, Math.min(x + w, b[2]) - Math.max(x, b[0])) * Math.max(0, Math.min(y + h, b[3]) - Math.max(y, b[1]));
  const spots = [[cx, T - h - 30], [cx, B + 30], [L - w - 30, ring.o.y - h / 2], [Rr + 30, ring.o.y - h / 2]]
    .map(([x, y], i) => { x = clampX(x); y = clampY(y);
      return { x, y, cost: cover(x, y, [L, T, Rr, B]) + taken.reduce((s, b) => s + cover(x, y, b) * 4, 0) + i + (hand.spot === i ? -600 : 0), i }; })
    .sort((a, b) => a.cost - b.cost);
  hand.spot = spots[0].i;
  // Posisi label dihaluskan supaya tidak melompat.
  const to = spots[0];
  hand.tag = hand.tag ? { x: hand.tag.x + (to.x - hand.tag.x) * .25, y: hand.tag.y + (to.y - hand.tag.y) * .25 } : { x: to.x, y: to.y };
  const { x, y } = hand.tag;
  taken.push([x, y, x + w, y + h]);

  const color = hand.pinching ? GOLD : CYAN;
  c.beginPath(); c.moveTo(x + 12, y); c.lineTo(x + w, y); c.lineTo(x + w, y + h - 12); c.lineTo(x + w - 12, y + h); c.lineTo(x, y + h); c.lineTo(x, y + 12); c.closePath();
  c.fillStyle = "rgba(3,16,26,.78)"; c.fill();
  c.strokeStyle = rgba(color, .7); c.lineWidth = 1; c.stroke();
  text(c, hand.right ? "Tangan kanan" : "Tangan kiri", x + 14, y + 20, 13, MUTED);
  text(c, hand.gesture, x + 14, y + 42, 18, hand.pinching ? rgba(GOLD, 1) : INK, "left", 600);
  text(c, `${hand.fingers} jari`, x + 14, y + 63, 13, MUTED);
  text(c, `${xy.x}, ${xy.y}`, x + w - 14, y + 63, 13, MUTED, "right");
}

export function drawFrame(c, W, H, tracks, f, video, now, fps, still) {
  const taken = [];
  const items = tracks.map((t) => {
    const pts = t.points.map(f.map);
    return { t, pts, ring: drawHand(c, pts, t, now, still) };
  });
  for (const { t, pts, ring } of items) {
    // Koordinat ujung telunjuk dalam piksel video, searah dengan yang terlihat.
    const p = t.points[8];
    const xy = { x: Math.round((f.mirror ? 1 - p.x : p.x) * video.videoWidth), y: Math.round(p.y * video.videoHeight) };
    drawTag(c, t, pts, ring, xy, W, H, taken);
  }

  // Bingkai sudut
  const m = 12, s = 26;
  c.beginPath();
  for (const [x, y, a, b] of [[m, m, 1, 1], [W - m, m, -1, 1], [m, H - m, 1, -1], [W - m, H - m, -1, -1]]) {
    c.moveTo(x + a * s, y); c.lineTo(x, y); c.lineTo(x, y + b * s);
  }
  c.strokeStyle = rgba(CYAN, .8); c.lineWidth = 2; c.stroke();

  // Baris status
  const g = c.createLinearGradient(0, 0, 0, 72);
  g.addColorStop(0, "rgba(3,9,15,.7)"); g.addColorStop(1, "rgba(3,9,15,0)");
  c.fillStyle = g; c.fillRect(0, 0, W, 72);
  c.beginPath(); c.arc(30, 35, 4, 0, TAU); c.fillStyle = tracks.length ? rgba(CYAN, 1) : rgba(GOLD, 1); c.fill();
  text(c, `${tracks.length ? "Melacak" : "Mencari"}  ${fps} fps`, 42, 40, 15, INK, "left", 600);
  text(c, `Tangan ${tracks.length}   Titik ${tracks.length * 21}`, W - 28, 40, 15, INK, "right", 600);

  if (!tracks.length) {
    const o = { x: W / 2, y: H / 2 }, r = Math.min(W, H) * .2, a = still ? 0 : now / 900;
    arc(c, o, r, 0, TAU, rgba(CYAN, .25), 1);
    arc(c, o, r, a, a + 1.4, rgba(CYAN, .9), 3);
    arc(c, o, r * .82, -a, -a + .8, rgba(CYAN, .6), 2);
    text(c, "Arahkan tangan ke kamera", o.x, o.y + r + 32, 16, INK, "center", 600);
  }
}

// Tangan contoh untuk layar awal (bukan data kamera).
const SAMPLE = [[50, 96], [36, 88], [25, 76], [17, 65], [10, 56], [37, 54], [33, 36], [31, 24], [29, 13], [48, 51], [47, 31], [46, 18], [46, 6], [59, 53], [61, 35], [62, 23], [63, 12], [69, 59], [75, 46], [79, 37], [82, 28]];
export function drawIdle(c, W, H, now, still) {
  c.fillStyle = "#03090f"; c.fillRect(0, 0, W, H);
  const size = Math.min(W * .86, H * .56), x0 = (W - size) / 2, y0 = Math.max(20, H * .3 - size / 2);
  const o = { x: W / 2, y: y0 + size * .55 };
  const g = c.createRadialGradient(o.x, o.y, 0, o.x, o.y, size);
  g.addColorStop(0, "rgba(20,110,140,.5)"); g.addColorStop(1, "rgba(3,9,15,0)");
  c.fillStyle = g; c.fillRect(0, 0, W, H);
  const sway = still ? 0 : Math.sin(now / 1400) * .05, cs = Math.cos(sway), sn = Math.sin(sway);
  const pts = SAMPLE.map(([x, y]) => {
    const dx = (x / 100 - .5) * size, dy = (y / 100 - .55) * size;
    return { x: o.x + dx * cs - dy * sn, y: o.y + dx * sn + dy * cs };
  });
  drawHand(c, pts, { openness: .9, up: [1, 1, 1, 1, 1], gap: 2, pinching: false, pinchAt: 0 }, now, still);
}
