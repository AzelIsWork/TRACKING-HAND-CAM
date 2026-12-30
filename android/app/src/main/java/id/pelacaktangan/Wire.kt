package id.pelacaktangan

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

enum class Provider(val label: String, val price: String, val company: String, val slot: String, val site: String) {
    GEMINI("Gemini", "gratis, ada batas harian", "Google", "kunci_gemini", "https://aistudio.google.com/apikey"),
    CLAUDE("Claude", "berbayar", "Anthropic", "kunci_ai", "https://platform.claude.com/settings/keys");
    fun wire(key: () -> String?): Wire = if (this == GEMINI) GeminiWire(key) else ClaudeWire(key)
}

class Ask(val id: String, val name: String, val input: JSONObject)
/** Satu balasan AI. [message] disimpan apa adanya di riwayat; null kalau tidak layak disimpan. */
class Turn(val said: String, val asks: List<Ask>, val message: JSONObject?, val refused: Boolean = false)

/** Cara berbicara dengan satu penyedia AI. HTTP langsung, karena permintaannya sederhana dan APK sudah besar. */
abstract class Wire(private val key: () -> String?) {
    abstract fun text(s: String): JSONObject
    abstract fun result(a: Ask, o: Outcome): JSONObject
    abstract fun user(parts: JSONArray): JSONObject
    abstract fun send(system: String, tools: JSONArray, history: JSONArray): Turn
    /** Memastikan kunci bisa dipakai. */
    abstract fun check()
    /** Menutup giliran tanpa bertanya lagi ke AI. Null kalau hasil alatnya harus ikut di pesan berikutnya. */
    open fun close(results: JSONArray, said: String): List<JSONObject>? = null
    protected abstract fun explain(code: Int, body: String): String

    protected class Refused(val code: Int, val body: String) : Exception()

    protected abstract val base: String
    /** Membuka sambungan lebih awal, selagi perintahnya masih diucapkan. Tidak mengirim apa pun tentang pengguna. */
    fun warm() { runCatching { val c = URL(base).openConnection() as HttpURLConnection; c.requestMethod = "HEAD"; c.connectTimeout = 4000; c.readTimeout = 4000; c.responseCode; (c.errorStream ?: c.inputStream)?.close() } }

    protected fun post(url: String, header: String, body: JSONObject, extra: Map<String, String> = emptyMap()): JSONObject = try { raw(url, header, body, extra) } catch (e: Refused) { throw BrainError(explain(e.code, e.body)) }

    protected fun raw(url: String, header: String, body: JSONObject, extra: Map<String, String> = emptyMap()): JSONObject {
        val k = key() ?: throw BrainError("Kunci AI belum dipasang")
        val c = URL(url).openConnection() as HttpURLConnection
        val code: Int; val text: String
        try {
            c.requestMethod = "POST"; c.connectTimeout = 8000; c.readTimeout = 30000; c.doOutput = true
            c.setRequestProperty("content-type", "application/json"); c.setRequestProperty(header, k); extra.forEach(c::setRequestProperty)
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            code = c.responseCode
            text = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
        } catch (e: IOException) { c.disconnect(); throw BrainError("Internet tidak tersambung") }
        if (code == 200) return JSONObject(text)
        throw Refused(code, text)
    }
    protected fun JSONArray?.objects() = if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }
}

class ClaudeWire(key: () -> String?, override val base: String = "https://api.anthropic.com") : Wire(key) {
    override fun text(s: String): JSONObject = JSONObject().put("type", "text").put("text", s)
    override fun result(a: Ask, o: Outcome): JSONObject = JSONObject().put("type", "tool_result").put("tool_use_id", a.id).put("content", o.result).apply { if (o.failed) put("is_error", true) }
    override fun user(parts: JSONArray): JSONObject = JSONObject().put("role", "user").put("content", parts)

    private fun call(b: JSONObject) = post("$base/v1/messages", "x-api-key", b.put("model", MODEL).put("output_config", JSONObject().put("effort", "low")), mapOf("anthropic-version" to "2026-10-21"))
    override fun check() { call(JSONObject().put("max_tokens", 256).put("messages", JSONArray().put(user(JSONArray().put(text("Balas: siap")))))) }

    override fun send(system: String, tools: JSONArray, history: JSONArray): Turn {
        val r = call(JSONObject().put("max_tokens", 2048).put("cache_control", JSONObject().put("type", "ephemeral")).put("system", system).put("tools", tools).put("messages", history))
        val blocks = r.getJSONArray("content"); val all = blocks.objects()
        val said = all.filter { it.getString("type") == "text" }.joinToString(" ") { it.getString("text") }
        val uses = all.filter { it.getString("type") == "tool_use" }; val run = r.optString("stop_reason") == "tool_use"
        // Permintaan alat yang terpotong tidak boleh dijalankan maupun disimpan.
        return Turn(said, if (run) uses.map { Ask(it.getString("id"), it.getString("name"), it.optJSONObject("input") ?: JSONObject()) } else emptyList(),
            if (all.isEmpty() || uses.isNotEmpty() && !run) null else JSONObject().put("role", "assistant").put("content", blocks), r.optString("stop_reason") == "refusal")
    }

