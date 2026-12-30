package id.pelacaktangan

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.widget.EditText
import java.util.concurrent.Executors

/** Menyalakan asisten suara, merekam contoh suara pemilik, dan mencobanya. */
class VoiceActivity : Screen() {
    private val worker = Executors.newSingleThreadExecutor()
    private var dialog: AlertDialog? = null
    @Volatile private var session = 0

    private fun ok(vararg p: String) = p.all { Phonebook.allowed(this, it) }

    override fun build() {
        list.removeAllViews()
        val book = VoiceStore.load(this); val mic = ok(Manifest.permission.RECORD_AUDIO); val people = ok(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE, Manifest.permission.ANSWER_PHONE_CALLS)
        val control = ControlService.instance != null; val awake = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        text("Perintah suara", 32f, INK, true)
        text("Asisten mendengarkan terus, juga saat layar mati, dan hanya menurut pada suaramu. Panggil “Insan” dulu, lalu perintahnya. Suaramu diproses di HP.", 15f, MUTED, top = 6)

        text("Persiapan", 20f, INK, true, top = 26)
        step("Izin mikrofon", if (mic) "Sudah diizinkan" else "Untuk mendengar perintahmu", mic, "Izinkan") { ask("mic", Manifest.permission.RECORD_AUDIO) }
        step("Contoh suaramu", if (book.ready) "Sudah direkam" else "Baca ${SENTENCES.size} kalimat pendek, sekitar satu menit. Pengguna versi lama perlu merekam ulang", book.ready, "Rekam") { if (mic) record() else ask("mic", Manifest.permission.RECORD_AUDIO) }
        step("Kontak dan telepon", if (people) Phonebook.people(this).let { l -> "Terbaca ${l.size} kontak, ${l.count { it.whatsapp != null }} di WhatsApp" } else "Untuk mencari nama, menelepon, dan mengangkat telepon", people, "Izinkan") { ask("people", Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE, Manifest.permission.ANSWER_PHONE_CALLS) }
        step("Izin aksesibilitas", if (control) "Sudah aktif" else "Untuk membuka aplikasi dari latar belakang", control, "Buka") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        step("Tetap hidup saat layar mati", if (awake) "Sudah diizinkan" else "Supaya tidak dimatikan penghemat baterai", awake, "Izinkan") { keepAwake() }

        val run = ListenService.running
        if (run) button("Berhenti mendengarkan") { stopService(Intent(this, ListenService::class.java)); list.postDelayed({ build() }, 300) }
        else if (mic && book.ready && control) button("Mulai mendengarkan", true) { ListenService.start(this); list.postDelayed({ build() }, 500) }
        text(if (run) "Sedang mendengarkan. Saat layar ini terbuka mikrofonnya istirahat, jadi keluar dulu lalu bicara." else if (book.ready && control && mic) "Pertama kali butuh sekitar satu menit untuk menyiapkan model." else "Selesaikan persiapan di atas dulu.", 14f, MUTED, top = 8)

        text("Otak AI", 20f, INK, true, top = 28)
        val p = Prefs.provider(this); val ai = Secret.has(this, p); val screen = Prefs.screen(this, p)
        row("AI yang dipakai", "${p.label} (${p.price.substringBefore(',')})", CYAN) { pickAi() }
        step("Kunci ${p.label}", if (ai) "Terpasang" else "Supaya Insan paham perintah bebas dan bisa diajak ngobrol", ai, "Pasang") { askKey(p) }
        row("AI boleh membaca layar", if (screen) "Ya" else "Tidak", CYAN) {
            if (screen) { Prefs.setScreen(this, p, false); build() }
            else confirm("Kalau dinyalakan, tulisan di layar ikut dikirim ke ${p.company} saat perintahmu membutuhkannya, termasuk isi chat yang sedang terbuka.${if (p == Provider.GEMINI) " Di versi gratis, Google bisa memakainya untuk mengembangkan produknya." else ""}", "Nyalakan") { Prefs.setScreen(this, p, true); build() }
        }
        text("Perintah dasar tetap jalan tanpa internet. Selain itu, tulisan perintahmu, termasuk isi pesan yang kamu diktekan, dikirim ke ${p.company}. Rekaman suara tidak dikirim. " +
            (if (p == Provider.GEMINI) "Di versi gratis, Google bisa memakai data itu untuk mengembangkan produknya, jadi jangan sebut hal rahasia." else "Pemakaian dibayar dari saldo akunmu.") + " Aplikasi bank, dompet digital, dan kolom sandi tidak pernah dibaca.", 14f, MUTED, top = 8)
        if (ai) { button("Ganti kunci ${p.label}") { askKey(p) }; button("Hapus kunci ${p.label}") { confirm("Hapus kunci ${p.label} dari HP ini?") { Secret.set(this, p, null); build() } } }

        text("Contoh perintah", 20f, INK, true, top = 28)
        row("Insan, buka WhatsApp", "Aplikasi apa pun"); row("Insan, telepon Munawir di WhatsApp", "Nama kontak"); row("Insan, pasang alarm jam lima pagi", "Alarm dan timer"); row("Insan, nyalakan senter", "Senter, tangkap layar, kunci layar")
        row("Insan, angkat telepon / tolak telepon", "Saat ada telepon masuk"); row("Kembali, layar utama", "Navigasi"); row("Geser ke atas / bawah", "Gulir"); row("Putar musik, lagu berikutnya", "Musik"); row("Besarkan / kecilkan suara", "Volume"); row("Insan, kirim pesan ke Ibu…", "Perlu AI"); row("Insan, ceritakan…", "Ngobrol, perlu AI"); row("Insan, berhenti mendengarkan", "Mematikan")
        text("Gelembung di layar menunjukkan getaran suaramu dan kata yang terdengar. Ketuk untuk memanggil tanpa “Insan” atau untuk membatalkan; geser untuk memindahkan. Sebelum mengirim pesan atau menekan tombol penting, Insan bertanya dulu.", 14f, MUTED, top = 8)
        text("Sebelum menelepon, asisten menyebut namanya lalu menunggu sebentar. Bicara apa saja untuk membatalkan.", 14f, MUTED, top = 8)

        if (book.ready) {
            text("Coba", 20f, INK, true, top = 28)
            text("Perintah hanya ditampilkan, tidak dijalankan. Kalau suaramu ditolak, ketuk “Itu memang saya” supaya asisten belajar. Minta juga temanmu mencoba, seharusnya ditolak.", 15f, MUTED, top = 4)
            row("Ketelitian suara", level(book.limit), CYAN) { pickLevel() }
            row("Batas volume", GAPS.minByOrNull { kotlin.math.abs(it.second - Prefs.gap(this)) }!!.first, CYAN) { AlertDialog.Builder(this).setTitle("Batas volume").setItems(GAPS.map { "${it.first}: ${it.third}" }.toTypedArray()) { _, i -> Prefs.setGap(this, GAPS[i].second); Prefs.setUsual(this, null); build() }.show() }
            text("Kerasnya suaramu saat bilang “Insan” menjadi patokan. Suara yang jauh lebih pelan dianggap tidak ada.", 14f, MUTED, top = 4)
            button("Coba bicara", true) { trial() }
            button("Rekam ulang suara saya") { record() }
            button("Hapus rekaman suara") { confirm("Hapus rekaman suara? Asisten akan berhenti mendengarkan.") { stopService(Intent(this, ListenService::class.java)); VoiceStore.save(this, emptyList()); build() } }
        }
        text("Kalau layarmu memakai PIN atau pola, asisten menyalakan layar tetapi kamu tetap harus membukanya. Ini aturan Android.", 14f, MUTED, top = 24)
        text("Pengenal suara ini penyaring, bukan pengganti kunci layar. Rekaman suaramu yang diputar ulang bisa saja lolos.", 14f, MUTED, top = 8)
    }

