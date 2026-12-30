package id.pelacaktangan

import android.app.KeyguardManager
import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class WakeTest {
    private val c get() = RuntimeEnvironment.getApplication()
    private val target get() = Intent("tujuan")
    private fun lock(on: Boolean) = shadowOf(c.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(on)
    private fun open(t: Intent) = Robolectric.buildActivity(WakeActivity::class.java, WakeActivity.intent(c, t)).setup().get()

    @Test fun opensTargetWhenNotLocked() { lock(false); val a = open(target); assertEquals("tujuan", shadowOf(a).nextStartedActivity?.action); assertTrue(a.isFinishing) }
    @Test fun waitsForUnlock() {
        lock(true); val a = open(target); assertNull(shadowOf(a).nextStartedActivity)
        lock(false); assertEquals("tujuan", shadowOf(a).nextStartedActivity?.action)
    }
    @Test fun ordinaryCallDoesNotNeedUnlock() { lock(true); assertEquals(Intent.ACTION_CALL, shadowOf(open(Intent(Intent.ACTION_CALL))).nextStartedActivity?.action) }
    @Test fun whatsappCallPointsAtContactRow() {
        val p = Person("Munawir Abdi", 77, "0812")
        val i = Phonebook.call(p, true)!!
        assertEquals("content://com.android.contacts/data/77", i.data.toString()); assertEquals("vnd.android.cursor.item/vnd.com.whatsapp.voip.call", i.type); assertEquals("com.whatsapp", i.`package`)
        assertEquals("tel:0812", Phonebook.call(p, false)!!.data.toString()); assertNull(Phonebook.call(Person("X", null, null), true))
    }
    @Test fun serviceRefusesWithoutPermission() {
        val s = Robolectric.buildService(ListenService::class.java).create().get()
        assertTrue(shadowOf(s).isStoppedBySelf)
    }
}
