package id.pelacaktangan

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log

/** Menyalakan layar, meminta kunci layar dibuka, lalu menjalankan tujuannya. PIN atau pola tetap harus diisi pemilik. */
class WakeActivity : Activity() {
    private var done = false
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true); setTurnScreenOn(true)
        begin()
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); done = false; begin() }

    private fun begin() {
        val km = getSystemService(KeyguardManager::class.java)
        // Telepon biasa boleh tampil di atas kunci layar, jadi tidak perlu membukanya.
        if (!km.isKeyguardLocked || target()?.action == Intent.ACTION_CALL) return go()
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = go()
            override fun onDismissCancelled() = finish()
            override fun onDismissError() { Handler(Looper.getMainLooper()).postDelayed({ if (!km.isKeyguardLocked) go() else finish() }, 700) }
        })
    }

    @Suppress("DEPRECATION") private fun target(): Intent? = intent.getParcelableExtra(TARGET)

    private fun go() {
        if (done) return
        done = true
        try { target()?.let { startActivity(it) } } catch (e: Exception) { Log.w("Asisten", "Tujuan gagal dibuka", e) }
        finish()
    }

    companion object {
        private const val TARGET = "target"
        fun intent(c: Context, target: Intent): Intent = Intent(c, WakeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION).putExtra(TARGET, target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
