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

    /** Belajar dari perintah yang diterima dengan yakin, supaya suara pemilik di keadaan sehari-hari ikut dikenal. */
    fun learn(c: Context, h: Heard) {
        val b = load(c); val e = h.print ?: return
        if (!h.woken || h.score < b.limit + .06f) return
        val auto = b.samples.filter { it.phrase == AUTO }; val taught = b.samples.filter { it.phrase != AUTO }
        save(c, taught + (auto + Sample(AUTO, e)).takeLast(taught.size / 2))
    }
    private const val AUTO = "otomatis"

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
            tokens = "$dir/tokens.txt", numThreads = 4, modelingUnit = "bpe", bpeVocab = "$dir/bpe.vocab"),
        enableEndpoint = false, decodingMethod = "modified_beam_search", hotwordsScore = 1.5f))

    inner class Talk(hints: String) {
        private val s = r.createStream(hints)
        init { s.acceptWaveform(FloatArray(3200), RATE) }
        fun add(x: FloatArray) { s.acceptWaveform(x, RATE); while (r.isReady(s)) r.decode(s) }
        /** [quiet] potongan hening sudah masuk, jadi sisanya saja yang ditambahkan. */
        fun finish(quiet: Int = 0): String { s.acceptWaveform(FloatArray((8000 - quiet * VoiceEngine.CHUNK).coerceAtLeast(0) + 1600), RATE); s.inputFinished(); while (r.isReady(s)) r.decode(s); return r.getResult(s).text.trim() }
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

/**
 * Hasil satu ucapan. [text] null kalau bukan suara pemilik atau pengenal tidak dipakai.
 * [woken] = kata panggilannya tertangkap, [level] = kerasnya suara dalam desibel, [print] = sidik suaranya.
 */
class Heard(val audio: FloatArray, val score: Float, val owner: Boolean, val text: String?, val lateMs: Long, val woken: Boolean = false, val level: Float = 0f, val print: FloatArray? = null)

/**
 * Memotong aliran suara menjadi perintah, memeriksa pemiliknya, lalu mengenali kalimatnya. Dipakai dari satu thread.
 * Obrolan sekitar hanya dilewatkan ke pengenal kata panggilan yang ringan. Begitu "Insan" terdengar, kerasnya suara itu menjadi
 * patokan: yang jauh lebih pelan dianggap hening, sehingga orang lain tidak ikut tertulis dan tidak menahan akhir perintah.
 */
class VoiceEngine(vad: () -> Vad, speaker: () -> SpeakerEmbeddingExtractor, spotter: () -> KeywordSpotter?) {
    constructor(c: Context) : this({ Vad(c.assets, VAD) }, { SpeakerEmbeddingExtractor(c.assets, SPEAKER) }, { KeywordSpotter(c.assets, spotting("kws")) })
    private val vad = vad(); private val speaker = speaker(); private val spotter = spotter()
    var recognizer: Recognizer? = null
    var hints = ""
    /** Sedang menunggu jawaban, jadi kata panggilan tidak diperlukan. */
    var open = false
    /** Selisih desibel: yang lebih pelan dari suara pemilik sebanyak ini diabaikan. */
    var gap = GAP
    /** Kerasnya suara pemilik yang biasa, dipelajari dari perintah yang diterima. */
    var usual: Float? = null
    /** Kalimat sejauh ini sudah lengkap, jadi tidak perlu menunggu hening lama. */
    var complete: (String) -> Boolean = { false }

    private val kept = ArrayDeque<FloatArray>(); private val levels = ArrayDeque<Float>()
    private var talk: Recognizer.Talk? = null; private var spot: OnlineStream? = null
    /** Yang terdengar sejauh ini, untuk ditampilkan selagi bicara. */
    val partial: String get() = talk?.partial().orEmpty()
    private var run = 0; private var quiet = 0; private var voiced = 0; private var long = false; private var since = 0
    private var ref = 0f; private var loudest = SILENT; private var woken = false; private var early: Pair<FloatArray, Float>? = null; private var checked = false
    private val lost = ArrayDeque<FloatArray>()
    var speaking = false; private set
    /** Sedang menerima perintah, bukan sekadar mendengar obrolan. */
    var active = false; private set

    fun reset() {
        vad.reset(); kept.clear(); levels.clear(); lost.clear(); talk?.close(); talk = null; spot?.release(); spot = null
        run = 0; quiet = 0; voiced = 0; since = 0; long = false; ref = 0f; loudest = SILENT; woken = false; early = null; checked = false; speaking = false; active = false
    }

    /** [x] sepanjang [CHUNK]. Mengembalikan hasil saat satu ucapan selesai. Tanpa [book] semua ucapan diterima (saat merekam contoh). */
    @Synchronized fun feed(x: FloatArray, book: VoiceBook?): Heard? {
        val p = vad.compute(x); val v = level(x)
        if (!speaking) {
            kept.addLast(x); levels.addLast(v); run = if (p > .5f) run + 1 else 0
            if (run < 2) { if (kept.size > PREROLL) { kept.removeFirst(); levels.removeFirst() }; return null }
            speaking = true; voiced = run; quiet = 0; loudest = top(2)
            if (book != null) { if (open) begin(kept.size, false) else { spot = spotter?.createStream(""); if (kept.toList().any(::spotted)) begin(kept.size, true) } }
            return null
        }
        if (active) return follow(x, p, v, book!!)
        kept.addLast(x); levels.addLast(v)
        // Ada yang mulai bicara jauh lebih keras dari obrolan sebelumnya: anggap ucapan baru, supaya "Insan" tidak tenggelam.
        if (book != null && !open && ++since > 20 && levels.size > 20 && top(3) > levels.sorted()[levels.size * 3 / 4] + JUMP) {
            cut(FRESH); since = 0; long = false; voiced = kept.size; quiet = 0; loudest = top(3)
            spot?.release(); spot = spotter?.createStream(""); if (kept.toList().any(::spotted)) { begin(WORD, true); return null }
        } else if (book != null && !open && spotted(x)) { begin(WORD, true); return null }
        loudest = maxOf(loudest, top(3))
        if (p > .35f && (book == null || v > loudest - gap)) { quiet = 0; voiced++ } else quiet++
        if (book != null && open) { begin(LEAD, false); return null }
        if (kept.size > LONGEST) long = true
        if (long) cut(WORD)
        if (quiet < HANG) return null
        val r = when {
            voiced < 6 || (long && book == null) -> null
            book == null -> Heard(join(), 1f, true, null, 0, level = loudest)
            else -> second(book)
        }
        reset()
        return r
    }

    private fun cut(n: Int) { while (kept.size > n) kept.removeFirst(); while (levels.size > n) levels.removeFirst() }

    private fun spotted(x: FloatArray): Boolean {
        val k = spotter ?: return false; val s = spot ?: return false
        s.acceptWaveform(x, Recognizer.RATE); var hit = false
        while (k.isReady(s)) { k.decode(s); if (k.getResult(s).keyword.isNotEmpty()) { hit = true; k.reset(s) } }
        return hit
    }

    /** Memulai perintah dari [back] potongan terakhir. */
    private fun begin(back: Int, wake: Boolean) {
        cut(back)
        ref = (0..(levels.size - 3).coerceAtLeast(0)).drop((levels.size - 28).coerceAtLeast(0)).maxOf { i -> levels.drop(i).take(3).min() }
        active = true; woken = wake; voiced = kept.size.coerceAtMost(20); quiet = 0; early = null; checked = false; lost.clear()
        spot?.release(); spot = null; talk?.close(); talk = recognizer?.Talk(hints); talk?.add(join())
    }

    private fun follow(x: FloatArray, p: Float, v: Float, book: VoiceBook): Heard? {
        levels.addLast(v); while (levels.size > 8) levels.removeFirst()
        if (!woken) { // patokannya belum pasti: suara yang jauh lebih keras mengambil alih
            val t = top(3)
            if (t > ref + 10 && voiced > 12) { kept.addLast(x); begin(LEAD, false); return null }
            if (t > ref) ref = t
        }
        val near = p > .35f && v > ref - gap
        if (near) {
            if (quiet > HOLD) lost.forEach { kept.addLast(it); talk?.add(it) }
            quiet = 0; voiced++
        } else quiet++
        if (quiet <= HOLD) { lost.clear(); kept.addLast(x); talk?.add(x) } else { lost.addLast(x); if (lost.size > 3) lost.removeFirst(); talk?.add(FloatArray(CHUNK)) }
        // Sidik suara dihitung sambil masih bicara supaya jawabannya tidak menunggu.
        if (!checked && voiced >= EARLY) { checked = true; early = judge(book) }
        val full = kept.size > LONGEST
        if (!full && quiet < HANG && !(quiet >= SHORT && quiet % 3 == 0 && complete(partial))) return null
        val t0 = System.nanoTime(); val need = need(book)
        val (e, s) = early?.takeIf { it.second >= need + .08f } ?: judge(book)
        val mine = s >= need
        val r = if (voiced < 6) null else Heard(join(), s, mine, if (mine) talk?.finish(quiet) else null, (System.nanoTime() - t0) / 1_000_000, woken, ref, e)
        reset()
        return r
    }

    private fun judge(book: VoiceBook): Pair<FloatArray, Float> { val e = print(join()); return e to book.score(e) }

    /** Yang memanggil "Insan" dengan suara sekeras biasanya cukup sedikit lebih longgar; yang pelan harus benar-benar mirip pemilik. */
    private fun need(book: VoiceBook) = book.limit + if (faint(ref)) .06f else if (woken) -.04f else 0f
    private fun faint(v: Float) = usual?.let { v < it - gap - 6 } == true

    /** Kesempatan kedua kalau pengenal kecil melewatkan kata panggilannya: awal ucapan pemilik dibaca pengenal besar. */
    private fun second(book: VoiceBook): Heard? {
        if (long || voiced < 8 || faint(loudest)) return null
        val r = recognizer ?: return null
        val t0 = System.nanoTime(); val all = join(); val (e, s) = judge(book)
        if (s < book.limit) return null
        val t = r.Talk(hints)
        try {
            val head = minOf(all.size, 62 * CHUNK); t.add(all.copyOf(head))
            if (head < all.size) { if (Wake.after(t.partial()) == null) return null; t.add(all.copyOfRange(head, all.size)) }
            val text = t.finish(quiet)
            return if (Wake.after(text) == null) null else Heard(all, s, true, text, (System.nanoTime() - t0) / 1_000_000, false, loudest, e)
        } finally { t.close() }
    }

    /** Kerasnya [n] potongan terakhir: yang paling pelan di antaranya, supaya bunyi ketukan tidak dihitung. */
    private fun top(n: Int) = if (levels.size < n) SILENT else (levels.size - n until levels.size).minOf { levels[it] }
    private fun level(x: FloatArray): Float { var e = 0f; for (v in x) e += v * v; return 10 * kotlin.math.log10(e / x.size + 1e-9f) }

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
        const val GAP = 10f
        private const val SILENT = -90f
        private const val PREROLL = 12
        private const val HANG = 18
        private const val SHORT = 9
        private const val HOLD = 6
        private const val EARLY = 45
        private const val LONGEST = 450
        private const val WORD = 44 // "Insan" ditambah jeda pengenalnya
        private const val LEAD = 5
        private const val FRESH = 10
        private const val JUMP = 7f
        fun spotting(d: String) = KeywordSpotterConfig(modelConfig = OnlineModelConfig(transducer = OnlineTransducerModelConfig("$d/encoder.onnx", "$d/decoder.onnx", "$d/joiner.onnx"), tokens = "$d/tokens.txt", numThreads = 1),
            keywordsFile = "$d/insan.txt", keywordsScore = 1.5f, keywordsThreshold = .1f, maxActivePaths = 4)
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
