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
    ANSWER("", null, "angkat telepon", "terima telepon", "jawab telepon", "angkat panggilan"),
    REJECT("", null, "tolak telepon", "tolak panggilan"),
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
    /** Mirip tapi tidak pasti; tanya dulu. */
    data class Guess(val person: Person, val whatsapp: Boolean) : Wish
}

/**
 * Mengubah teks hasil dengar menjadi satu tindakan. Tidak bergantung pada Android.
 * Teksnya sering sedikit salah ("DIUH HATSAB"), jadi yang dibandingkan bunyinya, terhadap semua kalimat yang mungkin.
 */
class Interpreter(apps: List<App>, private val people: List<Person>) {
    /** [heavy] menandai huruf yang wajib tepat (nama); sisanya kata bantu seperti "buka". */
    private class Phrase(val key: String, val heavy: BooleanArray, val light: Float, val base: Float, val penalty: Float, val limit: Float, val wish: Wish, val id: Any)
    private val phrases = mutableListOf<Phrase>()
    /** Nama kontak per kata, sudah dalam ejaan bunyi. */
    private val names = people.map { p -> p.name.split(Regex("[^\\p{L}\\p{N}]+")).map(::key).filter { it.isNotEmpty() } }
    val known get() = people.size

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
            if (calling && p.wish !is Wish.Call && (p.wish as? Wish.Do)?.action !in RINGING || p.key.length > said.length * 1.7f + 2) continue
            val s = cost(said, p) / p.base
            if (s <= p.limit && s + p.penalty * .01f < (best[p.id]?.let { it.first + it.second.penalty * .01f } ?: 9f)) best[p.id] = s to p
        }
        val top = best.values.sortedBy { it.first + it.second.penalty * .01f }
        val (score, first) = top.firstOrNull() ?: return called(text)
        val rivals = top.drop(1).filter { it.first - score < .08f && (first.penalty > 0f || it.second.penalty == 0f) }
        val w = first.wish
        // "Putar lagu X di YouTube" lebih dari sekadar membuka aplikasi.
        if (w is Wish.Open && text.lowercase().split(' ').any { it in MORE }) return null
        if (w is Wish.Call) {
            val names = (listOf(w) + rivals.map { it.second.wish }.filterIsInstance<Wish.Call>()).map { it.person }.distinct().map { it.name }
            if (names.size > 1) return Wish.Which(names)
            if (!w.whatsapp && callee(text)?.second == true) return w.copy(whatsapp = true)
        } else if (rivals.isNotEmpty() && rivals[0].first - score < .02f) return null
        return w
    }

    /** Nama yang disebut sesudah "telepon", dicari di bagian mana pun dari nama kontak. */
    private fun called(text: String): Wish? {
        val (name, wa) = callee(text) ?: return null
        return find(name, wa)
    }

    /** "Andi" menemukan "Kak Andi HMI". Null kalau tidak ada yang mirip. */
    fun find(name: String, whatsapp: Boolean): Wish? {
        val w = name.split(Regex("[^\\p{L}\\p{N}]+")).map(::key).filter { it.isNotEmpty() }
        val short = w.filter { it !in TITLES }.ifEmpty { w }; if (short.joinToString("").length < 2) return null
        val all = people.indices.map { i -> people[i] to minOf(near(w, names[i]), near(short, names[i]) + if (short.size < w.size) .03f else 0f) }.filter { it.second <= .42f }.sortedBy { it.second }
        val (first, score) = all.firstOrNull() ?: return null
        val same = all.takeWhile { it.second - score < .05f }.map { it.first }
        return if (score > .27f) { if (same.size == 1) Wish.Guess(first, whatsapp) else Wish.Which(same.map { it.name }.take(6)) }
            else if (same.size > 1) Wish.Which(same.map { it.name }.take(6)) else Wish.Call(first, whatsapp)
    }

    /** 0 = sama persis. Dibandingkan dengan tiap potongan nama yang berurutan, lalu kata demi kata tanpa urutan. */
    private fun near(said: List<String>, name: List<String>): Float {
        if (name.isEmpty() || said.isEmpty()) return 9f
        val s = said.joinToString(""); var best = 9f
        for (i in name.indices) for (j in i + 1..minOf(name.size, i + 5)) {
            val n = name.subList(i, j).joinToString(""); if (n.length < 2 || n.length > s.length * 1.6f + 1 || s.length > n.length * 1.6f + 1) continue
            best = min(best, apart(s, n) / maxOf(s.length, n.length) + if (j - i == name.size) 0f else if (i == 0) .06f else .08f)
        }
        if (said.size > 1 && name.size > 1) best = min(best, .09f + said.map { a -> name.minOf { b -> apart(a, b) / maxOf(a.length, b.length) } }.average().toFloat())
        return best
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
        private val RINGING = setOf(Action.ANSWER, Action.REJECT)
        /** Sapaan sering diucapkan walau tidak tertulis di kontak, atau sebaliknya. */
        private val TITLES = setOf("kak", "kakak", "bang", "abang", "pak", "bapak", "bu", "mas", "mbak", "si", "dek", "adek", "om", "tante", "kontak", "nomor", "namanya", "bernama").map(::key).toSet()

        /** Nama yang ingin ditelepon dan apakah lewat WhatsApp, atau null kalau bukan permintaan menelepon. */
        fun callee(text: String): Pair<String, Boolean>? {
            val w = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
            val at = w.indexOfFirst { "lepon" in key(it) || it in setOf("hubungi", "hubungkan", "call") }; if (at !in 0..3) return null
            fun app(s: String) = s == "wa" || key(s).let { it.length in 4..9 && apart("watsap", it) <= 2f }
            var rest = w.drop(at + 1); val wa = w.any(::app)
            rest = rest.dropWhile { it in setOf("ke", "wa", "kontak", "nomor", "dengan") || app(it) }
            val end = rest.indices.firstOrNull { i -> i > 0 && (app(rest[i]) || (rest[i] in setOf("di", "lewat", "pakai", "via", "ke", "dari") && rest.drop(i).any(::app))) } ?: rest.size
            return rest.take(end).filter { it !in setOf("sekarang", "dong", "ya", "tolong") }.joinToString(" ").takeIf { it.isNotEmpty() }?.let { it to wa }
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
