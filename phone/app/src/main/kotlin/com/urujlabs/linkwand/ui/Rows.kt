package com.urujlabs.linkwand.ui

import android.annotation.SuppressLint
import android.graphics.*
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import kotlin.math.abs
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

/**
 * A row of buttons that may be longer than the screen. Short ones share the width. Long ones stop only where whole
 * buttons stand, let the next one shine through at the edge, and move a little the first time somebody sees them.
 */
@SuppressLint("ViewConstructor")
class Strip(
    private val a: MainActivity,
    private val key: String,
    private val gap: Int = 8,
    private val fill: Boolean = true,
) : HorizontalScrollView(a) {
    private val lane = Lane()
    private val peek
        get() = dp(26)

    private var starts = intArrayOf()
    private var stops = intArrayOf()
    private var at = 0
    private var room = 0
    private var goal: View? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arrow = Paint(Paint.ANTI_ALIAS_FLAG)
    private var left: LinearGradient? = null
    private var right: LinearGradient? = null

    /** Which page of how many, for tests and for who can't see it. */
    val pages
        get() = max(1, stops.size)

    val page
        get() = at

    val places
        get() = stops.toList()

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        isFillViewport = true
        isHorizontalFadingEdgeEnabled = false
        setWillNotDraw(false)
        super.addView(lane, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        setOnScrollChangeListener { _, x, _, _, _ -> moved(x) }
    }

    fun add(v: View) = lane.addView(v)

    fun clear() {
        lane.removeAllViews()
        at = 0
        scrollTo(0, 0)
    }

    val buttons
        get() = (0 until lane.childCount).map { lane.getChildAt(it) }

    /** Brings one of them into view. */
    fun reveal(v: View, move: Boolean = true) {
        goal = v
        if (isLaidOut && !isLayoutRequested && !lane.isLayoutRequested) turn(move) else post { turn(move) }
    }

    private fun turn(move: Boolean) {
        val i = lane.indexOfChild(goal ?: return)
        goal = null
        if (i < 0 || starts.isEmpty()) return
        val k = starts.indexOfLast { it <= i }.coerceAtLeast(0)
        if (move && Fx.level != "off" && isShown) smoothScrollTo(stops[k], 0) else scrollTo(stops[k], 0)
    }

    private inner class Lane : ViewGroup(a) {
        private var w = intArrayOf()

        override fun onMeasure(ws: Int, hs: Int) {
            val g = dp(gap)
            val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            w =
                IntArray(childCount) {
                    getChildAt(it).let { v ->
                        v.measure(free, free)
                        min(v.measuredWidth, max(room, dp(80)))
                    }
                }
            starts = Pages.cut(w, g, room, peek)
            stops = IntArray(starts.size)
            var x = 0
            // Each page is filled to the last pixel: what is left over is shared among its buttons.
            for (k in starts.indices) {
                val e = if (k + 1 < starts.size) starts[k + 1] else childCount
                val n = e - starts[k]
                val space = Pages.space(k > 0, k + 1 < starts.size, room, peek, g)
                var more = if (fill || starts.size > 1) space - (starts[k] until e).sumOf { w[it] } - g * (n - 1) else 0
                stops[k] = if (k == 0) 0 else x - peek - g
                for (i in starts[k] until e) {
                    val part = max(0, more) / (e - i)
                    w[i] += part
                    more -= part
                    x += w[i] + g
                }
            }
            var h = 0
            for (i in w.indices) {
                val v = getChildAt(i)
                v.measure(MeasureSpec.makeMeasureSpec(w[i], MeasureSpec.EXACTLY), free)
                h = max(h, v.measuredHeight)
            }
            for (i in w.indices) getChildAt(i).let { v ->
                if (v.measuredHeight != h)
                    v.measure(
                        MeasureSpec.makeMeasureSpec(w[i], MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
                    )
            }
            setMeasuredDimension(max(room, x - g), h)
        }

        override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) {
            var x = 0
            for (i in w.indices) {
                getChildAt(i).layout(x, 0, x + w[i], b - t)
                x += w[i] + dp(gap)
            }
        }
    }

    override fun onMeasure(ws: Int, hs: Int) {
        val r = MeasureSpec.getSize(ws) - paddingLeft - paddingRight
        if (r != room) {
            room = r
            lane.forceLayout()
        }
        super.onMeasure(ws, hs)
    }

    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(c, l, t, r, b)
        if (c || left == null) shade()
        if (stops.isNotEmpty() && !finger) {
            at = at.coerceAtMost(stops.size - 1)
            if (goal == null && scrollX != stops[at]) scrollTo(stops[at], 0)
        }
        if (goal != null) turn(false)
        if (stops.size > 1) nudge()
    }

    // ---- stopping at whole buttons ----
    private var finger = false
    private var from = 0

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == 0) begin()
        return super.onInterceptTouchEvent(e)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == 0) begin()
        flung = false
        val r = super.onTouchEvent(e)
        if (e.actionMasked == 1 || e.actionMasked == 3) {
            finger = false
            if (!flung) settle(0)
        }
        return r
    }

    private fun begin() {
        finger = true
        from = at
    }

    private var flung = false

    override fun fling(v: Int) {
        flung = true
        settle(v)
    }

    /** A swipe turns one page, a hard one several. A slow drag goes to the page it's closest to. */
    private fun settle(v: Int) {
        if (stops.size < 2) return
        val near = stops.indices.minByOrNull { abs(stops[it] - scrollX) }!!
        val k =
            when {
                v > dp(300) ->
                    max(near, stops.indexOfFirst { it > scrollX }.let { if (it < 0) stops.size - 1 else it }) +
                        (if (v > dp(3200)) 1 else 0)
                v < -dp(300) ->
                    min(near, stops.indexOfLast { it < scrollX }.coerceAtLeast(0)) - (if (v < -dp(3200)) 1 else 0)
                else -> near
            }.coerceIn(0, stops.size - 1)
        if (Fx.level == "off") scrollTo(stops[k], 0) else smoothScrollTo(stops[k], 0)
    }

    private fun moved(x: Int) {
        if (stops.isEmpty()) return
        val k = stops.indices.minByOrNull { abs(stops[it] - x) }!!
        if (k != at && !nudging) {
            at = k
            if (isShown && a.s.store.on("haptic")) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        invalidate()
    }

    // ---- showing that there is more ----
    private var nudging = false
    private var nudged = false

    private fun nudge() {
        if (nudged || Fx.level == "off") return
        nudged = true
        if (a.s.store.on("row.$key")) return
        postDelayed(
            {
                if (isShown && !finger && scrollX == 0) {
                    a.s.store.set("row.$key", true)
                    nudging = true
                    android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = 620
                        addUpdateListener {
                            if (finger) cancel()
                            else scrollTo((dp(34) * kotlin.math.sin(it.animatedFraction * Math.PI)).toInt(), 0)
                        }
                        addListener(
                            object : android.animation.AnimatorListenerAdapter() {
                                override fun onAnimationEnd(x: android.animation.Animator) {
                                    nudging = false
                                    if (!finger) scrollTo(0, 0)
                                }
                            }
                        )
                        start()
                    }
                }
            },
            650,
        )
    }

    private fun shade() {
        val e = (peek + dp(gap)).toFloat()
        left =
            LinearGradient(
                0f,
                0f,
                e,
                0f,
                intArrayOf(Color.BLACK, 0x66000000, 0),
                floatArrayOf(0f, .5f, 1f),
                Shader.TileMode.CLAMP,
            )
        right =
            LinearGradient(
                width - e,
                0f,
                width.toFloat(),
                0f,
                intArrayOf(0, 0x66000000, Color.BLACK),
                floatArrayOf(0f, .5f, 1f),
                Shader.TileMode.CLAMP,
            )
    }

    /**
     * The edge with more behind it fades out, and a small arrow of light stands there. Drawn only when something
     * changed.
     */
    override fun draw(c: Canvas) {
        val end = lane.width - width
        if (stops.size < 2 || end <= 0) {
            super.draw(c)
            return
        }
        val l = min(1f, scrollX / dp(18f).toFloat())
        val r = min(1f, (end - scrollX) / dp(18f).toFloat())
        val x = scrollX.toFloat()
        val w = width.toFloat()
        val h = height.toFloat()
        val e = (peek + dp(gap)).toFloat()
        val k = c.saveLayer(x, 0f, x + w, h, null)
        super.draw(c)
        c.translate(x, 0f)
        p.xfermode = OUT
        if (l > 0) {
            p.shader = left
            p.alpha = (l * 255).toInt()
            c.drawRect(0f, 0f, e, h, p)
        }
        if (r > 0) {
            p.shader = right
            p.alpha = (r * 255).toInt()
            c.drawRect(w - e, 0f, w, h, p)
        }
        p.xfermode = null
        p.shader = null
        c.restoreToCount(k)
        c.save()
        c.translate(x, 0f)
        arrow.color = look.a
        if (r > 0) {
            arrow.alpha = (r * 255).toInt()
            Icons.draw(c, "chevron-right", w - dp(9), h / 2, dp(20).toFloat(), arrow, 2.4f)
        }
        if (l > 0) {
            arrow.alpha = (l * 255).toInt()
            Icons.draw(c, "chevron-left", dp(9).toFloat(), h / 2, dp(20).toFloat(), arrow, 2.4f)
        }
        c.restore()
    }

    private companion object {
        val OUT = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }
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

