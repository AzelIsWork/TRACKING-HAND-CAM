package id.pelacaktangan

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Log
import java.util.concurrent.Executors

/** Merekam contoh perintah suara pemilik, dan mencobanya. */
class VoiceActivity : Screen() {
    private val worker = Executors.newSingleThreadExecutor()
    private var dialog: AlertDialog? = null
    private var session = 0

    override fun build() {
        list.removeAllViews()
        val book = VoiceStore.load(this)
        text("Perintah suara", 32f, INK, true)
        text("Rekam tiap perintah $TIMES kali dengan suaramu sendiri. Kalimatnya bebas, boleh bahasa daerah, asal selalu sama. Makin banyak perintah yang direkam, makin baik asisten mengenali suaramu.", 15f, MUTED, top = 6)
        text("Yang disimpan hanya ciri suaranya, di HP ini saja.", 15f, MUTED, top = 6)
        text("Daftar perintah", 20f, INK, true, top = 26)
        for (v in VoiceCommand.entries) {
            val n = book.samples.count { it.command == v.name }
            row(v.phrase(this), if (n == 0) "Rekam" else "Sudah direkam", if (n == 0) INK else CYAN) { if (n == 0) record(v) else manage(v) }
        }
        val done = book.samples.map { it.command }.distinct().size
        if (done > 0) {
            text("Coba", 20f, INK, true, top = 28)
            text(if (done < 3) "Rekam minimal 3 perintah supaya pengenalan suaramu lebih dapat dipercaya." else "Ucapkan salah satu perintah. Minta juga temanmu mencoba, seharusnya ditolak.", 15f, MUTED, top = 4)
            button("Coba bicara", true) { trial() }
            button("Hapus semua rekaman") { confirm("Hapus semua rekaman suara?") { VoiceStore.save(this, emptyList()); build() } }
        }
        text("Ini penyaring agar orang lain tidak iseng, bukan pengganti kunci layar. Rekaman suaramu yang diputar ulang bisa saja lolos.", 14f, MUTED, top = 24)
    }

    private fun micOk(): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return true
        val p = getPreferences(MODE_PRIVATE)
        if (p.getBoolean("asked", false) && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO))
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        else { p.edit().putBoolean("asked", true).apply(); requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) }
        return false
    }

    private fun record(v: VoiceCommand) {
        if (!micOk()) return
        val taken = mutableListOf<Sample>(); val id = ++session
        fun next(note: String = "") {
            if (id != session) return
            show("“${v.phrase(this)}”", "${note}Ucapkan setelah bergetar (${taken.size + 1} dari $TIMES)")
            listen(id) { x ->
                val s = x?.let { VoiceEar.get(this).sample(v.name, it) }
                if (s != null) taken += s
                ui(id) {
                    if (taken.size < TIMES) next(if (s == null) "Belum terdengar jelas. " else "")
                    else {
                        VoiceStore.save(this, VoiceStore.load(this).samples.filter { it.command != v.name } + taken)
                        close(); build()
                    }
                }
            }
        }
        next()
    }

    private fun trial() {
        if (!micOk()) return
        val id = ++session
        show("Coba bicara", "Ucapkan perintah setelah bergetar")
        listen(id) { x ->
            val book = VoiceStore.load(this); val r = x?.let { VoiceEar.get(this).judge(it, book) }
            ui(id) {
                val name = r?.command?.let { c -> VoiceCommand.entries.first { it.name == c }.phrase(this) }
                val title = when (r?.kind) { null -> "Tidak terdengar"; Verdict.Kind.OK -> "“$name”"; Verdict.Kind.STRANGER -> "Bukan suaramu"; Verdict.Kind.UNCLEAR -> "Kurang jelas" }
                show(title, if (r == null) "Coba lebih dekat ke mikrofon." else "Kemiripan suara %.2f (minimal %.2f)\nJarak bunyi %.1f (maksimal %.1f)".format(r.similarity, book.ownerLimit, r.distance, book.distanceLimit))
            }
        }
    }

    private fun manage(v: VoiceCommand) {
        AlertDialog.Builder(this).setTitle(v.phrase(this)).setItems(arrayOf("Rekam ulang", "Hapus")) { _, i ->
            if (i == 0) record(v) else { VoiceStore.save(this, VoiceStore.load(this).samples.filter { it.command != v.name }); build() }
        }.show()
    }

    private fun listen(id: Int, then: (FloatArray?) -> Unit) = worker.execute {
        try {
            val ear = VoiceEar.get(this)
            if (id != session) return@execute
            Thread.sleep(350)
            getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(50, VibrationEffect.DEFAULT_AMPLITUDE))
            val x = ear.hear()
            if (id == session) then(x)
        } catch (e: Throwable) {
            Log.e("Asisten", "Rekam gagal", e)
            ui(id) { show("Rekaman gagal", "Mikrofon mungkin sedang dipakai aplikasi lain. Tutup aplikasi itu, lalu coba lagi.") }
        }
    }

    private fun ui(id: Int, f: () -> Unit) = runOnUiThread { if (id == session && !isFinishing) f() }

    private fun show(title: String, body: String) {
        val d = dialog
        if (d != null && d.isShowing) { d.setTitle(title); d.setMessage(body); return }
        dialog = AlertDialog.Builder(this).setTitle(title).setMessage(body).setNegativeButton("Tutup", null)
            .setOnDismissListener { session++; VoiceEar.cancel() }.show()
    }
    private fun close() { dialog?.dismiss(); dialog = null }
    private fun confirm(s: String, yes: () -> Unit) { AlertDialog.Builder(this).setMessage(s).setPositiveButton("Hapus") { _, _ -> yes() }.setNegativeButton("Batal", null).show() }

    override fun onStop() { session++; VoiceEar.cancel(); close(); super.onStop() }
    override fun onDestroy() { worker.shutdown(); super.onDestroy() }

    private companion object { const val TIMES = 3 }
}
