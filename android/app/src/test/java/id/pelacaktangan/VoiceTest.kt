package id.pelacaktangan

import com.k2fsa.sherpa.onnx.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class VoiceTest {
    private fun pcm(f: File): FloatArray { val b = f.readBytes(); return FloatArray(b.size / 2) { ((b[it * 2].toInt() and 255) or (b[it * 2 + 1].toInt() shl 8)) / 32768f } }
    private val others by lazy { VoiceBook.unpack(File("src/main/assets/orang_lain.bin").readBytes()) }
    private fun v(vararg f: Float) = VoiceBook.unit(f)

    @Test fun ownerPassesStrangerDoesNot() {
        val b = VoiceBook(List(6) { Sample("x", v(1f, .1f * it, 0f)) })
        assertTrue(b.ready); assertTrue(b.score(v(1f, .3f, .1f)) > b.limit); assertTrue(b.score(v(0f, .2f, 1f)) < b.limit)
        assertFalse(VoiceBook(emptyList()).ready); assertTrue(VoiceBook(emptyList()).score(v(1f)) < 0)
    }

    /** Pemilik vs orang lain dengan rekaman 56 orang sungguhan: dekat, bising, dan jauh. */
    @Test fun ownerEvaluation() {
        val dir = System.getenv("VOICE_EVAL"); assumeTrue(dir != null)
        class U(val who: String, val kind: String, val e: FloatArray)
        val all = File(dir!!, "index.txt").readLines().map { l -> l.split('|').let { U(it[0], it[1], VoiceBook.unit(it[4].split(',').map(String::toFloat).toFloatArray())) } }
        var own = 0; var ownOk = 0; var other = 0; var otherOk = 0; val lim = mutableSetOf<String>()
        for ((who, mine) in all.groupBy { it.who }) {
            val b = VoiceBook(mine.filter { it.kind == "enrol" }.map { Sample("", it.e) }, others); lim += "%.2f".format(b.limit)
            for (u in all.filter { it.kind == "test" }) { val ok = b.score(u.e) >= b.limit; if (u.who == who) { own++; if (ok) ownOk++ } else { other++; if (ok) otherOk++ } }
        }
        println("EVAL pemilik: diterima=$ownOk/$own orang lain diterima=$otherOk/$other ambang $lim")
        assertTrue(ownOk > own * .93); assertTrue(otherOk < other * .04)
    }

    /** Mesin suara sungguhan dari ujung ke ujung: potongan mikrofon masuk, tindakan keluar. */
    @Test fun endToEnd() {
        assumeTrue(System.getenv("VOICE_JNI") != null)
        val files = File(System.getenv("VOICE_WAV")!!); val libs = File("libs")
        val e = VoiceEngine({ Vad(null, VoiceEngine.VAD.copy(sileroVadModelConfig = SileroVadModelConfig(model = "$libs/voice/vad.onnx"))) },
            { SpeakerEmbeddingExtractor(null, VoiceEngine.SPEAKER.copy(model = "$libs/voice/speaker.onnx")) })
        e.recognizer = Recognizer(File(libs, "ucapan/asr"))
        val apps = listOf(App("WhatsApp", "com.whatsapp"), App("Instagram", "com.instagram.android"), App("Kamera", "kamera")); val people = listOf(Person("Munawir Abdi", 1, null), Person("Siti Nurhaliza", 2, "1"), Person("Ibu", 3, "2"))
        e.hints = Interpreter.hints(apps, people); val brain = Interpreter(apps, people)
        fun hear(x: FloatArray, b: VoiceBook?): Heard? { e.reset(); var r: Heard? = null; for (i in 0 until x.size / 512) e.feed(x.copyOfRange(i * 512, i * 512 + 512), b)?.let { r = it }; return r }
        val lines = File(files, "index.txt").readLines().map { it.split('|') }
        val mine = lines.filter { it[0].startsWith("tel:") || it[0] == "UP" }.take(10).map { hear(pcm(File(files, it[1])), null)!!.let { h -> e.sample("", h.audio) } }
        val b = VoiceBook(mine, others); assertTrue(b.ready)
        val want = lines.filter { it[0] in setOf("wa:Munawir Abdi", "wa:Siti Nurhaliza", "app:WhatsApp", "app:Kamera", "wa:Ibu") }; var ok = 0; val log = mutableListOf<String>()
        for ((w, f) in want) {
            val h = hear(pcm(File(files, f)), b); val g = h?.text?.let(brain::understand)
            val s = when (g) { is Wish.Open -> "app:" + g.app.label; is Wish.Call -> (if (g.whatsapp) "wa:" else "tel:") + g.person.name; else -> "$g" }
            if (s == w) ok++ else log += "$w: ${h?.text} nilai=${h?.score} -> $s"
        }
        val stranger = File(System.getenv("VOICE_EVAL")!!).listFiles()!!.filter { it.name.contains("_test_1") && it.name.endsWith("pcm") }.sorted().take(10)
        val leaked = stranger.count { hear(pcm(it), b)?.owner == true }
        println("EVAL ujung ke ujung: benar=$ok/${want.size} $log | orang lain diterima=$leaked/${stranger.size} batas=${b.limit}")
        assertTrue("$log", ok >= want.size * 8 / 10); assertTrue(leaked <= 1)
    }
}
