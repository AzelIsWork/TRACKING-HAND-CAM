package id.pelacaktangan

import org.junit.Assert.*
import org.junit.Test

class InterpreterTest {
    private val apps = listOf("WhatsApp" to "com.whatsapp", "Instagram" to "com.instagram.android", "TikTok" to "com.zhiliaoapp.musically", "YouTube" to "com.google.android.youtube", "Shopee" to "com.shopee.id",
        "Facebook" to "com.facebook.katana", "Maps" to "com.google.android.apps.maps", "Gmail" to "com.google.android.gm", "Chrome" to "com.android.chrome", "Play Store" to "com.android.vending",
        "Kamera" to "kamera", "Telegram" to "telegram", "Spotify" to "spotify", "Galeri" to "galeri", "Pengaturan" to "atur", "Kalkulator" to "kalku", "Jam" to "jam", "Kalender" to "kalender", "Kontak" to "kontak",
        "DANA" to "dana", "Gojek" to "gojek", "Grab" to "grab", "Tokopedia" to "tokped", "CapCut" to "capcut", "Canva" to "canva", "Musik" to "musik", "Zoom" to "zoom", "Cuaca" to "cuaca", "Buku" to "buku").map { App(it.first, it.second) }
    private val people = listOf("Munawir Abdi", "Siti Nurhaliza", "Siti Aminah", "Ahmad Fauzi", "Ahmad Rifai", "Ibu", "Bapak", "Mama", "Muhammad Rizki", "Rizki Ramadhan", "Dewi Lestari", "Budi Santoso", "Andi Saputra", "Nur Aisyah",
        "Fitri Handayani", "Hendra Gunawan", "Pak RT", "Bu Ratna", "Yusuf Maulana", "Munawarah", "Abdi Negara", "Rahmat Hidayat", "Eko Prasetyo", "Wahyu Kampus", "Ketua Himpunan", "Putri Amelia", "Ilham Akbar", "Zainal Abidin", "Nadia Safitri", "Bang Jali", "🌸", "Mawar 🌹")
        .mapIndexed { i, n -> Person(n, i.toLong(), "08$i") }
    private val brain = Interpreter(apps, people)
    private fun say(s: String) = brain.understand(s).let { w -> when (w) { null -> null; is Wish.Open -> "app:" + w.app.label; is Wish.Call -> (if (w.whatsapp) "wa:" else "tel:") + w.person.name; is Wish.Do -> w.action.name; is Wish.Which -> "?" + w.names.sorted(); is Wish.Guess -> "~" + w.person.name } }

