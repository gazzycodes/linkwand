package com.urujlabs.linkwand.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import kotlin.math.max

/** One line in a list. */
@SuppressLint("ViewConstructor")
class Line(
    c: Context,
    icon: String,
    title: String,
    sub: String = "",
    tint: Int = look.a,
    private val tail: View? = null,
    click: (() -> Unit)? = null,
) : LinearLayout(c) {
    val name = c.label(title, 16f, look.text, false, 4).whole()
    val more = c.label(sub, 13f, look.dim, false, 12).whole()
    private val words: LinearLayout
    val pic = ImageView(c)
    val badge = IconView(c, icon, 20f, tint)
    val bar = Bar(c)

    init {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(62)
        pad(12, 9)
        if (icon.isNotEmpty())
            addView(
                FrameLayout(c).apply {
                    background = shape(look.high, dp(11).toFloat())
                    clipToOutline = true
                    addView(badge, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                    pic.scaleType = ImageView.ScaleType.CENTER_CROP
                    addView(pic, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                },
                lp(dp(42), dp(42), r = dp(13)),
            )
        words =
            col(c) {
                addView(name)
                addView(more, lp(MATCH_PARENT, t = dp(3)))
                more.visibility = if (sub.isEmpty()) GONE else VISIBLE
                addView(bar, lp(MATCH_PARENT, dp(5), t = dp(7)))
                bar.visibility = GONE
            }
        addView(words, lp(0, WRAP_CONTENT, 1f))
        if (tail != null) addView(tail, lp(WRAP_CONTENT, WRAP_CONTENT, l = dp(10)))
        if (click != null) {
            background = c.touch(Color.TRANSPARENT, 0f)
            isClickable = true
            isFocusable = true
            setOnClickListener { click() }
        }
    }

    fun sub(s: String) {
        if (more.text != s) more.text = s
        more.visibility = if (s.isEmpty()) GONE else VISIBLE
    }

    /** The title is somebody else's: a file, a page, a PC. It stays on one line and may end in dots. */
    fun outside(lines: Int = 1, sub: Boolean = false) = apply {
        name.maxLines = lines
        name.foreign()
        if (sub) {
            more.maxLines = 2
            more.foreign()
        }
    }

    /** Where the words would get too little room beside a button, the button goes below them. */
    override fun onMeasure(ws: Int, hs: Int) {
        val t = tail
        if (t is Btn || t is LinearLayout) {
            val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            t.measure(free, free)
            val rest =
                MeasureSpec.getSize(ws) -
                    paddingLeft -
                    paddingRight -
                    (if (badge.parent != null) dp(55) else 0) -
                    t.measuredWidth -
                    dp(10)
            val word = name.text.split(' ').maxOf { name.paint.measureText(it) }
            val under =
                t.measuredWidth > dp(52) &&
                    (rest < 118 * resources.configuration.fontScale * context.dp ||
                        rest < word && name.getTag(FOREIGN) != true)
            if (under != (t.parent === words)) {
                (t.parent as? ViewGroup)?.removeView(t)
                if (under) words.addView(t, lp(WRAP_CONTENT, WRAP_CONTENT, t = dp(9)))
                else addView(t, lp(WRAP_CONTENT, WRAP_CONTENT, l = dp(10)))
            }
        }
        super.onMeasure(ws, hs)
    }
}

class Bar(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    var f = 0f
        set(v) {
            if (v != field) {
                field = v
                invalidate()
            }
        }

    override fun onDraw(c: Canvas) {
        val r = height / 2f
        p.shader = null
        p.color = look.high
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
        p.shader = LinearGradient(0f, 0f, width.toFloat(), 0f, look.b, look.a, Shader.TileMode.CLAMP)
        c.drawRoundRect(0f, 0f, width * f.coerceIn(0f, 1f), height.toFloat(), r, r, p)
    }
}

/** Lines inside one outlined card. */
fun Context.group(vararg v: View?) =
    col(this) {
        background = shape(look.card, dp(18).toFloat(), look.line, dp(1))
        clipToOutline = true
        v.filterNotNull().forEachIndexed { i, x ->
            if (i > 0)
                addView(View(context).apply { setBackgroundColor(Look.fade(look.line, .6f)) }, lp(MATCH_PARENT, dp(1)))
            addView(x, lp(MATCH_PARENT))
        }
    }

fun Context.section(t: String) =
    label(t, 14f, look.dim, true).apply {
        setPadding(dp(4), dp(20), 0, dp(9))
        if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }

fun Context.toggle(title: String, sub: String, on: Boolean, set: (Boolean) -> Unit): Line {
    val t = Toggle(this, on)
    lateinit var l: Line
    l =
        Line(this, "", title, sub, tail = t) {
            t.on = !t.on
            l.stateDescription(t.on)
            l.tapFeel()
            set(t.on)
        }
    l.stateDescription(on)
    l.accessibilityDelegate =
        object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(h: View, i: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(h, i)
                i.className = Switch::class.java.name
                i.isCheckable = true
                i.isChecked = t.on
            }
        }
    return l
}

/** Shows what was switched somewhere else. */
fun Line.turned(on: Boolean) {
    for (i in 0 until childCount) (getChildAt(i) as? Toggle)?.let {
        if (it.on != on) {
            it.on = on
            stateDescription(on)
        }
    }
}

fun Context.slider(
    title: String,
    v: Float,
    lo: Float,
    hi: Float,
    why: String = "",
    ends: Pair<String, String>? = null,
    set: (Float) -> Unit,
) =
    col(this) {
        pad(14, 12)
        addView(label(title, 16f))
        if (why.isNotEmpty()) addView(label(why, 13f, look.dim), lp(MATCH_PARENT, t = dp(3)))
        addView(
            SeekBar(context).apply {
                max = 100
                progress = Math.round((v - lo) / (hi - lo) * 100)
                progressTintList = ColorStateList.valueOf(look.a)
                thumbTintList = ColorStateList.valueOf(look.a)
                progressBackgroundTintList = ColorStateList.valueOf(look.dim)
                contentDescription = title
                minimumHeight = dp(44)
                setOnSeekBarChangeListener(
                    object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) {
                            if (u) set(lo + (hi - lo) * p / 100)
                        }

                        override fun onStartTrackingTouch(s: SeekBar) {}

                        override fun onStopTrackingTouch(s: SeekBar) {
                            s.tapFeel()
                        }
                    }
                )
            },
            lp(MATCH_PARENT, WRAP_CONTENT, t = dp(4)),
        )
        if (ends != null)
            addView(
                row(this@slider) {
                    pad(8, 0)
                    addView(label(ends.first, 12f, look.dim), lp(0, WRAP_CONTENT, 1f))
                    addView(label(ends.second, 12f, look.dim))
                },
                lp(MATCH_PARENT),
            )
    }
