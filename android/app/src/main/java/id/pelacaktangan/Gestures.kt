package id.pelacaktangan

import kotlin.math.acos
import kotlin.math.min
import kotlin.math.sqrt

class P(val x: Float, val y: Float, val z: Float = 0f)

enum class Gesture(val label: String) {
    PALM("Telapak terbuka"), FIST("Kepalan"), POINT("Menunjuk"), PINCH("Cubit"), OK("Oke"),
    VICTORY("Damai"), HORNS("Metal"), CALL("Telepon"),
    THUMB_UP("Jempol ke atas"), THUMB_DOWN("Jempol ke bawah"), OTHER("Terbuka sebagian")
}

/** [open] = tangan terbuka, walau satu-dua jari salah terbaca karena gambar kabur. */
class Hand(val gesture: Gesture, val pinching: Boolean, val indexUp: Boolean, val open: Boolean = gesture == Gesture.PALM,
    /** Jempol dan telunjuk pasti bersentuhan, bukan hanya berdekatan. */
    val firm: Boolean = true
)

/** Aturan gestur, sama dengan js/gestures.js di versi web. */
object Gestures {
    private const val PINCH_TOUCH = 0.25f // pasti bersentuhan
    private const val PINCH_ON = 0.32f    // hampir bersentuhan, asalkan telunjuk menekuk
    private const val PINCH_OFF = 0.45f

    private fun dist(a: P, b: P): Float {
        val x = a.x - b.x; val y = a.y - b.y; val z = a.z - b.z
        return sqrt(x * x + y * y + z * z)
    }

    /** Sudut belok (derajat) di b pada jalur a -> b -> c. 0 = lurus. */
    private fun bend(a: P, b: P, c: P): Double {
        val dot = (b.x - a.x) * (c.x - b.x) + (b.y - a.y) * (c.y - b.y) + (b.z - a.z) * (c.z - b.z)
        val cos = dot / (dist(a, b) * dist(b, c)).coerceAtLeast(1e-9f)
        return Math.toDegrees(acos(cos.toDouble().coerceIn(-1.0, 1.0)))
    }

    /** [w] titik 3D dalam meter, [screen] titik pada gambar (y ke bawah). */
    fun read(w: List<P>, screen: List<P>, wasPinching: Boolean): Hand {
        val palm = dist(w[0], w[9]).coerceAtLeast(1e-6f)
        val (i, m, r, p) = listOf(5, 9, 13, 17).map {
            bend(w[it], w[it + 1], w[it + 3]) < 55 && dist(w[it + 3], w[0]) > dist(w[it + 1], w[0]) * 1.08f
        }
        val t = bend(w[2], w[3], w[4]) < 40 &&
            dist(w[4], w[17]) > dist(w[3], w[17]) * 1.05f && dist(w[4], w[5]) > palm * 0.42f
        val gap = dist(w[4], w[8]) / palm
        // Saat mengepal, jempol juga dekat telunjuk. Bedanya, ujung telunjuk terlipat ke pangkalnya.
        val indexOut = dist(w[8], w[5]) > palm * 0.40f
        val bent = bend(w[5], w[6], w[7]) > 15
        val pinching = indexOut && gap < (if (wasPinching) PINCH_OFF else if (bent) PINCH_ON else PINCH_TOUCH)
        val count = listOf(t, i, m, r, p).count { it }

        val g = when {
            pinching -> if (m && r && p) Gesture.OK else Gesture.PINCH
            count == 5 -> Gesture.PALM
            count == 0 -> Gesture.FIST
            i && p && !m && !r -> Gesture.HORNS
            t && count == 1 -> if (screen[4].y < screen[2].y) Gesture.THUMB_UP else Gesture.THUMB_DOWN
            t && p && count == 2 -> Gesture.CALL
            i && count == 1 -> Gesture.POINT
            i && m && count == 2 -> Gesture.VICTORY
            else -> Gesture.OTHER
        }
        return Hand(g, pinching, i && !m && !r && !p, !pinching && count >= 3, gap < PINCH_TOUCH)
    }
}
