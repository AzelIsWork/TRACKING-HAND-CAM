package id.pelacaktangan

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.ContactsContract
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread
import kotlin.math.log10

/** Mendengarkan terus, juga saat layar mati, dan menjalankan perintah pemilik. */
class ListenService : Service(), Host {
    private val main = Handler(Looper.getMainLooper())
    private val speaker by lazy { Speaker(this) }
    private val wake by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "asisten:dengar") }
    private val queue = LinkedBlockingQueue<FloatArray>(400) // 13 detik
    @Volatile private var stopped = false
    @Volatile override var interpreter: Interpreter? = null; private set
    @Volatile private var stale = true
    @Volatile private var hints = ""
    @Volatile private var midSentence = false
    @Volatile private var shown = Mood.IDLE
    private val contacts = object : ContentObserver(main) { override fun onChange(self: Boolean) { stale = true } }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Perintah suara", NotificationManager.IMPORTANCE_LOW))
        try {
            val n = notification(if (Recognizer.unpacked(this)) "Menyiapkan…" else "Menyiapkan model suara, sekitar satu menit…")
            if (Build.VERSION.SDK_INT >= 30) startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(2, n)
        } catch (e: Exception) { Log.w(TAG, "Tidak boleh mulai dari latar belakang", e); stopSelf(); return }
        if (!Phonebook.allowed(this, Manifest.permission.RECORD_AUDIO) || !VoiceStore.load(this).ready) return stopSelf()
        wake.acquire(); speaker; ControlService.instance?.showBubble()
        if (Phonebook.allowed(this, Manifest.permission.READ_CONTACTS)) contentResolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, contacts)
        thread(name = "kenali") { process() }
        thread(name = "mikrofon") { record() }
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int { if (i?.action == STOP) stopSelf(); return START_STICKY }

    private fun notification(s: String): Notification = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_hand)
        .setContentTitle("Asisten mendengarkan").setContentText(s).setOngoing(true)
        .setContentIntent(PendingIntent.getActivity(this, 2, Intent(this, VoiceActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .addAction(Notification.Action.Builder(null, "Berhenti", PendingIntent.getService(this, 3, Intent(this, ListenService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)).build()).build()

    private fun status(s: String) { main.post { if (!stopped) { getSystemService(NotificationManager::class.java).notify(2, notification(s)); TrackerService.instance?.notice(s) } } }

    /** Mikrofon dilepas saat ada telepon atau saat layar rekam suara dibuka. */
    private fun record() {
        val audio = getSystemService(AudioManager::class.java)
        fun away() = paused || audio.mode != AudioManager.MODE_NORMAL && audio.mode != AudioManager.MODE_RINGTONE // saat berdering masih bisa disuruh mengangkat
        while (!stopped) {
            if (away()) { if (shown != Mood.REST && !busyNow()) main.post { if (!stopped) mood(Mood.REST) }; Thread.sleep(500); continue }
            if (shown == Mood.REST) { stale = true; main.post { if (!stopped) rest() } } // izin atau kontak mungkin baru berubah
            try {
                Mic().use { mic ->
                    var i = 0
                    while (!stopped) {
                        val x = mic.read()
                        if (++i % 16 == 0 && away()) break
                        // Suara asisten sendiri tidak perlu didengarkan.
                        if (!speaker.talking && !queue.offer(x)) queue.clear()
                        if (i % 2 == 0) ControlService.instance?.level(loud(x))
                    }
                }
            } catch (e: Exception) { Log.w(TAG, "Mikrofon", e); if (!stopped) Thread.sleep(2000) }
            queue.clear(); queue.offer(END)
        }
    }

    private fun busyNow() = shown == Mood.THINK || shown == Mood.SPEAK
    /** Skala desibel: bisikan sudah terlihat, teriakan tidak meluap. */
    private fun loud(x: FloatArray): Float { var e = 0f; for (v in x) e += v * v; return (((10 * log10(e / x.size + 1e-9f)) + 58) / 40).coerceIn(0f, 1f) }

    private fun process() {
        try {
            val engine = VoiceEngine.get(this); val recognizer = Recognizer.get(this)
            var n = 0
            main.post { if (!stopped) rest() }
            while (!stopped) {
                if (stale) {
                    stale = false
                    val apps = Phonebook.apps(this); val people = Phonebook.people(this)
                    interpreter = Interpreter(apps, people); usual = Prefs.usual(this); hints = Interpreter.hints(apps, people)
                }
                val x = queue.take()
                if (stopped) break
                if (x === END) { synchronized(engine) { engine.reset() }; midSentence = false; continue }
                val h = synchronized(engine) { engine.recognizer = recognizer; engine.hints = hints; engine.open = free; engine.usual = usual; engine.gap = Prefs.gap(this); engine.complete = ::complete; engine.feed(x, VoiceStore.load(this)) }
                val was = midSentence; midSentence = engine.active
                if (midSentence && !was) warm()
                if (h != null) main.post { if (!stopped) heard(h) }
                else if (midSentence && ++n % 6 == 0) { val t = engine.partial.lowercase(); if (t.isNotEmpty()) main.post { if (!stopped && midSentence && !busy) mood(Mood.HEAR, t) } }
                else if (was && !midSentence) main.post { if (!stopped) settle() }
            }
        } catch (e: Throwable) { Log.e(TAG, "Pengenal suara gagal", e); status("Pengenal suara gagal dimuat"); main.postDelayed({ stopSelf() }, 3000) }
    }

    @Volatile private var usual: Float? = null
    /** Ucapan diterima tanpa "Insan": sedang ditanya, baru dipanggil, atau masih bisa dibatalkan. */
    private val free get() = openUntil > 0 || asking != null || graceful

    /** Perintah pendek yang sudah pasti lengkap langsung dikerjakan. Nama kontak ditunggu, karena "di WhatsApp" bisa menyusul. */
    private fun complete(partial: String): Boolean {
        val t = partial.lowercase()
        if (asking != null) return Wake.answer(t) != null
        val order = Wake.inside(t) ?: if (free) t else return false
        return order.isNotBlank() && interpreter?.understand(order).let { it is Wish.Open || it is Wish.Do }
    }
    private fun warm() { val p = Prefs.provider(this); if (Secret.has(this, p) && SystemClock.elapsedRealtime() - warmed > 60_000) { warmed = SystemClock.elapsedRealtime(); thread { p.wire { null }.warm() } } }
    private var warmed = -100_000L

    // ---- Percakapan. Semua keadaan di bawah ini hanya disentuh dari thread utama. ----

    /** Pertanyaan ya/tidak yang sedang menunggu jawaban. */
    @Volatile private var asking: CompletableFuture<String?>? = null
    private var question = ""; private var repeated = false
    /** Sampai kapan ucapan diterima tanpa "Insan". */
    @Volatile private var openUntil = 0L
    /** Sesudah "Siti yang mana?", nama yang disebut dipakai untuk panggilan ini. */
    private var which: Wish.Which? = null; private var whichWhatsapp = false
    @Volatile private var graceful = false
    /** Nomor pekerjaan; berubah berarti pekerjaan lama dibatalkan. */
    @Volatile private var job = 0
    @Volatile private var current = 0
    private var busy = false
    private val expire = object : Runnable { override fun run() {
        if (midSentence) { main.postDelayed(this, 500); return }
        openUntil = 0; which = null
        val a = asking; asking = null
        if (a != null) a.complete("") else if (!busy) rest()
    } }

    private fun mood(m: Mood, s: String = "") { shown = m; ControlService.instance?.bubble(m, s) }
    private fun rest() { mood(Mood.IDLE); status(IDLE) }
    private val idle = Runnable { if (!busy && asking == null && openUntil == 0L) rest() }
    private fun restSoon(ms: Long = 4000) { main.removeCallbacks(idle); main.postDelayed(idle, ms) }

    /** Menerima ucapan berikutnya tanpa kata panggilan. */
    private fun listenOpen(ms: Long, hint: String) {
        openUntil = SystemClock.elapsedRealtime() + ms; mood(Mood.OPEN, hint); status(hint)
        main.removeCallbacks(expire); main.postDelayed(expire, ms)
    }

    /** Dipanggil "Insan" saja, lewat ketukan gelembung, atau gestur. */
    fun summon() {
        if (paused) return
        getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
        listenOpen(9000, "Ada yang bisa dibantu?")
    }

    fun onBubbleTap() { if (busy || speaker.talking) { cancel(); mood(Mood.NOTE, "Dibatalkan"); restSoon(2000) } else summon() }

    private fun cancel() {
        job++; busy = false; graceful = false; brain?.cancel(); speaker.stop(); which = null; openUntil = 0
        main.removeCallbacks(expire); asking?.complete(""); asking = null
    }

    internal fun heard(h: Heard) {
        Log.i(TAG, "nilai=${h.score} pemilik=${h.owner} tunggu=${h.lateMs}ms")
        val text = h.text?.lowercase()?.trim().orEmpty()
        if (!h.owner) {
            // Orang lain tidak dijawab. Hanya yang memanggil "Insan" yang terlihat di gelembung, supaya obrolan sekitar tidak mengganggu.
            if (!h.woken) return settle()
            mood(Mood.DENY, "Kecocokan %.2f, minimal %.2f".format(h.score, VoiceStore.load(this).limit)); main.postDelayed({ if (shown == Mood.DENY) settle() }, 2500); return
        }
        if (h.level < 0) { val u = usual; Prefs.setUsual(this, (if (u == null) h.level else u * .8f + h.level * .2f).also { usual = it }) }
        if (h.woken) runCatching { VoiceStore.learn(this, h) }.onFailure { Log.w(TAG, "Belajar", it) }
        asking?.let { a ->
            val said = Wake.after(text) ?: text
            when (Wake.answer(said)) {
                true -> { asking = null; close(); a.complete(null) }
                false -> { asking = null; close(); a.complete(said) }
                null -> if (repeated) { asking = null; close(); a.complete(said) } else { repeated = true; prompt("Maaf, kurang jelas. $question") }
            }
            return
        }
        if (graceful) { cancel(); say("Dibatalkan"); return }
        val open = openUntil > 0
        val order = (if (h.woken) Wake.inside(text) else Wake.after(text)) ?: if (open) text else {
            if (!busy && text.isNotEmpty()) { mood(Mood.NOTE, "$text (panggil “Insan” dulu)"); status("Terdengar: ${text.take(40)}"); restSoon() } else settle()
            return
        }
        if (order.isBlank()) { if (open && text.isEmpty()) listenOpen(7000, "Belum terdengar jelas, ulangi") else { if (busy) cancel(); summon() }; return }
        close()
        if (Wake.stop(order)) { val was = busy; cancel(); if (was || open) { mood(Mood.NOTE, "Oke"); restSoon(2000) } else obey(order); return }
        if (busy) cancel()
        obey(order)
    }

    private fun close() { openUntil = 0; main.removeCallbacks(expire) }
    /** Kembali ke tampilan yang sesuai setelah pesan singkat. */
    private fun settle() { if (asking != null) mood(Mood.OPEN, question) else if (busy) mood(Mood.THINK, doing) else if (openUntil > 0) mood(Mood.OPEN, "Silakan lanjut") else rest() }

    private var doing = ""
    private class Reply(val say: String, val chat: Boolean = false, val stop: Boolean = false)

    private fun obey(order: String) {
        val id = ++job; busy = true; doing = order; mood(Mood.THINK, order); status("Mengerjakan: ${order.take(40)}")
        val w = which; val wa = whichWhatsapp; which = null
        work.execute {
            if (id != job) return@execute
            current = id
            val r = try { solve(order, w, wa) } catch (e: Cancelled) { null } catch (e: BrainError) { Reply(e.message!!) }
                catch (e: Exception) { Log.w(TAG, "Perintah gagal", e); if (e.cause is Cancelled) null else Reply(e.message?.takeIf { e is ScreenReader.Refused } ?: "Maaf, itu gagal dikerjakan") }
            main.post {
                if (id != job || stopped) return@post
                busy = false
                when {
                    r == null -> rest()
                    r.say.isEmpty() -> { mood(Mood.NOTE, "Selesai"); restSoon(2000) }
                    else -> say(r.say) { if (r.stop) stopSelf() else if (r.chat || which != null) listenOpen(8000, "Silakan lanjut, tanpa “Insan”") }
                }
            }
        }
    }

    /** Perintah dasar dikerjakan langsung tanpa internet; sisanya ke AI. Di thread pekerja. */
    private fun solve(order: String, asked: Wish.Which?, askedWhatsapp: Boolean): Reply? {
        fun reply(o: Outcome) = Reply(if (o.failed) o.result else o.say ?: o.result)
        if (Regex("(jam|pukul) berapa( sekarang| ini)?$").containsMatchIn(order) && order.split(' ').size <= 5) return Reply("Sekarang jam " + SimpleDateFormat("HH.mm", Locale.ROOT).format(Date()))
        when (val c = Clock.parse(order, Calendar.getInstance().get(Calendar.HOUR_OF_DAY))) { is Clock.Alarm -> return reply(hands.alarm(c.hour, c.minute)); is Clock.Timer -> return reply(hands.timer(c.seconds)); null -> Unit }
        val i = interpreter
        val w = (if (asked != null) i?.understand("telepon $order" + if (askedWhatsapp) " di whatsapp" else "") else null) ?: i?.understand(order)
        when (w) {
            is Wish.Which -> { main.post { which = w; whichWhatsapp = askedWhatsapp || Interpreter.key(order).let { "sap" in it || "sab" in it } }; return Reply("Ada ${w.names.take(3).joinToString(" dan ")}. Yang mana?") }
            is Wish.Open -> return reply(hands.open(w.app))
            is Wish.Call, is Wish.Guess -> return reply(hands.callByName(w, "", true))
            is Wish.Do -> return if (w.action == Action.STOP) Reply(w.action.reply, stop = true) else reply(hands.act(w.action))
            null -> Unit
        }
        Interpreter.callee(order)?.let { (name, wa) -> if (!Secret.has(this) || name.split(' ').size <= 4) return reply(hands.callByName(null, name, wa)) }
        if (!Secret.has(this)) return Reply("Saya belum paham perintah itu. Pasang kunci AI di aplikasi supaya saya mengerti semua perintah")
        val now = SimpleDateFormat("EEEE d MMMM yyyy, HH.mm", Locale("id", "ID")).format(Date())
        val ai = mind(); val said = ai.ask(order, "Waktu: $now") ?: return null
        return Reply(said, chat = said.isNotEmpty() && ai.talking)
    }

    @Volatile private var brain: Brain? = null
    private var brainFor: Pair<Provider, Boolean>? = null
    /** Dibuat ulang kalau pilihan AI berubah, supaya obrolan lama tidak terbawa ke penyedia lain. */
    private fun mind(): Brain {
        val p = Prefs.provider(this); val want = p to Prefs.screen(this, p)
        return brain?.takeIf { brainFor == want } ?: Brain(p.wire { Secret.get(this, p) }, want.second) { n, a -> hands.use(n, a) }.also { brain = it; brainFor = want }
    }
    private val hands by lazy { Hands(this, this) }
    private val work = Executors.newSingleThreadExecutor()

    override fun check() { if (stopped || current != job) throw Cancelled() }
    override fun <T> onMain(f: () -> T): T {
        val t = FutureTask(f); main.post(t)
        try { return t.get(8, TimeUnit.SECONDS) } catch (e: ExecutionException) { throw e.cause ?: e } catch (e: TimeoutException) { throw ScreenReader.Refused("HP sedang lambat menanggapi") }
    }
    private fun <T> CompletableFuture<T>.wait(): T { while (true) { check(); try { return get(200, TimeUnit.MILLISECONDS) } catch (_: TimeoutException) { } } }
    override fun sayAndWait(s: String) { val f = CompletableFuture<Boolean>(); val id = current; main.post { if (id == job) say(s) { f.complete(true) } }; f.wait() }
    override fun confirm(question: String): String? {
        val f = CompletableFuture<String?>(); val id = current
        main.post { if (id == job) { asking = f; this.question = question; repeated = false; prompt(question) } }
        val a = f.wait(); check(); main.post { if (id == job) mood(Mood.THINK, doing) }; return a
    }
    private fun prompt(s: String) { close(); say(s) { if (asking != null) listenOpen(10_000, "Bilang “ya” atau “batal”") } }
    override fun grace(ms: Long) {
        graceful = true
        try { val end = SystemClock.elapsedRealtime() + ms; while (SystemClock.elapsedRealtime() < end || midSentence) { check(); Thread.sleep(100) }; check() } finally { graceful = false }
    }

    private fun say(s: String, then: (() -> Unit)? = null) {
        main.removeCallbacks(idle); status(s); mood(Mood.SPEAK, s)
        speaker.say(s) { if (busy) mood(Mood.THINK, doing) else { mood(Mood.NOTE, s); restSoon(5000) }; then?.invoke() }
    }

    override fun onDestroy() {
        stopped = true; instance = null; job++
        ControlService.instance?.hideBubble(); asking?.complete(""); work.shutdownNow()
        main.removeCallbacksAndMessages(null)
        queue.clear(); queue.offer(END)
        runCatching { contentResolver.unregisterContentObserver(contacts) }
        speaker.close(); if (wake.isHeld) wake.release()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "Asisten"
        private const val CHANNEL = "suara"
        private const val IDLE = "Katakan “Insan, buka WhatsApp”"
        const val STOP = "id.pelacaktangan.STOP_SUARA"
        private val END = FloatArray(0)
        @Volatile var paused = false
        var instance: ListenService? = null; private set
        val running get() = instance != null
        fun start(c: Context) = try { c.startForegroundService(Intent(c, ListenService::class.java)); true } catch (e: Exception) { Log.w(TAG, "Gagal mulai", e); false }
    }
}
