package com.urujlabs.linkwand.ui

import android.annotation.SuppressLint
import android.graphics.*
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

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
