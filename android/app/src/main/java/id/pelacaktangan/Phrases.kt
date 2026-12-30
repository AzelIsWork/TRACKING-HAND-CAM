package id.pelacaktangan

/** Memahami bagian ucapan yang tidak butuh AI: panggilan "Insan", ya/tidak, dan waktu. Tidak bergantung pada Android. */
object Wake {
    /** Kata pertama perintah; dipakai kalau panggilannya terdengar setengah saja. */
    private val VERBS = setOf("buka", "telepon", "pasang", "setel", "nyalakan", "matikan", "bangunkan", "kirim", "cari", "carikan", "ceritakan", "tolong", "geser", "putar", "ingatkan", "tangkap", "jelaskan", "kembali", "besarkan", "kecilkan", "kunci", "angkat", "tolak", "hubungi")

    /** Isi perintah sesudah "Insan", "" kalau hanya memanggil, atau null kalau tidak dipanggil. */
    fun after(text: String): String? {
        val w = text.trim().lowercase().split(Regex("[^a-z0-9']+")).filter { it.isNotEmpty() }
        if (w.isEmpty()) return null
        fun rest(n: Int) = w.drop(n).joinToString(" ")
        if (like(w[0])) return if (w[0].startsWith("insy") && w.getOrNull(1)?.startsWith("al") == true) null else rest(1)
        if (w.size > 1 && w[0].length <= 4 && w[1].length <= 4 && like(w[0] + w[1])) return rest(2)
        if (w.size == 1 && w[0] in setOf("in", "im", "ins")) return "" // panggilan pendek sering terpotong
        if (w[0].length <= 3 && w[0][0] == 'i' && w[0] !in setOf("ini", "itu", "ibu", "iya", "ia") && w.getOrNull(1) in VERBS) return rest(1)
        if (w[0] in setOf("in", "im") && w.size > 2 && w[1].length <= 3 && w[2] in VERBS) return rest(2)
        return null
    }

    /** Panggilannya sudah tertangkap pengenal khusus, jadi boleh didahului sisa obrolan atau tertulis keliru. */
    fun inside(text: String): String? {
        val w = text.trim().lowercase().split(Regex("[^a-z0-9']+")).filter { it.isNotEmpty() }
        for (i in 0..minOf(4, w.size - 1)) after(w.drop(i).joinToString(" "))?.let { return it }
        val v = w.indexOfFirst { it in VERBS }
        return if (v in 0..3) w.drop(v).joinToString(" ") else null
    }

    private fun like(w: String): Boolean { val k = Interpreter.key(w); return 's' in k && k.length in 4..7 && Interpreter.apart("insan", k) <= 2.1f }

    private val YES = setOf("ya", "iya", "ia", "iyah", "yah", "oke", "ok", "okay", "boleh", "kirim", "lanjut", "lanjutkan", "betul", "benar", "jadi", "siap", "setuju", "yes")
    private val NO = setOf("tidak", "jangan", "batal", "batalkan", "bukan", "nggak", "enggak", "ngga", "gak", "ga", "bat", "no", "salah", "stop", "berhenti", "nanti", "dulu", "tunggu", "sebentar", "ubah", "ganti")
    /** Null kalau tidak jelas. Penolakan selalu menang. */
    fun answer(text: String): Boolean? { val w = text.lowercase().split(Regex("[^a-z]+")); return if (w.any { it in NO }) false else if (w.size <= 6 && w.any { it in YES }) true else null }
    fun stop(text: String) = text.lowercase().split(' ').let { w -> w.size <= 3 && w.any { it in setOf("stop", "berhenti", "batal", "batalkan", "diam", "cukup") } }
}

sealed interface Clock {
    data class Alarm(val hour: Int, val minute: Int) : Clock { val label get() = "%02d.%02d".format(hour, minute) }
    data class Timer(val seconds: Int) : Clock

    companion object {
        private val ONES = listOf("nol", "satu", "dua", "tiga", "empat", "lima", "enam", "tujuh", "delapan", "sembilan", "sepuluh", "sebelas")

        /** Membaca angka mulai kata ke-[i]: nilai dan jumlah kata yang terpakai. */
        private fun number(w: List<String>, i: Int): Pair<Int, Int>? {
            val a = w.getOrNull(i) ?: return null
            a.toIntOrNull()?.let { return it to 1 }
            val n = ONES.indexOf(a); if (n < 0) return null
            val next = w.getOrNull(i + 1)
            if (next == "belas" && n in 2..9) return 10 + n to 2
            if (next == "puluh" && n in 2..9) { val u = ONES.indexOf(w.getOrNull(i + 2) ?: ""); return if (u in 1..9) n * 10 + u to 3 else n * 10 to 2 }
            return n to 1
        }

        /** Hanya kalimat sederhana; sisanya (hari tertentu, berulang) diserahkan ke AI. */
        fun parse(text: String, nowHour: Int): Clock? {
            val w = text.lowercase().replace(Regex("(\\d)[.:](\\d)"), "$1 $2").split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
            if (w.any { it in setOf("setiap", "tiap", "besok", "lusa", "hapus", "matikan", "batalkan", "senin", "selasa", "rabu", "kamis", "jumat", "sabtu", "minggu", "hari") }) return null
            val alarm = "alarm" in w || "alaram" in w || "bangunkan" in w
            if (!alarm && w.any { it in setOf("timer", "teamer", "taimer", "hitung") }) {
                for (i in w.indices) { val (n, len) = number(w, i) ?: continue
                    val k = when (w.getOrNull(i + len)) { "detik" -> 1; "menit" -> 60; "jam" -> 3600; else -> return null }
                    if (w.size > i + len + 1 || n !in 1..600) return null
                    return Timer(n * k) }
                return null
            }
            if (!alarm) return null
            var i = w.indexOf("jam") + 1; if (i <= 0) i = w.indexOf("pukul") + 1; if (i <= 0) return null
            val half = w.getOrNull(i) == "setengah"; if (half) i++
            val (h0, len) = number(w, i) ?: return null; i += len
            var h = h0; var m = 0
            if (half) { h -= 1; m = 30; if (h == 0) h = 12 }
            else {
                val word = w.getOrNull(i); val less = word == "kurang"
                if (less || word in setOf("lewat", "lebih")) i++
                if (w.getOrNull(i) == "seperempat") { m = 15; i++ } else if (w.getOrNull(i) == "setengah" && !less) { m = 30; i++ }
                else number(w, i)?.let { (v, l) -> m = v; i += l; if (w.getOrNull(i) == "menit") i++ }
                if (less && m > 0) { h -= 1; m = 60 - m }
            }
            when (w.getOrNull(i)) {
                "pagi" -> { if (h == 12) h = 0; i++ }
                "siang" -> { if (h in 1..5) h += 12; i++ }
                "sore" -> { if (h in 1..11) h += 12; i++ }
                "malam" -> { if (h in 6..11) h += 12 else if (h == 12) h = 0; i++ }
                // Tanpa keterangan: jam terdekat berikutnya.
                null -> if (h in 1..11 && nowHour >= h && nowHour < h + 12) h += 12
            }
            if (i != w.size || h !in 0..23 || m !in 0..59) return null
            return Alarm(h, m)
        }
    }
}
