package com.urujlabs.linkwand.core

/**
 * Point to grab: finds the PC's markers in a camera picture and works out which spot on the monitor the phone points
 * at. A marker is 8 by 8 squares: a light ring, a dark ring, and 4 by 4 squares that say which marker it is.
 */
object Marks {
    /**
     * Marker n belongs to monitor n / 8. All turns of all of them differ in at least 5 squares. The PC has the same
     * list.
     */
    val CODES =
        intArrayOf(
            0xDE8C,
            0xA520,
            0x2EE1,
            0x23A7,
            0x669D,
            0x083D,
            0x1506,
            0xD3F9,
            0xC73B,
            0x630E,
            0xAED4,
            0x5457,
            0xF3B6,
            0xD122,
            0x2647,
            0x98C5,
            0x10DC,
            0xB703,
            0xBD8E,
            0xB280,
            0x4561,
            0x575C,
            0xC2D6,
            0x3B9F,
            0xF041,
            0x6BEC,
            0xEDA9,
            0x492B,
            0x8A7B,
            0x2E1B,
            0x29D9,
            0x46EE,
        )

    fun light(id: Int, x: Int, y: Int) =
        when {
            x == 0 || y == 0 || x == 7 || y == 7 -> true
            x == 1 || y == 1 || x == 6 || y == 6 -> false
            else -> CODES[id] shr (15 - ((y - 2) * 4 + (x - 2))) and 1 == 1
        }

    fun turn(c: Int): Int {
        var v = 0
        for (y in 0..3) for (x in 0..3) v = v shl 1 or (c shr (15 - ((3 - x) * 4 + y)) and 1)
        return v
    }

    private val turned =
        Array(4) { t ->
            IntArray(CODES.size) {
                var c = CODES[it]
                repeat(t) { c = turn(c) }
                c
            }
        }

    /** Which marker these 16 squares are and how it's turned, allowing one wrong square. */
    fun find(c: Int): Pair<Int, Int>? {
        for (t in 0..3) for (i in CODES.indices) if (Integer.bitCount(turned[t][i] xor c) <= 1) return i to t
        return null
    }
}

/**
 * One marker in the picture. [corners] are the outer corners of its dark ring, starting at the marker's own top left.
 */
class Seen(val id: Int, val corners: DoubleArray)

/** Where the PC put a marker: the dark ring's square, in pixels of its monitor. */
class Mark(val id: Int, val monitor: Int, val x: Double, val y: Double, val side: Double)
