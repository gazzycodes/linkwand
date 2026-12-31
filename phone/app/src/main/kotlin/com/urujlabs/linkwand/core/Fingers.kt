package com.urujlabs.linkwand.core

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Reads fingers on the trackpad the way a good laptop does. All distances in dp, all times in ms. The view feeds it
 * touches and calls [tick] at the time [wake] asks for.
 */
class Fingers(private val out: Out) {
    interface Out {
        fun move(dx: Float, dy: Float, ms: Float)

        fun button(b: Int, down: Boolean)

        /** Fingers moved together by this much. */
        fun scroll(dx: Float, dy: Float)

        fun fling(vx: Float, vy: Float)

        /** Positive to make larger. */
        fun zoom(steps: Int)

        fun swipe(dir: Char)

        fun feel()
    }

    var tapping = true
    var three = true
    var pinch = true
    var tap = TAP
    var width = 400f

    /** When [tick] should be called, or -1. */
    var wake = -1L
        private set

    val busy
        get() = f.isNotEmpty() || held || again || upAt >= 0

    private class F(val id: Int, var x: Float, var y: Float) {
        val x0 = x
        val y0 = y
        var lx = x
        var ly = y
    }

    private val f = ArrayList<F>()
    private var most = 0
    private var start = 0L
    private var last = 0L
    private var moved = false
    private var mode = ' '
    private var held = false
    private var upAt = -1L
    private var again = false
    private var vx = 0f
    private var vy = 0f
    private var gap = 0f
    private var gap0 = 0f
    private var done = false
    private var rail = false

    /** When the pointer set off, and where the finger was once it had settled on the glass. */
    private var off = 0L
    private var ax = Float.NaN
    private var ay = 0f

    fun down(id: Int, x: Float, y: Float, t: Long) {
        if (f.isEmpty()) {
            most = 0
            start = t
            moved = false
            mode = ' '
            done = false
            vx = 0f
            vy = 0f
            rail = x > width - RAIL
            ax = Float.NaN
            // The button of a tap is still down: this is a second tap, or the start of a drag.
            again = upAt >= 0
            if (again) upAt = -1
            wake = if (rail) -1 else t + HOLD
        } else {
            if (f.size == 1 && held) {}
            mode = ' '
            wake = -1
            if (again) {
                out.button(0, false)
                again = false
                held = false
            }
        }
        f.add(F(id, x, y))
        most = maxOf(most, f.size)
        last = t
        if (f.size == 2) {
            gap = dist()
            gap0 = gap
        }
        for (k in f) {
            k.lx = k.x
            k.ly = k.y
        }
    }

    private fun dist() = hypot(f[0].x - f[1].x, f[0].y - f[1].y)

    /** All fingers at once. */
    fun move(ids: IntArray, xs: FloatArray, ys: FloatArray, t: Long) {
        if (f.isEmpty()) return
        var dx = 0f
        var dy = 0f
        for (i in ids.indices) f.firstOrNull { it.id == ids[i] }
            ?.let {
                it.x = xs[i]
                it.y = ys[i]
            }
        for (k in f) {
            dx += k.x - k.lx
            dy += k.y - k.ly
        }
        dx /= f.size
        dy /= f.size
        val ms = (t - last).coerceAtLeast(1).toFloat()
        if (!moved && (f.any { hypot(it.x - it.x0, it.y - it.y0) > SLOP } || soft(t))) {
            moved = true
            off = t
            wake = -1
            if (again && f.size == 1) {
                held = true
                again = false
            }
            for (k in f) {
                k.lx = k.x
                k.ly = k.y
            }
            last = t
            return
        }
        if (!moved) return
        when {
            f.size == 1 && most == 1 && rail -> {
                out.scroll(0f, dy * 1.6f)
                vy = vy * 0.6f + dy * 1.6f / ms * 0.4f
            }
            // From standing still to the finger's own speed within a few moments. Without this the first step would be
            // as long as all that follow, which looks like a skip.
            f.size == 1 && most == 1 -> {
                val u = ((t - off) / RAMP).coerceAtMost(1f)
                val k = u * (1.25f - .25f * u) /* evens out that quicker moves also reach further */
                out.move(dx * k, dy * k, ms)
            }
            f.size == 2 && most == 2 -> {
                val g = dist()
                if (mode == ' ') {
                    val c = hypot(f[0].x + f[1].x - f[0].x0 - f[1].x0, f[0].y + f[1].y - f[0].y0 - f[1].y0) / 2
                    if (pinch && abs(g - gap0) > 22 && abs(g - gap0) > c * 1.3f) {
                        mode = 'z'
                        gap = g
                    } else if (c > 7) mode = 's'
                }
                if (mode == 's') {
                    out.scroll(dx, dy)
                    vx = vx * 0.6f + dx / ms * 0.4f
                    vy = vy * 0.6f + dy / ms * 0.4f
                } else if (mode == 'z') {
                    val n = ((g - gap) / 26).toInt()
                    if (n != 0) {
                        out.zoom(n)
                        gap += n * 26
                    }
                }
            }
            f.size == 3 && three && !done -> {
                val sx = f.sumOf { (it.x - it.x0).toDouble() } / 3
                val sy = f.sumOf { (it.y - it.y0).toDouble() } / 3
                if (abs(sx) > 52 || abs(sy) > 52) {
                    done = true
                    out.feel()
                    out.swipe(if (abs(sx) > abs(sy)) if (sx > 0) 'R' else 'L' else if (sy > 0) 'D' else 'U')
                }
            }
        }
        for (k in f) {
            k.lx = k.x
            k.ly = k.y
        }
        last = t
    }

