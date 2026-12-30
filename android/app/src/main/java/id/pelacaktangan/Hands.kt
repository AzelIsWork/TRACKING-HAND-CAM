package id.pelacaktangan

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.AlarmManager
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.PowerManager
import android.provider.AlarmClock
import android.util.Log
import org.json.JSONObject
import java.util.Calendar

class Cancelled : Exception("Dibatalkan")

/** Yang dibutuhkan [Hands] dari layanan suara. Semua dipanggil dari thread pekerja dan boleh menunggu. */
interface Host {
    val interpreter: Interpreter?
    /** Dilempar [Cancelled] kalau pengguna membatalkan. */
    fun check()
    fun <T> onMain(f: () -> T): T
    fun sayAndWait(s: String)
    /** Bertanya lewat suara. Null = setuju; selain itu kata-kata pengguna ("" kalau tidak menjawab). */
    fun confirm(question: String): String?
    /** Menunggu sebentar; ucapan apa pun dari pemilik membatalkan. */
    fun grace(ms: Long)
}

/** Mengerjakan perintah di HP: dipakai oleh perintah langsung maupun oleh AI. Hanya dari thread pekerja. */
class Hands(private val c: Context, private val host: Host) {
    private val audio get() = c.getSystemService(AudioManager::class.java)
    private val keyguard get() = c.getSystemService(KeyguardManager::class.java)

    private fun control() = ControlService.instance ?: throw ScreenReader.Refused("Izin aksesibilitas belum aktif")

    private fun until(ms: Long, ok: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (true) { host.check(); if (host.onMain(ok)) return true; if (System.currentTimeMillis() >= end) return false; Thread.sleep(200) }
    }

    /** Membuka layar tujuan, menyalakan HP bila perlu. Null kalau berhasil, atau alasannya. */
    private fun launch(target: Intent): String? {
        val from = ControlService.instance ?: return "Izin aksesibilitas belum aktif. Nyalakan dulu di pengaturan"
        val locked = keyguard.isKeyguardLocked; val awake = c.getSystemService(PowerManager::class.java).isInteractive
        try { host.onMain { from.startActivity(if (awake && !locked) target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else WakeActivity.intent(c, target)) } }
        catch (e: Exception) { Log.w("Asisten", "Gagal membuka", e); return "Tidak bisa dibuka" }
        if (!locked || target.action == Intent.ACTION_CALL) return null
        if (keyguard.isDeviceSecure) host.sayAndWait("Buka kunci layar dulu")
        return if (until(20_000) { !keyguard.isKeyguardLocked }) null else "Layar masih terkunci"
    }

