package id.pelacaktangan

import org.junit.Assert.*
import org.junit.Test

/** kibas_atas.txt: titik tangan dari video pengguna, 15 fps, empat kali kibas ke atas. */
class SwingTest {
    private class F(val t: Long, val pts: List<P>?)
    private val frames = javaClass.getResource("/kibas_atas.txt")!!.readText().trim().lines().map { l ->
        val s = l.split(' ')
        F(s[0].toLong(), s.drop(1).map { p -> p.split(',').map(String::toFloat).let { P(it[0], it[1], it[2]) } }.ifEmpty { null })
    }
    private var t = 0L
    private fun Engine.feed(y: Float, g: Gesture = Gesture.PALM) = update(100L.let { t += it; t }, Hand(g, false, false), .5f, y)
    private fun awake() = Engine().also { e -> repeat(16) { _ -> e.feed(.7f) }; assertTrue(e.active); repeat(5) { _ -> e.feed(.7f, Gesture.OTHER) } }

    /** Diputar pada 15, 7,5, dan 5 fps dengan semua kemungkinan titik mulai. */
    @Test fun userVideoGivesOneSwipePerRep() {
        for (step in 1..3) for (phase in 0 until step) {
            val e = awake(); val start = t + 1000; var pin = false
            val out = frames.filterIndexed { i, _ -> i % step == phase }.flatMap { f ->
                val h = f.pts?.let { Gestures.read(it.drop(21), it.take(21), pin) }; pin = h?.pinching ?: false
                e.update(start + f.t, h, f.pts?.get(5)?.x ?: 0f, f.pts?.get(5)?.y ?: 0f).map { c -> f.t to c }
            }
            println("step=$step phase=$phase ${out.map { "${it.first}:${it.second}" }}")
            // Video dimulai saat kibasan pertama sudah berjalan, jadi hanya tiga berikutnya yang wajib terbaca.
            val full = out.filter { it.first > 1000 }.map { it.first }
            assertEquals("step=$step phase=$phase $out", 3, full.size)
            for ((ms, range) in full.zip(listOf(1900L..2700L, 3600L..4400L, 5200L..6000L))) assertTrue("$ms", ms in range)
            assertTrue(out.size <= 4)
            assertTrue(out.all { (it.second as Command.Swipe).let { s -> s.y1 > s.y2 } })
            assertTrue(e.active); t = start + 10000
        }
    }
    @Test fun raisingHandIntoViewIsNotASwing() { val e = awake(); e.reset(); t += 1000; assertTrue((0..6).flatMap { e.feed(.95f - it * .1f) }.isEmpty()) }
    @Test fun slowRiseIsNotASwing() { val e = awake(); assertTrue((0..12).flatMap { e.feed(.7f - it * .03f) }.isEmpty()) }
    @Test fun loweringIsNotASwing() { val e = awake(); repeat(4) { e.feed(.2f) }; assertTrue((0..5).flatMap { e.feed(.2f + it * .1f) }.isEmpty()) }
    @Test fun pausedIgnoresSwing() { val e = Engine(); t = 0; repeat(4) { e.feed(.7f) }; assertTrue((0..4).flatMap { e.feed(.7f - it * .12f) }.isEmpty()) }
}
