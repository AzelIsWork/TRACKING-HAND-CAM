package id.pelacaktangan

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin

class VoiceTest {
    /** "Kata" buatan: deretan nada; [speed] mengubah tempo, [seed] derau latar. */
    private fun word(vararg hz: Int, speed: Float = 1f, seed: Long = 1, gain: Float = .3f): FloatArray {
        val r = Random(seed); val part = (3200 / speed).toInt(); var ph = 0.0
        val x = FloatArray(hz.size * part) { i -> ph += 2 * PI * hz[i / part] / 16000; (gain * (sin(ph) + .5 * sin(3 * ph)) ).toFloat() }
        return (FloatArray(3200) + x + FloatArray(4800)).also { for (i in it.indices) it[i] += (r.nextGaussian() * .002).toFloat() }
    }
    private val me = VoiceBook.unit(floatArrayOf(1f, .1f, 0f)); private val other = VoiceBook.unit(floatArrayOf(.1f, 1f, 0f))
    private val a = intArrayOf(300, 900, 500); private val b = intArrayOf(1200, 400, 1800, 700)
    private fun book() = VoiceBook(listOf(.9f, 1f, 1.1f).flatMapIndexed { i, s -> listOf(
        Sample("A", Mfcc.features(word(*a, speed = s, seed = i + 2L))!!, me), Sample("B", Mfcc.features(word(*b, speed = s, seed = i + 9L))!!, me)) })

    @Test fun recognisesOwnerDespiteTempoAndVolume() {
        val r = book().judge(Mfcc.features(word(*a, speed = 1.2f, seed = 77, gain = .1f))!!, me)
        assertEquals(Verdict.Kind.OK, r.kind); assertEquals("A", r.command)
        assertEquals("B", book().judge(Mfcc.features(word(*b, speed = .85f, seed = 78))!!, me).command)
    }
    @Test fun rejectsStrangerSayingTheSameThing() = assertEquals(Verdict.Kind.STRANGER, book().judge(Mfcc.features(word(*a))!!, other).kind)
    @Test fun rejectsTooShortAndEmpty() { assertNull(Mfcc.features(FloatArray(2000))); assertEquals(Verdict.Kind.UNCLEAR, VoiceBook(emptyList()).judge(arrayOf(), me).kind) }

    /** Evaluasi dengan ucapan sintetis; hanya berjalan kalau VOICE_EVAL menunjuk ke datanya. */
    @Test fun evaluation() {
        val dir = System.getenv("VOICE_EVAL"); assumeTrue(dir != null)
        class U(val spk: String, val kind: String, val cmd: String, val f: Array<FloatArray>?, val e: FloatArray)
        val all = File(dir!!, "index.txt").readLines().map { l ->
            val s = l.split(' '); val b = File(dir, s[3]).readBytes()
            val x = FloatArray(b.size / 2) { ((b[it * 2].toInt() and 255) or (b[it * 2 + 1].toInt() shl 8)) / 32768f }
            U(s[0], s[1], s[2], Mfcc.features(x), VoiceBook.unit(s[4].split(',').map { it.toFloat() }.toFloatArray()))
        }
        var ok = 0; var wrong = 0; var str = 0; var unc = 0; var imp = 0; var pass = 0; var oov = 0; var oovPass = 0; val lim = mutableListOf<String>()
        for ((spk, mine) in all.groupBy { it.spk }) {
            val bk = VoiceBook(mine.filter { it.kind == "enrol" }.map { Sample(it.cmd, it.f!!, it.e) }); lim += "%.2f/%.1f".format(bk.ownerLimit, bk.distanceLimit)
            for (u in mine.filter { it.kind == "test" }) { val r = bk.judge(u.f!!, u.e); when { r.kind == Verdict.Kind.STRANGER -> str++; r.kind == Verdict.Kind.UNCLEAR -> unc++; r.command == u.cmd -> ok++; else -> wrong++ } }
            for (u in mine.filter { it.kind == "other" }) { oov++; if (bk.judge(u.f!!, u.e).kind == Verdict.Kind.OK) oovPass++ }
            for (u in all.filter { it.spk != spk && it.kind == "test" }) { imp++; if (bk.judge(u.f!!, u.e).kind == Verdict.Kind.OK) pass++ }
        }
        System.getenv("VOICE_DUMP")?.let { out -> File(out).printWriter().use { w ->
            for ((spk, mine) in all.groupBy { it.spk }) { val bk = VoiceBook(mine.filter { it.kind == "enrol" }.map { Sample(it.cmd, it.f!!, it.e) })
                all.filter { it.kind != "enrol" }.forEach { u -> val r = bk.judge(u.f!!, u.e); w.println("$spk ${u.spk} ${u.kind} ${u.cmd} ${r.command} ${r.distance} ${bk.distanceLimit} ${r.similarity} ${bk.ownerLimit}") } } } }
        println("EVAL pemilik: benar=$ok salah=$wrong ditolak=$str kurangjelas=$unc | orang lain: lolos=$pass/$imp | kalimat lain pemilik: lolos=$oovPass/$oov | ambang $lim")
        assertTrue(wrong <= 2)
    }
}
