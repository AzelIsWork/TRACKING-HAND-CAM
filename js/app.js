import { HandTracker } from "./tracker.js";
import { fit, drawCamera, drawFrame, drawIdle } from "./hud.js";

const $ = (id) => document.getElementById(id);
const video = $("video"), canvas = $("hud"), ctx = canvas.getContext("2d", { alpha: false });
const tracker = new HandTracker();
const calm = matchMedia("(prefers-reduced-motion: reduce)");

let W = 0, H = 0;              // ukuran tampilan (piksel CSS)
let facing = "user", mirror = true, live = false;
let lastVideoTime = -1, stamps = [];
let recorder = null, recordStart = 0;

/* ---------- Kanvas ---------- */
const MAX_SIDE = 1280; // cukup tajam untuk Reels, tetap ringan di HP
function resize() {
  if (recorder) return; // ukuran video tidak boleh berubah di tengah rekaman
  W = innerWidth; H = innerHeight;
  const k = Math.min(devicePixelRatio || 1, MAX_SIDE / Math.max(W, H));
  canvas.width = Math.round(W * k / 2) * 2;
  canvas.height = Math.round(H * k / 2) * 2;
}
addEventListener("resize", resize);
resize();

function render(now) {
  requestAnimationFrame(render);
  ctx.setTransform(canvas.width / W, 0, 0, canvas.height / H, 0, 0);
  if (!live) return drawIdle(ctx, W, H, now, calm.matches);
  if (video.readyState < 2) return;

  if (video.currentTime !== lastVideoTime) {
    lastVideoTime = video.currentTime;
    try { tracker.update(video, now); }
    catch (e) { console.error(e); return stopCamera("Pelacak berhenti karena kesalahan. Coba nyalakan lagi."); }
    stamps.push(now);
  }
  stamps = stamps.filter((t) => now - t < 1000);

  const f = fit(video.videoWidth, video.videoHeight, W, H, mirror);
  drawCamera(ctx, video, f, W, H);
  drawFrame(ctx, W, H, tracker.tracks, f, video, now, stamps.length, calm.matches);
  if (recorder) $("btnRecord").lastElementChild.textContent = clock(now - recordStart);
}
requestAnimationFrame(render);

/* ---------- Kamera ---------- */
const ERRORS = {
  NotAllowedError: "Izin kamera ditolak. Buka pengaturan situs di browser, izinkan kamera, lalu coba lagi.",
  NotFoundError: "Kamera tidak ditemukan di perangkat ini.",
  NotReadableError: "Kamera sedang dipakai aplikasi lain. Tutup aplikasi itu, lalu coba lagi.",
};

function closeStream() {
  video.srcObject?.getTracks().forEach((t) => { t.onended = null; t.stop(); });
  video.srcObject = null;
}

async function openCamera(want) {
  if (!navigator.mediaDevices?.getUserMedia) {
    throw new Error(isSecureContext
      ? "Browser ini tidak bisa membuka kamera. Coba Chrome atau Safari versi terbaru."
      : "Kamera hanya bisa dibuka lewat alamat https:// atau localhost.");
  }
  closeStream(); // sebagian HP tidak bisa membuka dua kamera sekaligus
  const stream = await navigator.mediaDevices.getUserMedia({
    audio: false,
    video: { facingMode: { ideal: want }, width: { ideal: 1280 }, height: { ideal: 720 }, frameRate: { ideal: 30 } },
  });
  const track = stream.getVideoTracks()[0];
  track.onended = () => stopCamera("Kamera terputus. Nyalakan lagi untuk melanjutkan.");
  video.srcObject = stream;
  await video.play();
  facing = want;
  mirror = (track.getSettings().facingMode ?? "user") !== "environment"; // webcam laptop ikut dicermin
  tracker.reset();
  lastVideoTime = -1; stamps = [];
}

function stopCamera(message) {
  if (recorder) recorder.stop();
  closeStream();
  live = false;
  document.body.dataset.state = "idle";
  showError(message);
}

function showError(message) {
  $("error").textContent = message ?? "";
  $("error").hidden = !message;
  $("intro").hidden = !!message;
}

const messageOf = (e) => ERRORS[e.name] ?? e.message ?? "Terjadi kesalahan. Coba lagi.";

