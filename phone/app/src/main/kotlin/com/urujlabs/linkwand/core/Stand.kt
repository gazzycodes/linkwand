package com.urujlabs.linkwand.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/** What the webcam's lens looks at. */
enum class Sight(val word: String) {
    AHEAD("face"),
    DOWN("desk"),
    UP("away"),
}

/**
 * How the phone stands while it's a webcam, from gravity alone: which way is up in the picture, and whether the lens
 * looks ahead, down at the desk, or up at nothing.
 */
class Stand {
    /** How far the phone is turned to the right from its usual upright way, in quarter turns. */
    var turned = 0
        private set

    var sight = Sight.AHEAD
        private set

    private var next = Sight.AHEAD
    private var since = 0L

    /** Gravity in the phone's own directions: x right, y up, z out of the screen. True when something changed. */
    fun feel(x: Float, y: Float, z: Float, front: Boolean, ms: Long): Boolean {
        val g = sqrt(x * x + y * y + z * z)
        if (g < 7f || g > 12.5f) {
            since = ms
            return false
        }
        val down = (if (front) -z else z) / g
        val seen = look(down)
        if (seen != next) {
            next = seen
            since = ms
        }
        var changed = false
        if (seen != sight && ms - since >= if (seen == Sight.UP) 900 else 260) {
            sight = seen
            changed = true
        }
        return turn(x, y, z) || changed
    }

    /** The way back takes less of a tilt than the way there, so it doesn't flicker in between. */
    private fun look(down: Float) =
        when {
            down > (if (sight == Sight.DOWN) 0.52f else 0.76f) -> Sight.DOWN
            down < (if (sight == Sight.UP) -0.8f else -0.93f) -> Sight.UP
            else -> Sight.AHEAD
        }

    private fun turn(x: Float, y: Float, z: Float): Boolean {
        // Lying flat, nothing says which way is up. It stays as it was.
        if (sight != Sight.AHEAD || next != Sight.AHEAD || (x * x + y * y) * 3 < z * z) return false
        val degrees = ((90 - Math.toDegrees(atan2(y, -x).toDouble())) + 360) % 360
        val nearest = (Math.round(degrees / 90) % 4).toInt()
        val off = abs(degrees - nearest * 90).let { minOf(it, 360 - it) }
        if (nearest == turned || off > 30) return false
        turned = nearest
        return true
    }

    /**
     * Quarter turns to the right that make the camera's picture upright. [sensor] is how the camera sits in the phone,
     * in degrees.
     */
    fun upright(sensor: Int, front: Boolean) = ((sensor / 90 + if (front) 4 - turned else turned) % 4 + 4) % 4
}
