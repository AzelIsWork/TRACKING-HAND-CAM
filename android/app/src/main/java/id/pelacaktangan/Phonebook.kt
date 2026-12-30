package id.pelacaktangan

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Data

/** Aplikasi dan kontak yang ada di HP. Daftarnya hanya dibaca di sini, tidak dikirim ke mana pun. */
object Phonebook {
    private const val CALL = "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"
    private const val CALL_BUSINESS = "vnd.android.cursor.item/vnd.com.whatsapp.w4b.voip.call"

    fun allowed(c: Context, p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    fun apps(c: Context): List<App> = c.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { App(it.loadLabel(c.packageManager).toString(), it.activityInfo.packageName) }.filter { it.pkg != c.packageName }.distinctBy { it.pkg }

    fun people(c: Context): List<Person> {
        if (!allowed(c, Manifest.permission.READ_CONTACTS)) return emptyList()
        val found = LinkedHashMap<String, Person>()
        c.contentResolver.query(Data.CONTENT_URI, arrayOf(Data._ID, Data.DISPLAY_NAME, Data.MIMETYPE, Phone.NUMBER),
            "${Data.MIMETYPE} IN (?,?,?)", arrayOf(CALL, CALL_BUSINESS, Phone.CONTENT_ITEM_TYPE), "${Data.IS_SUPER_PRIMARY} DESC, ${Data._ID}")?.use { q ->
            while (q.moveToNext()) {
                val name = q.getString(1)?.trim().orEmpty(); if (name.isEmpty()) continue
                val old = found[name.lowercase()]; val type = q.getString(2)
                found[name.lowercase()] = when (type) {
                    Phone.CONTENT_ITEM_TYPE -> Person(old?.name ?: name, old?.whatsapp, old?.phone ?: q.getString(3), old?.whatsappPkg ?: "com.whatsapp", old?.jid)
                    else -> if (old?.whatsapp != null && (type != CALL || old.whatsappPkg == "com.whatsapp")) old
                        else Person(old?.name ?: name, q.getLong(0), old?.phone, if (type == CALL) "com.whatsapp" else "com.whatsapp.w4b", q.getString(3))
                }
            }
        }
        return found.values.toList()
    }

    /** Menelepon langsung, lewat baris kontak yang dibuat WhatsApp sendiri di buku telepon. */
    fun call(p: Person, whatsapp: Boolean): Intent? = when {
        whatsapp -> p.whatsapp?.let { Intent(Intent.ACTION_VIEW).setDataAndType(ContentUris.withAppendedId(Data.CONTENT_URI, it), if (p.whatsappPkg == "com.whatsapp") CALL else CALL_BUSINESS).setPackage(p.whatsappPkg) }
        else -> p.phone?.let { Intent(Intent.ACTION_CALL, Uri.fromParts("tel", it, null)) }
    }
}
