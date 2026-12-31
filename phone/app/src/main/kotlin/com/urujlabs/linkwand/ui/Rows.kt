package com.urujlabs.linkwand.ui

import android.annotation.SuppressLint
import android.graphics.*
import android.view.Gravity
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import kotlin.math.max
import kotlin.math.min

/*
 * Every row of buttons in the app is one of these three, so none of them can end in half a button:
 *   Strip  a long row that moves sideways, page by page, and shows that it does
 *   Shelf  one line with as many as fit, and the rest behind More
 *   Grid   all of them, in as many columns as there is room for
 */

/**
 * How a long row is cut into pages of whole buttons. Kept apart from the drawing, so it can be tested with numbers
 * alone.
 */
object Pages {
    /**
     * Widths of the buttons, the gap between them, the room, and how much of the neighbour shows at an edge with more
     * behind it. Gives the first button of each page. The pages are as few as possible, and as evenly filled as
     * possible.
     */
    fun cut(w: IntArray, gap: Int, room: Int, peek: Int): IntArray {
        val n = w.size
        if (n == 0) return IntArray(0)
        if (w.sum() + gap * (n - 1) <= room) return intArrayOf(0)
        val best = DoubleArray(n + 1) { Double.MAX_VALUE }
        val from = IntArray(n + 1)
        best[0] = 0.0
        for (end in 1..n) {
            var need = -gap
            for (start in end - 1 downTo 0) {
                need += w[start] + gap
                val space = space(start > 0, end < n, room, peek, gap)
                if (need > space && end - start > 1) break
                if (best[start] == Double.MAX_VALUE) continue
                val slack = max(0, space - need).toDouble() / room
                val cost = best[start] + 1000 + slack * slack * 100
                if (cost < best[end]) {
                    best[end] = cost
                    from[end] = start
                }
            }
        }
        val l = ArrayList<Int>()
        var k = n
        while (k > 0) {
            k = from[k]
            l.add(0, k)
        }
        return l.toIntArray()
    }

    /** What is left for whole buttons on a page with more before or after it. */
    fun space(before: Boolean, after: Boolean, room: Int, peek: Int, gap: Int) =
        room - (if (before) peek + gap else 0) - (if (after) peek + gap else 0)
}

/** A small tile: a picture with its word below. More of them fit side by side than buttons with the word beside. */
@SuppressLint("ViewConstructor")
class Mini(a: MainActivity, val name: String, icon: String, about: String = name, private val click: () -> Unit) :
    android.widget.LinearLayout(a) {
    val pic = if (icon.isEmpty()) null else IconView(a, icon, 20f)
    val word =
        a.label(name, 13f, look.text, true, 2).apply {
            gravity = Gravity.CENTER
            hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
        }
    private val glow = Glow(this)

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        minimumHeight = dp(58)
        minimumWidth = dp(58)
        setPadding(dp(6), dp(7), dp(6), dp(7))
        background = a.touch(look.high, dp(14).toFloat(), look.line)
        if (pic != null) addView(pic)
        addView(word, lp(MATCH_PARENT, t = if (pic != null) dp(4) else 0))
        isClickable = true
        isFocusable = true
        contentDescription = about
        setOnClickListener { click() }
    }

    /** The least width that keeps every word of the name whole. */
    fun least(): Int {
        val q = word.paint
        return max(minimumWidth, name.split(' ').maxOf { q.measureText(it) }.toInt() + dp(16))
    }

    override fun setEnabled(e: Boolean) {
        super.setEnabled(e)
        alpha = if (e) 1f else .4f
        isClickable = e
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        @Suppress("UNNECESSARY_SAFE_CALL") glow?.press(isPressed)
    }

    override fun dispatchDraw(c: Canvas) {
        glow.draw(c, 14f)
        super.dispatchDraw(c)
    }

    override fun onInitializeAccessibilityNodeInfo(i: android.view.accessibility.AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(i)
        i.className = android.widget.Button::class.java.name
    }
}