    fun open(app: App): Outcome {
        val i = c.packageManager.getLaunchIntentForPackage(app.pkg) ?: return Outcome("${app.label} tidak bisa dibuka", failed = true)
        val camera = Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).resolveActivity(c.packageManager)?.packageName
        if (app.pkg == camera) host.onMain { TrackerService.instance?.yieldCamera() }
        launch(i)?.let { return Outcome(it, failed = true) }
        return Outcome("${app.label} terbuka", "Membuka ${app.label}")
    }

    fun call(p: Person, whatsapp: Boolean): Outcome {
        val i = Phonebook.call(p, whatsapp)
        if (i == null && !(whatsapp && p.number != null)) return Outcome(if (whatsapp) "${p.name} tidak ada di WhatsApp" else "${p.name} tidak punya nomor telepon", failed = true)
        if (!Phonebook.allowed(c, Manifest.permission.CALL_PHONE)) return Outcome("Izin menelepon belum diberikan", failed = true)
        host.sayAndWait("Menelepon ${p.name}" + if (whatsapp) " di WhatsApp" else ""); host.grace(1300)
        if (!whatsapp) { launch(i!!)?.let { return Outcome(it, failed = true) }; return Outcome("Panggilan dimulai", "") }
        // Cara pertama: jalan pintas kontak. Sebagian versi WhatsApp mengabaikannya atau bertanya lagi.
        if (i != null) { launch(i)?.let { return Outcome(it, failed = true) }; if (ringing(p.whatsappPkg, 5000)) return Outcome("Panggilan WhatsApp dimulai", "") }
        // Cara kedua: buka obrolannya, lalu tekan tombol panggilan suara.
        val chat = chat(p, null) ?: return Outcome("WhatsApp tidak memulai panggilan", failed = true)
        launch(chat)?.let { return Outcome(it, failed = true) }
        return dial(p.whatsappPkg)
    }

    /** Menekan ikon telepon di obrolan yang sudah terbuka. */
    private fun dial(pkg: String): Outcome {
        val pressed = until(7000) { control().reader.press(pkg) { l, id -> "video" !in l && "video" !in id && (l.startsWith("panggilan suara") || l.startsWith("voice call") || l.startsWith("telepon suara") || id == "voice_call" || id == "menuitem_voice_call") } }
        if (pressed && ringing(pkg, 6000)) return Outcome("Panggilan WhatsApp dimulai", "")
        return Outcome("WhatsApp tidak memulai panggilan. Obrolannya sudah terbuka, tekan ikon telepon di kanan atas", failed = true)
    }

    /** Kontak yang tersimpan di dalam WhatsApp saja tidak ada di buku telepon HP, jadi dicari di aplikasinya. Isi layarnya tidak dikirim ke mana pun. */
    private fun lookup(name: String): Outcome {
        val pkg = "com.whatsapp"; val missing = Outcome("Kontak $name tidak ditemukan", "Saya dengar nama $name, tapi tidak ada kontak yang mirip", failed = true)
        val i = c.packageManager.getLaunchIntentForPackage(pkg) ?: return missing
        if (keyguard.isKeyguardLocked) return missing
        launch(i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))?.let { return missing }
        if (!until(5000) { control().reader.press(pkg) { l, id -> id in SEARCH || l == "cari" || l == "search" } }) return missing
        if (!until(3000) { control().reader.fill(pkg, name) }) return missing
        var hit: Pair<String, String>? = null
        until(3500) { hit = control().reader.texts(pkg).filter { "name" in it.second }.firstOrNull { Interpreter(emptyList(), listOf(Person(it.first, null, null))).find(name, true) is Wish.Call }; hit != null }
        val (label, id) = hit ?: return missing
        host.confirm("Ketemu $label di WhatsApp. Telepon?")?.let { return Outcome("Tidak ditelepon", "Oke, tidak jadi") }
        if (!until(2000) { control().reader.press(pkg) { l, d -> l == label && d == id } }) return Outcome("Obrolan $label tidak bisa dibuka", failed = true)
        return dial(pkg)
    }

    /** Dari nama yang diucapkan sampai menelepon, untuk perintah langsung maupun AI. */
    fun callByName(w: Wish?, name: String, whatsapp: Boolean): Outcome = when (w) {
        is Wish.Call -> call(w.person, w.whatsapp)
        is Wish.Guess -> host.confirm("Maksudnya ${w.person.name}?")?.let { Outcome("Bukan ${w.person.name}. Tanyakan nama yang benar", "Oke, coba sebutkan lagi namanya", failed = true) } ?: call(w.person, w.whatsapp)
        else -> if (!Phonebook.allowed(c, Manifest.permission.READ_CONTACTS)) Outcome("Izin kontak belum diberikan. Buka aplikasi, lalu Perintah suara, Kontak dan telepon", failed = true)
            else if (host.interpreter?.known == 0) Outcome("Tidak ada kontak yang terbaca di HP ini", failed = true)
            else if (whatsapp) lookup(name) else Outcome("Saya dengar nama $name, tapi tidak ada kontak yang mirip", failed = true)
    }

    /** Menunggu nada panggil; pertanyaan "Mulai panggilan?" dari WhatsApp dijawab karena pengguna sudah memintanya. */
    private fun ringing(pkg: String, ms: Long) = until(ms) {
        if (audio.mode != AudioManager.MODE_NORMAL) true
        else { ControlService.instance?.reader?.press(pkg) { l, _ -> l in CALL_BUTTONS }; false }
    }

    private fun chat(p: Person, text: String?): Intent? = p.number?.let {
        Intent(Intent.ACTION_VIEW, Uri.Builder().scheme("whatsapp").authority("send").appendQueryParameter("phone", it).apply { if (text != null) appendQueryParameter("text", text) }.build()).setPackage(p.whatsappPkg)
    }

    fun message(p: Person, text: String): Outcome {
        val i = chat(p, text) ?: return Outcome("Nomor WhatsApp ${p.name} tidak ditemukan", failed = true)
        host.confirm("Kirim ke ${p.name}: $text. Kirim?")?.let { return Outcome("Tidak dikirim. " + if (it.isEmpty()) "Pengguna tidak menjawab." else "Kata pengguna: $it") }
        launch(i)?.let { return Outcome("$it. Pesan belum terkirim", failed = true) }
        val send = { l: String, id: String -> id == "send" || l == "kirim" || l == "send" }
        if (!until(9000) { control().reader.press(p.whatsappPkg, send) }) return Outcome("Tombol kirim tidak ditemukan. Pesannya belum terkirim, tapi sudah tertulis di layar", failed = true)
        // Tombol kirim berubah menjadi mikrofon setelah kolomnya kosong.
        val gone = until(3000) { val r = control().reader; r.current() == p.whatsappPkg && !r.has(p.whatsappPkg, send) }
        return if (gone) Outcome("Pesan terkirim ke ${p.name}", "Terkirim ke ${p.name}") else Outcome("Belum pasti terkirim, minta pengguna memeriksa WhatsApp", failed = true)
    }

    fun alarm(hour: Int, minute: Int, label: String = "", days: List<String> = emptyList()): Outcome {
        if (hour !in 0..23 || minute !in 0..59) return Outcome("Jamnya tidak sah", failed = true)
        val i = Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, hour).putExtra(AlarmClock.EXTRA_MINUTES, minute).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (label.isNotBlank()) i.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        val picked = days.map { Brain.DAYS.indexOf(it) + 1 }.filter { it > 0 }
        if (picked.isNotEmpty()) i.putExtra(AlarmClock.EXTRA_DAYS, ArrayList(picked))
        start(i, "Aplikasi jam di HP ini tidak menerima perintah alarm")?.let { return it }
        val at = Clock.Alarm(hour, minute).label
        val due = Calendar.getInstance().run { set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute); set(Calendar.SECOND, 0); if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DATE, 1); timeInMillis }
        // Android hanya memberi tahu alarm terdekat: harus sama atau lebih awal dari yang baru dipasang.
        val seen = until(4000) { c.getSystemService(AlarmManager::class.java).nextAlarmClock?.let { picked.isNotEmpty() || it.triggerTime <= due + 60_000 } == true }
        return if (seen) Outcome("Alarm $at terpasang", "Alarm jam $at sudah dipasang") else Outcome("Alarm $at sudah diminta, tapi belum terlihat terpasang. Minta pengguna memeriksa aplikasi jam", "Alarm jam $at sudah saya minta, tapi tolong periksa di aplikasi jam")
    }

    fun timer(seconds: Int, label: String = ""): Outcome {
        if (seconds !in 1..86400) return Outcome("Lamanya harus 1 detik sampai 24 jam", failed = true)
        val i = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (label.isNotBlank()) i.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        start(i, "Aplikasi jam di HP ini tidak menerima perintah timer")?.let { return it }
        val t = listOf(seconds / 3600 to "jam", seconds / 60 % 60 to "menit", seconds % 60 to "detik").filter { it.first > 0 }.joinToString(" ") { "${it.first} ${it.second}" }
        return Outcome("Timer $t diminta ke aplikasi jam", "Timer $t dimulai")
    }

    /** Aplikasi jam bekerja tanpa layar, jadi kunci layar tidak perlu dibuka. */
    private fun start(i: Intent, missing: String): Outcome? = try { val s = control(); host.onMain { s.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; null }
        catch (e: ScreenReader.Refused) { Outcome(e.message!!, failed = true) } catch (e: Exception) { Log.w("Asisten", "Jam", e); Outcome(missing, failed = true) }

    fun act(a: Action): Outcome {
        if (a == Action.ANSWER || a == Action.REJECT) return incoming(a == Action.ANSWER)
        val s = control()
        fun global(id: Int) = if (keyguard.isKeyguardLocked) false else host.onMain { s.performGlobalAction(id) }
        val ok = when (a) {
            Action.RECENTS -> global(AccessibilityService.GLOBAL_ACTION_RECENTS)
            Action.NOTIFICATIONS -> global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            Action.SCREENSHOT -> global(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
            Action.LOCK -> host.onMain { s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) }
            Action.LIGHT_ON, Action.LIGHT_OFF -> { if (!torch(a == Action.LIGHT_ON)) return Outcome("Senter tidak bisa dipakai sekarang", failed = true); true }
            else -> a.command != null && host.onMain { s.run(a.command, voice = true) }
        }
        return if (ok) Outcome("Selesai", a.reply) else Outcome("Layar masih terkunci", failed = true)
    }

    /** Telepon biasa lewat Android; WhatsApp lewat tombolnya di layar. */
    @Suppress("DEPRECATION") @android.annotation.SuppressLint("MissingPermission")
    private fun incoming(yes: Boolean): Outcome {
        val words = if (yes) listOf("jawab", "terima", "angkat", "answer", "accept") else listOf("tolak", "decline", "reject")
        if (Phonebook.allowed(c, Manifest.permission.ANSWER_PHONE_CALLS) && audio.mode == AudioManager.MODE_RINGTONE) {
            val t = c.getSystemService(android.telecom.TelecomManager::class.java)
            val done = runCatching { if (yes) { t.acceptRingingCall(); until(2000) { audio.mode == AudioManager.MODE_IN_CALL } } else t.endCall() }.getOrDefault(false)
            if (done) return Outcome("Selesai", "")
        }
        return if (until(2500) { control().reader.ringing { l -> words.any(l::startsWith) } }) Outcome("Selesai", "") else Outcome("Saya tidak menemukan telepon masuk di layar", failed = true)
    }

    private fun torch(on: Boolean) = try {
        val m = c.getSystemService(CameraManager::class.java)
        val id = m.cameraIdList.first { m.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        m.setTorchMode(id, on); true
    } catch (e: Exception) { Log.w("Asisten", "Senter", e); false }

    private fun search(place: String, words: String): Outcome {
        val q = Uri.encode(words)
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(when (place) {
            "youtube" -> "https://www.youtube.com/results?search_query=$q"; "maps" -> "https://www.google.com/maps/search/?api=1&query=$q"
            "playstore" -> "market://search?q=$q"; else -> "https://www.google.com/search?q=$q" }))
        launch(i)?.let { return Outcome(it, failed = true) }
        return Outcome("Hasil pencarian terbuka", "Ini hasil pencarian $words")
    }

    /** Pintu masuk untuk AI. */
    fun use(name: String, a: JSONObject): Outcome = try {
        host.check()
        when (name) {
            "buka_aplikasi" -> (host.interpreter?.understand("buka " + a.getString("nama")) as? Wish.Open)?.let { open(it.app) } ?: Outcome("Aplikasi itu tidak ditemukan di HP", failed = true)
            "telepon", "kirim_whatsapp" -> {
                val wa = name != "telepon" || a.getString("lewat") == "whatsapp"
                val who = a.getString("nama"); val w = host.interpreter?.find(who, wa)
                if (name == "telepon" && w !is Wish.Which) callByName(w, who, wa) else when (w) {
                    is Wish.Call -> message(w.person, a.getString("pesan"))
                    is Wish.Guess -> message(w.person, a.getString("pesan"))
                    is Wish.Which -> Outcome("Ada beberapa kontak: ${w.names.take(4).joinToString(", ")}. Tanyakan yang mana", failed = true)
                    else -> Outcome("Kontak $who tidak ditemukan di buku telepon HP", failed = true)
                }
            }
            "alarm" -> alarm(a.getInt("jam"), a.getInt("menit"), a.optString("label"), a.optJSONArray("hari")?.let { d -> (0 until d.length()).map { d.getString(it) } }.orEmpty())
            "timer" -> timer(a.getInt("detik"), a.optString("label"))
            "cari" -> search(a.getString("tempat"), a.getString("kata"))
            "aksi" -> Action.entries.firstOrNull { it.name == a.getString("nama") && it != Action.STOP }?.let(::act) ?: Outcome("Tindakan tidak dikenal", failed = true)
            "lihat_layar" -> { unlocked(); Outcome(look()) }
            "gulir" -> { unlocked(); act(if (a.getString("arah") == "bawah") Action.UP else Action.DOWN); after() }
            "sentuh" -> { unlocked(); touch(a.getInt("nomor")) }
            "ketik" -> { unlocked(); host.onMain { control().reader.type(a.getInt("nomor"), a.getString("teks")) }; after() }
            else -> Outcome("Alat tidak dikenal", failed = true)
        }
    } catch (e: ScreenReader.Refused) { Outcome(e.message!!, failed = true) }

    private fun unlocked() { if (keyguard.isKeyguardLocked) throw ScreenReader.Refused("Layar masih terkunci") }
    private fun look() = host.onMain { control().reader.read() }
    /** Layar butuh waktu untuk berubah sesudah disentuh. */
    private fun after(): Outcome { Thread.sleep(1100); host.check(); return Outcome(try { "Selesai. Layar sekarang:\n" + look() } catch (e: ScreenReader.Refused) { "Selesai. ${e.message}" }, "Selesai") }

    private fun touch(number: Int): Outcome {
        val r = control().reader
        val (label, id) = host.onMain { r.name(number) }
        if (ScreenReader.risky(label, id)) {
            host.confirm("Tekan tombol ${label.ifEmpty { id.replace('_', ' ').ifEmpty { "tanpa nama" } }.take(40)}?")?.let { return Outcome("Tidak ditekan. " + if (it.isEmpty()) "Pengguna tidak menjawab." else "Kata pengguna: $it") }
            // Isi layar bisa berubah selama bertanya; tombol yang ditekan harus tetap yang disetujui.
            if (host.onMain { r.name(number) } != label to id) return Outcome("Layarnya berubah, baca lagi", failed = true)
        }
        host.onMain { r.touch(number) }
        return after()
    }

    private companion object { val SEARCH = setOf("menuitem_search", "my_search_bar", "search_bar_inner_layout", "search_text", "search_icon"); val CALL_BUTTONS = setOf("panggil", "telepon", "call", "mulai panggilan", "start call", "panggilan suara", "voice call") }
}
