package id.pelacaktangan

import kotlin.math.*

/**
 * Mencocokkan ucapan dengan rekaman pemilik. Tidak bergantung pada Android.
 * Dua pemeriksaan terpisah: apakah ini suara pemilik (sidik suara), dan
 * perintah mana yang paling mirip bunyinya (DTW atas ciri MFCC).
 */
class Sample(val command: String, val features: Array<FloatArray>, val print: FloatArray)

class Verdict(val kind: Kind, val command: String?, val distance: Float, val similarity: Float) {
    enum class Kind { OK, STRANGER, UNCLEAR }
}

class VoiceBook(val samples: List<Sample>) {
    private val owner: FloatArray? = if (samples.isEmpty()) null else center(samples)
    private val perCommand = samples.groupBy { it.command }.mapValues { center(it.value) }
    val ownerLimit: Float
    val distanceLimit: Float

    init {
        // Ambang disesuaikan dengan seberapa konsisten rekaman pemilik sendiri.
        val sims = if (samples.size < 3) emptyList() else samples.map { s ->
            val rest = samples - s; val same = rest.filter { it.command == s.command }
            (dot(s.print, center(rest)) + dot(s.print, center(same.ifEmpty { rest }))) / 2
        }
        ownerLimit = if (sims.isEmpty()) .57f else (sims.sorted()[sims.size / 10] - .12f).coerceIn(.45f, .57f)
        val own = samples.mapNotNull { s -> samples.filter { it !== s && it.command == s.command }.minOfOrNull { Mfcc.distance(s.features, it.features) } }
        distanceLimit = if (own.isEmpty()) 3.8f else (own.max() * 1.2f).coerceIn(3.5f, 4.2f)
    }

    fun judge(features: Array<FloatArray>, print: FloatArray): Verdict {
        val ranked = samples.groupBy { it.command }.map { (c, l) ->
            c to l.map { Mfcc.distance(features, it.features) }.sorted().take(2).average().toFloat()
        }.sortedBy { it.second }
        val best = ranked.firstOrNull() ?: return Verdict(Verdict.Kind.UNCLEAR, null, 99f, 0f)
        // Dibandingkan dengan suara pemilik secara umum dan saat mengucapkan perintah yang sama.
        val sim = (dot(print, owner!!) + dot(print, perCommand.getValue(best.first))) / 2
        val second = ranked.getOrNull(1)?.second ?: 99f
        val kind = when {
            sim < ownerLimit -> Verdict.Kind.STRANGER
            best.second > distanceLimit || second < best.second * 1.02f -> Verdict.Kind.UNCLEAR
            else -> Verdict.Kind.OK
        }
        return Verdict(kind, best.first, best.second, sim)
    }

    companion object {
        fun dot(a: FloatArray, b: FloatArray): Float { var s = 0f; for (i in a.indices) s += a[i] * b[i]; return s }
        fun unit(v: FloatArray): FloatArray { val n = sqrt(dot(v, v)).coerceAtLeast(1e-9f); return FloatArray(v.size) { v[it] / n } }
        private fun center(l: List<Sample>) = unit(FloatArray(l[0].print.size) { i -> l.sumOf { it.print[i].toDouble() }.toFloat() })
    }
}

object Mfcc {
    private const val RATE = 16000
    private const val WIN = 400
    private const val HOP = 160
    private const val N = 512
    private const val MELS = 26
    private const val CEPS = 12
    private val window = FloatArray(WIN) { (.54 - .46 * cos(2 * PI * it / (WIN - 1))).toFloat() }
    private val bank = run {
        fun hz(m: Double) = 700 * (10.0.pow(m / 2595) - 1)
        fun mel(f: Double) = 2595 * log10(1 + f / 700)
        val p = DoubleArray(MELS + 2) { hz(mel(100.0) + (mel(7000.0) - mel(100.0)) * it / (MELS + 1)) }
        Array(MELS) { i -> FloatArray(N / 2 + 1) { k ->
            val f = k * RATE / N.toDouble()
            max(0.0, min((f - p[i]) / (p[i + 1] - p[i]), (p[i + 2] - f) / (p[i + 2] - p[i + 1]))).toFloat()
        } }
    }
    private val dct = Array(CEPS) { k -> FloatArray(MELS) { (cos(PI * (k + 1) * (it + .5) / MELS) * sqrt(2.0 / MELS)).toFloat() } }

