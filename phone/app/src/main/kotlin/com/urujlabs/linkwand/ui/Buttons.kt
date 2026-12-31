package com.urujlabs.linkwand.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import kotlin.math.abs
import kotlin.math.max

enum class Kind {
    MAIN,
    PLAIN,
    BAD,
}

/** A button that looks like one: filled or outlined, never bare text. */
@SuppressLint("ViewConstructor")
class Btn(
    c: Context,
    t: String,
    icon: String = "",
    val kind: Kind = Kind.PLAIN,
    tall: Int = 48,
    wide: Boolean = true,
    click: () -> Unit,
) : LinearLayout(c) {
    val text: TextView
    val pic: IconView?
    private val glow = Glow(this)

    init {
        gravity = Gravity.CENTER
        minimumHeight = dp(maxOf(tall, 48))
        minimumWidth = dp(48)
        val main = kind == Kind.MAIN
        val fg =
            when (kind) {
                Kind.MAIN -> look.on
                Kind.BAD -> if (look.light) 0xFFB3203A.toInt() else Look.BAD
                else -> look.text
            }
        background =
            c.touch(
                if (main) look.a else look.high,
                dp(14).toFloat(),
                if (main) 0 else look.line,
                if (main) look.on else look.a,
            )
        pad(if (t.isEmpty()) 0 else 16, 6)
        if (t.isEmpty()) contentDescription = icon
        pic = if (icon.isNotEmpty()) IconView(c, icon, 20f, fg).also { addView(it) } else null
        text =
            c.label(t, 15f, fg, true, 3).apply {
                gravity = Gravity.CENTER
                whole()
                if (t.isEmpty()) visibility = GONE
            }
        addView(text, lp(WRAP_CONTENT, l = if (icon.isNotEmpty() && t.isNotEmpty()) dp(9) else 0))
        isClickable = true
        isFocusable = true
        setOnClickListener { click() }
    }

    fun label(s: String) {
        if (text.text != s) text.text = s
    }

    private var usual = -1
    private var size = 0f

    /**
     * Where the place is narrow, first the edges go, then the picture, then the letters get smaller. A word never
     * breaks.
     */
    override fun onMeasure(ws: Int, hs: Int) {
        if (text.visibility != GONE) {
            if (usual < 0) {
                usual = paddingLeft
                size = text.textSize
            }
            val w = if (MeasureSpec.getMode(ws) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else MeasureSpec.getSize(ws)
            val q = Paint(text.paint).apply { textSize = size }
            val word = text.text.split(' ', '\n').maxOf { q.measureText(it) }.toInt() + 1
            val i = if (pic != null) dp(29) else 0
            val side = if (word + i + 2 * usual <= w) usual else ((w - word - i) / 2).coerceIn(dp(5), usual)
            val icon = word + i + 2 * side <= w
            val room = w - 2 * side - if (icon) i else 0
            val px = if (word > room) size * max(.62f, room.toFloat() / word) else size
            if (paddingLeft != side) setPadding(side, paddingTop, side, paddingBottom)
            if (pic != null) {
                val see = if (icon) VISIBLE else GONE
                if (pic.visibility != see) {
                    pic.visibility = see
                    (text.layoutParams as LayoutParams).leftMargin = if (icon) dp(9) else 0
                }
            }
            if (abs(text.textSize - px) > .5f) text.setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
        }
        super.onMeasure(ws, hs)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        @Suppress("UNNECESSARY_SAFE_CALL") glow?.press(isPressed)
    }

    override fun dispatchDraw(c: Canvas) {
        glow.draw(c, 14f)
        super.dispatchDraw(c)
    }

    override fun setEnabled(e: Boolean) {
        super.setEnabled(e)
        alpha = if (e) 1f else .4f
        isClickable = e
    }

    override fun onInitializeAccessibilityNodeInfo(i: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(i)
        i.className = Button::class.java.name
    }
}

fun Context.square(icon: String, about: String, size: Int = 48, click: () -> Unit) =
    Btn(this, "", icon, tall = size, click = click).apply {
        contentDescription = about
        minimumWidth = dp(size)
        if (Build.VERSION.SDK_INT >= 26) tooltipText = about
    }

@SuppressLint("ViewConstructor")
class Toggle(c: Context, on: Boolean) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var at = if (on) 1f else 0f
    private var anim: android.animation.ValueAnimator? = null
    var on = on
        set(v) {
            if (v == field) return
            field = v
            anim?.cancel()
            if (isShown && Fx.level != "off")
                anim =
                    android.animation.ValueAnimator.ofFloat(at, if (v) 1f else 0f).apply {
                        duration = 160
                        addUpdateListener {
                            at = it.animatedValue as Float
                            invalidate()
                        }
                        start()
                    }
            else {
                at = if (v) 1f else 0f
                invalidate()
            }
        }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(dp(50), dp(30))

    override fun onDraw(c: Canvas) {
        val r = height / 2f
        val d = context.dp
        p.style = Paint.Style.FILL
        p.color = Look.mix(look.high, look.a, at)
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = d
        p.color = Look.mix(look.dim, look.a, at)
        c.drawRoundRect(d / 2, d / 2, width - d / 2, height - d / 2, r, r, p)
        p.style = Paint.Style.FILL
        p.color = Look.mix(look.dim, look.on, at)
        c.drawCircle(r + (width - 2 * r) * at, r, r - 5 * d, p)
    }
}

