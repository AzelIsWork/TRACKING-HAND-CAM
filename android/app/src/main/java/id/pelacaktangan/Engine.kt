package id.pelacaktangan

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

enum class Mode(val label: String) { CURSOR("Kursor"), MEDIA("Media"), SLIDES("Presentasi") }

sealed interface Command {
    data class Tap(val x: Float, val y: Float) : Command
    data class LongPress(val x: Float, val y: Float) : Command
    data class Swipe(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val ms: Long) : Command
    data object Back : Command
    data object Home : Command
    data class OpenApp(val slot: Int) : Command // 0 Damai, 1 Metal, 2 Telepon
    data object PlayPause : Command
    data object NextTrack : Command
    data object PrevTrack : Command
    data class Volume(val up: Boolean) : Command
    data class Slide(val next: Boolean) : Command
    /** Hanya tanda untuk umpan balik getar. */
    data object Changed : Command
}

/**
 * Mengubah gestur per frame menjadi perintah. Tidak bergantung pada Android,
 * jadi seluruh perilakunya bisa diuji. Koordinat kursor 0..1 terhadap layar.
 */
class Engine {
    var active = false; private set
    var mode = Mode.CURSOR; private set
    /** Gestur yang sudah stabil, untuk ditampilkan. */
    var gesture: Gesture? = null; private set
    /** Kemajuan gestur tahan (0..1). */
    var hold = 0f; private set
    var cursorX = .5f; private set
    var cursorY = .5f; private set
    /** Titik awal cubit yang sedang berlangsung, atau null. */
    var pinchStart: Pair<Float, Float>? = null; private set
    val cursorVisible get() = active && mode == Mode.CURSOR && lastSeen >= 0

    private var candidate: Gesture? = null
    private var candidateAt = 0L
    private var since = 0L
    private var fired = false
    private var lastRepeat = 0L
    private var lastSeen = -1L
    private var pinchAt = 0L
    private var pinchDead = false
    private var okSeen = false
    private val fx = OneEuro()
    private val fy = OneEuro()

    fun setActive(on: Boolean) {
        active = on
        cancelPinch(); fired = true; hold = 0f
    }

    /** Dipanggil saat kamera berhenti: perintah tidak boleh menggantung. */
    fun reset() {
        gesture = null; candidate = null; hold = 0f; lastSeen = -1; cancelPinch(); fx.clear(); fy.clear()
    }

    /** [px],[py] pangkal telunjuk pada gambar yang sudah dicermin, 0..1. */
    fun update(now: Long, hand: Hand?, px: Float, py: Float): List<Command> {
        if (hand == null) {
            // Tangan hilang sekejap masih dimaafkan; lebih lama berarti batal.
            if (lastSeen >= 0 && now - lastSeen > LOST_MS) reset()
            return emptyList()
        }
        lastSeen = now
        val out = mutableListOf<Command>()

        if (hand.gesture != candidate) { candidate = hand.gesture; candidateAt = now }
        if (candidate != gesture && (gesture == null || now - candidateAt >= STABLE_MS)) {
            gesture = candidate; since = candidateAt; fired = false; lastRepeat = 0
        }
        // Tahan hanya dihitung selama gestur mentahnya masih sama.
        val held = if (candidate == gesture) now - since else 0L
        hold = 0f

        if (gesture == Gesture.PALM) {
            if (!fired) hold = (held / HOLD_MS.toFloat()).coerceIn(0f, 1f)
            if (!fired && held >= HOLD_MS) {
                active = !active; fired = true; hold = 0f; cancelPinch()
                out += Command.Changed
            }
            return out
        }
        if (!active) return out

        if (gesture == Gesture.OK) {
            if (!fired) hold = (held / HOLD_MS.toFloat()).coerceIn(0f, 1f)
            if (!fired && held >= HOLD_MS) {
                mode = Mode.entries[(mode.ordinal + 1) % Mode.entries.size]
                fired = true; hold = 0f; pinchDead = true; pinchStart = null
                out += Command.Changed
                return out
            }
        }

        if (mode == Mode.CURSOR) cursor(now, hand, px, py, out) else cancelPinch(hand.pinching)
        if (hand.pinching && mode == Mode.CURSOR) return out

        discrete(now, held, out)
        return out
    }

