package com.urujlabs.linkwand.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*

val Context.dp
    get() = resources.displayMetrics.density

fun Context.dp(n: Number) = (n.toFloat() * resources.displayMetrics.density + .5f).toInt()

fun View.dp(n: Number) = context.dp(n)

fun shape(fill: Int, r: Float, line: Int = 0, w: Int = 0) =
    GradientDrawable().apply {
        setColor(fill)
        cornerRadius = r
        if (w > 0) setStroke(w, line)
    }

/** A surface that answers to touch with a wash of light. */
fun Context.touch(fill: Int, r: Float, line: Int = 0, glow: Int = look.a): RippleDrawable =
    RippleDrawable(
        ColorStateList.valueOf(Look.fade(glow, .28f)),
        shape(fill, r, line, if (line != 0) dp(1) else 0),
        shape(Color.WHITE, r),
    )

@SuppressLint("ViewConstructor")
class IconView(
    c: Context,
    var icon: String,
    val size: Float,
    color: Int = look.text,
    private val stroke: Float = 1.9f,
) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    var color: Int
        get() = p.color
        set(v) {
            p.color = v
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun set(i: String) {
        if (i != icon) {
            icon = i
            invalidate()
        }
    }

    override fun onMeasure(w: Int, h: Int) {
        val s = dp(size)
        setMeasuredDimension(resolveSize(s, w), resolveSize(s, h))
    }

    override fun onDraw(c: Canvas) {
        if (icon.isNotEmpty()) Icons.draw(c, icon, width / 2f, height / 2f, dp(size).toFloat(), p, stroke)
    }
}

fun Context.label(t: CharSequence, size: Float = 15f, color: Int = look.text, bold: Boolean = false, lines: Int = 0) =
    TextView(this).apply {
        text = t
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        typeface =
            if (bold) Typeface.create("sans-serif-medium", Typeface.NORMAL)
            else Typeface.create("sans-serif", Typeface.NORMAL)
        if (lines > 0) {
            maxLines = lines
            ellipsize = TextUtils.TruncateAt.END
        }
        includeFontPadding = false
        setLineSpacing(0f, 1.15f)
    }

fun col(c: Context, f: LinearLayout.() -> Unit = {}) =
    LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        f()
    }

fun row(c: Context, f: LinearLayout.() -> Unit = {}) =
    LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL
        f()
    }

fun lp(w: Int, h: Int = WRAP_CONTENT, weight: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
    LinearLayout.LayoutParams(w, h, weight).apply { setMargins(l, t, r, b) }

fun TextView.whole() = apply { hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE }

/** A box that may look at its room before it lays itself out. */
@SuppressLint("ViewConstructor")
class Room(c: Context, private val look: Room.(Int, Int) -> Unit) : LinearLayout(c) {
    override fun onMeasure(ws: Int, hs: Int) {
        look(MeasureSpec.getSize(ws), MeasureSpec.getSize(hs))
        super.onMeasure(ws, hs)
    }
}

fun View.see(on: Boolean) {
    val v = if (on) View.VISIBLE else View.GONE
    if (visibility != v) visibility = v
}

/** Wide enough to put things side by side. A phone on its side is, half of it in split screen isn't. */
val Context.wide
    get() = resources.configuration.let { it.screenWidthDp >= 560 && it.screenWidthDp > it.screenHeightDp }

fun View.pad(h: Int, v: Int) = apply { setPadding(dp(h), dp(v), dp(h), dp(v)) }

/**
 * For words that come from outside, like file names and titles: only those may end in three dots. Everything the app
 * says itself has to fit.
 */
fun <T : View> T.foreign() = apply { setTag(FOREIGN, true) }

const val FOREIGN = 0x7f0f0001

/** A few choices side by side. */
/** A narrow screen or large letters: names matter more than pictures. */
val Context.tight
    get() = resources.configuration.let { it.screenWidthDp / it.fontScale < 370 }

/** Buttons that wrap to the next line. */
class Flow(c: Context, private val gap: Int = 8, private val middle: Boolean = false) : ViewGroup(c) {
    private fun rows(w: Int): List<List<View>> {
        val g = dp(gap)
        val out = ArrayList<ArrayList<View>>()
        var x = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == GONE) continue
            if (out.isEmpty() || x + v.measuredWidth > w) {
                out.add(ArrayList())
                x = 0
            }
            out.last().add(v)
            x += v.measuredWidth + g
        }
        return out
    }

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        for (i in 0 until childCount) getChildAt(i)
            .measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
        val r = rows(w)
        setMeasuredDimension(
            w,
            resolveSize(r.sumOf { it.maxOf { v -> v.measuredHeight } } + dp(gap) * (r.size - 1).coerceAtLeast(0), hs),
        )
    }

    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) {
        var y = 0
        for (line in rows(r - l)) {
            var x = if (middle) (r - l - line.sumOf { it.measuredWidth } - dp(gap) * (line.size - 1)) / 2 else 0
            for (v in line) {
                v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
                x += v.measuredWidth + dp(gap)
            }
            y += line.maxOf { it.measuredHeight } + dp(gap)
        }
    }
}