/**
 * The clipboard's two switches side by side: which way copies go by themselves. One tap each, and the same on the PC.
 */
@SuppressLint("ViewConstructor")
class Ways(c: Context, private val set: (Boolean, Boolean) -> Unit) : LinearLayout(c) {
    private class Way(val box: LinearLayout, val pic: IconView, val name: TextView, val knob: Toggle)

    private val words = c.label("", 13f, look.dim, false, 1)
    private var now = listOf(true, true)
    private val ways =
        listOf(
                Triple("arrow-up-right", "To PC", "Copies go to the PC"),
                Triple("arrow-down-left", "From PC", "Copies come from the PC"),
            )
            .mapIndexed { i, (icon, t, about) ->
                val p = IconView(c, icon, 18f)
                val n = c.label(t, 15f, look.text, true, 1)
                val k = Toggle(c, true)
                val b =
                    row(c) {
                        minimumHeight = dp(52)
                        pad(12, 6)
                        addView(p, lp(WRAP_CONTENT, r = dp(8)))
                        addView(n, lp(0, WRAP_CONTENT, 1f))
                        addView(k, lp(WRAP_CONTENT, l = dp(6)))
                        isClickable = true
                        isFocusable = true
                        contentDescription = about
                        setOnClickListener {
                            tapFeel()
                            show(now.mapIndexed { j, v -> if (j == i) !v else v })
                            set(i == 0, now[i])
                        }
                        accessibilityDelegate =
                            object : View.AccessibilityDelegate() {
                                override fun onInitializeAccessibilityNodeInfo(h: View, x: AccessibilityNodeInfo) {
                                    super.onInitializeAccessibilityNodeInfo(h, x)
                                    x.className = Switch::class.java.name
                                    x.isCheckable = true
                                    x.isChecked = k.on
                                }
                            }
                    }
                Way(b, p, n, k)
            }

    init {
        orientation = VERTICAL
        background = shape(look.card, dp(18).toFloat(), look.line, dp(1))
        setPadding(dp(10), dp(11), dp(10), dp(10))
        addView(
            row(c) {
                addView(IconView(c, "clipboard", 18f, look.a), lp(WRAP_CONTENT, l = dp(4), r = dp(9)))
                addView(c.label("Clipboard", 15f, look.text, true, 1), lp(0, WRAP_CONTENT, 1f))
                addView(words, lp(WRAP_CONTENT, r = dp(4)))
            }
        )
        // Side by side, or one above the other where names wouldn't fit.
        val up = c.tight
        addView(
            LinearLayout(c).apply {
                orientation = if (up) VERTICAL else HORIZONTAL
                ways.forEachIndexed { i, w ->
                    addView(
                        w.box,
                        if (up) lp(MATCH_PARENT, t = if (i > 0) dp(8) else 0)
                        else lp(0, WRAP_CONTENT, 1f, l = if (i > 0) dp(8) else 0),
                    )
                }
            },
            lp(MATCH_PARENT, t = dp(10)),
        )
        show(now, true)
    }

