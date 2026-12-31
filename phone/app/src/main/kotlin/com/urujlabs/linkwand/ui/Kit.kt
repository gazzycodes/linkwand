package com.urujlabs.linkwand.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import com.urujlabs.linkwand.app.Store
import com.urujlabs.linkwand.core.Magnet
import kotlin.math.abs
import kotlin.math.max

/** Colors. The PC window has the same themes. */
class Look(
    val id: String,
    val name: String,
    val bg: Int,
    val low: Int,
    val card: Int,
    val high: Int,
    val line: Int,
    val text: Int,
    val dim: Int,
    val a: Int,
    val b: Int,
    val on: Int,
    val light: Boolean = false,
) {
    companion object {
        private fun l(id: String, n: String, vararg c: Long, light: Boolean = false) =
            c.map { it.toInt() or (0xFF shl 24) }
                .let { Look(id, n, it[0], it[1], it[2], it[3], it[4], it[5], it[6], it[7], it[8], it[9], light) }

        val ALL =
            listOf(
                l(
                    "moss",
                    "Moss",
                    0x070d0a,
                    0x0b1410,
                    0x101d17,
                    0x172a21,
                    0x2b4d3c,
                    0xecfff5,
                    0xa6ccb8,
                    0x7dffb0,
                    0x2fb7c9,
                    0x04170c,
                ),
                l(
                    "aurora",
                    "Aurora",
                    0x070a13,
                    0x0c1120,
                    0x111828,
                    0x182136,
                    0x2b3a5c,
                    0xeef3ff,
                    0xa6b6d6,
                    0x35e0ff,
                    0x9a6bff,
                    0x04121a,
                ),
                l(
                    "ember",
                    "Ember",
                    0x120a0a,
                    0x1a0f10,
                    0x221516,
                    0x301d1e,
                    0x543232,
                    0xfff2ec,
                    0xdab6ab,
                    0xffb057,
                    0xff4f7b,
                    0x200a04,
                ),
                l(
                    "ink",
                    "Ink",
                    0x000000,
                    0x060606,
                    0x0e0e0f,
                    0x1a1a1c,
                    0x3a3a3e,
                    0xffffff,
                    0xbdbdc2,
                    0xffffff,
                    0x8d8d96,
                    0x000000,
                ),
                l(
                    "paper",
                    "Paper",
                    0xf3f5fa,
                    0xffffff,
                    0xffffff,
                    0xe6ebf6,
                    0xbcc7dc,
                    0x101828,
                    0x42506b,
                    0x0a63e0,
                    0x7a3ff2,
                    0xffffff,
                    light = true,
                ),
            )
        @Volatile var now: Look = ALL[0]

        fun use(s: Store, c: Context) {
            val id = s.word("theme")
            now =
                if (id == "yours" && Build.VERSION.SDK_INT >= 31) yours(c)
                else ALL.firstOrNull { it.id == id } ?: ALL[0]
        }

        /** Colors from the wallpaper, on Android 12 and newer. */
        fun yours(c: Context): Look {
            val r = c.resources
            fun g(n: String) = r.getColor(r.getIdentifier(n, "color", "android"), null)
            val a = g("system_accent1_200")
            val b = g("system_accent3_300")
            return Look(
                "yours",
                "Yours",
                mix(g("system_neutral1_900"), Color.BLACK, .45f),
                mix(g("system_neutral1_900"), Color.BLACK, .25f),
                g("system_neutral1_900"),
                g("system_neutral1_800"),
                g("system_neutral2_700"),
                g("system_neutral1_50"),
                g("system_neutral2_200"),
                a,
                b,
                g("system_accent1_900"),
            )
        }

        fun mix(a: Int, b: Int, f: Float) =
            Color.rgb(
                (Color.red(a) * (1 - f) + Color.red(b) * f).toInt(),
                (Color.green(a) * (1 - f) + Color.green(b) * f).toInt(),
                (Color.blue(a) * (1 - f) + Color.blue(b) * f).toInt(),
            )

        fun fade(c: Int, f: Float) = c and 0xffffff or ((Color.alpha(c) * f).toInt().coerceIn(0, 255) shl 24)

        const val BAD = 0xFFFF7A8A.toInt()
        const val OK = 0xFF4BE3A4.toInt()
        const val WARN = 0xFFFFBE5C.toInt()
    }
}

val look
    get() = Look.now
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

fun View.tapFeel() {
    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
}

/** Something new is held: a light tick. It is held firmly: a clear one. It was taken: one that says so. */
fun View.magnetFeel(f: Magnet.Feel) {
    performHapticFeedback(
        when (f) {
            Magnet.Feel.NEW -> HapticFeedbackConstants.CLOCK_TICK
            Magnet.Feel.FIRM -> HapticFeedbackConstants.CONTEXT_CLICK
            else -> return
        }
    )
}

fun View.takenFeel() {
    performHapticFeedback(
        if (android.os.Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM
        else HapticFeedbackConstants.LONG_PRESS
    )
}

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

private fun View.stateDescription(on: Boolean) {
    if (Build.VERSION.SDK_INT >= 30) stateDescription = if (on) "On" else "Off"
}

/** A few choices side by side. */
/** A narrow screen or large letters: names matter more than pictures. */
val Context.tight
    get() = resources.configuration.let { it.screenWidthDp / it.fontScale < 370 }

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

fun bytes(b: Long) =
    when {
        b < 1000 -> "$b B"
        b < 1_000_000 -> "${b / 1000} KB"
        b < 1_000_000_000 -> if (b < 10_000_000) "%.1f MB".format(b / 1e6) else "${b / 1_000_000} MB"
        else -> "%.1f GB".format(b / 1e9)
    }

fun ago(t: Long): String {
    val s = (System.currentTimeMillis() - t) / 1000
    return when {
        s < 60 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 86400 -> java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(t)
        else -> java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(t)
    }
}

fun fileIcon(n: String, dir: Boolean) =
    if (dir) "folder"
    else
        when (n.substringAfterLast('.', "").lowercase()) {
            "jpg",
            "jpeg",
            "png",
            "webp",
            "gif",
            "heic",
            "bmp",
            "svg" -> "image"
            "mp4",
            "mov",
            "mkv",
            "avi",
            "webm" -> "film"
            "mp3",
            "m4a",
            "wav",
            "flac",
            "ogg" -> "music"
            "zip",
            "rar",
            "7z",
            "gz" -> "archive"
            "pdf",
            "txt",
            "doc",
            "docx",
            "md",
            "xlsx",
            "pptx" -> "file-text"
            else -> "file"
        }
