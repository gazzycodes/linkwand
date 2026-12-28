package com.uruj.sidekick.core

import kotlin.math.abs
import kotlin.math.sqrt

enum class Hold { FLAT, LEAN, UP }

/** How the phone is held, from gravity alone. It has to stay that way for a moment, so nothing flips by accident. */
class Posture(private val settle: Long = 550) {
    var now: Hold? = null; private set
    private var next: Hold? = null; private var since = 0L
    /** Gravity in the phone's own directions: x right, y up, z out of the screen. Answers a new hold once it's sure. */
    fun feel(x: Float, y: Float, z: Float, ms: Long): Hold? {
        val g = sqrt(x * x + y * y + z * z); if (g < 7f || g > 12.5f) { since = ms; return null }
        val h = when {
            z / g > (if (now == Hold.FLAT) 0.95f else 0.975f) -> Hold.FLAT
            // Upright like taking a photo: hardly any gravity through the screen, in either direction.
            abs(z / g) < (if (now == Hold.UP) 0.36f else 0.22f) && y / g > 0.75f -> Hold.UP
            else -> Hold.LEAN
        }
        if (h != next) { next = h; since = ms }
        if (h != now && ms - since >= (if (h == Hold.UP) settle + 200 else settle)) { now = h; return h }
        return null
    }
    fun reset() { now = null; next = null }
}

/** Moves the pointer by turning the phone in the air. Turning left goes left however the phone is rolled in the hand. */
class Tilt(var speed: Float = 1f, var still: Float = STILL, var steady: Float = 0f) {
    private var gx = 0f; private var gy = 0f; private var gz = 9.8f; private var rx = 0f; private var ry = 0f; private var sx = 0f; private var sy = 0f
    fun gravity(x: Float, y: Float, z: Float) { gx += (x - gx) * 0.2f; gy += (y - gy) * 0.2f; gz += (z - gz) * 0.2f }
    /** Turning in radians a second around the phone's x, y and z, over [s] seconds. Answers eighths of a pixel. */
    fun turn(wx: Float, wy: Float, wz: Float, s: Float): Pair<Int, Int> {
        val g = sqrt(gx * gx + gy * gy + gz * gz).coerceAtLeast(1f); val ux = gx / g; val uy = gy / g; val uz = gz / g
        val yaw = wx * ux + wy * uy + wz * uz
        // The level direction to the right of where the top of the phone points.
        var ax = uz; var az = -ux; val n = sqrt(ax * ax + az * az); if (n < 0.2f) { ax = 1f; az = 0f } else { ax /= n; az /= n }
        val pitch = wx * ax + wz * az
        val quick = (sqrt(yaw * yaw + pitch * pitch) / 1.5f).coerceAtMost(1f); val q = 0.6f / (1 + 4 * steady * (1 - quick)); sx += (-yaw - sx) * q; sy += (-pitch - sy) * q
        val v = sqrt(sx * sx + sy * sy); if (v < still) return 0 to 0
        // Tiny shakes are held back, wide turns go further.
        val k = speed * 950f * 8 * s * ((v - still) / v) * (0.7f + 0.9f * (v / (v + 1.2f)))
        rx += sx * k; ry += sy * k; val x = rx.toInt(); val y = ry.toInt(); rx -= x; ry -= y; return x to y
    }
    fun reset() { rx = 0f; ry = 0f; sx = 0f; sy = 0f }
    /** Turning slower than this, in radians a second, counts as holding still. */
    companion object { const val STILL = 0.018f }
}