    @Test fun plainCommands() {
        assertEquals("app:WhatsApp", say("buka WhatsApp")); assertEquals("app:Instagram", say("Buka IG")); assertEquals("app:Instagram", say("tolong buka instagram"))
        assertEquals("wa:Munawir Abdi", say("telepon Munawir Abdi di WhatsApp")); assertEquals("wa:Munawir Abdi", say("telepon munawir di whatsapp")); assertEquals("tel:Ibu", say("telepon ibu"))
        assertEquals("HOME", say("layar utama")); assertEquals("BACK", say("kembali")); assertEquals("STOP", say("asisten berhenti")); assertEquals("LOUDER", say("besarkan suara")); assertEquals("QUIETER", say("kecilkan suara"))
    }
    @Test fun newCommands() {
        assertEquals("LIGHT_ON", say("nyalakan center")); assertEquals("LIGHT_OFF", say("matikan senter")); assertEquals("SCREENSHOT", say("tangkap layar")); assertEquals("LOCK", say("kunci layar")); assertEquals("NOTIFICATIONS", say("buka notifikasi"))
    }
    /** Perintah majemuk harus sampai ke AI, bukan dikerjakan separuh. */
    @Test fun longerOrdersGoToAi() { for (s in listOf("buka instagram lalu cari kucing", "kirim pesan ke ibu di whatsapp saya pulang terlambat", "putar lagu bunda di youtube", "siapa presiden pertama indonesia", "ceritakan lelucon dong", "cari resep nasi goreng di youtube", "apa kabar")) assertNull(s + say(s), say(s)) }
    @Test fun misheardWhatsappStillWorks() { assertEquals("wa:Munawir Abdi", say("TELEPON MUNAWIR ABDI DIUH HATSAB")); assertEquals("wa:Ibu", say("TELEPON IBU DI HATSAB")) }
    @Test fun asksWhenSeveralPeopleMatch() { assertEquals("?[Siti Aminah, Siti Nurhaliza]", say("telepon siti")); assertEquals("wa:Siti Aminah", say("telepon siti aminah di whatsapp")) }
    @Test fun findsAnyPartOfTheName() {
        val b = Interpreter(emptyList(), listOf("Kak Andi HMI 🌸", "Munawir Abdi Kampus", "Pak Dr. Rahmat Hidayat", "Ibu Kos Baru", "Rina - Bendahara", "Fajar", "Ayah ❤️", "Dewi Lestari", "Dewi Anggraini").mapIndexed { i, n -> Person(n, i.toLong(), "08$i") })
        fun f(s: String) = when (val w = b.understand(s)) { is Wish.Call -> w.person.name + if (w.whatsapp) "+" else ""; is Wish.Which -> "?" + w.names.size; is Wish.Guess -> "~" + w.person.name; else -> "$w" }
        assertEquals("Kak Andi HMI 🌸+", f("telepon andi di whatsapp")); assertEquals("Kak Andi HMI 🌸", f("telepon bang andi")); assertEquals("Munawir Abdi Kampus+", f("hubungi abdi lewat wa"))
        assertEquals("Pak Dr. Rahmat Hidayat+", f("telepon pak rahmat di whatsapp")); assertEquals("Pak Dr. Rahmat Hidayat", f("tolong telepon hidayat")); assertEquals("Rina - Bendahara+", f("telepon kontak whatsapp rina bendahara"))
        assertEquals("Rina - Bendahara", f("telepon bendahara rina")); assertEquals("Ayah ❤️+", f("telepon ayah di whatsapp")); assertEquals("?2", f("telepon dewi")); assertEquals("Dewi Lestari", f("telepon lestari"))
        assertEquals("null", f("telepon joko")); assertEquals("null", f("telepon kampret sekali"))
        assertEquals("rina" to true, Interpreter.callee("tolong hubungi rina di whatsapp sekarang")); assertNull(Interpreter.callee("saya mau tidur"))
    }
    @Test fun answersIncomingCalls() { assertEquals("ANSWER", say("angkat telepon")); assertEquals("REJECT", say("tolak telepon")); assertEquals("tel:Ibu", say("telepon ibu")) }
    @Test fun unknownNamesAreNotGuessed() { for (s in listOf("telepon joko widodo", "telepon joko di whatsapp", "buka lazada", "buka", "telepon", "", "telepon di whatsapp")) assertNull(s, say(s)) }

    /** Transkrip asli dari model untuk suara tiruan Indonesia (perintah) serta penutur asli dan tiruan (bukan perintah). */
    @Test fun realTranscripts() {
        var ok = 0; var none = 0; val wrong = mutableListOf<String>(); val missed = mutableListOf<String>(); var total = 0; var chatter = 0; val acted = mutableListOf<String>()
        val same = mapOf("VOLUP" to "LOUDER", "VOLDOWN" to "QUIETER")
        for (l in javaClass.getResource("/ucapan.txt")!!.readText().lines().filter { '|' in it }) {
            val (want0, text) = l.split('|'); if (want0 == "CANCEL") continue
            val want = same[want0] ?: want0; val got = say(text)
            if (want == "-") { chatter++; if (got != null) acted += "$text -> $got" }
            else { total++; when (got) { want -> ok++; null -> { none++; missed += l }; else -> wrong += "$l -> $got" } }
        }
        println("EVAL perintah: benar=$ok/$total tidak dipahami=$none $missed salah=$wrong | obrolan: bertindak=${acted.size}/$chatter $acted")
        assertTrue("$wrong", wrong.size <= 1); assertTrue("$acted", acted.isEmpty()); assertTrue(ok >= total * 8 / 10)
    }
    @Test fun fastEnoughWithManyContacts() {
        val many = Interpreter(apps, List(1500) { Person("Orang${('a' + it % 26)}${('a' + it / 26 % 26)}${('a' + it / 676)} Belakang", it.toLong(), "1") })
        val t = System.nanoTime(); repeat(5) { many.understand("telepon munawir abdi di whatsapp") }
        val ms = (System.nanoTime() - t) / 5_000_000; println("EVAL 1500 kontak: $ms ms"); assertTrue("$ms", ms < 400)
    }
}
