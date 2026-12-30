package id.pelacaktangan

import android.Manifest
import android.app.KeyguardManager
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
import android.provider.ContactsContract
import android.util.Log
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/** Mendengarkan terus, juga saat layar mati, dan menjalankan perintah pemilik. */
class ListenService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val speaker by lazy { Speaker(this) }
    private val wake by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "asisten:dengar") }
    private val queue = LinkedBlockingQueue<FloatArray>(400) // 13 detik
    @Volatile private var stopped = false
    @Volatile private var interpreter: Interpreter? = null
    @Volatile private var stale = true
    @Volatile private var hints = ""
    @Volatile private var midSentence = false
    private var pending: Wish.Call? = null
    private val dial = Runnable { dialNow() }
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
        wake.acquire(); speaker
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
        fun away() = paused || audio.mode != AudioManager.MODE_NORMAL
        while (!stopped) {
            if (away()) { Thread.sleep(500); continue }
            try {
                Mic().use { mic ->
                    var i = 0
                    while (!stopped) {
                        val x = mic.read()
                        if (++i % 16 == 0 && away()) break
                        // Suara asisten sendiri tidak perlu didengarkan.
                        if (!speaker.talking && !queue.offer(x)) queue.clear()
                    }
                }
            } catch (e: Exception) { Log.w(TAG, "Mikrofon", e); if (!stopped) Thread.sleep(2000) }
            queue.clear(); queue.offer(END)
        }
    }

    private fun process() {
        try {
            val engine = VoiceEngine.get(this); val recognizer = Recognizer.get(this)
            status(IDLE)
            while (!stopped) {
                if (stale) {
                    stale = false
                    val apps = Phonebook.apps(this); val people = Phonebook.people(this)
                    interpreter = Interpreter(apps, people); hints = Interpreter.hints(apps, people)
                }
                val x = queue.take()
                if (stopped) break
                if (x === END) { synchronized(engine) { engine.reset() }; midSentence = false; continue }
                val h = synchronized(engine) { engine.recognizer = recognizer; engine.hints = hints; engine.feed(x, VoiceStore.load(this)) }
                midSentence = engine.speaking && !engine.ignore
                if (h != null) { val w = h.text?.let { interpreter?.understand(it) }; main.post { if (!stopped) heard(h, w) } }
            }
        } catch (e: Throwable) { Log.e(TAG, "Pengenal suara gagal", e); status("Pengenal suara gagal dimuat"); main.postDelayed({ stopSelf() }, 3000) }
    }

    private fun heard(h: Heard, w: Wish?) {
        Log.i(TAG, "mirip=${h.similarity} pemilik=${h.owner} tunggu=${h.lateMs}ms")
        if (!h.owner) return
        // Selama jeda sebelum menelepon, ucapan apa pun dari pemilik berarti batal.
        if (pending != null) { pending = null; main.removeCallbacks(dial); say("Dibatalkan"); if (w == null) return }
        when (w) {
            null -> status("Bukan perintah: ${h.text?.lowercase()?.take(40)}")
            is Wish.Which -> say("Ada ${w.names.take(3).joinToString(" dan ")}. Sebut nama lengkapnya")
            is Wish.Open -> { val i = packageManager.getLaunchIntentForPackage(w.app.pkg); if (i == null) say("${w.app.label} tidak bisa dibuka") else { say("Membuka ${w.app.label}"); go(i, w.app.pkg) } }
            is Wish.Call -> ask(w)
            is Wish.Do -> perform(w.action)
        }
    }

    private fun ask(w: Wish.Call) {
        val via = if (w.whatsapp) " di WhatsApp" else ""
        when {
            Phonebook.call(w.person, w.whatsapp) == null -> say(if (w.whatsapp) "${w.person.name} tidak ada di WhatsApp" else "${w.person.name} tidak punya nomor telepon")
            !Phonebook.allowed(this, Manifest.permission.CALL_PHONE) -> say("Izin menelepon belum diberikan")
            else -> { pending = w; say("Menelepon ${w.person.name}$via") { if (pending === w) main.postDelayed(dial, 1800) } }
        }
    }

    private fun dialNow() {
        val w = pending ?: return
        if (midSentence) { main.postDelayed(dial, 300); return } // ada yang bicara: tunggu, mungkin pembatalan
        pending = null
        Phonebook.call(w.person, w.whatsapp)?.let { go(it, null) }
    }

    private fun perform(a: Action) {
        if (a == Action.STOP) { say(a.reply) { stopSelf() }; return }
        val c = ControlService.instance
        if (c == null) say("Izin aksesibilitas belum aktif")
        else if (c.run(a.command!!, voice = true)) say(a.reply) else say("Layar masih terkunci")
    }

    private fun go(target: Intent, pkg: String?) {
        // Android hanya mengizinkan layanan aksesibilitas membuka layar dari latar belakang.
        val from: Context = ControlService.instance ?: return say("Izin aksesibilitas belum aktif")
        if (pkg != null && pkg == cameraPackage()) TrackerService.instance?.yieldCamera()
        val awake = getSystemService(PowerManager::class.java).isInteractive; val km = getSystemService(KeyguardManager::class.java)
        try { from.startActivity(if (awake && !km.isKeyguardLocked) target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else WakeActivity.intent(this, target)) }
        catch (e: Exception) { Log.w(TAG, "Gagal membuka", e); say("Tidak bisa dibuka") }
        if (km.isKeyguardLocked && km.isDeviceSecure && target.action != Intent.ACTION_CALL) say("Buka kunci layar dulu")
    }

    private fun cameraPackage() = Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).resolveActivity(packageManager)?.packageName

    private fun say(s: String, then: (() -> Unit)? = null) { status(s); speaker.say(s) { then?.invoke(); main.postDelayed({ if (!stopped && pending == null) status(IDLE) }, 4000) } }

    override fun onDestroy() {
        stopped = true; instance = null
        main.removeCallbacksAndMessages(null)
        queue.clear(); queue.offer(END)
        runCatching { contentResolver.unregisterContentObserver(contacts) }
        speaker.close(); if (wake.isHeld) wake.release()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "Asisten"
        private const val CHANNEL = "suara"
        private const val IDLE = "Katakan misalnya “buka WhatsApp”"
        const val STOP = "id.pelacaktangan.STOP_SUARA"
        private val END = FloatArray(0)
        @Volatile var paused = false
        var instance: ListenService? = null; private set
        val running get() = instance != null
        fun start(c: Context) = try { c.startForegroundService(Intent(c, ListenService::class.java)); true } catch (e: Exception) { Log.w(TAG, "Gagal mulai", e); false }
    }
}