    private fun cursor(now: Long, hand: Hand, px: Float, py: Float, out: MutableList<Command>) {
        if (hand.indexUp || hand.pinching) {
            // Bagian tengah pandangan kamera dipetakan ke seluruh layar,
            // supaya tepi layar terjangkau tanpa tangan keluar dari gambar.
            cursorX = fx.next(((px - AREA_X) / (1 - 2 * AREA_X)).coerceIn(0f, 1f), now)
            cursorY = fy.next(((py - AREA_Y) / (1 - 2 * AREA_Y)).coerceIn(0f, 1f), now)
        }
        val start = pinchStart
        if (hand.pinching) {
            if (start == null && !pinchDead) { pinchStart = cursorX to cursorY; pinchAt = now; okSeen = false }
            if (hand.gesture == Gesture.OK) okSeen = true
        } else {
            pinchDead = false
            if (start != null) {
                val ms = now - pinchAt
                val moved = hypot(cursorX - start.first, cursorY - start.second)
                when {
                    moved > MOVE_MIN -> out += Command.Swipe(start.first, start.second, cursorX, cursorY, ms.coerceIn(180, 600))
                    ms < LONG_MS -> out += Command.Tap(start.first, start.second)
                    // Oke yang dilepas sebelum waktunya bukan tekan lama.
                    !okSeen -> out += Command.LongPress(start.first, start.second)
                }
                pinchStart = null
            }
        }
    }

    private fun discrete(now: Long, held: Long, out: MutableList<Command>) {
        val g = gesture ?: return
        // Volume berulang selama ditahan.
        if (mode == Mode.MEDIA && (g == Gesture.THUMB_UP || g == Gesture.THUMB_DOWN)) {
            if (held >= FIRE_MS && now - lastRepeat >= REPEAT_MS) { lastRepeat = now; out += Command.Volume(g == Gesture.THUMB_UP) }
            return
        }
        val c: Command? = when (mode) {
            Mode.MEDIA -> when (g) {
                Gesture.PINCH -> Command.PlayPause
                Gesture.VICTORY -> Command.NextTrack
                Gesture.HORNS -> Command.PrevTrack
                else -> null
            }
            Mode.CURSOR, Mode.SLIDES -> when (g) {
                Gesture.VICTORY -> Command.OpenApp(0)
                Gesture.HORNS -> Command.OpenApp(1)
                Gesture.CALL -> Command.OpenApp(2)
                Gesture.THUMB_UP -> if (mode == Mode.CURSOR) Command.Back else Command.Slide(true)
                Gesture.THUMB_DOWN -> if (mode == Mode.CURSOR) Command.Home else Command.Slide(false)
                else -> null
            }
        }
        if (c == null || fired) return
        // Membuka aplikasi butuh ditahan lebih lama karena akibatnya lebih besar.
        val need = if (c is Command.OpenApp) OPEN_MS else FIRE_MS
        hold = (held / need.toFloat()).coerceIn(0f, 1f)
        if (held >= need) { fired = true; hold = 0f; out += c }
    }

    private fun cancelPinch(stillPinching: Boolean = true) {
        pinchStart = null; pinchDead = stillPinching
    }

    companion object {
        const val STABLE_MS = 120L
        const val HOLD_MS = 1000L
        const val FIRE_MS = 400L
        const val OPEN_MS = 700L
        const val REPEAT_MS = 350L
        const val LOST_MS = 350L
        const val LONG_MS = 600L
        const val MOVE_MIN = .06f
        const val AREA_X = .22f
        const val AREA_Y = .25f
    }
}

/** Halus saat tangan diam, tetap sigap saat bergerak cepat. */
class OneEuro {
    private var x = Float.NaN
    private var dx = 0f
    private var t = 0L
    fun clear() { x = Float.NaN; dx = 0f }
    fun next(v: Float, now: Long): Float {
        if (x.isNaN()) { x = v; t = now; return v }
        val dt = ((now - t) / 1000f).coerceIn(.005f, .5f); t = now
        fun a(hz: Float) = 1 / (1 + 1 / (2 * PI.toFloat() * hz * dt))
        dx += a(1f) * ((v - x) / dt - dx)
        x += a(1f + 4f * abs(dx)) * (v - x)
        return x
    }
}