    /**
     * What came in one piece with the touch that follows, because the phone was busy for a moment: [n] earlier ones.
     * They count until the pointer sets off, so that it sets off from the right spot and a small nudge loses nothing.
     */
    fun missed(ids: IntArray, n: Int, x: (Int, Int) -> Float, y: (Int, Int) -> Float, t: (Int) -> Long) {
        var h = 0
        while (h < n && !moved) {
            val k = h++
            tick(t(k))
            move(ids, FloatArray(ids.size) { x(it, k) }, FloatArray(ids.size) { y(it, k) }, t(k))
        }
    }

    /**
     * Too long for a tap already: then the pointer may set off after very little, so that a pixel or two can be
     * reached. Where something is held or about to be dragged, it takes the whole way as ever.
     */
    private fun soft(t: Long): Boolean {
        if (f.size != 1 || most != 1 || rail || again || held || t - start < SETTLED) return false
        val a = f[0]
        if (ax.isNaN()) {
            ax = a.x
            ay = a.y
        }
        return t - start >= tap && (hypot(a.x - ax, a.y - ay) > SOFT || hypot(a.x - a.x0, a.y - a.y0) > SLOP / 2)
    }

    fun up(id: Int, t: Long) {
        f.removeAll { it.id == id }
        for (k in f) {
            k.lx = k.x
            k.ly = k.y
        }
        if (f.isNotEmpty()) {
            if (mode == 's' && t - last < 60) {
                out.fling(vx, vy)
                mode = 'e'
            }
            last = t
            return
        }
        wake = -1
        val quick = t - start < tap
        when {
            held -> {
                out.button(0, false)
                held = false
            }
            // A second tap right after the first: a double click.
            again -> {
                out.button(0, false)
                again = false
                if (quick && !moved) {
                    out.button(0, true)
                    out.button(0, false)
                }
            }
            rail && moved -> if (t - last < 60) out.fling(0f, vy)
            !moved && quick && tapping ->
                when (most) {
                    1 -> {
                        out.feel()
                        out.button(0, true)
                        upAt = t
                        wake = t + AGAIN
                    }
                    2 -> {
                        out.feel()
                        out.button(1, true)
                        out.button(1, false)
                    }
                    3 -> {
                        out.feel()
                        out.button(2, true)
                        out.button(2, false)
                    }
                }
        }
    }

    fun cancel() {
        f.clear()
        if (held || again || upAt >= 0) out.button(0, false)
        held = false
        again = false
        upAt = -1
        wake = -1
    }

    fun tick(t: Long) {
        if (wake < 0 || t < wake) return
        wake = -1
        if (upAt >= 0) {
            out.button(0, false)
            upAt = -1
        }
        // Resting a finger picks things up.
        else if (f.size == 1 && !moved && !held) {
            if (again) again = false else out.button(0, true)
            held = true
            out.feel()
        }
    }

    companion object {
        const val SLOP = 5f
        const val TAP = 220L
        const val AGAIN = 190L
        const val HOLD = 420L
        const val RAIL = 44f
        const val SOFT = .8f
        const val SETTLED = 125L
        const val RAMP = 88f
    }
}
