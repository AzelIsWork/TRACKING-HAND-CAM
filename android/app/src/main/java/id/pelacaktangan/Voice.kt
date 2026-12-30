package id.pelacaktangan

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.k2fsa.sherpa.onnx.*
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Locale

/** Yang disimpan hanya ciri suara, bukan rekamannya, dan hanya di penyimpanan pribadi aplikasi. */
object VoiceStore {
    private const val VERSION = 2 // 1 memakai model sidik suara lama yang angkanya tidak bisa dibandingkan
    private var cache: VoiceBook? = null
    private var others: List<FloatArray>? = null
    private fun file(c: Context) = File(c.filesDir, "suara.bin")

    @Synchronized fun load(c: Context): VoiceBook = cache ?: runCatching {
        DataInputStream(file(c).inputStream().buffered()).use { i ->
            check(i.readInt() == VERSION)
            fun floats() = FloatArray(i.readInt()) { i.readFloat() }
            List(i.readInt()) { Sample(i.readUTF(), floats()) }
        }
    }.getOrElse { emptyList() }.let { book(c, it) }.also { cache = it }

    private fun book(c: Context, s: List<Sample>): VoiceBook {
        val o = others ?: VoiceBook.unpack(c.assets.open("orang_lain.bin").use { it.readBytes() }).also { others = it }
        return VoiceBook(s, o, Prefs.voiceLimit(c))
    }

    @Synchronized fun setLimit(c: Context, v: Float) { val s = load(c).samples; Prefs.setVoiceLimit(c, v); cache = book(c, s) }

    @Synchronized fun save(c: Context, samples: List<Sample>) {
        val tmp = File(c.filesDir, "suara.tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { o ->
            o.writeInt(VERSION); o.writeInt(samples.size)
            for (s in samples) { o.writeUTF(s.phrase); o.writeInt(s.print.size); s.print.forEach(o::writeFloat) }
        }
        check(tmp.renameTo(file(c)))
        cache = book(c, samples)
    }
}

/** Pengenal ucapan bahasa Indonesia. Bekerja sambil orang masih bicara. */
class Recognizer(dir: File) {
    private val r = OnlineRecognizer(null, OnlineRecognizerConfig(
        modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig("$dir/encoder.onnx", "$dir/decoder.onnx", "$dir/joiner.onnx"),
            tokens = "$dir/tokens.txt", numThreads = 3, modelingUnit = "bpe", bpeVocab = "$dir/bpe.vocab"),
        enableEndpoint = false, decodingMethod = "modified_beam_search", hotwordsScore = 1.5f))

    inner class Talk(hints: String) {
        private val s = r.createStream(hints)
        init { s.acceptWaveform(FloatArray(3200), RATE) }
        fun add(x: FloatArray) { s.acceptWaveform(x, RATE); while (r.isReady(s)) r.decode(s) }
        fun finish(): String { s.acceptWaveform(FloatArray(8000), RATE); s.inputFinished(); while (r.isReady(s)) r.decode(s); return r.getResult(s).text.trim() }
        fun partial(): String = r.getResult(s).text.trim()
        fun close() = s.release()
    }

    companion object {
        const val RATE = 16000
        private val FILES = listOf("encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt", "bpe.vocab")
        private const val MODEL = "1"
        private var instance: Recognizer? = null

        fun unpacked(c: Context) = File(c.filesDir, "asr/siap").let { it.exists() && it.readText() == MODEL }

        /** Model terlalu besar untuk dibaca langsung dari APK, jadi dibuka sekali ke penyimpanan aplikasi. */
        @Synchronized fun get(c: Context): Recognizer = instance ?: run {
            val dir = File(c.filesDir, "asr")
            if (!unpacked(c)) {
                dir.deleteRecursively(); check(dir.mkdirs())
                for (f in FILES) c.assets.open("asr/$f").use { i -> File(dir, f).outputStream().use { o -> i.copyTo(o, 1 shl 18) } }
                File(dir, "siap").writeText(MODEL)
            }
            Recognizer(dir).also { instance = it }
        }
    }
}

/** Hasil satu ucapan. [text] null kalau bukan suara pemilik atau pengenal tidak dipakai. */
class Heard(val audio: FloatArray, val score: Float, val owner: Boolean, val text: String?, val lateMs: Long)

/** Memotong aliran suara menjadi ucapan, memeriksa pemiliknya, lalu mengenali kalimatnya. Dipakai dari satu thread. */
class VoiceEngine(vad: () -> Vad, speaker: () -> SpeakerEmbeddingExtractor) {
    constructor(c: Context) : this(
        { Vad(c.assets, VAD) }, { SpeakerEmbeddingExtractor(c.assets, SPEAKER) })
    private val vad = vad(); private val speaker = speaker()
    var recognizer: Recognizer? = null
    var hints = ""

    private val kept = ArrayDeque<FloatArray>()
    private var talk: Recognizer.Talk? = null
    /** Yang terdengar sejauh ini, untuk ditampilkan selagi bicara. */
    val partial: String get() = talk?.partial().orEmpty()
    private var run = 0; private var quiet = 0; private var voiced = 0; private var checked = false
    /** Ucapan yang sedang berjalan jelas bukan dari pemilik. */
    var ignore = false; private set
    var speaking = false; private set

    fun reset() { vad.reset(); kept.clear(); talk?.close(); talk = null; run = 0; quiet = 0; voiced = 0; checked = false; ignore = false; speaking = false }

