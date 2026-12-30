package id.pelacaktangan

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Memakai Android 10 dan ukuran layar Oppo A54. Gambar hasilnya disimpan di build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [29], qualifiers = "w360dp-h800dp-xhdpi")
class ScreenTest {
    private fun save(v: View, name: String) {
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        File("build/screens").mkdirs(); File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun layout(v: View, w: Int, h: Int) {
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, if (h == 0) View.MeasureSpec.UNSPECIFIED else View.MeasureSpec.EXACTLY))
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
    }

    @Test fun mainScreen() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val list = (a.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as android.view.ViewGroup).getChildAt(0)
        list.setBackgroundColor(0xFF03090F.toInt()); layout(list, 720, 0); save(list, "main")
        assertTrue(list.height > 1600)
    }

    @Test fun voiceScreenAndStore() {
        val c = RuntimeEnvironment.getApplication()
        val x = Sample("Kembali", FloatArray(192) { if (it == 1) .8f else 0f })
        VoiceStore.save(c, List(10) { x })
        VoiceStore::class.java.getDeclaredField("cache").apply { isAccessible = true }.set(null, null) // paksa baca dari berkas
        val r = VoiceStore.load(c).samples
        assertEquals(10, r.size); assertEquals("Kembali", r[2].phrase); VoiceStore.setLimit(c, VoiceBook.STRICT); assertEquals(VoiceBook.STRICT, VoiceStore.load(c).limit); assertEquals(10, VoiceStore.load(c).samples.size); VoiceStore.setLimit(c, VoiceBook.NORMAL); assertEquals(.8f, r[2].print[1])
        val a = Robolectric.buildActivity(VoiceActivity::class.java).setup().get()
        val list = (a.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as android.view.ViewGroup).getChildAt(0)
        list.setBackgroundColor(0xFF03090F.toInt()); layout(list, 720, 0); save(list, "suara")
        VoiceStore.save(c, emptyList())
    }

    @Test fun miniWindow() {
        val c = RuntimeEnvironment.getApplication(); var taps = 0
        val pts = javaClass.getResource("/hands.txt")!!.readText().lines().first { it.startsWith("pointing_up ") }.split(' ').drop(1).take(21)
            .map { it.split(',').let { p -> P(p[0].toFloat(), p[1].toFloat()) } }
        val frame = Bitmap.createBitmap(320, 427, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF6B7A80.toInt()) }
        val v = MiniView(c, { taps++ }) { _, _ -> }
        for ((n, s) in listOf(
            "mini_aktif" to Snapshot(frame, pts, true, Mode.CURSOR, "Menunjuk", 0f, false, 12, null),
            "mini_jeda" to Snapshot(frame, pts, false, Mode.CURSOR, "Telapak terbuka", .6f, false, 11, null),
            "mini_kamera" to Snapshot(null, null, true, Mode.SLIDES, null, 0f, false, 0, "Kamera dipakai"))) {
            v.state = s; layout(v, 0, 0); save(v, n)
        }
        v.performClick(); assertEquals(1, taps)
    }

    @Test fun bubble() {
        val c = RuntimeEnvironment.getApplication(); var taps = 0
        val v = BubbleView(c, { taps++ }, {}) { _, _ -> }
        for (x in listOf(.1f, .4f, .8f, 1f, .6f, .3f, .15f)) v.level(x)
        for ((n, m, t) in listOf(Triple("diam", Mood.IDLE, ""), Triple("dengar", Mood.HEAR, "insan telepon munawir abdi di whatsapp"), Triple("pikir", Mood.THINK, "ceritakan lelucon"), Triple("bicara", Mood.SPEAK, "Kirim ke Munawir Abdi: saya terlambat. Kirim?"), Triple("tolak", Mood.DENY, "Kecocokan 0.03, minimal 0.10"))) {
            v.show(m, t); layout(v, 0, 0); save(v, "gelembung_$n")
        }
        v.performClick(); assertEquals(1, taps); assertTrue(v.width > v.height * 3)
    }
}
