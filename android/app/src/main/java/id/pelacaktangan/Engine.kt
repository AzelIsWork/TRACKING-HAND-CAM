package id.pelacaktangan

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

enum class Mode(val label: String) { CURSOR("Kursor"), MEDIA("Media"), SLIDES("Presentasi") }

sealed interface Command {
    data class Tap(val x: Float, val y: Float) : Command
    /** Mengambil benda di layar: jari ditempel, dibawa, lalu dilepas. */
    data class GrabStart(val x: Float, val y: Float) : Command
    data class GrabMove(val x: Float, val y: Float) : Command
    data class GrabEnd(val x: Float, val y: Float) : Command
    data class Swipe(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val ms: Long) : Command
    data object Back : Command
    data object Home : Command
    data class OpenApp(val slot: Int) : Command // 0 Damai, 1 Metal, 2 hanya lewat suara
    data object Listen : Command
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
    private var pinchMaybe = false
    private var okSeen = false
    /** Sedang membawa benda. */
    var grabbing = false; private set
    /** Lebar : tinggi gambar kamera. */
    var aspect = .75f
    private var tapAt = -1000L
    private var openAt = 0L      // terakhir kali tangan tidak menggenggam
    private var aimAt = -10000L  // terakhir kali membidik dengan telunjuk atau tangan terbuka
    private var fistAt = 0L
    private var offX = 0f        // selisih kursor dengan tangan selama membawa
    private var offY = 0f
    private val swing = Swing()
    private var palmX = 0f
    private var palmY = 0f
    private val fx = OneEuro()
    private val fy = OneEuro()

    fun setActive(on: Boolean) {
        active = on
        cancelPinch(); fired = true; hold = 0f; grabbing = false
    }

    /** Dipanggil saat kamera berhenti: perintah tidak boleh menggantung. */
    fun reset() {
        gesture = null; candidate = null; hold = 0f; grabbing = false; fistAt = 0; lastSeen = -1; cancelPinch(); fx.clear(); fy.clear()
        // Swing tidak dihapus: tangan sering tak terbaca di tengah kibasan. Catatannya kedaluwarsa sendiri.
    }

