package id.pelacaktangan

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.util.Size
import android.view.Display
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import java.util.concurrent.Executors

/** Membaca kamera depan di latar belakang dan mengubahnya menjadi perintah. */
class TrackerService : LifecycleService() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val engine = Engine() // hanya disentuh di thread utama
    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private var yielded = false
    private var stopped = false
    private val voiceThread = Executors.newSingleThreadExecutor()
    private val speaker by lazy { Speaker(this) }
    @Volatile private var listening = false
    private var notice: String? = null
    private var noticeUntil = 0L

    // Hanya disentuh di thread worker
    private var landmarker: HandLandmarker? = null
    private var pinching = false
    private var lastTs = 0L
    private val stamps = ArrayDeque<Long>()

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_OFF) { provider?.unbindAll(); ControlService.instance?.dropGrab(); engine.setActive(false); engine.reset(); message("Dijeda") }
            else if (!yielded) bind()
        }
    }
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(id: Int) { analysis?.targetRotation = rotation() }
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Pelacakan tangan", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, TrackerService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_hand)
            .setContentTitle("Asisten Gestur memakai kamera").setContentText("Ketuk untuk pengaturan")
            .setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Berhenti", stop).build()).build()
        if (Build.VERSION.SDK_INT >= 30) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or (if (micOk()) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)) else startForeground(1, n)

        registerReceiver(screenReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) })
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, main)
        ControlService.instance?.showOverlay()

        worker.execute {
            try { landmarker = createLandmarker() }
            catch (e: Throwable) { Log.e(TAG, "Model gagal dimuat", e); main.post { message("Pelacak gagal dimuat") } }
        }
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try { provider = future.get(); if (!stopped) bind() }
            catch (e: Exception) { Log.e(TAG, "Kamera gagal", e); message("Kamera gagal dibuka") }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == STOP) stopSelf()
        return START_NOT_STICKY
    }

    private fun createLandmarker() = HandLandmarker.createFromOptions(this,
        HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").setDelegate(Delegate.CPU).build())
            .setRunningMode(RunningMode.VIDEO)
            .setNumHands(1) // satu tangan: jauh lebih ringan
            .setMinHandDetectionConfidence(.55f).setMinHandPresenceConfidence(.55f).setMinTrackingConfidence(.5f)
            .build())

    private fun rotation() = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).rotation

    private fun bind() {
        val p = provider ?: return
        try {
            p.unbindAll()
            val a = ImageAnalysis.Builder()
                .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(
                    ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setTargetRotation(rotation()).build()
            a.setAnalyzer(worker, ::analyze)
            p.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, a)
            analysis = a
        } catch (e: Exception) { Log.e(TAG, "Kamera gagal", e); message("Kamera gagal dibuka") }
    }

    /** Thread worker. */
    private fun analyze(image: ImageProxy) {
        val lm = landmarker
        if (lm == null || listening) { image.close(); return }
        try {
            // Tegakkan, cerminkan, dan kecilkan sekaligus.
            val raw = image.toBitmap()
            val k = 320f / minOf(raw.width, raw.height)
            val m = Matrix().apply { postRotate(image.imageInfo.rotationDegrees.toFloat()); postScale(-k, k) }
            val frame = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
            val ts = maxOf(SystemClock.uptimeMillis(), lastTs + 1); lastTs = ts
            val res = lm.detectForVideo(BitmapImageBuilder(frame).build(), ts)
            val pts = res.landmarks().firstOrNull()?.map { P(it.x(), it.y(), it.z()) }
            val hand = pts?.let { s -> Gestures.read(res.worldLandmarks()[0].map { P(it.x(), it.y(), it.z()) }, s, pinching) }
            pinching = hand?.pinching ?: false
            stamps.addLast(ts); while (ts - stamps.first() > 1000) stamps.removeFirst()
            val fps = stamps.size
            main.post { onHand(ts, hand, pts, frame, fps) }
        } catch (e: Exception) { Log.e(TAG, "Deteksi gagal", e) }
        finally { image.close() }
    }

    private fun onHand(ts: Long, hand: Hand?, pts: List<P>?, frame: Bitmap, fps: Int) {
        if (stopped || yielded || listening) return
        val out = ControlService.instance ?: return
        // Pangkal telunjuk dipakai untuk kursor karena tetap tenang saat mencubit.
        engine.aspect = frame.width / frame.height.toFloat()
        val commands = engine.update(ts, hand, pts?.get(5)?.x ?: 0f, pts?.get(5)?.y ?: 0f)
        for (c in commands) { if (c !is Command.Volume && c !is Command.GrabMove) buzz(c == Command.Changed); if (c == Command.Listen) listen() else out.run(c) }
        if (yielded || listening) return
        out.render(Snapshot(frame, pts, engine.active, engine.mode, if (engine.grabbing) "Membawa" else engine.gesture?.label, engine.hold, engine.grabbing || hand?.pinching == true, fps, if (ts < noticeUntil) notice else null), engine)
    }

    private fun buzz(strong: Boolean) {
        getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(if (strong) 60 else 25, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun message(s: String) {
        ControlService.instance?.render(Snapshot(null, null, engine.active, engine.mode, null, 0f, false, 0, s), engine)
    }

    /* ---- Perintah suara ---- */
    private fun micOk() = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun listen() {
        if (getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) return
        val book = VoiceStore.load(this)
        if (!micOk() || book.samples.isEmpty()) return say("Rekam suaramu dulu", "Rekam suaramu dulu di aplikasi")
        listening = true // pelacakan tangan istirahat supaya HP fokus ke suara
        message("Mendengarkan…")
        voiceThread.execute {
            val r = try { VoiceEar.get(this).hear()?.let { main.post { if (listening) message("Memeriksa…") }; VoiceEar.get(this).judge(it, book) } }
                catch (e: Throwable) { Log.e(TAG, "Suara gagal", e); null }
            main.post { listening = false; if (!stopped) heard(r) }
        }
    }

    private fun heard(r: Verdict?) {
        when {
            r == null -> say("Tidak terdengar", "Tidak terdengar")
            r.kind == Verdict.Kind.STRANGER -> say("Bukan suaramu", "Maaf, suara tidak dikenali")
            r.kind == Verdict.Kind.UNCLEAR -> say("Kurang jelas", "Kurang jelas, coba ulangi")
            else -> {
                val v = VoiceCommand.entries.first { it.name == r.command }
                say(v.phrase, v.reply(this))
                if (v.command == null) engine.setActive(false) else ControlService.instance?.run(v.command)
            }
        }
    }

    private fun say(short: String, spoken: String) {
        notice = short; noticeUntil = SystemClock.uptimeMillis() + 2500
        message(short); speaker.say(spoken)
    }

    fun onMiniTap() { if (yielded) resumeCamera() else { ControlService.instance?.dropGrab(); engine.setActive(!engine.active); buzz(true) } }

    /* ---- Bergantian kamera dengan aplikasi kamera ---- */
    private val busy = mutableSetOf<String>()
    private var sawBusy = false
    private val resume = Runnable { resumeCamera() }
    private val availability = object : CameraManager.AvailabilityCallback() {
        override fun onCameraUnavailable(id: String) { busy += id; sawBusy = true; main.removeCallbacks(resume) }
        override fun onCameraAvailable(id: String) {
            busy -= id
            // Jeda sebentar: berganti kamera depan/belakang juga melepas kamera sesaat.
            if (sawBusy && busy.isEmpty()) { main.removeCallbacks(resume); main.postDelayed(resume, 2000) }
        }
    }

    fun yieldCamera() {
        if (yielded) return
        yielded = true
        provider?.unbindAll(); ControlService.instance?.dropGrab(); engine.reset(); message("Kamera dipakai")
        busy.clear(); sawBusy = false
        // Beri waktu kamera kita sendiri terlepas sebelum mulai memantau.
        main.postDelayed({
            if (yielded && !stopped) {
                getSystemService(CameraManager::class.java).registerAvailabilityCallback(availability, main)
                main.postDelayed(resume, 15000) // aplikasi kamera ternyata tidak terbuka
            }
        }, 800)
    }

    fun resumeCamera() {
        if (!yielded) return
        yielded = false
        main.removeCallbacks(resume)
        getSystemService(CameraManager::class.java).unregisterAvailabilityCallback(availability)
        if (!stopped) { message("Menyiapkan kamera"); bind() }
    }

    override fun onDestroy() {
        stopped = true
        provider?.unbindAll()
        main.removeCallbacksAndMessages(null)
        getSystemService(CameraManager::class.java).unregisterAvailabilityCallback(availability)
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        unregisterReceiver(screenReceiver)
        voiceThread.shutdownNow(); speaker.close()
        worker.execute { landmarker?.close(); landmarker = null }
        worker.shutdown()
        ControlService.instance?.hideOverlay()
        instance = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "Asisten"
        private const val CHANNEL = "pelacakan"
        const val STOP = "id.pelacaktangan.STOP"
        var instance: TrackerService? = null; private set
        val running get() = instance != null
    }
}
