package id.pelacaktangan

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.min

const val CYAN = 0xFF5FE3FF.toInt()
const val GOLD = 0xFFFFC857.toInt()
const val INK = 0xFFE4F8FF.toInt()
const val MUTED = 0xFFA9D3E0.toInt()

/** Yang ditampilkan jendela kecil pada satu saat. */
class Snapshot(
    val frame: Bitmap?, val points: List<P>?, val active: Boolean, val mode: Mode,
    val gesture: String?, val hold: Float, val pinching: Boolean, val fps: Int, val message: String?
)

private val BONES = intArrayOf(0,1,1,2,2,3,3,4,0,5,5,6,6,7,7,8,5,9,9,10,10,11,11,12,9,13,13,14,14,15,15,16,13,17,17,18,18,19,19,20,0,17)

/** Jendela kecil: kamera, kerangka tangan, mode, dan gestur. Bisa digeser; ketuk = aktif/jeda. */
@SuppressLint("ViewConstructor")
class MiniView(context: Context, private val onTap: () -> Unit, private val onDrag: (Float, Float) -> Unit) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmp = Paint(Paint.FILTER_BITMAP_FLAG)
    private val bold = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val shape = Path()
    private val box = RectF()
    var state = Snapshot(null, null, false, Mode.CURSOR, null, 0f, false, 0, "Menyiapkan kamera")
        set(v) { field = v; contentDescription = "Asisten ${if (v.active) "aktif" else "dijeda"}, mode ${v.mode.label}"; invalidate() }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((WIDTH * d).toInt(), (HEIGHT * d).toInt())

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val s = state
        val accent = when { !s.active -> MUTED; s.pinching -> GOLD; else -> CYAN }
        val cut = 12 * d
        shape.reset()
        shape.moveTo(cut, 0f); shape.lineTo(w, 0f); shape.lineTo(w, h - cut); shape.lineTo(w - cut, h); shape.lineTo(0f, h); shape.lineTo(0f, cut); shape.close()
        c.save(); c.clipPath(shape)
        c.drawColor(0xFF03101A.toInt())
        val camH = h - INFO * d

        s.frame?.let { f ->
            val k = maxOf(w / f.width, camH / f.height)
            val ox = (w - f.width * k) / 2; val oy = (camH - f.height * k) / 2
            c.save(); c.clipRect(0f, 0f, w, camH)
            box.set(ox, oy, ox + f.width * k, oy + f.height * k)
            c.drawBitmap(f, null, box, bmp)
            c.drawColor(if (s.active) 0x55020E18 else 0x99020E18.toInt())
            s.points?.let { hand(c, it, box, accent) }
            c.restore()
        }

        if (s.hold > .05f) {
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 4 * d; paint.color = GOLD
            val r = 26 * d; box.set(w / 2 - r, camH / 2 - r, w / 2 + r, camH / 2 + r)
            c.drawArc(box, -90f, 360 * s.hold, false, paint)
        }
        paint.style = Paint.Style.FILL
        paint.color = 0xE603101A.toInt(); c.drawRect(0f, camH, w, h, paint)
        paint.color = if (s.active) CYAN else GOLD
        c.drawCircle(12 * d, camH + 13 * d, 3.5f * d, paint)
        text(c, if (s.active) s.mode.label else "Dijeda", 20 * d, camH + 17.5f * d, 13f, INK, w - 62 * d)
        if (s.fps > 0) { paint.textAlign = Paint.Align.RIGHT; text(c, "${s.fps} fps", w - 8 * d, camH + 17 * d, 11f, MUTED, 60 * d); paint.textAlign = Paint.Align.LEFT }
        val line = s.message ?: s.gesture ?: if (s.active) "Tunjukkan tangan" else "Tahan telapak"
        text(c, line, 8 * d, camH + 36 * d, 13f, if (s.pinching && s.active) GOLD else MUTED, w - 16 * d)
        c.restore()
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 2 * d; paint.color = accent
        c.drawPath(shape, paint)
    }

    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, max: Float) {
        paint.style = Paint.Style.FILL; paint.typeface = bold; paint.color = color; paint.textSize = size * d
        val w = paint.measureText(s)
        if (w > max) paint.textSize *= max / w
        c.drawText(s, x, y, paint)
    }

    private fun hand(c: Canvas, pts: List<P>, r: RectF, color: Int) {
        val lines = FloatArray(BONES.size * 2)
        BONES.forEachIndexed { i, b -> lines[i * 2] = r.left + pts[b].x * r.width(); lines[i * 2 + 1] = r.top + pts[b].y * r.height() }
        paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
        paint.color = color; paint.alpha = 70; paint.strokeWidth = 6 * d; c.drawLines(lines, paint)
        paint.alpha = 255; paint.strokeWidth = 1.8f * d; c.drawLines(lines, paint)
        paint.style = Paint.Style.FILL; paint.color = Color.WHITE
        for (p in pts) c.drawCircle(r.left + p.x * r.width(), r.top + p.y * r.height(), 1.9f * d, paint)
    }

    private var lx = 0f; private var ly = 0f; private var dragged = false
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lx = e.rawX; ly = e.rawY; dragged = false }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - lx; val dy = e.rawY - ly
                if (dragged || hypot(dx, dy) > 8 * d) { dragged = true; onDrag(dx, dy); lx = e.rawX; ly = e.rawY }
            }
            MotionEvent.ACTION_UP -> if (!dragged) performClick()
        }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); onTap(); return true }

    companion object { const val WIDTH = 120; const val HEIGHT = 196; const val INFO = 44 }
}

/** Kursor di atas semua aplikasi. Tidak menerima sentuhan. */
class CursorView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val loc = IntArray(2)
    private var x = -1f; private var y = -1f; private var from: PointF? = null; private var hold = 0f; private var grab = false

    /** Koordinat layar penuh, dalam piksel. */
    fun show(x: Float, y: Float, from: PointF?, grab: Boolean, hold: Float) {
        this.grab = grab; this.x = x; this.y = y; this.from = from; this.hold = hold
        visibility = VISIBLE; invalidate()
    }

    override fun onDraw(c: Canvas) {
        getLocationOnScreen(loc)
        c.translate(-loc[0].toFloat(), -loc[1].toFloat())
        val color = if (from != null || grab) GOLD else CYAN
        paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
        from?.let { paint.color = GOLD; paint.alpha = 150; paint.strokeWidth = 3 * d; c.drawLine(it.x, it.y, x, y, paint) }
        val r = (if (grab) 24 else if (from != null) 11 else 17) * d
        // Tepi gelap agar terlihat di latar terang maupun gelap.
        paint.color = 0x99000000.toInt(); paint.strokeWidth = 5 * d; c.drawCircle(x, y, r, paint)
        paint.color = color; paint.strokeWidth = 2.5f * d; c.drawCircle(x, y, r, paint)
        if (hold > .05f) { paint.color = GOLD; paint.strokeWidth = 3.5f * d; c.drawArc(x - r * 1.5f, y - r * 1.5f, x + r * 1.5f, y + r * 1.5f, -90f, 360 * min(1f, hold), false, paint) }
        paint.style = Paint.Style.FILL; paint.color = 0x99000000.toInt(); c.drawCircle(x, y, 4.5f * d, paint)
        paint.color = Color.WHITE; c.drawCircle(x, y, 3 * d, paint)
    }
}
