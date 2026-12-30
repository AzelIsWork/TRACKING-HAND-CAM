# Pelacak Tangan

Aplikasi web yang melacak gerakan tangan langsung dari kamera, dengan tampilan HUD ala film fiksi ilmiah.

- 21 titik per tangan, sampai dua tangan sekaligus
- Info langsung: fps, jumlah tangan dan titik, jumlah jari, koordinat ujung telunjuk (piksel video)
- Gestur: cubit, oke, telapak terbuka, kepalan, menunjuk, damai, metal, telepon, jempol ke atas/bawah
- Rekam video (tanpa suara) dan ambil foto
- Semua diproses di perangkat; video tidak dikirim ke mana pun

## Menjalankan di laptop

```
python3 -m http.server 8000
```

Buka http://localhost:8000. File `index.html` tidak bisa dibuka langsung dengan klik dua kali, karena browser membatasi modul dan kamera pada `file://`.

## Membuka di HP

Browser HP hanya mengizinkan kamera di alamat `https://`, jadi folder ini perlu di-host. Tidak ada proses build; unggah semua file apa adanya.

- **GitHub Pages**: Settings > Pages > Deploy from a branch, pilih branch dan folder `/ (root)`. Pada akun GitHub gratis, repo harus publik.
- **Hosting statis lain** (Netlify, Cloudflare Pages, dan sejenisnya): bisa dengan repo privat.

Buka tautannya di Chrome atau Safari, bukan browser bawaan aplikasi seperti Instagram, karena kameranya sering dibatasi. Pemuatan pertama mengunduh sekitar 22 MB.

## Isi kode

| File | Tugas |
| --- | --- |
| `js/app.js` | Kamera, tombol, rekam, foto |
| `js/tracker.js` | Memuat MediaPipe, menghaluskan titik, menjaga identitas tangan |
| `js/gestures.js` | Aturan gestur; ubah atau tambah gestur di sini |
| `js/hud.js` | Semua gambar di layar; warna ada di baris atas |
| `vendor/` | MediaPipe Tasks Vision 1.5.0 dan model (Apache 2.0), font Chakra Petch (OFL) |

## Asisten Gestur (Android)

Folder `android/` berisi aplikasi Android 9 ke atas untuk mengendalikan HP dengan gestur lewat kamera depan: kursor, buka aplikasi, media, dan presentasi. Daftar gestur ada di layar utama aplikasi.

Aplikasi ini memakai izin kamera, mikrofon, dan aksesibilitas (untuk mengetuk dan menggeser). Gambar kamera tidak pernah dikirim. Internet hanya dipakai untuk AI, dan `xml/network.xml` membatasi sambungannya ke `generativelanguage.googleapis.com` (Gemini) dan `api.anthropic.com` (Claude).

**Perintah suara** berjalan sebagai layanan terpisah yang mendengarkan terus, juga saat layar mati, dan hanya menurut pada pemiliknya. Setiap perintah diawali "Insan". Contoh: "Insan, buka IG", "Insan, telepon Munawir Abdi di WhatsApp", "Insan, pasang alarm jam lima pagi".

1. Obrolan sekitar hanya dilewatkan ke pengenal kata panggilan yang kecil (GigaSpeech KWS). Begitu "Insan" terdengar, kerasnya suara itu menjadi patokan dan suara yang jauh lebih pelan dianggap hening (`VoiceEngine`). Sidik suaranya dibandingkan dengan 10 kalimat contoh pemilik, perintah yang pernah diterima dengan yakin, dan sidik suara orang umum (CAM++ dari 3D-Speaker). Pembanding di `orang_lain.bin` dihitung dari rekaman publik FLEURS dan Speech Commands (CC BY 4.0).
2. Kalimatnya dikenali di HP oleh model PengChengStarling lewat sherpa-onnx, dengan petunjuk nama aplikasi dan kontak.
3. `Interpreter.kt` mencocokkan bunyinya dengan aplikasi terpasang, kontak, dan perintah tetap. Nama dicari di bagian mana pun dari nama kontak. Kalau dua kontak sama miripnya, atau miripnya meragukan, asisten bertanya. Kontak yang hanya tersimpan di WhatsApp dicari lewat kolom pencariannya, dan isi layarnya tidak dikirim ke mana pun.

4. `Phrases.kt` mengenali kata "Insan", jawaban ya/tidak, serta alarm dan timer. Semua ini tanpa internet.
5. Perintah lain dan obrolan dikirim sebagai teks ke Gemini Flash-Lite (gratis dengan batas harian) atau Claude Haiku (berbayar), sesuai pilihan, dengan kunci API milik pengguna sendiri (`Brain.kt`, `Wire.kt`). AI bekerja lewat alat di `Hands.kt`: aplikasi, telepon, pesan WhatsApp, alarm, pencarian, serta membaca dan menekan layar.
6. Gelembung mengambang (`Bubble.kt`) menunjukkan getaran suara dan kata yang terdengar.

Batas keamanan ada di kode, bukan di AI: pesan WhatsApp dan tombol seperti Kirim, Hapus, atau Bayar selalu menunggu "ya" dari pemilik; aplikasi keuangan dan pengelola sandi (dikenali dari nama paketnya) serta kolom sandi tidak dibaca; tulisan di layar hanya dikirim saat suatu perintah membutuhkannya, dan untuk Gemini izin ini mati dari awal. Kunci API disimpan terenkripsi di HP dan tidak ada di repo.

Tambahan izin: kontak dan telepon, untuk mencari nama, menelepon langsung, dan mengangkat atau menolak telepon. Yang disimpan hanya ciri suara, di penyimpanan pribadi aplikasi. Ini penyaring, bukan pengaman setingkat kunci layar; PIN atau pola tetap harus dibuka sendiri.

APK-nya sekitar 330 MB karena berisi model suara. Saat pertama kali dibuat, Gradle mengunduh library dan model suara (sekitar 330 MB) ke `android/app/libs/`.

Membuat APK (perlu JDK 17 ke atas, Android SDK 35, dan Gradle 8.14):

```
cd android
gradle assembleRelease testReleaseUnitTest
```

Hasilnya di `android/app/build/outputs/apk/release/`. APK ditandatangani dengan kunci debug komputer pembuatnya; kalau dibuat di komputer lain, hapus dulu versi lama sebelum memasang yang baru.