    /** [px],[py] pangkal telunjuk pada gambar yang sudah dicermin, 0..1. */
    fun update(now: Long, hand: Hand?, px: Float, py: Float): List<Command> {
        if (hand == null) {
            // Tangan hilang sekejap masih dimaafkan; lebih lama berarti batal.
            if (lastSeen < 0 || now - lastSeen <= if (grabbing) GRAB_LOST_MS else LOST_MS) return emptyList()
            val drop = if (grabbing) listOf(Command.GrabEnd(cursorX, cursorY)) else emptyList()
            reset()
            return drop
        }
        lastSeen = now
        val out = mutableListOf<Command>()

        if (hand.gesture != candidate) { candidate = hand.gesture; candidateAt = now }
        if (candidate != gesture && (gesture == null || now - candidateAt >= STABLE_MS)) {
            gesture = candidate; since = candidateAt; fired = false; lastRepeat = 0
        }
        if (grabbing) { carry(now, hand, px, py, out); return out }

        // Kibasan diperiksa lebih dulu, sebelum telapak dianggap sedang ditahan.
        val dir = swing.next(now, px * minOf(1f, aspect), py * minOf(1f, 1 / aspect), hand.open)
        if (dir != null && active) {
            cancelPinch(hand.pinching); fired = true; hold = 0f
            out += when (dir) {
                Dir.UP -> Command.Swipe(.5f, .72f, .5f, .28f, 220)
                Dir.DOWN -> Command.Swipe(.5f, .28f, .5f, .72f, 220)
                Dir.LEFT -> Command.Swipe(.82f, .5f, .18f, .5f, 220)
                Dir.RIGHT -> Command.Swipe(.18f, .5f, .82f, .5f, 220)
            }
            return out
        }
        // Telapak harus diam: kalau bergeser, hitungan tahannya mulai lagi.
        if (hand.gesture == Gesture.PALM && hypot(px - palmX, py - palmY) > STILL) {
            palmX = px; palmY = py; since = now
        }
        // Tahan hanya dihitung selama gestur mentahnya masih sama.
        val held = if (candidate == gesture) now - since else 0L
        hold = 0f

        if (gesture == Gesture.PALM) {
            // Menjeda butuh lebih lama, supaya jeda di antara dua kibasan tidak ikut terhitung.
            val need = if (active) PAUSE_MS else HOLD_MS
            if (!fired) hold = (held / need.toFloat()).coerceIn(0f, 1f)
            if (!fired && held >= need) {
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
        if ((hand.pinching || grabbing) && mode == Mode.CURSOR) return out

        discrete(now, held, out)
        return out
    }

    // Bagian tengah pandangan kamera dipetakan ke seluruh layar,
    // supaya tepi layar terjangkau tanpa tangan keluar dari gambar.
    private fun toX(px: Float) = (px - AREA_X) / (1 - 2 * AREA_X)
    private fun toY(py: Float) = (py - AREA_Y) / (1 - 2 * AREA_Y)

    private fun cursor(now: Long, hand: Hand, px: Float, py: Float, out: MutableList<Command>) {
        if (hand.indexUp || hand.pinching) {
            cursorX = fx.next(toX(px).coerceIn(0f, 1f), now)
            cursorY = fy.next(toY(py).coerceIn(0f, 1f), now)
        }

        // Mengambil dengan mengepal: harus membidik dulu, supaya kepalan biasa tidak terhitung.
        if (hand.gesture == Gesture.FIST) {
            if (fistAt == 0L) fistAt = now
            // Jari sempat terlihat mencubit saat tangan menutup: itu bukan ketukan.
            pinchStart = null; pinchDead = true
            if (fistAt - aimAt <= AIM_MS && now - fistAt >= FIST_MS) return grab(now, px, py, out)
        } else {
            fistAt = 0
            if (hand.indexUp || hand.open) aimAt = now
        }

        val start = pinchStart
        if (hand.pinching) {
            // Jeda singkat setelah ketukan: satu frame salah baca tidak boleh jadi ketuk dua kali.
            if (hand.gesture == Gesture.OK) okSeen = true
            if (start != null || pinchDead || now - tapAt < RETAP_MS) return
            // Kalau jarinya baru berdekatan, tunggu satu frame lagi untuk memastikan.
            if (!hand.firm && !pinchMaybe) { pinchMaybe = true; return }
            pinchStart = cursorX to cursorY; pinchAt = now; okSeen = hand.gesture == Gesture.OK
        } else {
            pinchMaybe = false
            if (hand.gesture != Gesture.FIST) pinchDead = false
            if (start != null) {
                val ms = now - pinchAt
                val moved = hypot(cursorX - start.first, cursorY - start.second)
                if (moved > MOVE_MIN) out += Command.Swipe(start.first, start.second, cursorX, cursorY, ms.coerceIn(180, 600))
                else if (ms < if (okSeen) TAP_OK_MS else TAP_MAX_MS) out += Command.Tap(start.first, start.second)
                pinchStart = null; tapAt = now
            }
        }
    }

    private fun grab(now: Long, px: Float, py: Float, out: MutableList<Command>) {
        grabbing = true; openAt = 0; hold = 0f
        pinchStart = null
        // Bentuk tangan berubah saat mengambil; benda tidak boleh ikut melompat.
        offX = cursorX - toX(px); offY = cursorY - toY(py)
        fx.clear(); fy.clear(); fx.next(cursorX, now); fy.next(cursorY, now)
        out += Command.GrabStart(cursorX, cursorY)
    }

    private fun carry(now: Long, hand: Hand, px: Float, py: Float, out: MutableList<Command>) {
        // Kepalan yang bergerak sering terbaca sebagai jempol, jadi itu tetap dihitung menggenggam.
        val closed = hand.pinching || hand.gesture == Gesture.FIST || hand.gesture == Gesture.THUMB_UP || hand.gesture == Gesture.THUMB_DOWN
        if (closed) {
            openAt = 0
            cursorX = fx.next((toX(px) + offX).coerceIn(0f, 1f), now)
            cursorY = fy.next((toY(py) + offY).coerceIn(0f, 1f), now)
            out += Command.GrabMove(cursorX, cursorY)
            return
        }
        if (openAt == 0L) openAt = now
        if (now - openAt < DROP_MS) return // satu frame salah baca tidak menjatuhkan benda
        grabbing = false; fistAt = 0; pinchDead = false; tapAt = now + 300; fired = true // tangan yang membuka bisa sekilas mirip cubit
        swing.clear(); fx.clear(); fy.clear()
        out += Command.GrabEnd(cursorX, cursorY)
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
                Gesture.CALL -> Command.Listen
                else -> null
            }
            Mode.CURSOR, Mode.SLIDES -> when (g) {
                Gesture.VICTORY -> Command.OpenApp(0)
                Gesture.HORNS -> Command.OpenApp(1)
                Gesture.CALL -> Command.Listen
                Gesture.THUMB_UP -> if (mode == Mode.CURSOR) Command.Back else Command.Slide(true)
                Gesture.THUMB_DOWN -> if (mode == Mode.CURSOR) Command.Home else Command.Slide(false)
                else -> null
            }
        }
        if (c == null || fired) return
        // Membuka aplikasi butuh ditahan lebih lama karena akibatnya lebih besar.
        val need = if (c is Command.OpenApp || c == Command.Listen) OPEN_MS else FIRE_MS
        hold = (held / need.toFloat()).coerceIn(0f, 1f)
        if (held >= need) { fired = true; hold = 0f; out += c }
    }

