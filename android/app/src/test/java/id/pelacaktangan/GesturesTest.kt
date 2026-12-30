package id.pelacaktangan

import org.junit.Assert.*
import org.junit.Test

/** Titik tangan di hands.txt berasal dari foto asli yang dibaca model yang sama. */
class GesturesTest {
    private val hands = javaClass.getResource("/hands.txt")!!.readText().trim().lines().associate { l ->
        val s = l.split(' ')
        s[0] to s.drop(1).map { p -> p.split(',').map(String::toFloat).let { P(it[0], it[1], it[2]) } }
    }
    private fun read(n: String) = hands.getValue(n).let { Gestures.read(it.drop(21), it.take(21), false).gesture }

    @Test fun realPhotos() {
        assertEquals(Gesture.FIST, read("fist"))
        assertEquals(Gesture.VICTORY, read("victory"))
        assertEquals(Gesture.THUMB_UP, read("thumb_up"))
        assertEquals(Gesture.POINT, read("pointing_up"))
    }
    /** Kepalan dan jempol di samping telapak tidak boleh terbaca sebagai cubit. */
    @Test fun noFalsePinch() { for (n in hands.keys) assertFalse(n, hands.getValue(n).let { Gestures.read(it.drop(21), it.take(21), false).pinching }) }

    /** Dibuat dari foto menunjuk: telunjuk ditekuk dan jempol berhenti sedikit sebelum menyentuh. */
    @Test fun bentLoosePinch() {
        val h = hands.getValue("pointing_up").toMutableList(); val w = h.drop(21)
        val palm = kotlin.math.sqrt((w[9].x - w[0].x).let { it * it } + (w[9].y - w[0].y).let { it * it } + (w[9].z - w[0].z).let { it * it })
        fun P.move(dx: Float, dy: Float) = P(x + dx * palm, y + dy * palm, z)
        h[28] = w[6].move(.22f, -.05f); h[29] = w[6].move(.42f, .05f); h[25] = h[29].move(0f, .29f)
        assertTrue(Gestures.read(h.drop(21), h.take(21), false).pinching)
    }
    /** Dibuat dari foto menunjuk: jempol dipindah ke ujung telunjuk. */
    @Test fun pinchFromMovedThumb() {
        val h = hands.getValue("pointing_up").toMutableList(); h[25] = h[29]
        val r = Gestures.read(h.drop(21), h.take(21), false)
        assertEquals(Gesture.PINCH, r.gesture)
    }
}
