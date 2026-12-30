// Membaca bentuk tangan dari 21 titik.
// Nomor titik: 0 pergelangan, 1-4 jempol, 5-8 telunjuk, 9-12 tengah,
// 13-16 manis, 17-20 kelingking. Ujung jari = 4, 8, 12, 16, 20.

const sub = (a, b) => [a.x - b.x, a.y - b.y, a.z - b.z];
const len = (v) => Math.hypot(...v);
const dist = (a, b) => len(sub(a, b));

/** Sudut belok (derajat) di titik b pada jalur a -> b -> c. 0 = lurus. */
function bend(a, b, c) {
  const u = sub(b, a), v = sub(c, b);
  const cos = (u[0] * v[0] + u[1] * v[1] + u[2] * v[2]) / (len(u) * len(v) || 1);
  return Math.acos(Math.max(-1, Math.min(1, cos))) * 180 / Math.PI;
}

// Batas cubit dibuat dua tingkat supaya status tidak berkedip di ambang batas.
const PINCH_TOUCH = 0.25; // pasti bersentuhan
const PINCH_ON = 0.38;    // hampir bersentuhan, asalkan telunjuk menekuk
const PINCH_OFF = 0.52;

/**
 * @param {{x,y,z}[]} w  titik tangan dalam meter (worldLandmarks)
 * @param {boolean} wasPinching  status cubit di frame sebelumnya
 */
export function readHand(w, wasPinching = false) {
  const palm = dist(w[0], w[9]) || 1e-6;

  // Empat jari: lurus bila sendi tengahnya tidak banyak menekuk
  // dan ujungnya lebih jauh dari pergelangan daripada sendi itu.
  const curls = [5, 9, 13, 17].map((m) => bend(w[m], w[m + 1], w[m + 3]));
  const fingers = [5, 9, 13, 17].map((m, i) =>
    curls[i] < 55 && dist(w[m + 3], w[0]) > dist(w[m + 1], w[0]) * 1.08);

  // Jempol menekuk ke samping, jadi ukurannya jarak dari pangkal kelingking.
  const thumb = bend(w[2], w[3], w[4]) < 40
    && dist(w[4], w[17]) > dist(w[3], w[17]) * 1.05
    && dist(w[4], w[5]) > palm * 0.42;

  const gap = dist(w[4], w[8]) / palm;
  // Saat mengepal, jempol juga dekat telunjuk. Bedanya, ujung telunjuk terlipat ke pangkalnya.
  const indexOut = dist(w[8], w[5]) > palm * 0.33;
  const bent = bend(w[5], w[6], w[7]) > 15;
  const pinching = indexOut && gap < (wasPinching ? PINCH_OFF : bent ? PINCH_ON : PINCH_TOUCH);

  const up = [thumb, ...fingers];
  const count = up.filter(Boolean).length;
  const openness = curls.reduce((s, c) => s + 1 - Math.min(c, 120) / 120, 0) / 4;
  return { up, count, pinching, gap, openness };
}

/** Nama gestur dari hasil readHand. `lm` = titik layar, untuk arah jempol. */
export function nameGesture({ up, count, pinching }, lm) {
  const [t, i, m, r, p] = up;
  if (pinching) return m && r && p ? "Oke" : "Cubit";
  if (count === 5) return "Telapak terbuka";
  if (count === 0) return "Kepalan";
  if (i && p && !m && !r) return "Metal";
  if (t && count === 1) {
    const dy = lm[4].y - lm[2].y;
    return dy < 0 ? "Jempol ke atas" : "Jempol ke bawah";
  }
  if (t && p && count === 2) return "Telepon";
  if (i && count === 1) return "Menunjuk";
  if (i && m && count === 2) return "Damai";
  return "Terbuka sebagian";
}