    private fun cancelPinch(stillPinching: Boolean = true) {
        pinchStart = null; pinchDead = stillPinching
    }

    companion object {
        const val STABLE_MS = 120L
        const val HOLD_MS = 1000L
        const val PAUSE_MS = 1500L
        const val STILL = .06f
        const val FIRE_MS = 400L
        const val OPEN_MS = 700L
        const val REPEAT_MS = 350L
        const val LOST_MS = 350L
        const val TAP_MAX_MS = 900L
        const val TAP_OK_MS = 500L // Oke yang ditahan lebih lama artinya mau ganti mode
        const val GRAB_LOST_MS = 700L
        const val FIST_MS = 250L
        const val AIM_MS = 700L
        const val DROP_MS = 150L
        const val RETAP_MS = 200L
        const val MOVE_MIN = .06f
        const val AREA_X = .22f
        const val AREA_Y = .25f
    }
}

enum class Dir { UP, DOWN, LEFT, RIGHT;
    val opposite get() = when (this) { UP -> DOWN; DOWN -> UP; LEFT -> RIGHT; RIGHT -> LEFT }
}

/**
 * Mengenali kibasan telapak: tangan diam sebentar, lalu bergerak cepat ke satu arah.
 * Syarat "diam dulu" membedakannya dari tangan yang baru diangkat ke depan kamera.
 * Gerak balik ke posisi semula diabaikan, supaya layar tidak bergeser bolak-balik.
 * Koordinat dalam satuan sisi terpanjang gambar.
 */
class Swing {
    private class S(val t: Long, val x: Float, val y: Float, val open: Boolean, val rested: Boolean)
    private val past = ArrayDeque<S>()
    private var last: Dir? = null
    private var guardUntil = 0L
    private var returned: Dir? = null
    private var returnedAt = 0L

    fun clear() = past.clear()

    fun next(now: Long, x: Float, y: Float, open: Boolean): Dir? {
        while (past.isNotEmpty() && now - past.first().t > WINDOW_MS) past.removeFirst()
        // Diam = tidak beranjak selama REST_MS terakhir.
        val base = past.lastOrNull { now - it.t >= REST_MS }
        val rested = base != null && past.all { it.t < base.t || hypot(it.x - x, it.y - y) < REST_MOVE }
        past.addLast(S(now, x, y, open, rested))
        if (!open) return null
        val ready = past.any { it.rested && it.open }
        val dir = past.firstNotNullOfOrNull { s -> if (s.open && s.rested == ready) direction(x - s.x, y - s.y) else null } ?: return null
        // Posisi terbaru disimpan: di sinilah tangan mungkin mulai diam untuk kibasan berikutnya.
        val here = past.removeLast(); past.clear(); past.addLast(here)
        if (dir == last?.opposite && now < guardUntil) { last = null; returned = dir; returnedAt = now; return null }
        if (!ready && dir == returned && now - returnedAt < TAIL_MS) return null // sisa gerak balik
        last = dir
        // Gerakan tanpa diam dulu tidak dihitung, tapi gerak baliknya tetap harus diabaikan.
        guardUntil = now + if (ready) RETURN_MS else UNREADY_MS
        return if (ready) dir else null
    }

    private fun direction(dx: Float, dy: Float): Dir? = when {
        abs(dy) >= VERTICAL && abs(dy) > 1.3f * abs(dx) -> if (dy < 0) Dir.UP else Dir.DOWN
        abs(dx) >= HORIZONTAL && abs(dx) > 1.3f * abs(dy) -> if (dx < 0) Dir.LEFT else Dir.RIGHT
        else -> null
    }

    private companion object {
        const val WINDOW_MS = 750L
        const val REST_MS = 120L
        const val REST_MOVE = .06f
        const val VERTICAL = .28f
        const val HORIZONTAL = .22f
        const val RETURN_MS = 2000L
        const val UNREADY_MS = 1000L
        const val TAIL_MS = 600L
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
