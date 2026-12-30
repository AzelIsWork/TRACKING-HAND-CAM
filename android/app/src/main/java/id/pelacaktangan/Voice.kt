package id.pelacaktangan

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.speech.tts.TextToSpeech
import android.util.Log
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Locale

/** Perintah suara. [phrase] hanya saran; kalimatnya bebas karena yang dicocokkan adalah rekaman pemilik. */
enum class VoiceCommand(val phrase: String, val command: Command?, private val answer: String) {
    APP0("Buka WhatsApp", Command.OpenApp(0), "Membuka"), APP1("Buka kamera", Command.OpenApp(1), "Membuka"), APP2("Buka browser", Command.OpenApp(2), "Membuka"),
    BACK("Kembali", Command.Back, "Siap"), HOME("Layar utama", Command.Home, "Siap"),
    UP("Geser ke atas", Command.Swipe(.5f, .72f, .5f, .28f, 220), "Siap"), DOWN("Geser ke bawah", Command.Swipe(.5f, .28f, .5f, .72f, 220), "Siap"),
    PLAY("Putar musik", Command.PlayPause, "Siap"), NEXT("Lagu berikutnya", Command.NextTrack, "Siap"),
    REST("Istirahat dulu", null, "Baik, saya istirahat");

    private val slot get() = (command as? Command.OpenApp)?.slot
    fun phrase(c: Context) = slot?.let { "Buka ${Prefs.label(c, it)}" } ?: phrase
    fun reply(c: Context) = slot?.let { "$answer ${Prefs.label(c, it)}" } ?: answer
}

/** Yang disimpan hanya ciri suara, bukan rekamannya, dan hanya di penyimpanan pribadi aplikasi. */
object VoiceStore {
    private const val VERSION = 1
    private var cache: VoiceBook? = null
    private fun file(c: Context) = File(c.filesDir, "suara.bin")

    @Synchronized fun load(c: Context): VoiceBook = cache ?: runCatching {
        DataInputStream(file(c).inputStream().buffered()).use { i ->
            check(i.readInt() == VERSION)
            fun floats() = FloatArray(i.readInt()) { i.readFloat() }
            VoiceBook(List(i.readInt()) { Sample(i.readUTF(), Array(i.readInt()) { floats() }, floats()) })
        }
    }.getOrElse { VoiceBook(emptyList()) }.also { cache = it }

    @Synchronized fun save(c: Context, samples: List<Sample>) {
        val tmp = File(c.filesDir, "suara.tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { o ->
            fun floats(f: FloatArray) { o.writeInt(f.size); f.forEach(o::writeFloat) }
            o.writeInt(VERSION); o.writeInt(samples.size)
            for (s in samples) { o.writeUTF(s.command); o.writeInt(s.features.size); s.features.forEach(::floats); floats(s.print) }
        }
        check(tmp.renameTo(file(c)))
        cache = VoiceBook(samples)
    }
}

/** Mendengarkan satu ucapan dan menghitung cirinya. Panggil dari thread latar. */
class VoiceEar private constructor(c: Context) {
    private val vad = Vad(c.assets, VadModelConfig(sileroVadModelConfig = SileroVadModelConfig(model = "vad.onnx"), sampleRate = RATE, numThreads = 1))
    private val speaker = SpeakerEmbeddingExtractor(c.assets, SpeakerEmbeddingExtractorConfig(model = "speaker.onnx", numThreads = 2))
    @Volatile private var cancelled = false

    fun cancel() { cancelled = true }

