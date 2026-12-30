package id.pelacaktangan

import kotlin.math.max
import kotlin.math.sqrt

/** Satu contoh suara pemilik: kalimat yang dibaca dan sidik suaranya. */
class Sample(val phrase: String, val print: FloatArray)

/**
 * Mengenali pemilik dari sidik suaranya, apa pun kalimatnya. Tidak bergantung pada Android.
 * [others] adalah sidik suara orang umum: yang dinilai bukan hanya seberapa mirip dengan pemilik,
 * tetapi seberapa LEBIH mirip dibanding dengan orang lain. Ini jauh lebih tahan terhadap jarak dan derau.
 */
class VoiceBook(val samples: List<Sample>, private val others: List<FloatArray> = emptyList(), val limit: Float = NORMAL) {
    private val owner: FloatArray? = if (samples.isEmpty()) null else center(samples)
    val ready get() = samples.size >= 5

    fun score(print: FloatArray): Float {
        val mine = dot(print, owner ?: return -1f)
        return if (others.isEmpty()) mine - .3f else mine - others.map { dot(print, it) }.sortedDescending().take(5).average().toFloat()
    }

    companion object {
        const val LOOSE = .04f; const val NORMAL = .10f; const val STRICT = .16f
        /** Baris berisi [size] angka satu bita. */
        fun unpack(b: ByteArray, size: Int = 192): List<FloatArray> = List(b.size / size) { r -> unit(FloatArray(size) { b[r * size + it].toFloat() }) }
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
