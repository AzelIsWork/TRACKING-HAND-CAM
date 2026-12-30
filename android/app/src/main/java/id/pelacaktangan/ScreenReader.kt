package id.pelacaktangan

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo

/** Membaca dan menekan isi layar, hanya saat ada perintah yang membutuhkannya. Dipakai di thread utama. */
class ScreenReader(private val service: AccessibilityService, private val tap: (Float, Float) -> Unit) {
    private var nodes = listOf<AccessibilityNodeInfo>()

    class Refused(message: String) : Exception(message)

    fun current(): String? = service.rootInActiveWindow?.packageName?.toString()

    fun read(): String {
        val root = service.rootInActiveWindow ?: throw Refused("Layar tidak bisa dibaca saat ini")
        val pkg = root.packageName?.toString().orEmpty()
        if (private(pkg)) throw Refused("Aplikasi ini berisi data keuangan atau sandi, jadi layarnya tidak dibaca")
        val found = mutableListOf<AccessibilityNodeInfo>(); val lines = StringBuilder("Aplikasi: $pkg\n")
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (!n.isVisibleToUser || found.size >= 90 || depth > 40) return
            val own = label(n); val useful = n.isEditable || own.isNotEmpty() || (n.isClickable && inner(n).isEmpty())
            if (useful) {
                val kind = when { n.isEditable -> "kolom"; n.isCheckable -> if (n.isChecked) "nyala" else "mati"; n.isClickable -> "tombol"; else -> "teks" }
                lines.append(found.size + 1).append(" [").append(kind).append("] ").append(own.ifEmpty { n.viewIdResourceName?.substringAfterLast('/') ?: "tanpa nama" }).append('\n'); found += n
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, depth + 1) }
        }
        walk(root, 0); nodes = found
        return if (found.isEmpty()) "$lines(tidak ada teks yang bisa dibaca)" else lines.toString()
    }

    private fun label(n: AccessibilityNodeInfo): String =
        if (n.isPassword) "(kata sandi)" else (n.text?.takeIf { it.isNotBlank() } ?: n.contentDescription ?: "").toString().replace(Regex("\\s+"), " ").trim().take(90)
    private fun inner(n: AccessibilityNodeInfo): String { for (i in 0 until n.childCount) { val c = n.getChild(i) ?: continue; label(c).ifEmpty { inner(c) }.let { if (it.isNotEmpty()) return it } }; return "" }

    private fun node(number: Int): AccessibilityNodeInfo = nodes.getOrNull(number - 1)?.takeIf { it.refresh() } ?: throw Refused("Nomor $number sudah tidak ada, baca layar lagi")

    /** Nama tombol yang akan ditekan, termasuk nama teknisnya, untuk memutuskan perlu bertanya atau tidak. */
    fun name(number: Int): Pair<String, String> { val n = node(number); return label(n).ifEmpty { inner(n) } to n.viewIdResourceName.orEmpty().substringAfterLast('/') }

    fun touch(number: Int) { val n = node(number); if (private(n.packageName?.toString().orEmpty())) throw Refused("Aplikasi ini tidak boleh disentuh asisten"); press(n) }

    private fun press(n: AccessibilityNodeInfo) {
        var t: AccessibilityNodeInfo? = n
        while (t != null && !t.isClickable) t = t.parent
        if (t?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
        val r = Rect().also(n::getBoundsInScreen); tap(r.exactCenterX(), r.exactCenterY())
    }

    fun type(number: Int, text: String) {
        val n = node(number)
        if (n.isPassword || private(n.packageName?.toString().orEmpty())) throw Refused("Kolom ini harus diisi sendiri oleh pengguna")
        if (!n.isEditable) throw Refused("Nomor $number bukan kolom teks")
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) })) throw Refused("Kolomnya menolak diisi")
    }

    /** Menekan tombol pertama yang cocok di aplikasi [pkg]. */
    fun press(pkg: String, match: (label: String, id: String) -> Boolean): Boolean { press(search(pkg, match) ?: return false); return true }
    fun has(pkg: String, match: (label: String, id: String) -> Boolean) = search(pkg, match) != null

    /** Mengisi kolom teks pertama, misalnya kolom pencarian. */
    fun fill(pkg: String, text: String): Boolean {
        fun find(n: AccessibilityNodeInfo): AccessibilityNodeInfo? { if (n.isEditable && !n.isPassword && n.isVisibleToUser) return n; for (i in 0 until n.childCount) n.getChild(i)?.let(::find)?.let { return it }; return null }
        val root = service.rootInActiveWindow?.takeIf { it.packageName?.toString() == pkg } ?: return false
        return find(root)?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }) == true
    }

    /** Tulisan yang tampil di [pkg] dan nama teknisnya. Hanya dipakai di HP. */
    fun texts(pkg: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        search(pkg) { l, id -> if (l.isNotEmpty()) out += l to id; false }
        return out
    }

    /** Tombol di panggilan masuk, yang bisa berupa layar penuh atau pemberitahuan di atas aplikasi lain. */
    fun ringing(match: (String) -> Boolean): Boolean {
        fun find(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (n.isVisibleToUser && match(label(n).lowercase())) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let(::find)?.let { return it }
            return null
        }
        val roots = (service.windows.mapNotNull { it.root } + listOfNotNull(service.rootInActiveWindow)).filter { CALLERS.containsMatchIn(it.packageName?.toString().orEmpty()) }
        press(roots.firstNotNullOfOrNull(::find) ?: return false); return true
    }

    private fun search(pkg: String, match: (String, String) -> Boolean): AccessibilityNodeInfo? {
        val root = service.rootInActiveWindow ?: return null
        if (root.packageName?.toString() != pkg) return null
        fun find(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (n.isVisibleToUser && match(label(n).lowercase(), n.viewIdResourceName.orEmpty().substringAfterLast('/'))) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let(::find)?.let { return it }
            return null
        }
        return find(root)
    }

    companion object {
        private val CALLERS = Regex("whatsapp|dialer|incallui|telecom|contacts|systemui|\\.phone")
        private val PRIVATE = Regex("bank|bca|brimo|\\.bri\\.|\\.bni|mandiri|livin|jenius|jago|btpn|permata|cimb|danamon|\\.dana|ovo\\.|gopay|linkaja|flip|pajak|wallet|crypto|indodax|bibit|ajaib|password|authenticator|keepass|lastpass", RegexOption.IGNORE_CASE)
        fun private(pkg: String) = PRIVATE.containsMatchIn(pkg)

        private val RISKY = Regex("\\b(kirim|kirimkan|send|bagikan|share|post|posting|publish|unggah|upload|tweet|hapus|delete|remove|buang|bayar|pay|beli|buy|checkout|pesan sekarang|order|transfer|konfirmasi|confirm|setuju|agree|uninstall|copot|install|pasang|keluar|log ?out|sign ?out|blokir|block|laporkan|report|reset|panggil|call|telepon|panggilan|berhenti mengikuti|unfollow|izinkan|allow)\\b", RegexOption.IGNORE_CASE)
        private val RISKY_ID = Regex("(^|_)(send|delete|remove|pay|buy|order|submit|call|post|share|publish|confirm)(_|$)", RegexOption.IGNORE_CASE)
        /** Tombol yang akibatnya sulit dibatalkan. Diputuskan di sini, bukan oleh AI. */
        fun risky(label: String, id: String) = RISKY.containsMatchIn(label.take(40)) || RISKY_ID.containsMatchIn(id) || (label.isEmpty() && id.isEmpty())
    }
}
