package id.pelacaktangan

import android.Manifest
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.Button
import android.widget.LinearLayout

/** Layar pengaturan: izin, tombol mulai, pilihan aplikasi, dan daftar gestur. */
class MainActivity : Screen() {
    private fun cameraOk() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    private fun controlOk(): Boolean {
        val on = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return on.split(':').any { ComponentName.unflattenFromString(it) == ComponentName(this, ControlService::class.java) }
    }

    override fun build() {
        list.removeAllViews()
        text("Asisten Gestur", 32f, INK, true)
        text("Kendalikan HP dengan tangan lewat kamera depan. Gambar kamera diproses di HP dan aplikasi ini tidak punya akses internet.", 15f, MUTED, top = 6)

        val cam = cameraOk(); val ctl = controlOk(); val run = TrackerService.running
        text("Persiapan", 20f, INK, true, top = 26)
        step("Izin kamera", if (cam) "Sudah diizinkan" else "Untuk melihat tanganmu", cam, "Izinkan") { askCamera() }
        step("Izin aksesibilitas", if (ctl) "Sudah aktif" else "Untuk mengetuk dan menggeser layar. Cari “Asisten Gestur”, lalu nyalakan.", ctl, "Buka") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        val go = Button(this).apply {
            this.text = if (run) "Hentikan" else "Mulai"
            isAllCaps = false; textSize = 18f; typeface = Screen.MEDIUM
            isEnabled = run || (cam && ctl); alpha = if (isEnabled) 1f else .45f
            setTextColor(if (run) INK else 0xFF03202B.toInt())
            background = box(if (run) 0xFF12303F.toInt() else CYAN)
            stateListAnimator = null
            setOnClickListener {
                val i = Intent(context, TrackerService::class.java)
                if (run) stopService(i) else if (ControlService.instance == null) return@setOnClickListener notConnected() else startForegroundService(i)
                postDelayed({ build() }, 300)
            }
        }
        list.addView(go, LinearLayout.LayoutParams(MATCH_PARENT, dp(56)).apply { topMargin = dp(18) })
        text(if (run) "Asisten berjalan. Tahan telapak terbuka 1 detik di depan kamera untuk mengaktifkannya." else if (cam && ctl) "Setelah mulai, jendela kecil muncul di pojok layar." else "Selesaikan persiapan di atas dulu.", 14f, MUTED, top = 8)

        text("Perintah suara", 20f, INK, true, top = 28)
        val n = VoiceStore.load(this).samples.map { it.command }.distinct().size
        text(if (n == 0) "Asisten hanya menurut pada suaramu, jadi rekam dulu perintahnya." else "$n perintah sudah direkam. Tahan gestur Telepon (jempol + kelingking), lalu bicara setelah bergetar.", 15f, MUTED, top = 4)
        button(if (n == 0) "Rekam suara saya" else "Atur perintah suara", n == 0) { startActivity(Intent(this, VoiceActivity::class.java)) }

        text("Gestur utama", 20f, INK, true, top = 28)
        row("Telapak terbuka, diam 1 detik", "Aktifkan")
        row("Telapak terbuka, diam 1,5 detik", "Jeda")
        row("Telapak dikibas ke 4 arah", "Geser layar")
        row("Oke, tahan 1 detik", "Ganti mode")
        row("Telepon, tahan", "Perintah suara")
        text("Kibas: diamkan telapak sebentar, lalu ayunkan ke atas, bawah, kiri, atau kanan. Gerak balik tangan diabaikan. Berlaku di semua mode.", 14f, MUTED, top = 8)
        text("Oke = jempol dan telunjuk bertemu, tiga jari lain lurus. Cubit = sama, tapi tiga jari lain ditekuk.", 14f, MUTED, top = 8)

        text("Mode Kursor", 20f, INK, true, top = 28)
        row("Menunjuk", "Gerakkan kursor")
        row("Cubit sebentar", "Ketuk")
        row("Cubit, geser, lepas", "Geser / scroll")
        row("Menunjuk, lalu kepalkan tangan", "Ambil")
        row("Kepalan digerakkan", "Bawa")
        row("Tangan dibuka", "Lepas")
        text("Di Home, ini mengangkat ikon aplikasi. Bawa ke tepi layar untuk pindah halaman. Cubit hanya untuk mengetuk dan menggeser.", 14f, MUTED, top = 8)
        row("Jempol ke atas", "Kembali")
        row("Jempol ke bawah", "Home")

        text("Buka aplikasi", 20f, INK, true, top = 28)
        text("Berlaku di mode Kursor dan Presentasi. Ketuk untuk mengganti aplikasinya.", 14f, MUTED, top = 2)
        listOf("Damai", "Metal", "Hanya lewat suara").forEachIndexed { slot, g ->
            row(g, Prefs.label(this, slot), CYAN) { pickApp(slot) }
        }

        text("Mode Media", 20f, INK, true, top = 28)
        row("Cubit", "Putar / jeda")
        row("Damai", "Lagu berikutnya")
        row("Metal", "Lagu sebelumnya")
        row("Jempol ke atas / bawah", "Volume")

        text("Mode Presentasi", 20f, INK, true, top = 28)
        row("Jempol ke atas", "Slide berikutnya")
        row("Jempol ke bawah", "Slide sebelumnya")

        text("Kalau asisten sering berhenti sendiri", 20f, INK, true, top = 28)
        text("HP Oppo membatasi aplikasi latar belakang. Buka info aplikasi, masuk ke pemakaian baterai, lalu izinkan aktivitas latar belakang.", 15f, MUTED, top = 4)
        button("Buka info aplikasi") { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) }
    }

    private fun notConnected() {
        AlertDialog.Builder(this).setMessage("Layanan aksesibilitas belum tersambung. Matikan lalu nyalakan lagi “Asisten Gestur” di pengaturan aksesibilitas.")
            .setPositiveButton("Buka pengaturan") { _, _ -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            .setNegativeButton("Tutup", null).show()
    }

    private fun askCamera() {
        val asked = getPreferences(MODE_PRIVATE).getBoolean("asked", false)
        if (asked && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            // Sudah ditolak permanen: hanya bisa lewat info aplikasi.
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            return
        }
        getPreferences(MODE_PRIVATE).edit().putBoolean("asked", true).apply()
        requestPermissions(if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS) else arrayOf(Manifest.permission.CAMERA), 1)
    }

    private fun pickApp(slot: Int) {
        val apps = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
            .filter { it.second != packageName }.distinctBy { it.second }.sortedBy { it.first.lowercase() }
        val names = listOf("Bawaan (${listOf("WhatsApp", "Kamera", "Browser")[slot]})") + apps.map { it.first }
        AlertDialog.Builder(this).setTitle("Pilih aplikasi").setItems(names.toTypedArray()) { _, i ->
            Prefs.setApp(this, slot, if (i == 0) null else apps[i - 1].second); build()
        }.show()
    }
}
