package id.pelacaktangan

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.PointF
import android.media.AudioManager
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

/** Menampilkan jendela kecil dan kursor, serta menjalankan perintah di HP. Semua di thread utama. */
class ControlService : AccessibilityService() {
    private val wm by lazy { getSystemService(WindowManager::class.java) }
    private var mini: MiniView? = null
    private var cursor: CursorView? = null
    private val dragger = Dragger({ g, cb -> dispatchGesture(g, cb, null) }, { screen() })
    private lateinit var miniParams: LayoutParams

    val reader by lazy { ScreenReader(this) { x, y -> stroke(x, y, ms = 60) } }
    private var bubble: BubbleView? = null
    private lateinit var bubbleParams: LayoutParams

    override fun onServiceConnected() { instance = this; if (TrackerService.running) showOverlay(); if (ListenService.running) showBubble() }

    fun showBubble() {
        if (bubble != null) return
        val s = screen(); val d = resources.displayMetrics.density
        bubbleParams = LayoutParams(-2, -2, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START; val at = Prefs.bubble(this@ControlService); x = at?.x ?: (8 * d).toInt(); y = at?.y ?: (s.y * .62f).toInt()
        }
        val b = BubbleView(this, { ListenService.instance?.onBubbleTap() }, { Prefs.setBubble(this, bubbleParams.x, bubbleParams.y) }) { dx, dy -> moveBubble(dx, dy) }
        wm.addView(b, bubbleParams); bubble = b
    }
    private fun moveBubble(dx: Float, dy: Float) {
        val b = bubble ?: return; val s = screen()
        bubbleParams.x = (bubbleParams.x + dx.toInt()).coerceIn(0, maxOf(0, s.x - b.width)); bubbleParams.y = (bubbleParams.y + dy.toInt()).coerceIn(0, maxOf(0, s.y - b.height))
        wm.updateViewLayout(b, bubbleParams)
    }
    fun hideBubble() { bubble?.let { wm.removeView(it) }; bubble = null }
    fun bubble(m: Mood, text: String) { bubble?.show(m, text) }
    /** Boleh dari thread mana pun. */
    fun level(v: Float) { bubble?.level(v) }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean { shutdown(); return super.onUnbind(intent) }
    override fun onDestroy() { shutdown(); super.onDestroy() }
    private fun shutdown() {
        hideOverlay(); hideBubble()
        if (instance === this) { instance = null; stopService(Intent(this, TrackerService::class.java)) }
    }

    fun showOverlay() {
        if (mini != null) return
        val flags = LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS
        val full = LayoutParams(-1, -1, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags or LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT)
        full.layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        val c = CursorView(this).apply { visibility = View.GONE }
        wm.addView(c, full); cursor = c

        val d = resources.displayMetrics.density
        miniParams = LayoutParams(-2, -2, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screen().x - ((MiniView.WIDTH + 10) * d).toInt(); y = (90 * d).toInt()
        }
        val m = MiniView(this, { TrackerService.instance?.onMiniTap() }) { dx, dy -> moveMini(dx, dy) }
        wm.addView(m, miniParams); mini = m
    }

    private fun moveMini(dx: Float, dy: Float) {
        val m = mini ?: return; val s = screen()
        miniParams.x = (miniParams.x + dx.toInt()).coerceIn(0, maxOf(0, s.x - m.width))
        miniParams.y = (miniParams.y + dy.toInt()).coerceIn(0, maxOf(0, s.y - m.height))
        wm.updateViewLayout(m, miniParams)
    }

    /** Setelah layar diputar, jendela kecil tidak boleh tertinggal di luar layar. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig); mini?.post { moveMini(0f, 0f) }; bubble?.post { moveBubble(0f, 0f) }
    }

    /** Lepaskan benda yang sedang dibawa, misalnya saat asisten dijeda atau kamera berhenti. */
    fun dropGrab() = dragger.end()

    fun hideOverlay() {
        dropGrab()
        mini?.let { wm.removeView(it) }; cursor?.let { wm.removeView(it) }
        mini = null; cursor = null
    }

    fun render(s: Snapshot, e: Engine) {
        mini?.state = s
        val c = cursor ?: return
        if (!e.cursorVisible) { c.visibility = View.GONE; return }
        val size = screen()
        c.show(e.cursorX * size.x, e.cursorY * size.y, e.pinchStart?.let { PointF(it.first * size.x, it.second * size.y) }, e.grabbing, e.hold)
    }

    @Suppress("DEPRECATION")
    private fun screen() = Point().also { wm.defaultDisplay.getRealSize(it) }

    /** Mengembalikan false kalau layar terkunci. Musik dan volume lewat suara tetap boleh. */
    fun run(cmd: Command, voice: Boolean = false): Boolean {
        val sound = cmd is Command.Volume || cmd == Command.PlayPause || cmd == Command.NextTrack || cmd == Command.PrevTrack
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked && !(voice && sound)) return false
        val s = screen(); val w = s.x.toFloat(); val h = s.y.toFloat()
        when (cmd) {
            is Command.Tap -> stroke(cmd.x * w, cmd.y * h, ms = 60)
            is Command.GrabStart -> dragger.start(cmd.x * w, cmd.y * h)
            is Command.GrabMove -> dragger.move(cmd.x * w, cmd.y * h)
            is Command.GrabEnd -> dragger.end(cmd.x * w, cmd.y * h)
            is Command.Swipe -> stroke(cmd.x1 * w, cmd.y1 * h, cmd.x2 * w, cmd.y2 * h, cmd.ms)
            is Command.Slide -> if (cmd.next) stroke(w * .8f, h * .5f, w * .2f, h * .5f, 200) else stroke(w * .2f, h * .5f, w * .8f, h * .5f, 200)
            Command.Back -> performGlobalAction(GLOBAL_ACTION_BACK)
            Command.Home -> performGlobalAction(GLOBAL_ACTION_HOME)
            is Command.OpenApp -> open(cmd.slot)
            Command.PlayPause -> media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            Command.NextTrack -> media(KeyEvent.KEYCODE_MEDIA_NEXT)
            Command.PrevTrack -> media(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            is Command.Volume -> getSystemService(AudioManager::class.java).adjustStreamVolume(
                AudioManager.STREAM_MUSIC, if (cmd.up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            Command.Listen, Command.Changed -> Unit // ditangani TrackerService
        }
        return true
    }

    private fun stroke(x1: Float, y1: Float, x2: Float = x1, y2: Float = y1, ms: Long) {
        val s = screen()
        fun cx(v: Float) = v.coerceIn(1f, s.x - 2f)
        fun cy(v: Float) = v.coerceIn(1f, s.y - 2f)
        val path = Path().apply { moveTo(cx(x1), cy(y1)); if (x1 != x2 || y1 != y2) lineTo(cx(x2), cy(y2)) }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(), null, null)
    }

    private fun media(key: Int) {
        val am = getSystemService(AudioManager::class.java)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key)); am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
    }

    private fun open(slot: Int) {
        val i = Prefs.intent(this, slot)
        if (i == null) { Toast.makeText(this, "${Prefs.label(this, slot)} belum terpasang", Toast.LENGTH_SHORT).show(); return }
        val camera = i.action == android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
        if (camera) TrackerService.instance?.yieldCamera() // kamera hanya bisa dipakai satu aplikasi
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (e: Exception) {
            Log.w("Asisten", "Gagal membuka aplikasi", e)
            Toast.makeText(this, "Aplikasi tidak bisa dibuka", Toast.LENGTH_SHORT).show()
            if (camera) TrackerService.instance?.resumeCamera()
        }
    }

    companion object { var instance: ControlService? = null; private set }
}
