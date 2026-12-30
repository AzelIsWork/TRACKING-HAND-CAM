package id.pelacaktangan

import kotlin.math.max
import kotlin.math.sqrt

/** Satu contoh suara pemilik: kalimat yang dibaca dan sidik suaranya. */
class Sample(val phrase: String, val print: FloatArray)

/** Mengenali pemilik dari sidik suaranya, apa pun kalimatnya. Tidak bergantung pada Android. */
class VoiceBook(val samples: List<Sample>) {
    private val owner: FloatArray? = if (samples.isEmpty()) null else center(samples)
    val ready get() = samples.size >= 5
    /** Disesuaikan dengan seberapa konsisten contoh suara pemilik sendiri. */
    val limit: Float = if (samples.size < 5) .5f else (samples.map { dot(it.print, center(samples - it)) }.average().toFloat() - .25f).coerceIn(.40f, .48f)

    fun similarity(print: FloatArray): Float = owner?.let { dot(print, it) } ?: 0f

    companion object {
        fun dot(a: FloatArray, b: FloatArray): Float { var s = 0f; for (i in a.indices) s += a[i] * b[i]; return s }
        fun unit(v: FloatArray): FloatArray { val n = sqrt(dot(v, v)).coerceAtLeast(1e-9f); return FloatArray(v.size) { v[it] / n } }
        private fun center(l: List<Sample>) = unit(FloatArray(l[0].print.size) { i -> l.sumOf { it.print[i].toDouble() }.toFloat() })

        /** Buang hening di awal dan akhir. */
        fun trim(x: FloatArray): FloatArray {
            val e = (0 until (x.size - 320).coerceAtLeast(0) step 160).map { i -> var s = 0f; for (j in i until i + 320) s += x[j] * x[j]; s / 320 }
            if (e.isEmpty()) return x
            val limit = max(e.max() * 1e-3f, e.sorted()[e.size / 10] * 3)
            val a = e.indexOfFirst { it > limit }; val b = e.indexOfLast { it > limit }
            if (a < 0) return x
            return x.copyOfRange((a * 160 - 800).coerceAtLeast(0), (b * 160 + 1200).coerceAtMost(x.size))
        }
    }
}