/**
 * The light a button gives off while it's pressed, and for a moment after. Nothing is drawn or asked for when it's
 * gone.
 */
class Glow(private val v: View) {
    private var f = 0f
    private var run: android.animation.ValueAnimator? = null
    private var was = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    fun press(on: Boolean) {
        if (on == was) return
        was = on
        run?.cancel()
        if (Fx.level == "off" || !v.isShown) {
            f = 0f
            v.scaleX = 1f
            v.scaleY = 1f
            return
        }
        run =
            android.animation.ValueAnimator.ofFloat(f, if (on) 1f else 0f).apply {
                duration = if (on) 90 else 320
                interpolator = android.view.animation.DecelerateInterpolator()
                addUpdateListener {
                    f = it.animatedValue as Float
                    val k = 1 - .035f * f
                    v.scaleX = k
                    v.scaleY = k
                    v.invalidate()
                }
                start()
            }
    }

    fun draw(c: Canvas, r: Float) {
        if (f <= .01f) return
        val d = v.context.dp
        val w = v.width.toFloat()
        val h = v.height.toFloat()
        val q = r * d
        p.style = Paint.Style.FILL
        p.shader = RadialGradient(w / 2, h, max(w, h) * .9f, Look.fade(look.a, .34f * f), 0, Shader.TileMode.CLAMP)
        c.drawRoundRect(0f, 0f, w, h, q, q, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.6f * d
        p.color = Look.fade(look.a, f)
        c.drawRoundRect(d, d, w - d, h - d, q, q, p)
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