    /** Buang hening di awal dan akhir. */
    fun trim(x: FloatArray): FloatArray {
        val e = (0 until (x.size - 320).coerceAtLeast(0) step HOP).map { i -> var s = 0f; for (j in i until i + 320) s += x[j] * x[j]; s / 320 }
        if (e.isEmpty()) return x
        val limit = max(e.max() * 1e-3f, e.sorted()[e.size / 10] * 3)
        val a = e.indexOfFirst { it > limit }; val b = e.indexOfLast { it > limit }
        if (a < 0) return x
        return x.copyOfRange((a * HOP - 800).coerceAtLeast(0), (b * HOP + 1200).coerceAtMost(x.size))
    }

    /** 24 ciri tiap 20 ms, atau null kalau ucapannya terlalu pendek. */
    fun features(raw: FloatArray): Array<FloatArray>? {
        val x = trim(raw); val n = (x.size - WIN) / HOP
        if (n < 20) return null
        val power = Array(n) { t ->
            val re = FloatArray(N); val im = FloatArray(N); val o = t * HOP
            for (i in 0 until WIN) re[i] = (x[o + i] - .97f * (if (o + i > 0) x[o + i - 1] else 0f)) * window[i]
            fft(re, im); FloatArray(N / 2 + 1) { re[it] * re[it] + im[it] * im[it] }
        }
        val floor = power.maxOf { it.max() } * 5e-5f + 1e-12f
        val c = Array(n) { t ->
            val m = FloatArray(MELS) { b -> var s = floor; val w = bank[b]; for (k in w.indices) s += power[t][k] * w[k]; ln(s) }
            FloatArray(CEPS) { k -> var s = 0f; for (b in 0 until MELS) s += m[b] * dct[k][b]; s }
        }
        // Dinormalkan supaya jarak mikrofon dan volume suara tidak berpengaruh.
        for (k in 0 until CEPS) {
            var mean = 0f; for (t in 0 until n) mean += c[t][k]; mean /= n
            var v = 0f; for (t in 0 until n) v += (c[t][k] - mean).pow(2); val sd = sqrt(v / n) + 1e-3f
            for (t in 0 until n) c[t][k] = (c[t][k] - mean) / sd
        }
        return Array((n + 1) / 2) { h ->
            val t = h * 2; val p = c[max(0, t - 2)]; val q = c[min(n - 1, t + 2)]
            FloatArray(CEPS * 2) { if (it < CEPS) c[t][it] else (q[it - CEPS] - p[it - CEPS]) * .5f }
        }
    }

    /** Jarak DTW ternormalkan. 99 kalau panjangnya terlalu berbeda. */
    fun distance(a: Array<FloatArray>, b: Array<FloatArray>): Float {
        val n = a.size; val m = b.size
        if (max(n, m) > 2 * min(n, m)) return 99f
        val w = max(abs(n - m) + 3, max(n, m) / 4)
        var prev = FloatArray(m + 1) { 1e9f }; prev[0] = 0f
        for (i in 1..n) {
            val cur = FloatArray(m + 1) { 1e9f }; val c = i * m / n
            for (j in max(1, c - w)..min(m, c + w)) {
                var s = 0f; val p = a[i - 1]; val q = b[j - 1]
                for (k in p.indices) { val d = p[k] - q[k]; s += d * d }
                val d = sqrt(s)
                cur[j] = min(prev[j - 1] + 2 * d, min(prev[j], cur[j - 1]) + d)
            }
            prev = cur
        }
        return prev[m] / (n + m)
    }

    private fun fft(re: FloatArray, im: FloatArray) {
        var j = 0
        for (i in 1 until N) { var bit = N shr 1; while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }; j = j xor bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t } }
        var len = 2
        while (len <= N) {
            for (k in 0 until len / 2) {
                val a = -2 * PI * k / len; val c = cos(a).toFloat(); val s = sin(a).toFloat()
                var i = k
                while (i < N) { val q = i + len / 2
                    val r = re[q] * c - im[q] * s; val z = re[q] * s + im[q] * c
                    re[q] = re[i] - r; im[q] = im[i] - z; re[i] += r; im[i] += z; i += len }
            }
            len = len shl 1
        }
    }
}
