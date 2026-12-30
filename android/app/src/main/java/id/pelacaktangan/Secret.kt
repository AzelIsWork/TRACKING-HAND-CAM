package id.pelacaktangan

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Kunci API disimpan terenkripsi; kunci pembukanya dipegang sistem Android dan tidak bisa disalin keluar HP. */
object Secret {
    private const val NAME = "kunci_ai"
    private fun prefs(c: Context) = c.getSharedPreferences("rahasia", Context.MODE_PRIVATE)
    private fun vault(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(NAME, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    fun has(c: Context) = prefs(c).contains(NAME)
    fun get(c: Context): String? = runCatching {
        val (iv, data) = (prefs(c).getString(NAME, null) ?: return null).split('.').map { Base64.decode(it, Base64.NO_WRAP) }
        Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, vault(), GCMParameterSpec(128, iv)); doFinal(data).decodeToString() }
    }.getOrNull()
    fun set(c: Context, key: String?) {
        if (key == null) return prefs(c).edit().remove(NAME).apply()
        val x = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, vault()) }
        prefs(c).edit().putString(NAME, listOf(x.iv, x.doFinal(key.toByteArray())).joinToString(".") { Base64.encodeToString(it, Base64.NO_WRAP) }).apply()
    }
}