    private fun pickAi() { AlertDialog.Builder(this).setTitle("AI yang dipakai").setItems(Provider.entries.map { "${it.label}: ${it.price}" }.toTypedArray()) { _, i -> Prefs.setProvider(this, Provider.entries[i]); build() }.show() }

    private fun askKey(p: Provider) {
        val gemini = p == Provider.GEMINI
        val field = EditText(this).apply { hint = "Tempel kunci di sini"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; setPadding(dp(20), dp(16), dp(20), dp(16)) }
        val steps = if (gemini) "1. Ketuk “Buka situs”, lalu masuk dengan akun Google.\n2. Buat kunci lewat tombol Create API key, lalu salin.\n3. Tempel di sini." else "1. Ketuk “Buka situs”, lalu daftar atau masuk.\n2. Isi saldo di menu Billing.\n3. Buat kunci di menu API Keys, lalu salin.\n4. Tempel di sini."
        val d = AlertDialog.Builder(this).setTitle("Kunci ${p.label}").setMessage("$steps\n\nKunci disimpan terenkripsi di HP ini saja. Jangan bagikan ke siapa pun.")
            .setView(field).setPositiveButton("Simpan", null).setNegativeButton("Batal", null).setNeutralButton("Buka situs", null).show()
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(p.site))) } }
        val save = d.getButton(AlertDialog.BUTTON_POSITIVE)
        save.setOnClickListener {
            val k = field.text.toString().filterNot { it.isWhitespace() }
            if (gemini && (k.length < 20 || k.startsWith("sk-"))) { field.error = "Ini bukan kunci Gemini"; return@setOnClickListener }
            if (!gemini && (!k.startsWith("sk-ant-") || k.startsWith("sk-ant-admin"))) { field.error = "Kunci Claude biasanya diawali sk-ant-api"; return@setOnClickListener }
            save.isEnabled = false; save.text = "Memeriksa…"
            Thread {
                val wrong = try { p.wire { k }.check(); null } catch (e: Exception) { if (e is BrainError) e.message else "Gagal memeriksa kunci" }
                runOnUiThread {
                    if (isFinishing || !d.isShowing) return@runOnUiThread
                    if (wrong == null) { Secret.set(this, p, k); d.dismiss(); build() } else { save.isEnabled = true; save.text = "Simpan"; field.error = wrong }
                }
            }.start()
        }
    }

    private fun ask(key: String, vararg p: String) {
        val s = getPreferences(MODE_PRIVATE)
        if (s.getBoolean(key, false) && p.none { shouldShowRequestPermissionRationale(it) })
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        else { s.edit().putBoolean(key, true).apply(); requestPermissions(p.toList().toTypedArray(), 1) }
    }

    @SuppressLint("BatteryLife") // dipasang sendiri; mendengarkan saat layar mati memang tujuannya
    private fun keepAwake() = try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", packageName, null))) }
        catch (e: Exception) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }

    private fun record() {
        val taken = mutableListOf<Sample>(); val id = ++session
        fun next(note: String = "") {
            val s = SENTENCES[taken.size]
            show("“$s”", "${note}Baca kalimat ini setelah bergetar (${taken.size + 1} dari ${SENTENCES.size})")
            listen(id, null) { h, engine ->
                val long = h != null && VoiceBook.trim(h.audio).size > 9600
                if (long) taken += engine.sample(s, h!!.audio)
                ui(id) {
                    if (taken.size < SENTENCES.size) next(if (long) "" else "Belum terdengar jelas. ")
                    else { VoiceStore.save(this, taken); close(); build() }
                }
            }
        }
        next()
    }

    private fun trial() {
        val id = ++session; val book = VoiceStore.load(this)
        show("Menyiapkan…", "Pertama kali butuh sekitar satu menit.")
        worker.execute {
            try {
                val r = Recognizer.get(this); val apps = Phonebook.apps(this); val people = Phonebook.people(this); val brain = Interpreter(apps, people)
                VoiceEngine.get(this).let { synchronized(it) { it.recognizer = r; it.hints = Interpreter.hints(apps, people) } }
                ui(id) {
                    show("Coba bicara", "Ucapkan perintah setelah bergetar")
                    listen(id, book) { h, engine ->
                        val order = h?.text?.let { Wake.after(it) ?: it }; val w = order?.let(brain::understand); val clock = order?.let { Clock.parse(it.lowercase(), 12) }
                        ui(id) {
                            show(if (h == null) "Tidak terdengar" else if (!h.owner) "Bukan suaramu" else if (clock is Clock.Alarm) "Alarm jam ${clock.label}" else if (clock is Clock.Timer) "Timer ${clock.seconds} detik" else describe(w),
                                if (h == null) "Coba lebih dekat ke mikrofon." else (h.text?.let { "Terdengar: “${it.lowercase()}”\n" } ?: "") + "Kecocokan suara %.2f (minimal %.2f)\nWaktu berpikir %.1f detik".format(h.score, book.limit, h.lateMs / 1000f))
                            dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
                                visibility = if (h != null && !h.owner) android.view.View.VISIBLE else android.view.View.GONE
                                setOnClickListener { learn(engine, h!!) }
                            }
                        }
                    }
                }
            } catch (e: Throwable) { failed(id, e) }
        }
    }

    /** Ditolak padahal pemilik: ucapan itu ikut dijadikan contoh. */
    private fun learn(engine: VoiceEngine, h: Heard) {
        close()
        worker.execute {
            VoiceStore.save(this, VoiceStore.load(this).samples + engine.sample("tambahan", h.audio))
            runOnUiThread { if (!isFinishing) { android.widget.Toast.makeText(this, "Dipelajari. Coba lagi.", android.widget.Toast.LENGTH_SHORT).show(); build() } }
        }
    }

    private fun level(v: Float) = LEVELS.minByOrNull { kotlin.math.abs(it.second - v) }!!.first
    private fun pickLevel() { AlertDialog.Builder(this).setTitle("Ketelitian").setItems(LEVELS.map { "${it.first}: ${it.third}" }.toTypedArray()) { _, i -> VoiceStore.setLimit(this, LEVELS[i].second); build() }.show() }

    private fun describe(w: Wish?) = when (w) {
        null -> if (Secret.has(this)) "Akan ditanyakan ke AI" else "Perlu kunci AI"
        is Wish.Open -> "Buka ${w.app.label}"
        is Wish.Call -> "Telepon ${w.person.name}" + if (w.whatsapp) " di WhatsApp" else ""
        is Wish.Do -> w.action.phrases[0].replaceFirstChar { it.uppercase() }
        is Wish.Which -> "Yang mana: ${w.names.take(3).joinToString(", ")}?"
        is Wish.Guess -> "Maksudnya ${w.person.name}?"
    }

    /** Satu ucapan. Null kalau 8 detik tidak ada yang bicara. */
    private fun listen(id: Int, book: VoiceBook?, then: (Heard?, VoiceEngine) -> Unit) = worker.execute {
        try {
            val engine = VoiceEngine.get(this)
            Thread.sleep(600) // beri waktu layanan melepas mikrofon
            if (id != session) return@execute
            getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(50, VibrationEffect.DEFAULT_AMPLITUDE))
            val h = Mic().use { mic ->
                synchronized(engine) {
                    engine.reset(); engine.open = true; engine.usual = null; engine.complete = { false }; repeat(5) { mic.read() } // getaran tanda mulai ikut terekam
                    var i = 0; var r: Heard? = null
                    while (id == session && r == null && (engine.speaking || i++ < 250)) r = engine.feed(mic.read(), book)
                    engine.reset(); r
                }
            }
            if (id == session) then(h, engine)
        } catch (e: Throwable) { failed(id, e) }
    }

    private fun failed(id: Int, e: Throwable) {
        Log.e("Asisten", "Suara gagal", e)
        ui(id) { show("Gagal", "Mikrofon mungkin sedang dipakai aplikasi lain, atau penyimpanan penuh. Butuh sekitar 350 MB kosong.") }
    }

    private fun ui(id: Int, f: () -> Unit) = runOnUiThread { if (id == session && !isFinishing) f() }

    private fun show(title: String, body: String) {
        val d = dialog
        if (d != null && d.isShowing) { d.setTitle(title); d.setMessage(body); d.getButton(AlertDialog.BUTTON_POSITIVE)?.visibility = android.view.View.GONE; return }
        dialog = AlertDialog.Builder(this).setTitle(title).setMessage(body).setNegativeButton("Tutup", null).setPositiveButton("Itu memang saya", null).setOnDismissListener { session++ }.show()
            .apply { getButton(AlertDialog.BUTTON_POSITIVE)?.visibility = android.view.View.GONE }
    }
    private fun close() { dialog?.dismiss(); dialog = null }
    private fun confirm(s: String, action: String = "Hapus", yes: () -> Unit) { AlertDialog.Builder(this).setMessage(s).setPositiveButton(action) { _, _ -> yes() }.setNegativeButton("Batal", null).show() }

    override fun onResume() { ListenService.paused = true; super.onResume() }
    override fun onStop() { ListenService.paused = false; session++; close(); super.onStop() }
    override fun onDestroy() { worker.shutdown(); super.onDestroy() }

    private companion object {
        private val GAPS = listOf(Triple("Ketat", 7f, "ramai, HP dekat mulut"), Triple("Sedang", VoiceEngine.GAP, "sehari-hari"), Triple("Longgar", 16f, "tempat sepi, HP agak jauh"))
        val LEVELS = listOf(Triple("Longgar", VoiceBook.LOOSE, "jarang menolakmu"), Triple("Normal", VoiceBook.NORMAL, "seimbang"), Triple("Ketat", VoiceBook.STRICT, "jarang menerima orang lain"))
        val SENTENCES = listOf("Insan, buka WhatsApp", "Insan, tolong buka kamera", "Telepon Ibu di WhatsApp", "Putar musik kesukaan saya", "Kembali ke layar utama", "Geser ke atas sedikit lagi",
            "Buka Instagram sekarang", "Lagu berikutnya", "Besok pagi saya mau pergi ke kampus", "Selamat pagi, apa kabar hari ini")
    }
}