    fun show(toPc: Boolean, fromPc: Boolean) = show(listOf(toPc, fromPc))

    private fun show(v: List<Boolean>, first: Boolean = false) {
        if (v == now && !first) return
        now = v
        words.text =
            when {
                v[0] && v[1] -> "Both ways"
                v[0] -> "Only to the PC"
                v[1] -> "Only from the PC"
                else -> "Off"
            }
        ways.forEachIndexed { i, w ->
            val on = v[i]
            w.knob.on = on
            w.pic.color = if (on) (if (i == 0) look.a else look.b) else look.dim
            w.name.setTextColor(if (on) look.text else look.dim)
            w.box.background =
                context.touch(
                    if (on) look.high else look.low,
                    dp(14).toFloat(),
                    if (on) Look.mix(look.line, look.a, .45f) else look.line,
                )
            w.box.stateDescription(on)
        }
    }
}

fun View.stateDescription(on: Boolean) {
    if (Build.VERSION.SDK_INT >= 30) stateDescription = if (on) "On" else "Off"
}

@SuppressLint("ViewConstructor")
class Pick(
    c: Context,
    val items: List<Triple<String, String, String>>,
    var now: String,
    private val set: (String) -> Unit,
) : LinearLayout(c) {
    init {
        background = shape(look.low, dp(15).toFloat(), look.line, dp(1))
        setPadding(dp(3), dp(3), dp(3), dp(3))
        items.forEach { (k, icon, t) ->
            val i = if (c.tight) "" else icon
            addView(
                row(c) {
                    tag = k
                    gravity = Gravity.CENTER
                    minimumHeight = dp(48)
                    pad(3, 4)
                    if (i.isNotEmpty()) addView(IconView(c, i, 17f))
                    addView(c.label(t, 14f, look.text, true, 1), lp(WRAP_CONTENT, l = if (i.isEmpty()) 0 else dp(5)))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        tapFeel()
                        if (now != k) {
                            choose(k)
                            set(k)
                        }
                    }
                },
                lp(WRAP_CONTENT, WRAP_CONTENT, 1f),
            )
        }
        paint()
    }

    /** Names that don't fit side by side stand one above the other. */
    override fun onMeasure(ws: Int, hs: Int) {
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        var n = 0
        for (i in 0 until childCount) getChildAt(i).let {
            it.measure(free, free)
            n += it.measuredWidth
        }
        val up = if (n > MeasureSpec.getSize(ws) - paddingLeft - paddingRight) VERTICAL else HORIZONTAL
        if (up != orientation) {
            orientation = up
            for (i in 0 until childCount) getChildAt(i).layoutParams =
                if (up == VERTICAL) lp(MATCH_PARENT) else lp(WRAP_CONTENT, WRAP_CONTENT, 1f)
        }
        super.onMeasure(ws, hs)
    }

    fun choose(k: String) {
        now = k
        paint()
    }

    private fun paint() {
        for (i in 0 until childCount) {
            val v = getChildAt(i) as LinearLayout
            val on = v.tag == now
            v.isSelected = on
            v.background = context.touch(if (on) look.a else Color.TRANSPARENT, dp(11).toFloat())
            for (j in 0 until v.childCount) when (val x = v.getChildAt(j)) {
                is IconView -> x.color = if (on) look.on else look.dim
                is TextView -> x.setTextColor(if (on) look.on else look.text)
            }
        }
    }
}
