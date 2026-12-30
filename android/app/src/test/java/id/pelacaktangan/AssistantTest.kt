package id.pelacaktangan

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.ServerSocket
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class AssistantTest {
    // ---- Panggilan dan waktu ----

    /** Transkrip asli dari model untuk suara tiruan Indonesia. */
    @Test fun wakeWordOnRealTranscripts() {
        var hit = 0; var all = 0; val miss = mutableListOf<String>(); val wrong = mutableListOf<String>()
        for (l in javaClass.getResource("/insan.txt")!!.readText().lines().filter { '|' in it }) {
            val (want, text) = l.split('|'); val got = Wake.after(text)
            if (want.startsWith("+insan")) { all++; if (got != null) hit++ else miss += l } else if (got != null) wrong += l
        }
        println("EVAL panggilan: $hit/$all terlewat=$miss salah panggil=$wrong")
        assertTrue("$wrong", wrong.isEmpty()); assertTrue("$miss", hit >= all * 85 / 100)
        assertEquals("buka whatsapp", Wake.after("INSAN BUKA  WHATSAPP")); assertEquals("", Wake.after("insan")); assertNull(Wake.after("insya allah saya datang")); assertNull(Wake.after("ini punya siapa"))
        for (s in listOf("isinya apa", "ibu buka pintu", "ini buka saja", "itu telepon siapa", "besok saja", "santai saja", "pinjam dulu")) assertNull(s, Wake.after(s))
    }

    @Test fun answers() {
        for (s in listOf("ya", "IYA", "ya kirim", "oke lanjut")) assertEquals(s, true, Wake.answer(s))
        for (s in listOf("tidak", "batal", "jangan kirim", "ya nanti dulu", "ubah jadi besok", "bukan itu")) assertEquals(s, false, Wake.answer(s))
        assertNull(Wake.answer("hmm apa tadi")); assertNull(Wake.answer("ya tadi saya bilang ke dia kalau besok datang"))
    }

    @Test fun clock() {
        fun a(s: String, now: Int = 20) = (Clock.parse(s, now) as? Clock.Alarm)?.label
        assertEquals("05.00", a("pasang alarm jam lima pagi")); assertEquals("05.30", a("bangunkan saya jam setengah enam")); assertEquals("19.15", a("pasang alarm jam tujuh lewat lima belas malam"))
        assertEquals("19.15", a("pasang alarm jam tujuh lima belas malam")); assertEquals("06.45", a("pasang alarm jam tujuh kurang seperempat pagi")); assertEquals("00.00", a("pasang alarm jam dua belas malam")); assertEquals("13.00", a("alarm jam satu siang"))
        assertEquals("21.30", a("alarm jam 21.30")); assertEquals("17.00", a("alarm jam lima", 9)); assertEquals("05.00", a("alarm jam lima", 20)); assertEquals("16.20", a("alarm jam empat lewat dua puluh menit sore"))
        assertEquals("12.30", a("alarm jam setengah satu siang"))
        for (s in listOf("pasang alarm", "alarm jam lima setiap senin", "besok bangunkan saya jam lima", "matikan alarm jam lima", "alarm jam lima buat sahur", "rapat jam lima", "alarm jam dua puluh lima")) assertNull(s, a(s))
        assertEquals(Clock.Timer(600), Clock.parse("setel timer sepuluh menit", 1)); assertEquals(Clock.Timer(1500), Clock.parse("timer dua puluh lima menit", 1)); assertNull(Clock.parse("timer sebentar", 1))
    }

    @Test fun riskyButtonsAndPrivateApps() {
        for (s in listOf("Kirim", "Hapus untuk semua orang", "Bayar sekarang", "Posting", "Log out", "Send")) assertTrue(s, ScreenReader.risky(s, ""))
        assertTrue(ScreenReader.risky("", "btn_send")); assertTrue(ScreenReader.risky("", "")); for (s in listOf("Cari", "Beranda", "Munawir Abdi", "Pengaturan")) assertFalse(s, ScreenReader.risky(s, ""))
        for (p in listOf("com.bca", "id.dana", "id.bmri.livin", "ovo.id", "com.gojek.gopay", "id.co.bri.brimo", "src.com.bni", "com.jago.digitalBanking", "com.google.android.apps.authenticator2")) assertTrue(p, ScreenReader.private(p))
        for (p in listOf("com.whatsapp", "com.instagram.android", "com.google.android.youtube", "com.android.settings", "com.android.chrome")) assertFalse(p, ScreenReader.private(p))
    }

    @Test fun phoneNumbers() {
        assertEquals("628123456789", Person("A", null, "0812-3456-789").number); assertEquals("60123456789", Person("A", null, "+60 12 345 6789").number)
        assertEquals("628111", Person("A", 1, "0899999999", jid = "628111@s.whatsapp.net").number); assertEquals("62899999999", Person("A", 1, "0899999999", jid = "123@lid").number); assertNull(Person("A", null, "112").number)
    }

    // ---- AI dengan server tiruan ----

    private lateinit var server: ServerSocket
    private val asked = mutableListOf<JSONObject>(); private val replies = ArrayDeque<Pair<Int, String>>(); private val headers = mutableListOf<String?>()
    @Before fun start() {
        val srv = ServerSocket(0); server = srv
        thread(isDaemon = true) { while (!srv.isClosed) runCatching { srv.accept().use { k ->
            val i = k.getInputStream(); val head = StringBuilder(); while (!head.endsWith("\r\n\r\n")) head.append(i.read().also { check(it >= 0) }.toChar())
            fun h(n: String) = head.lines().firstOrNull { it.startsWith("$n:", true) }?.substringAfter(':')?.trim()
            asked += JSONObject(i.readNBytes(h("content-length")!!.toInt()).decodeToString()); headers += h("x-api-key")
            val (code, body) = replies.removeFirst(); val b = body.toByteArray()
            k.getOutputStream().apply { write("HTTP/1.1 $code X\r\ncontent-length: ${b.size}\r\nconnection: close\r\n\r\n".toByteArray()); write(b); flush() }
        } } }
    }
    @After fun stop() = server.close()
    private fun brain(hands: (String, JSONObject) -> Outcome = { _, _ -> Outcome("ok") }) = Brain({ "kunci" }, "http://127.0.0.1:${server.localPort}", hands)
    private val thought = JSONObject("""{"type":"thinking","thinking":"","signature":"abc"}""")
    private fun text(s: String) { replies += 200 to JSONObject().put("stop_reason", "end_turn").put("content", JSONArray().put(thought).put(JSONObject().put("type", "text").put("text", s))).toString() }
    private fun tool(name: String, input: String, id: String = "t1") { replies += 200 to JSONObject().put("stop_reason", "tool_use").put("content", JSONArray().put(thought).put(JSONObject().put("type", "tool_use").put("id", id).put("name", name).put("input", JSONObject(input)))).toString() }
    private fun msgs(i: Int) = asked[i].getJSONArray("messages")

    @Test fun chatRemembersAndCleansText() {
        val b = brain(); text("**Halo** juga!"); text("Namamu Abi.")
        assertEquals("Halo juga!", b.ask("halo", "Waktu: x")); assertTrue(b.talking); assertEquals("Namamu Abi.", b.ask("siapa namaku", "Waktu: y"))
        assertEquals("claude-haiku-5-5", asked[0].getString("model")); assertEquals("kunci", headers[0]); assertFalse(asked[0].has("temperature"))
        assertEquals(3, msgs(1).length()); assertEquals("abc", msgs(1).getJSONObject(1).getJSONArray("content").getJSONObject(0).getString("signature")) // pikiran dikembalikan utuh
        assertEquals(msgs(0).getJSONObject(0).toString(), msgs(1).getJSONObject(0).toString())
    }
    @Test fun lastToolAnswersWithoutSecondRequest() {
        val used = mutableListOf<String>(); val b = brain { n, a -> used += n + a.getInt("jam"); Outcome("terpasang", "Alarm jam 05.00 sudah dipasang") }
        tool("alarm", """{"jam":5,"menit":0,"label":"","hari":[],"selesai":true}"""); assertEquals("Alarm jam 05.00 sudah dipasang", b.ask("bangunkan aku subuh", "x")); assertEquals(1, asked.size); assertEquals(listOf("alarm5"), used); assertFalse(b.talking)
        text("Sama-sama"); b.ask("makasih", "x") // hasil alat yang tertunda ikut di awal pesan berikutnya
        val c = msgs(1).getJSONObject(2).getJSONArray("content"); assertEquals("tool_result", c.getJSONObject(0).getString("type")); assertEquals("t1", c.getJSONObject(0).getString("tool_use_id")); assertEquals("text", c.getJSONObject(1).getString("type"))
    }
    @Test fun failedToolGoesBackToAi() {
        val b = brain { _, _ -> Outcome("Kontak itu tidak ditemukan", failed = true) }
        tool("telepon", """{"nama":"Joko","lewat":"biasa","selesai":true}"""); text("Joko tidak ada di kontak."); assertEquals("Joko tidak ada di kontak.", b.ask("telepon joko", "x"))
        assertTrue(msgs(1).getJSONObject(2).getJSONArray("content").getJSONObject(0).getBoolean("is_error"))
    }
    @Test fun cancelStopsBeforeNextStep() {
        lateinit var b: Brain; var n = 0; b = brain { _, _ -> n++; b.cancel(); Outcome("ok") }
        tool("lihat_layar", "{}"); text("tidak boleh terdengar"); assertNull(b.ask("x", "x")); assertEquals(1, n)
        asked.clear(); replies.clear(); text("baru"); assertEquals("baru", b.ask("y", "x")); assertEquals(1, msgs(0).length())
    }
    @Test fun clearErrors() {
        fun fail(code: Int, why: String): String { replies += code to """{"type":"error","error":{"type":"x","message":"$why"}}"""; return try { brain().ask("x", "x"); "" } catch (e: BrainError) { e.message!! } }
        assertEquals("Kunci AI salah atau tidak aktif", fail(401, "invalid x-api-key")); assertEquals("Saldo API Claude habis", fail(400, "Your credit balance is too low")); assertEquals("Layanan AI sedang sibuk, coba lagi", fail(529, "Overloaded"))
        server.close(); assertEquals("Internet tidak tersambung", try { brain().ask("x", "x") } catch (e: BrainError) { e.message })
    }

    // ---- Pesan tidak boleh terkirim tanpa persetujuan ----

    @Test fun messageNeedsApproval() {
        var question = ""; val c = RuntimeEnvironment.getApplication()
        val host = object : Host {
            override val interpreter = Interpreter(emptyList(), listOf(Person("Munawir Abdi", 1, "0812345678")))
            override fun check() = Unit
            override fun <T> onMain(f: () -> T) = f()
            override fun sayAndWait(s: String) = Unit
            override fun confirm(question1: String): String? { question = question1; return "batal" }
            override fun grace(ms: Long) = Unit
        }
        val o = Hands(c, host).use("kirim_whatsapp", JSONObject("""{"nama":"munawir","pesan":"Saya terlambat","selesai":true}"""))
        assertEquals("Kirim ke Munawir Abdi: Saya terlambat. Kirim?", question); assertTrue(o.result, o.result.startsWith("Tidak dikirim")); assertNull(o.say)
        assertNull(org.robolectric.Shadows.shadowOf(c).nextStartedActivity)
        assertTrue(Hands(c, host).use("telepon", JSONObject("""{"nama":"joko","lewat":"whatsapp"}""")).failed)
    }
}
