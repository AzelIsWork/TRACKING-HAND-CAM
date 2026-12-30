package id.pelacaktangan

import android.Manifest
import android.app.NotificationManager
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.CompletableFuture
import kotlin.concurrent.thread

/** Alur percakapan layanan suara, tanpa mikrofon dan model. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ConversationTest {
    private val c get() = RuntimeEnvironment.getApplication()
    private val looper get() = shadowOf(android.os.Looper.getMainLooper())
    private lateinit var s: ListenService
    private val people = listOf(Person("Siti Aminah", 1, "08123456789"), Person("Siti Nurhaliza", null, null), Person("Munawir Abdi", 2, null))

    @Before fun start() {
        s = Robolectric.buildService(ListenService::class.java).create().get()
        ListenService::class.java.getDeclaredField("interpreter").apply { isAccessible = true }.set(s, Interpreter(listOf(App("WhatsApp", "com.whatsapp")), people))
    }
    private fun hear(t: String?, owner: Boolean = true) { s.heard(Heard(FloatArray(0), if (owner) .5f else 0f, owner, t, 1)); looper.idle() }
    private fun shown() = shadowOf(c.getSystemService(NotificationManager::class.java)).getNotification(2)?.extras?.getString("android.text").orEmpty()
    private fun settle(ok: () -> Boolean): Boolean { repeat(60) { looper.idle(); if (ok()) return true; Thread.sleep(50) }; return false }
    private fun ask(): CompletableFuture<String> { val f = CompletableFuture<String>(); thread(isDaemon = true) { f.complete(s.confirm("Kirim ke Ibu: halo. Kirim?") ?: "SETUJU") }; assertTrue(settle { ListenService::class.java.getDeclaredField("asking").apply { isAccessible = true }.get(s) != null && "Bilang" in shown() }); return f }

    @Test fun ignoresSpeechWithoutWakeWord() { hear("BUKA WHATSAPP"); assertEquals("Terdengar: buka whatsapp", shown()) }
    @Test fun wakeWordAloneOpensWindow() {
        hear("INSAN"); assertEquals("Ada yang bisa dibantu?", shown()); hear("BUKA WHATSAPP"); assertTrue(shown(), settle { shown().contains("WhatsApp tidak bisa dibuka") })
    }
    @Test fun windowClosesByItself() { hear("INSAN"); looper.idleFor(Duration.ofSeconds(10)); hear("BUKA WHATSAPP"); assertEquals("Terdengar: buka whatsapp", shown()) }
    @Test fun othersTalkingIsInvisible() { hear(null, owner = false); assertFalse(shown(), "Kecocokan" in shown()); assertTrue(shown(), "Insan, buka" in shown()) }
    @Test fun wakeHeardAmidChatter() {
        s.heard(Heard(FloatArray(0), .5f, true, "YANG PULANG INSAN BUKA WHATSAPP", 1, woken = true)); assertTrue(shown(), settle { "WhatsApp tidak bisa dibuka" in shown() })
        assertNull(Wake.inside("dia insinyur di pabrik")); assertEquals("buka whatsapp", Wake.inside("even buka whatsapp"))
    }
    @Test fun asksBeforeCallingASimilarName() {
        shadowOf(c).grantPermissions(Manifest.permission.READ_CONTACTS)
        val w = Interpreter(emptyList(), people).find("munafir hadi", true); assertTrue("$w", w is Wish.Guess || w is Wish.Call)
        hear("INSAN TELEPON ZULKARNAEN"); assertTrue(shown(), settle { "nama zulkarnaen" in shown() })
    }
    @Test fun neverSilentWithoutAi() { hear("INSAN CERITAKAN LELUCON"); assertTrue(shown(), settle { "kunci AI" in shown() }) }
    @Test fun asksWhichPersonThenContinues() {
        hear("INSAN TELEPON SITI DI WHATSAPP"); assertTrue(shown(), settle { "tanpa “Insan”" in shown() })
        hear("SITI NURHALIZA"); assertTrue(shown(), settle { "Siti Nurhaliza tidak ada di WhatsApp" in shown() })
    }
    @Test fun callWithoutPermissionIsExplained() { hear("INSAN TELEPON MUNAWIR DI WHATSAPP"); assertTrue(shown(), settle { "Izin menelepon belum diberikan" in shown() }) }
    @Test fun callCanBeCancelledByVoice() {
        shadowOf(c).grantPermissions(Manifest.permission.CALL_PHONE)
        hear("INSAN TELEPON MUNAWIR DI WHATSAPP"); assertTrue(settle { "Menelepon Munawir Abdi" in shown() }); Thread.sleep(300); looper.idle()
        hear("EH SALAH"); assertTrue(shown(), settle { "Dibatalkan" in shown() }); Thread.sleep(2200); looper.idle(); assertNull(shadowOf(c).nextStartedActivity)
    }
    @Test fun confirmation() {
        var f = ask(); hear("YA KIRIM"); assertTrue(settle { f.isDone }); assertEquals("SETUJU", f.get())
        f = ask(); hear("JANGAN"); assertTrue(settle { f.isDone }); assertEquals("jangan", f.get())
        f = ask(); hear("YA", owner = false); assertFalse(f.isDone); looper.idleFor(Duration.ofSeconds(11)); assertTrue(settle { f.isDone }); assertEquals("", f.get()) // orang lain tidak bisa menyetujui; diam = tidak
        f = ask(); hear("HMM APA"); assertFalse(f.isDone); hear("OKE"); assertTrue(settle { f.isDone }); assertEquals("SETUJU", f.get())
    }
}