    override fun explain(code: Int, body: String): String {
        val why = runCatching { JSONObject(body).getJSONObject("error").getString("message") }.getOrDefault("")
        return when {
            code == 401 || code == 403 -> "Kunci AI salah atau tidak aktif"
            "credit" in why || "billing" in why || code == 402 -> "Saldo API Claude habis"
            code == 429 -> "Terlalu banyak permintaan, tunggu sebentar"
            code >= 500 -> "Layanan AI sedang sibuk, coba lagi"
            else -> "AI menolak permintaan ($code)"
        }
    }
    companion object { const val MODEL = "claude-haiku-5-5" }
}

class GeminiWire(key: () -> String?, override val base: String = "https://generativelanguage.googleapis.com") : Wire(key) {
    private var model = MODEL
    /** Berpikir sesedikit mungkin supaya cepat; dilepas kalau modelnya tidak mengenal pengaturan ini. */
    private var minimal = true

    override fun text(s: String): JSONObject = JSONObject().put("text", s)
    override fun result(a: Ask, o: Outcome): JSONObject = JSONObject().put("functionResponse", JSONObject().put("name", a.name).put("response", JSONObject().put(if (o.failed) "error" else "result", o.result)).apply { if (a.id.isNotEmpty()) put("id", a.id) })
    override fun user(parts: JSONArray): JSONObject = JSONObject().put("role", "user").put("parts", parts)
    /** Hasil alat harus tepat sesudah permintaannya dan tidak dicampur dengan ucapan berikutnya. */
    override fun close(results: JSONArray, said: String) = listOf(user(results), JSONObject().put("role", "model").put("parts", JSONArray().put(text(said.ifEmpty { "Selesai." }))))

    private fun call(body: JSONObject, max: Int): JSONObject {
        repeat(3) {
            body.put("generationConfig", JSONObject().put("maxOutputTokens", max).apply { if (minimal) put("thinkingConfig", JSONObject().put("thinkingLevel", "MINIMAL")) })
            try { return raw("$base/v1beta/models/$model:generateContent", "x-goog-api-key", body) }
            catch (e: Refused) {
                if (e.code == 400 && minimal && "thinking" in e.body.lowercase()) minimal = false
                else if (e.code == 404 && model == MODEL) model = LATEST
                else throw BrainError(explain(e.code, e.body))
            }
        }
        throw BrainError("AI menolak permintaan")
    }
    override fun check() { call(JSONObject().put("contents", JSONArray().put(user(JSONArray().put(text("Balas: siap"))))), 256) }

    override fun send(system: String, tools: JSONArray, history: JSONArray): Turn {
        val declared = JSONArray(tools.objects().map { JSONObject().put("name", it.getString("name")).put("description", it.getString("description")).put("parametersJsonSchema", it.getJSONObject("input_schema")) })
        val r = call(JSONObject().put("systemInstruction", JSONObject().put("parts", JSONArray().put(text(system)))).put("tools", JSONArray().put(JSONObject().put("functionDeclarations", declared))).put("contents", history), 2048)
        val c = r.optJSONArray("candidates").objects().firstOrNull() ?: return Turn("", emptyList(), null, refused = true)
        val end = c.optString("finishReason"); val content = c.optJSONObject("content"); val parts = content?.optJSONArray("parts").objects()
        if (end in BLOCKED) return Turn("", emptyList(), null, refused = true)
        if (end == "MALFORMED_FUNCTION_CALL" || end == "UNEXPECTED_TOOL_CALL") throw BrainError("Maaf, saya bingung. Coba ulangi")
        val said = parts.filter { !it.optBoolean("thought") }.joinToString("") { it.optString("text") }
        val calls = parts.mapNotNull { it.optJSONObject("functionCall") }; val whole = end == "STOP"
        // Disimpan utuh: "thoughtSignature" wajib kembali persis seperti diterima.
        return Turn(said, if (whole) calls.map { Ask(it.optString("id"), it.getString("name"), it.optJSONObject("args") ?: JSONObject()) } else emptyList(),
            if (parts.isEmpty() || calls.isNotEmpty() && !whole) null else content!!.put("role", "model"))
    }

    override fun explain(code: Int, body: String) = when {
        "API_KEY" in body || "API key" in body || code == 401 || code == 403 -> "Kunci AI salah atau tidak aktif"
        "location is not supported" in body -> "Gemini belum tersedia di wilayah ini"
        code == 429 && "PerDay" in body -> "Jatah gratis Gemini hari ini habis. Perintah dasar tetap bisa dipakai"
        code == 429 -> "Terlalu banyak permintaan, tunggu satu menit"
        code >= 500 -> "Layanan AI sedang sibuk, coba lagi"
        else -> "AI menolak permintaan ($code)"
    }
    companion object {
        const val MODEL = "gemini-3.5-flash-lite"
        /** Cadangan kalau model di atas sudah dipensiunkan. */
        const val LATEST = "gemini-flash-lite-latest"
        private val BLOCKED = setOf("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "RECITATION")
    }
}