    /** Rekaman ucapan, atau null kalau tidak ada yang bicara. */
    @SuppressLint("MissingPermission") // izin diperiksa pemanggil
    @Synchronized fun hear(): FloatArray? {
        cancelled = false; vad.reset()
        val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), CHUNK * 8)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
        try {
            check(rec.state == AudioRecord.STATE_INITIALIZED) { "Mikrofon tidak bisa dibuka" }
            rec.startRecording()
            val buf = ShortArray(CHUNK); val kept = ArrayDeque<FloatArray>()
            var i = 0; var talk = 0; var quiet = 0; var voiced = 0; var started = false
            while (!cancelled) {
                var got = 0
                while (got < CHUNK) { val n = rec.read(buf, got, CHUNK - got); if (n <= 0) error("Mikrofon berhenti ($n)"); got += n }
                if (i++ < SKIP) continue // getaran tanda mulai ikut terekam
                val x = FloatArray(CHUNK) { buf[it] / 32768f }
                val p = vad.compute(x)
                kept.addLast(x)
                if (!started) {
                    talk = if (p > .5f) talk + 1 else 0
                    if (talk >= 2) { started = true; voiced = talk } else if (kept.size > PREROLL) kept.removeFirst()
                    if (i > WAIT) return null
                } else {
                    if (p > .35f) { quiet = 0; voiced++ } else quiet++
                    if (quiet >= HANG || kept.size > LONGEST) break
                }
            }
            if (cancelled || voiced < 6) return null
            return FloatArray(kept.size * CHUNK) { kept[it / CHUNK][it % CHUNK] }
        } finally { runCatching { rec.stop() }; rec.release() }
    }

    fun sample(command: String, x: FloatArray): Sample? {
        val f = Mfcc.features(x) ?: return null
        // Sidik suara dilatih juga dengan derau, supaya pemilik tetap dikenali di tempat ramai.
        val clean = Mfcc.trim(x); val a = print(clean); val b = print(noisy(clean, 12f)); val c = print(noisy(clean, 6f))
        return Sample(command, f, VoiceBook.unit(FloatArray(a.size) { a[it] + b[it] + c[it] }))
    }

    private fun noisy(x: FloatArray, snrDb: Float): FloatArray {
        val r = java.util.Random(7); val w = FloatArray(x.size + 3) { r.nextGaussian().toFloat() }
        val n = FloatArray(x.size) { (w[it] + w[it + 1] + w[it + 2] + w[it + 3]) / 4 }
        val g = kotlin.math.sqrt(VoiceBook.dot(x, x) / VoiceBook.dot(n, n) / Math.pow(10.0, snrDb / 10.0).toFloat())
        return FloatArray(x.size) { x[it] + n[it] * g }
    }

    fun judge(x: FloatArray, book: VoiceBook): Verdict {
        val f = Mfcc.features(x) ?: return Verdict(Verdict.Kind.UNCLEAR, null, 99f, 0f)
        return book.judge(f, print(Mfcc.trim(x))).also { Log.i("Asisten", "suara ${it.kind} ${it.command} jarak=${it.distance}/${book.distanceLimit} mirip=${it.similarity}/${book.ownerLimit}") }
    }

    private fun print(x: FloatArray): FloatArray {
        val s = speaker.createStream()
        try { s.acceptWaveform(x, RATE); s.inputFinished(); return VoiceBook.unit(speaker.compute(s)) } finally { s.release() }
    }

    companion object {
        const val RATE = 16000
        private const val CHUNK = 512 // 32 ms
        private const val SKIP = 5
        private const val PREROLL = 8
        private const val HANG = 18
        private const val WAIT = 160
        private const val LONGEST = 125
        private var instance: VoiceEar? = null
        @Synchronized fun get(c: Context) = instance ?: VoiceEar(c.applicationContext).also { instance = it }
        fun cancel() { instance?.cancel() }
    }
}

/** Jawaban lisan dengan suara bawaan HP. */
class Speaker(c: Context) {
    private var ready = false; private var waiting: String? = null
    private val tts: TextToSpeech = TextToSpeech(c.applicationContext) { status -> if (status == TextToSpeech.SUCCESS) start() }
    private fun start() {
        val r = tts.setLanguage(Locale("id", "ID"))
        ready = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
        waiting?.let(::say); waiting = null
    }
    fun say(s: String) { if (ready) tts.speak(s, TextToSpeech.QUEUE_FLUSH, null, "a") else waiting = s }
    fun close() = tts.shutdown()
}
