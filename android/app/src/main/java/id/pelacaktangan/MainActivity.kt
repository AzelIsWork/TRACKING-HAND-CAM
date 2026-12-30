package id.pelacaktangan

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Layar pengaturan: izin, tombol mulai, pilihan aplikasi, dan daftar gestur. */
class MainActivity : Activity() {
    private lateinit var list: LinearLayout
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(24), dp(20), dp(32)) }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(list) })
    }

    override fun onResume() { super.onResume(); build() }

    private fun cameraOk() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    private fun controlOk(): Boolean {
        val on = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return on.split(':').any { ComponentName.unflattenFromString(it) == ComponentName(this, ControlService::class.java) }
    }

    private fun build() {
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
            isAllCaps = false; textSize = 18f; typeface = MEDIUM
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

        text("Gestur utama", 20f, INK, true, top = 28)
        row("Telapak terbuka, diam 1 detik", "Aktifkan")
        row("Telapak terbuka, diam 1,5 detik", "Jeda")
        row("Telapak dikibas ke 4 arah", "Geser layar")
        row("Oke, tahan 1 detik", "Ganti mode")
        text("Kibas: diamkan telapak sebentar, lalu ayunkan ke atas, bawah, kiri, atau kanan. Gerak balik tangan diabaikan. Berlaku di semua mode.", 14f, MUTED, top = 8)
        text("Oke = jempol dan telunjuk bertemu, tiga jari lain lurus. Cubit = sama, tapi tiga jari lain ditekuk.", 14f, MUTED, top = 8)

        text("Mode Kursor", 20f, INK, true, top = 28)
        row("Menunjuk", "Gerakkan kursor")
        row("Cubit sebentar", "Ketuk")
        row("Cubit, geser, lepas", "Geser / scroll")
        row("Menunjuk, lalu kepalkan tangan", "Ambil")
        row("Kepalan digerakkan", "Bawa")
        row("Tangan dibuka", "Lepas")
        text("Ambil juga bisa dengan menahan cubit setengah detik. Di Home, ini mengangkat ikon aplikasi. Bawa ke tepi layar untuk pindah halaman.", 14f, MUTED, top = 8)
        row("Jempol ke atas", "Kembali")
        row("Jempol ke bawah", "Home")

        text("Buka aplikasi", 20f, INK, true, top = 28)
        text("Berlaku di mode Kursor dan Presentasi. Ketuk untuk mengganti aplikasinya.", 14f, MUTED, top = 2)
        listOf("Damai", "Metal", "Telepon (jempol + kelingking)").forEachIndexed { slot, g ->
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
        list.addView(Button(this).apply {
            text = "Buka info aplikasi"; isAllCaps = false; textSize = 16f; setTextColor(INK); background = box(0xFF12303F.toInt()); stateListAnimator = null
            setOnClickListener { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) }
        }, LinearLayout.LayoutParams(MATCH_PARENT, dp(50)).apply { topMargin = dp(12) })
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

    /* ---- Pembuat tampilan ---- */
    private fun box(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(8).toFloat() }

    private fun label(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); if (bold) typeface = MEDIUM; setLineSpacing(0f, 1.15f)
    }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false, top: Int = 0) {
        list.addView(label(s, size, color, bold), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) })
    }

    private fun row(left: String, right: String, color: Int = INK, onClick: (() -> Unit)? = null) {
        val r = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(if (onClick != null) 52 else 42)
            addView(label(left, 16f, MUTED), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(label(right, 16f, color, true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(0, WRAP_CONTENT, .8f))
            if (onClick != null) setOnClickListener { onClick() }
        }
        list.addView(r, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        list.addView(android.view.View(this).apply { setBackgroundColor(0xFF12303F.toInt()) }, LinearLayout.LayoutParams(MATCH_PARENT, 1))
    }

    private fun step(title: String, info: String, done: Boolean, action: String, onClick: () -> Unit) {
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(label(title, 17f, INK, true)); addView(label(info, 14f, MUTED)) }
        val r = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; background = box(0xFF081A26.toInt()); setPadding(dp(14), dp(12), dp(12), dp(12))
            addView(texts, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(10) })
            if (done) addView(label("✓", 22f, CYAN, true), LinearLayout.LayoutParams(dp(32), WRAP_CONTENT))
            else addView(Button(context).apply {
                text = action; isAllCaps = false; textSize = 16f; setTextColor(0xFF03202B.toInt()); background = box(CYAN); stateListAnimator = null; setOnClickListener { onClick() }
            }, LinearLayout.LayoutParams(dp(96), dp(48)))
        }
        list.addView(r, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
    }

    companion object { private val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
}
