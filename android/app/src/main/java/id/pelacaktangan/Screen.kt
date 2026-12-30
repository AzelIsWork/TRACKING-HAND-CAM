package id.pelacaktangan

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Dasar semua layar: satu daftar yang bisa digulir, dibangun ulang setiap kali tampil. */
abstract class Screen : Activity() {
    protected lateinit var list: LinearLayout
    protected fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    protected abstract fun build()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(24), dp(20), dp(32)) }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(list) })
    }
    override fun onResume() { super.onResume(); build() }

    protected fun button(label: String, primary: Boolean = false, onClick: () -> Unit) {
        list.addView(Button(this).apply {
            text = label; isAllCaps = false; textSize = 16f; typeface = MEDIUM; stateListAnimator = null
            setTextColor(if (primary) 0xFF03202B.toInt() else INK); background = box(if (primary) CYAN else 0xFF12303F.toInt())
            setOnClickListener { onClick() }
        }, LinearLayout.LayoutParams(MATCH_PARENT, dp(50)).apply { topMargin = dp(12) })
    }

    protected fun box(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(8).toFloat() }

    protected fun label(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); if (bold) typeface = MEDIUM; setLineSpacing(0f, 1.15f)
    }

    protected fun text(s: String, size: Float, color: Int, bold: Boolean = false, top: Int = 0) {
        list.addView(label(s, size, color, bold), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) })
    }

    protected fun row(left: String, right: String, color: Int = INK, onClick: (() -> Unit)? = null) {
        val r = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(if (onClick != null) 52 else 42)
            addView(label(left, 16f, MUTED), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(label(right, 16f, color, true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(0, WRAP_CONTENT, .8f))
            if (onClick != null) setOnClickListener { onClick() }
        }
        list.addView(r, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        list.addView(android.view.View(this).apply { setBackgroundColor(0xFF12303F.toInt()) }, LinearLayout.LayoutParams(MATCH_PARENT, 1))
    }

    protected fun step(title: String, info: String, done: Boolean, action: String, onClick: () -> Unit) {
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(label(title, 17f, INK, true)); addView(label(info, 14f, MUTED)) }
        val r = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; background = box(0xFF081A26.toInt()); setPadding(dp(14), dp(12), dp(12), dp(12))
            addView(texts, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(10) })
            if (done) addView(label("✓", 22f, CYAN, true), LinearLayout.LayoutParams(dp(32), WRAP_CONTENT))
            else addView(Button(context).apply {
                text = action; isAllCaps = false; textSize = 16f; setTextColor(0xFF03202B.toInt()); background = box(CYAN); stateListAnimator = null; setOnClickListener { onClick() }
            }, LinearLayout.LayoutParams(dp(96), dp(48)))
        }
        list.addView(r, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
    }

    companion object { val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
}
