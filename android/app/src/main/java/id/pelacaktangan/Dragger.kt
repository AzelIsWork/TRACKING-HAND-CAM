package id.pelacaktangan

import android.accessibilityservice.AccessibilityService.GestureResultCallback
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.graphics.Path
import android.graphics.Point
import android.os.Handler
import android.os.Looper
import kotlin.math.roundToInt

/**
 * Menempelkan "jari" di layar, membawanya mengikuti tangan, lalu melepasnya.
 * Android hanya menerima potongan gerak yang bersambung, jadi tiap potongan
 * dikirim setelah potongan sebelumnya selesai, menuju posisi tangan terbaru.
 */
class Dragger(
    private val dispatch: (GestureDescription, GestureResultCallback) -> Boolean,
    private val screen: () -> Point
) {
    private val main = Handler(Looper.getMainLooper())
    private var stroke: StrokeDescription? = null
    private var at = Point()
    private var to = Point()
    private var ending = false
    val active get() = stroke != null

    fun start(x: Float, y: Float) {
        if (active) return
        ending = false
        at = clamp(x, y); to = Point(at)
        // Potongan pertama diam cukup lama supaya layar Home membacanya sebagai tekan lama.
        send(StrokeDescription(line(at, at), 0, LIFT_MS, true))
    }

    fun move(x: Float, y: Float) { if (active && !ending) to = clamp(x, y) }

    fun end(x: Float, y: Float) { move(x, y); end() }
    fun end() { if (active) ending = true }

    private val step = Runnable {
        val s = stroke ?: return@Runnable
        val from = at; at = Point(to)
        // Sebelum dilepas, jari sampai dulu di tujuan.
        val last = ending && from == at
        send(s.continueStroke(line(from, at), 0, STEP_MS, !last), last)
    }

    private fun send(s: StrokeDescription, last: Boolean = false) {
        stroke = s
        val ok = dispatch(GestureDescription.Builder().addStroke(s).build(), object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { if (last) stroke = null else main.post(step) }
            override fun onCancelled(g: GestureDescription?) { stroke = null } // layar disentuh jari sungguhan
        })
        if (!ok) stroke = null
    }

    private fun clamp(x: Float, y: Float): Point { val s = screen(); return Point(x.roundToInt().coerceIn(1, s.x - 2), y.roundToInt().coerceIn(1, s.y - 2)) }
    // Bilangan bulat: awal potongan harus persis sama dengan akhir potongan sebelumnya.
    private fun line(a: Point, b: Point) = Path().apply { moveTo(a.x.toFloat(), a.y.toFloat()); if (a != b) lineTo(b.x.toFloat(), b.y.toFloat()) }

    companion object { const val LIFT_MS = 650L; const val STEP_MS = 60L }
}