$("btnStart").onclick = async () => {
  showError();
  $("btnStart").hidden = true;
  $("loading").hidden = false;
  $("loadText").textContent = "Menunggu izin kamera";
  try {
    await openCamera(facing);
    await tracker.load((p) => {
      $("progress").value = p * 100;
      $("loadText").textContent = p < 1 ? `Memuat pelacak ${Math.round(p * 100)}%` : "Menyiapkan pelacak";
    });
    if (!video.srcObject) return; // kamera terputus selagi memuat
    const cams = (await navigator.mediaDevices.enumerateDevices()).filter((d) => d.kind === "videoinput");
    $("btnFlip").hidden = cams.length < 2;
    live = true;
    document.body.dataset.state = "live";
  } catch (e) {
    console.error(e);
    closeStream();
    showError(messageOf(e));
  } finally {
    $("btnStart").hidden = false;
    $("loading").hidden = true;
  }
};

$("btnFlip").onclick = async () => {
  const before = facing, next = facing === "user" ? "environment" : "user";
  $("btnFlip").disabled = true;
  try { await openCamera(next); }
  catch (e) {
    console.warn(e);
    try { await openCamera(before); } catch (err) { stopCamera(messageOf(err)); }
  } finally { $("btnFlip").disabled = false; }
};

/* ---------- Foto dan rekaman ---------- */
const clock = (ms) => { const s = Math.floor(ms / 1000); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`; };

$("btnPhoto").onclick = () => canvas.toBlob((b) => b && showResult(b, "jpg", "Foto siap disimpan."), "image/jpeg", .93);

$("btnRecord").onclick = () => {
  if (recorder) return recorder.stop();
  const type = ["video/mp4;codecs=avc1.42E01F", "video/mp4", "video/webm;codecs=vp9", "video/webm"]
    .find((t) => window.MediaRecorder?.isTypeSupported(t));
  if (!type || !canvas.captureStream) {
    $("btnRecord").disabled = true;
    $("btnRecord").lastElementChild.textContent = "Rekam tidak didukung";
    return;
  }
  const chunks = [], stream = canvas.captureStream(30);
  const rec = new MediaRecorder(stream, { mimeType: type, videoBitsPerSecond: 8e6 });
  rec.ondataavailable = (e) => e.data.size && chunks.push(e.data);
  rec.onstop = () => {
    recorder = null;
    stream.getTracks().forEach((t) => t.stop());
    $("btnRecord").setAttribute("aria-pressed", "false");
    $("btnRecord").lastElementChild.textContent = "Rekam";
    $("btnFlip").disabled = false;
    resize();
    const mime = type.split(";")[0];
    if (chunks.length) showResult(new Blob(chunks, { type: mime }), mime.endsWith("mp4") ? "mp4" : "webm", "Video siap disimpan (tanpa suara).");
  };
  rec.start(1000);
  recorder = rec;
  recordStart = performance.now();
  $("btnRecord").setAttribute("aria-pressed", "true");
  $("btnFlip").disabled = true;
};

let resultUrl;
function showResult(blob, ext, info) {
  if (resultUrl) URL.revokeObjectURL(resultUrl);
  resultUrl = URL.createObjectURL(blob);
  const d = new Date(), two = (n) => String(n).padStart(2, "0");
  const name = `pelacak-tangan-${d.getFullYear()}${two(d.getMonth() + 1)}${two(d.getDate())}-${two(d.getHours())}${two(d.getMinutes())}${two(d.getSeconds())}.${ext}`;
  const el = document.createElement(ext === "jpg" ? "img" : "video");
  if (ext === "jpg") el.alt = "Pratinjau foto";
  else Object.assign(el, { controls: true, playsInline: true, loop: true, muted: true, autoplay: true });
  el.src = resultUrl;
  $("preview").replaceChildren(el);
  $("resultInfo").textContent = info;
  $("save").href = resultUrl;
  $("save").download = name;
  const file = new File([blob], name, { type: blob.type });
  $("share").hidden = !navigator.canShare?.({ files: [file] });
  $("share").onclick = () => navigator.share({ files: [file] }).catch((e) => e.name !== "AbortError" && ($("resultInfo").textContent = "Gagal membagikan. Coba tombol Simpan."));
  if (!$("result").open) $("result").showModal();
}
$("close").onclick = () => $("result").close();
$("result").onclose = () => $("preview").replaceChildren();
