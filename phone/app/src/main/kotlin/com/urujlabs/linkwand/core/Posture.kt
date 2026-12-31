package com.urujlabs.linkwand.core

import kotlin.math.acos
import kotlin.math.sqrt

enum class Hold {
    FLAT,
    LEAN,
    UP,
}

/**
 * How the phone is held, from gravity alone. Made to be hard to fool: between two ways of holding it lies a wide
 * stretch where nothing changes, and each way has a sign of its own. Lying down means lying still, as only a table or a
 * cushion does. Held up means it was raised just now, not that somebody has been holding it upright all along. And for
 * a while after a finger was at work, nothing counts.
 */
class Posture {
    var now: Hold? = null
        private set

    private var next: Hold? = null
    private var since = 0L
    private var quiet = 0L
    private var lowAt = -1L
    private var calmAt = 0L
    private var cx = 0f
    private var cy = 0f
    private var cz = 0f
    private var last = 0L

    /** The last half second: time and gravity's direction. */
    private val past = ArrayDeque<FloatArray>()
    private val when0 = ArrayDeque<Long>()

    /** A finger or the pointer was at work: how the phone moves right after it means nothing. */
    fun touched(ms: Long) {
        quiet = ms + QUIET
        next = null
        lowAt = -1
    }

    /** Gravity in the phone's own directions: x right, y up, z out of the screen. Answers a new hold once it's sure. */
    fun feel(x: Float, y: Float, z: Float, ms: Long): Hold? {
        val g = sqrt(x * x + y * y + z * z)
        val gap = ms - last > 400
        last = ms
        if (g < 7f || g > 12.5f || gap) {
            next = null
            calmAt = ms
            cx = x
            cy = y
            cz = z
            past.clear()
            when0.clear()
            if (g < 7f || g > 12.5f) return null
        }
        // Still: within less than a degree of where it was a second ago.
        if (sqrt((x - cx) * (x - cx) + (y - cy) * (y - cy) + (z - cz) * (z - cz)) / g > STILL) {
            calmAt = ms
            cx = x
            cy = y
            cz = z
        }
        // Many phones reckon gravity a little late and creep towards it. As good as level, that is lying down too: no
        // hand holds a phone like that.
        past.addLast(floatArrayOf(x, y, z))
        when0.addLast(ms)
        while (when0.size > 2 && ms - when0[1] >= REST) {
            past.removeFirst()
            when0.removeFirst()
        }
        val rests =
            ms - when0.first() >= REST &&
                past.all {
                    sqrt((x - it[0]) * (x - it[0]) + (y - it[1]) * (y - it[1]) + (z - it[2]) * (z - it[2])) / g <= ROUGH
                }
        val tip = Math.toDegrees(acos((z / g).coerceIn(-1f, 1f)).toDouble()).toFloat()
        val up = y / g > .8f
        if (tip < 62) lowAt = ms
        val h =
            when {
                now == null ->
                    when {
                        tip < 14 -> Hold.FLAT
                        up && tip in 78f..102f -> Hold.UP
                        else -> Hold.LEAN
                    }
                tip < 10 && ms - calmAt >= 900 || tip < 5.5f && rests -> Hold.FLAT
                up && tip in 80f..100f && (next == Hold.UP || lowAt >= 0 && ms - lowAt < RAISE) -> Hold.UP
                now == Hold.FLAT && tip in 30f..70f || now == Hold.UP && tip in 25f..60f -> Hold.LEAN
                else -> now!!
            }
        if (ms < quiet) {
            next = null
            return null
        }
        if (h != next) {
            next = h
            since = ms
        }
        if (
            h != now &&
                ms - since >=
                    when {
                        now == null -> 400
                        h == Hold.UP -> 1100
                        h == Hold.FLAT -> 300
                        else -> 900
                    }
        ) {
            now = h
            return h
        }
        return null
    }

    fun reset() {
        now = null
        next = null
        quiet = 0
        lowAt = -1
    }

    companion object {
        const val QUIET = 2500L
        private const val RAISE = 1300L
        private const val STILL = .014f
        private const val ROUGH = .044f
        private const val REST = 450L
    }
}

/**
 * Moves the pointer by turning the phone in the air. Turning left goes left however the phone is rolled in the hand.
 */
class Tilt(var speed: Float = 1f, var still: Float = STILL, var steady: Float = 0f) {
    private var gx = 0f
    private var gy = 0f
    private var gz = 9.8f
    private var rx = 0f
    private var ry = 0f
    private var sx = 0f
    private var sy = 0f

    fun gravity(x: Float, y: Float, z: Float) {
        gx += (x - gx) * 0.2f
        gy += (y - gy) * 0.2f
        gz += (z - gz) * 0.2f
    }

    /** Turning in radians a second around the phone's x, y and z, over [s] seconds. Answers eighths of a pixel. */
    fun turn(wx: Float, wy: Float, wz: Float, s: Float): Pair<Int, Int> {
        val g = sqrt(gx * gx + gy * gy + gz * gz).coerceAtLeast(1f)
        val ux = gx / g
        val uy = gy / g
        val uz = gz / g
        val yaw = wx * ux + wy * uy + wz * uz
        // The level direction to the right of where the top of the phone points.
        var ax = uz
        var az = -ux
        val n = sqrt(ax * ax + az * az)
        if (n < 0.2f) {
            ax = 1f
            az = 0f
        } else {
            ax /= n
            az /= n
        }
        val pitch = wx * ax + wz * az
        val quick = (sqrt(yaw * yaw + pitch * pitch) / 1.5f).coerceAtMost(1f)
        val q = 0.6f / (1 + 4 * steady * (1 - quick))
        sx += (-yaw - sx) * q
        sy += (-pitch - sy) * q
        val v = sqrt(sx * sx + sy * sy)
        if (v < still) return 0 to 0
        // Tiny shakes are held back, wide turns go further.
        val k = speed * 950f * 8 * s * ((v - still) / v) * (0.7f + 0.9f * (v / (v + 1.2f)))
        rx += sx * k
        ry += sy * k
        val x = rx.toInt()
        val y = ry.toInt()
        rx -= x
        ry -= y
        return x to y
    }

    fun reset() {
        rx = 0f
        ry = 0f
        sx = 0f
        sy = 0f
    }

    /** Turning slower than this, in radians a second, counts as holding still. */
    companion object {
        const val STILL = 0.018f
    }
}