/** One line of tiles: as many as fit whole, in the order given, and the last one opens all of them. */
@SuppressLint("ViewConstructor")
class Shelf(private val a: MainActivity, private val gap: Int = 7, private val more: () -> Unit) : ViewGroup(a) {
    private val rest = Mini(a, "More", "ellipsis") { more() }
    private var shown = 0
    private var cell = 0
    private var tall = 0
    var always = true

    /** How many of them stand on the line. The others are only behind More. */
    val visible
        get() = shown

    init {
        addView(rest)
    }

    fun set(l: List<Mini>) {
        removeAllViews()
        l.forEach { addView(it) }
        addView(rest)
    }

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        val g = dp(gap)
        val all = (0 until childCount - 1).map { getChildAt(it) as Mini }
        // All tiles of the line are equally wide, so the widest word decides how many there are.
        fun fits(n: Int, extra: Boolean): Boolean {
            val c = n + if (extra) 1 else 0
            if (c == 0) return true
            val each = (w - g * (c - 1)) / c
            return all.take(n).all { it.least() <= each } && (!extra || rest.least() <= each)
        }
        shown =
            if (!always && fits(all.size, false)) all.size else (all.size downTo 0).first { it == 0 || fits(it, true) }
        val m = always || shown < all.size
        val c = shown + if (m) 1 else 0
        cell = if (c > 0) min((w - g * (c - 1)) / c, dp(150)) else 0
        rest.visibility = if (m) VISIBLE else GONE
        tall = 0
        val on = all.take(shown) + listOfNotNull(rest.takeIf { m })
        all.forEachIndexed { i, v -> v.visibility = if (i < shown) VISIBLE else GONE }
        for (v in on) {
            v.measure(
                MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
            )
            tall = max(tall, v.measuredHeight)
        }
        for (v in on) v.measure(
            MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(tall, MeasureSpec.EXACTLY),
        )
        setMeasuredDimension(w, tall)
    }

    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val g = dp(gap)
        val on = (0 until childCount).map { getChildAt(it) }.filter { it.visibility == VISIBLE }
        var x = (r - l - on.size * cell - g * (on.size - 1).coerceAtLeast(0)) / 2
        for (v in on) {
            v.layout(x, 0, x + cell, tall)
            x += cell + g
        }
    }
}

/** All of them at once, equally wide, in as many columns as keep every word whole. */
@SuppressLint("ViewConstructor")
class Grid(
    c: android.content.Context,
    private val least: Int = 76,
    private val most: Int = 8,
    private val gap: Int = 8,
) : ViewGroup(c) {
    private var cols = 1
    private var cell = 0
    private var high = intArrayOf()
    val columns
        get() = cols

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        val g = dp(gap)
        val v = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }
        val need = max(dp(least), v.maxOfOrNull { (it as? Mini)?.least() ?: 0 } ?: 0)
        cols = ((w + g) / (need + g)).coerceIn(1, max(1, min(most, v.size)))
        while (cols > 2 && v.size % cols == 1) cols-- // never one left alone
        cell = (w - g * (cols - 1)) / cols
        val rows = v.chunked(cols)
        high = IntArray(rows.size)
        rows.forEachIndexed { k, r ->
            for (x in r) {
                x.measure(
                    MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                )
                high[k] = max(high[k], x.measuredHeight)
            }
            for (x in r) x.measure(
                MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(high[k], MeasureSpec.EXACTLY),
            )
        }
        setMeasuredDimension(w, high.sum() + g * max(0, rows.size - 1))
    }

    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val g = dp(gap)
        var y = 0
        (0 until childCount)
            .map { getChildAt(it) }
            .filter { it.visibility != GONE }
            .chunked(cols)
            .forEachIndexed { k, row ->
                row.forEachIndexed { i, v -> v.layout(i * (cell + g), y, i * (cell + g) + cell, y + high[k]) }
                y += high[k] + g
            }
    }
}
