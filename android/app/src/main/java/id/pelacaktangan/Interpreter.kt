package id.pelacaktangan

import java.text.Normalizer
import kotlin.math.min

/** Tindakan tetap, dengan beberapa cara mengucapkannya. */
enum class Action(val reply: String, val command: Command?, vararg val phrases: String) {
    BACK("Siap", Command.Back, "kembali"),
    HOME("Siap", Command.Home, "layar utama", "ke layar utama", "kembali ke layar utama", "ke beranda"),
    UP("Siap", Command.Swipe(.5f, .72f, .5f, .28f, 220), "geser ke atas", "gulir ke atas"),
    DOWN("Siap", Command.Swipe(.5f, .28f, .5f, .72f, 220), "geser ke bawah", "gulir ke bawah"),
    PLAY("Siap", Command.PlayPause, "putar musik", "putar lagu", "hentikan musik", "jeda musik"),
    NEXT("Siap", Command.NextTrack, "lagu berikutnya", "ganti lagu"),
    PREVIOUS("Siap", Command.PrevTrack, "lagu sebelumnya"),
    LOUDER("Siap", Command.Volume(true), "volume naik", "besarkan volume", "besarkan suara"),
    QUIETER("Siap", Command.Volume(false), "volume turun", "kecilkan volume", "kecilkan suara"),
    RECENTS("Siap", null, "aplikasi terakhir", "tampilkan aplikasi terakhir"),
    NOTIFICATIONS("Siap", null, "buka notifikasi", "lihat notifikasi"),
    SCREENSHOT("Siap", null, "tangkap layar", "screenshot"),
    LOCK("Siap", null, "kunci layar", "matikan layar"),
    LIGHT_ON("Senter menyala", null, "nyalakan senter", "hidupkan senter"),
    LIGHT_OFF("Senter mati", null, "matikan senter"),
    STOP("Baik, saya berhenti mendengarkan", null, "asisten berhenti", "berhenti mendengarkan"),
}

class App(val label: String, val pkg: String)
/** [whatsapp] = nomor baris kontak WhatsApp, [phone] = nomor telepon biasa, [jid] = alamat WhatsApp seperti 62812@s.whatsapp.net. */
class Person(val name: String, val whatsapp: Long?, val phone: String?, val whatsappPkg: String = "com.whatsapp", val jid: String? = null) {
    /** Nomor dengan kode negara, tanpa tanda. */
    val number: String? get() = jid?.takeIf { it.endsWith("@s.whatsapp.net") }?.substringBefore('@')
        ?: phone?.let { p -> val d = p.filter(Char::isDigit); if (p.trim().startsWith("+")) d else if (d.startsWith("0")) "62" + d.drop(1) else d }?.takeIf { it.length in 8..15 }
}

sealed interface Wish {
    data class Open(val app: App) : Wish
    data class Call(val person: Person, val whatsapp: Boolean) : Wish
    data class Do(val action: Action) : Wish
    /** Beberapa kontak sama miripnya; lebih baik bertanya daripada salah menelepon. */
    data class Which(val names: List<String>) : Wish
}

/**
 * Mengubah teks hasil dengar menjadi satu tindakan. Tidak bergantung pada Android.
 * Teksnya sering sedikit salah ("DIUH HATSAB"), jadi yang dibandingkan bunyinya, terhadap semua kalimat yang mungkin.
 */
class Interpreter(apps: List<App>, people: List<Person>) {
    /** [heavy] menandai huruf yang wajib tepat (nama); sisanya kata bantu seperti "buka". */
    private class Phrase(val key: String, val heavy: BooleanArray, val light: Float, val base: Float, val penalty: Float, val limit: Float, val wish: Wish, val id: Any)
    private val phrases = mutableListOf<Phrase>()

    init {
        for (a in Action.entries) for (p in a.phrases) add("", p, "", 1f, 0f, .24f, Wish.Do(a), a)
        for (a in apps) for (n in (names(a) + a.label).distinct()) add("buka ", n, "", .4f, 0f, if (key(n).length <= 3) .2f else .28f, Wish.Open(a), a.pkg)
        for (p in people) {
            val w = p.name.split(' ').filter { key(it).isNotEmpty() }
            // Nama lengkap selalu menang atas panggilan pendek yang sama bunyinya.
            val forms = (listOf(p.name to 0f) + (1 until w.size).map { w.take(it).joinToString(" ") to .1f }).filter { key(it.first).length >= 3 }
            for ((n, extra) in forms) {
                add("telepon ", n, "", .6f, extra, .27f, Wish.Call(p, false), p to false)
                for (s in listOf(" di whatsapp", " lewat whatsapp", " pakai whatsapp")) add("telepon ", n, s, .6f, extra, .27f, Wish.Call(p, true), p to true)
            }
        }
    }

    private fun add(before: String, name: String, after: String, light: Float, penalty: Float, limit: Float, wish: Wish, id: Any) {
        val a = key(before); val n = key(name); val z = key(after)
        if (n.length < 2) return
        phrases += Phrase(a + n + z, BooleanArray(a.length + n.length + z.length) { it in a.length until a.length + n.length }, light, n.length + 2f, penalty, limit, wish, id)
    }

