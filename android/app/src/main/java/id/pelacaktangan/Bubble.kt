package id.pelacaktangan

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.sin

/** Keadaan asisten suara, dengan warna getarannya. */
enum class Mood(val color: Int, val title: String) {
    REST(0xFF6F8C98.toInt(), "Mikrofon istirahat"), IDLE(MUTED, ""), HEAR(CYAN, "Mendengar"), OPEN(CYAN, "Silakan bicara"),
    THINK(GOLD, "Mengerjakan"), SPEAK(0xFF8FF0B4.toInt(), "Insan"), DENY(0xFFFF8A7A.toInt(), "Bukan suaramu"), NOTE(MUTED, "Terdengar")
}

/** Gelembung kecil di atas semua aplikasi: getaran suara dan tulisan yang terdengar. Bisa digeser; ketuk = memanggil atau membatalkan. */
@SuppressLint("ViewConstructor")
class BubbleView(context: Context, private val onTap: () -> Unit, private val onDrop: () -> Unit, private val onDrag: (Float, Float) -> Unit) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val levels = FloatArray(BARS)
    private val box = RectF()
    private var mood = Mood.IDLE; private var text = ""
    private var wide = false

    fun show(m: Mood, t: String) {
        mood = m; text = t; contentDescription = "Asisten suara. ${m.title}. $t"
        val w = m.title.isNotEmpty() && m != Mood.REST
        if (w != wide) { wide = w; requestLayout(); post { onDrag(0f, 0f) } } // jangan sampai melebar keluar layar
        invalidate()
    }

    /** Kekerasan suara 0 sampai 1. */
    fun level(v: Float) { synchronized(levels) { System.arraycopy(levels, 1, levels, 0, BARS - 1); levels[BARS - 1] = v.coerceIn(0f, 1f) }; postInvalidate() }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(((if (wide) 264 else SIZE) * d).toInt(), (SIZE * d).toInt())

    override fun onDraw(c: Canvas) {
        val h = height.toFloat(); val r = h / 2
        box.set(d, d, width - d, h - d)
        paint.style = Paint.Style.FILL; paint.color = 0xF003101A.toInt(); c.drawRoundRect(box, r, r, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.6f * d; paint.color = mood.color; c.drawRoundRect(box, r, r, paint)
        // Mikrofon tidak dibaca saat asisten berpikir atau bicara, jadi gelombangnya digerakkan sendiri.
        val self = mood == Mood.THINK || mood == Mood.SPEAK; val t = System.nanoTime() / 1e9
        paint.strokeWidth = 3 * d; paint.strokeCap = Paint.Cap.ROUND
        val gap = 5.4f * d; val x0 = r - gap * (BARS - 1) / 2
        synchronized(levels) {
            for (i in 0 until BARS) {
                val v = if (self) .35f + .3f * sin(t * 7 + i * .9).toFloat() else levels[i]
                val half = (1.2f + v * 15) * d; c.drawLine(x0 + i * gap, r - half, x0 + i * gap, r + half, paint)
            }
        }
        if (self) postInvalidateOnAnimation()
        if (!wide) return
        val x = h + 4 * d; val room = width - x - 18 * d
        words.color = mood.color; words.textSize = 13 * d; c.drawText(mood.title, x, r - 5 * d, words)
        words.color = INK; words.textSize = 15 * d
        // Selagi bicara, kata terakhir yang penting; selain itu awal kalimatnya.
        val n = words.breakText(text, mood != Mood.HEAR, room - words.measureText("…"), null)
        c.drawText(if (words.measureText(text) <= room) text else if (mood == Mood.HEAR) "…" + text.takeLast(n) else text.take(n).trimEnd() + "…", x, r + 15 * d, words)
    }

    private var lx = 0f; private var ly = 0f; private var dragged = false
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lx = e.rawX; ly = e.rawY; dragged = false }
            MotionEvent.ACTION_MOVE -> { val dx = e.rawX - lx; val dy = e.rawY - ly; if (dragged || hypot(dx, dy) > 8 * d) { dragged = true; onDrag(dx, dy); lx = e.rawX; ly = e.rawY } }
            MotionEvent.ACTION_UP -> if (dragged) onDrop() else performClick()
        }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); onTap(); return true }

    private companion object { const val BARS = 7; const val SIZE = 60 }
}