    /** [x] sepanjang [CHUNK]. Mengembalikan hasil saat satu ucapan selesai. */
    @Synchronized fun feed(x: FloatArray, book: VoiceBook?): Heard? {
        val p = vad.compute(x)
        if (!speaking) {
            kept.addLast(x); run = if (p > .5f) run + 1 else 0
            if (run < 2) { if (kept.size > PREROLL) kept.removeFirst(); return null }
            speaking = true; voiced = run
            if (book != null) { talk = recognizer?.Talk(hints); talk?.add(join()) }
            return null
        }
        if (p > .35f) { quiet = 0; voiced++ } else quiet++
        if (!ignore) {
            kept.addLast(x); talk?.add(x)
            // Orang lain ditinggalkan di tengah kalimat supaya baterai tidak habis untuk obrolan sekitar.
            if (book != null && !checked && voiced >= EARLY) { checked = true; if (book.score(print(join())) < book.limit - .15f) ignore = true }
            if (kept.size > LONGEST) ignore = true
            if (ignore) { talk?.close(); talk = null; kept.clear() }
        }
        if (quiet < HANG) return null
        val t0 = System.nanoTime()
        val r = if (ignore || voiced < 6) null else {
            val all = join(); val s = book?.score(print(all)) ?: 1f; val mine = book == null || s >= book.limit
            Heard(all, s, mine, if (mine) talk?.finish() else null, (System.nanoTime() - t0) / 1_000_000)
        }
        reset()
        return r
    }

    private fun join(): FloatArray { val a = kept.toTypedArray(); return FloatArray(a.size * CHUNK) { a[it / CHUNK][it % CHUNK] } }

    fun print(raw: FloatArray): FloatArray {
        val s = speaker.createStream()
        try { s.acceptWaveform(VoiceBook.trim(raw), Recognizer.RATE); s.inputFinished(); return VoiceBook.unit(speaker.compute(s)) } finally { s.release() }
    }

    /** Sidik suara contoh dilatih juga dengan derau, supaya pemilik tetap dikenali di tempat ramai. */
    @Synchronized fun sample(phrase: String, raw: FloatArray): Sample {
        val x = VoiceBook.trim(raw); val a = print(x); val b = print(noisy(x, 12f)); val c = print(noisy(x, 6f))
        return Sample(phrase, VoiceBook.unit(FloatArray(a.size) { a[it] + b[it] + c[it] }))
    }

    private fun noisy(x: FloatArray, snrDb: Float): FloatArray {
        val r = java.util.Random(7); val w = FloatArray(x.size + 3) { r.nextGaussian().toFloat() }
        val n = FloatArray(x.size) { (w[it] + w[it + 1] + w[it + 2] + w[it + 3]) / 4 }
        val g = kotlin.math.sqrt(VoiceBook.dot(x, x) / VoiceBook.dot(n, n) / Math.pow(10.0, snrDb / 10.0).toFloat())
        return FloatArray(x.size) { x[it] + n[it] * g }
    }

    companion object {
        const val CHUNK = 512 // 32 ms
        private const val PREROLL = 12
        private const val HANG = 18
        private const val EARLY = 40
        private const val LONGEST = 450
        val VAD = VadModelConfig(sileroVadModelConfig = SileroVadModelConfig(model = "vad.onnx"), sampleRate = Recognizer.RATE, numThreads = 1)
        val SPEAKER = SpeakerEmbeddingExtractorConfig(model = "speaker.onnx", numThreads = 2)
        private var instance: VoiceEngine? = null
        @Synchronized fun get(c: Context) = instance ?: VoiceEngine(c.applicationContext).also { instance = it }
    }
}

/** Mikrofon sebagai potongan [VoiceEngine.CHUNK]. */
class Mic : AutoCloseable {
    private val buf = ShortArray(VoiceEngine.CHUNK)
    @SuppressLint("MissingPermission") // izin diperiksa pemanggil
    private val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Recognizer.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        maxOf(AudioRecord.getMinBufferSize(Recognizer.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), VoiceEngine.CHUNK * 32))
    init {
        try { check(rec.state == AudioRecord.STATE_INITIALIZED) { "Mikrofon tidak bisa dibuka" }; rec.startRecording() }
        catch (e: Throwable) { rec.release(); throw e }
    }
    fun read(): FloatArray {
        var got = 0
        while (got < buf.size) { val n = rec.read(buf, got, buf.size - got); if (n <= 0) error("Mikrofon berhenti ($n)"); got += n }
        return FloatArray(buf.size) { buf[it] / 32768f }
    }
    override fun close() { runCatching { rec.stop() }; rec.release() }
}

/** Jawaban lisan dengan suara bawaan HP. Dipakai dari thread utama. */
class Speaker(c: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var ready = false; private var id = 0; private var after: (() -> Unit)? = null
    @Volatile var talking = false; private set
    private val tts: TextToSpeech = TextToSpeech(c.applicationContext) { status -> if (status == TextToSpeech.SUCCESS) main.post { start() } }

    private fun start() {
        val r = tts.setLanguage(Locale("id", "ID"))
        ready = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(u: String) = Unit
            override fun onDone(u: String) { main.post { done(u) } }
            @Deprecated("Deprecated in Java") override fun onError(u: String) { main.post { done(u) } }
        })
    }
    private fun done(u: String) { if (u != "$id") return; talking = false; val f = after; after = null; f?.invoke() }

    /** [then] tetap dijalankan walau HP tidak punya suara Indonesia. */
    fun say(s: String, then: (() -> Unit)? = null) {
        val u = "${++id}"; after = then
        if (!ready || tts.speak(s, TextToSpeech.QUEUE_FLUSH, null, u) != TextToSpeech.SUCCESS) return done(u)
        talking = true; main.postDelayed({ done(u) }, 4000L + 110 * s.length)
    }
    fun stop() { after = null; id++; talking = false; tts.stop() }
    fun close() { id++; tts.shutdown() }
}
