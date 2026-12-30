package id.pelacaktangan

import android.content.Context
import android.content.Intent
import android.provider.MediaStore

/** Pilihan aplikasi untuk tiap gestur. Kosong = bawaan. */
object Prefs {
    private fun p(c: Context) = c.getSharedPreferences("app", Context.MODE_PRIVATE)
    fun app(c: Context, slot: Int): String? = p(c).getString("app$slot", null)
    fun setApp(c: Context, slot: Int, pkg: String?) = p(c).edit().putString("app$slot", pkg).apply()

    fun bubble(c: Context) = p(c).run { if (contains("gx")) android.graphics.Point(getInt("gx", 0), getInt("gy", 0)) else null }
    fun setBubble(c: Context, x: Int, y: Int) = p(c).edit().putInt("gx", x).putInt("gy", y).apply()

    /** Yang gratis menjadi bawaan, kecuali kunci Claude sudah terpasang dari versi sebelumnya. */
    fun provider(c: Context): Provider = p(c).getString("ai", null)?.let { n -> Provider.entries.firstOrNull { it.name == n } } ?: if (Secret.has(c, Provider.CLAUDE)) Provider.CLAUDE else Provider.GEMINI
    fun setProvider(c: Context, v: Provider) = p(c).edit().putString("ai", v.name).apply()
    /** Boleh mengirim tulisan di layar ke AI. Untuk Gemini mati dari awal, karena data versi gratis bisa dipakai Google. */
    fun screen(c: Context, v: Provider) = p(c).getBoolean("layar_${v.name}", v == Provider.CLAUDE)
    fun setScreen(c: Context, v: Provider, on: Boolean) = p(c).edit().putBoolean("layar_${v.name}", on).apply()

    /** Batas volume: selisih desibel dari suara pemilik. */
    fun gap(c: Context) = p(c).getFloat("batas", VoiceEngine.GAP)
    fun setGap(c: Context, v: Float) = p(c).edit().putFloat("batas", v).apply()
    fun usual(c: Context) = p(c).run { if (contains("keras")) getFloat("keras", 0f) else null }
    fun setUsual(c: Context, v: Float?) = p(c).edit().apply { if (v == null) remove("keras") else putFloat("keras", v) }.apply()

    fun voiceLimit(c: Context) = p(c).getFloat("suara", VoiceBook.NORMAL)
    fun setVoiceLimit(c: Context, v: Float) = p(c).edit().putFloat("suara", v).apply()

    fun intent(c: Context, slot: Int): Intent? {
        val pm = c.packageManager
        app(c, slot)?.let { chosen -> pm.getLaunchIntentForPackage(chosen)?.let { return it } }
        return when (slot) {
            0 -> pm.getLaunchIntentForPackage("com.whatsapp") ?: pm.getLaunchIntentForPackage("com.whatsapp.w4b")
            1 -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            else -> Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com"))
        }
    }

    fun label(c: Context, slot: Int): String {
        val pm = c.packageManager
        app(c, slot)?.let { pkg -> runCatching { return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } }
        return listOf("WhatsApp", "Kamera", "Browser")[slot]
    }
}