    /** Null kalau kalimatnya bukan perintah. */
    fun understand(text: String): Wish? {
        val said = key(text).replace("bukan", "buka") // "buka" sering terdengar "bukan"
        if (said.length < 4) return null
        val calling = "lepon" in said // jangan sampai "telepon Joko di WhatsApp" malah membuka WhatsApp
        val best = HashMap<Any, Pair<Float, Phrase>>()
        for (p in phrases) {
            if (calling && p.wish !is Wish.Call || p.key.length > said.length * 1.7f + 2) continue
            val s = cost(said, p) / p.base
            if (s <= p.limit && s + p.penalty * .01f < (best[p.id]?.let { it.first + it.second.penalty * .01f } ?: 9f)) best[p.id] = s to p
        }
        val top = best.values.sortedBy { it.first + it.second.penalty * .01f }
        val (score, first) = top.firstOrNull() ?: return null
        val rivals = top.drop(1).filter { it.first - score < .08f && (first.penalty > 0f || it.second.penalty == 0f) }
        val w = first.wish
        // "Putar lagu X di YouTube" lebih dari sekadar membuka aplikasi.
        if (w is Wish.Open && text.lowercase().split(' ').any { it in MORE }) return null
        if (w is Wish.Call) {
            val names = (listOf(w) + rivals.map { it.second.wish }.filterIsInstance<Wish.Call>()).map { it.person }.distinct().map { it.name }
            if (names.size > 1) return Wish.Which(names)
        } else if (rivals.isNotEmpty() && rivals[0].first - score < .02f) return null
        return w
    }

    /** Jarak bunyi. Kata tambahan di depan dimaafkan sedikit, di belakang tidak. */
    private fun cost(said: String, p: Phrase): Float {
        val k = p.key; val n = said.length
        var prev = FloatArray(n + 1) { if (it == 0) 0f else .3f + .08f * it }
        for (i in 1..k.length) {
            val c = k[i - 1]; val w = if (p.heavy[i - 1]) 1f else p.light
            val cur = FloatArray(n + 1); cur[0] = prev[0] + w * gone(c)
            for (j in 1..n) cur[j] = min(prev[j - 1] + w * SWAP[(c - 'a') * 26 + (said[j - 1] - 'a')], min(prev[j] + w * gone(c), cur[j - 1] + gone(said[j - 1])))
            prev = cur
        }
        return prev[n]
    }

    companion object {
        /** Jarak bunyi dua kata yang sudah berupa [key]. */
        fun apart(a: String, b: String): Float {
            var prev = FloatArray(b.length + 1) { i -> b.take(i).map(::gone).sum() }
            for (c in a) { val cur = FloatArray(b.length + 1); cur[0] = prev[0] + gone(c); for (j in 1..b.length) cur[j] = min(prev[j - 1] + swap(c, b[j - 1]), min(prev[j] + gone(c), cur[j - 1] + gone(b[j - 1]))); prev = cur }
            return prev[b.length]
        }
        private val MORE = setOf("cari", "carikan", "putar", "putarkan", "kirim", "tulis", "lalu", "terus", "kemudian", "dan", "tonton")
        private val alike = listOf("bp", "dt", "gk", "ck", "cj", "sz", "fp", "lr", "mn", "wh", "iy", "uw")
        private fun vowel(c: Char) = c in "aiueo"
        private fun swap(a: Char, b: Char) = when { a == b -> 0f; vowel(a) && vowel(b) -> .5f; alike.any { a in it && b in it } -> .4f; else -> 1f }
        private val SWAP = FloatArray(26 * 26) { swap('a' + it / 26, 'a' + it % 26) }
        private fun gone(c: Char) = if (c == 'h') .4f else if (vowel(c)) .8f else 1f

        /** Ejaan disederhanakan menurut bunyinya, tanpa spasi. */
        fun key(s: String): String {
            var t = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).filter { it in 'a'..'z' }
            for ((a, b) in listOf("whatsapp" to "watsap", "wh" to "w", "ph" to "f", "sy" to "s", "sh" to "s", "kh" to "h", "dh" to "d", "v" to "f", "q" to "k", "x" to "ks", "oo" to "u", "ee" to "i")) t = t.replace(a, b)
            return t.filterIndexed { i, c -> i == 0 || t[i - 1] != c }
        }

        /** Sebutan sehari-hari yang berbeda dari nama aplikasinya. */
        private fun names(a: App): List<String> = when (a.pkg) {
            "com.whatsapp" -> listOf("whatsapp", "wa", "we a"); "com.whatsapp.w4b" -> listOf("whatsapp bisnis", "wa bisnis")
            "com.instagram.android" -> listOf("instagram", "ig", "i ge"); "com.google.android.youtube" -> listOf("youtube", "yutub")
            "com.zhiliaoapp.musically", "com.ss.android.ugc.trill" -> listOf("tiktok"); "com.shopee.id" -> listOf("shopee", "sopi")
            "com.facebook.katana" -> listOf("facebook", "fesbuk", "fb"); "com.google.android.apps.maps" -> listOf("maps", "google maps", "peta")
            "com.twitter.android" -> listOf("twitter"); "com.mobile.legends" -> listOf("mobile legends", "mobile legend")
            "com.google.android.gm" -> listOf("gmail", "email"); "com.android.chrome" -> listOf("chrome", "browser")
            "com.android.vending" -> listOf("play store")
            else -> emptyList()
        }

        /** Petunjuk kata untuk pengenal suara, supaya nama orang dan aplikasi tidak meleset. */
        fun hints(apps: List<App>, people: List<Person>): String =
            (listOf("insan", "insan buka", "insan telepon", "pasang alarm", "jam", "timer", "kirim pesan", "ya kirim", "buka", "telepon", "di whatsapp", "lewat whatsapp", "buka ig", "i ge", "buka wa") + Action.entries.flatMap { it.phrases.toList() } + apps.map { it.label } + people.map { it.name })
                .map { s -> Normalizer.normalize(s.uppercase(), Normalizer.Form.NFD).filter { it in 'A'..'Z' || it == ' ' }.trim().replace(Regex(" +"), " ") }
                .filter { it.length in 2..40 }.distinct().take(1500).joinToString("/")
    }
}
