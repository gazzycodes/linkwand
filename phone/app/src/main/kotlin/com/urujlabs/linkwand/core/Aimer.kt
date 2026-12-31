package com.urujlabs.linkwand.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * What the camera sees, turned into places on the PC's monitors. Holds on for a moment when a shaky picture shows
 * nothing.
 */
class Aimer(
    val marks: List<Mark>,
    /** How curved each monitor is, once it is known, and 0 for a flat one. It stays that way. */
    private val curves: MutableMap<Int, Double> = HashMap(),
) {
    /**
     * [loose] is how far off the aim can be, in dp on the phone: from close by one marker has to speak for a large part
     * of the monitor, and more so while nobody knows how that is curved.
     */
    class View(val monitor: Int, val face: Face, val count: Int, val loose: Double = 0.0)

    var view: View? = null
        private set

    private var missed = 0

    /** The markers are out of the picture right now, and [view] is from a moment ago. */
    val stale
        get() = missed > 0

    private val byId = marks.associateBy { it.id }

    /**
     * [w] and [h] are the size of the picture the markers were found in, [zoom] how much closer it is than the lens
     * shows by itself.
     */
    fun see(list: List<Seen>, w: Int = 1280, h: Int = 960, zoom: Double = 1.0): View? {
        val best =
            list
                .filter { byId.containsKey(it.id) }
                .groupBy { byId.getValue(it.id).monitor }
                .maxByOrNull { it.value.size }
        val v = best?.let { (m, s) ->
            val from = DoubleArray(s.size * 8)
            val to = DoubleArray(s.size * 8)
            s.forEachIndexed { i, e ->
                val k = byId.getValue(e.id)
                val c = doubleArrayOf(k.x, k.y, k.x + k.side, k.y, k.x + k.side, k.y + k.side, k.x, k.y + k.side)
                for (j in 0..7) {
                    from[i * 8 + j] = e.corners[j]
                    to[i * 8 + j] = c[j]
                }
            }
            val f = Warp.fit(from, to)
            val b = f?.back()
            if (f == null || b == null) null
            else {
                // One misread marker would bend everything. All corners have to agree.
                var worst = 0.0
                for (i in 0 until from.size / 2) worst =
                    max(
                        worst,
                        hypot(
                            b.x(to[2 * i], to[2 * i + 1]) - from[2 * i],
                            b.y(to[2 * i], to[2 * i + 1]) - from[2 * i + 1],
                        ),
                    )
                // One tiny marker says too little about the rest of the monitor.
                val side = hypot(from[2] - from[0], from[3] - from[1])
                if (s.size == 1 && side < 26 || s.size == 2 && side < 11) null
                else
                    (round(m, s.size, b, from, to, worst, w, h, zoom) ?: if (worst > 9) null else Face.Flat(f, b))
                        ?.let { View(m, it, s.size, loose(s.size, curves[m] != null)) }
            }
        }
        if (v != null) {
            missed = 0
            view = v
        } else if (++missed > 6) view = null
        return view
    }

    private fun loose(n: Int, known: Boolean) =
        when (n) {
            1 -> if (known) 1.0 else 2.5
            2 -> if (known) .4 else 2.5
            3 -> if (known) .2 else 3.0
            else -> .1
        }

    /** The curved view, when the monitor is curved: known from before, or because the markers don't fit a flat one. */
    private fun round(
        m: Int,
        n: Int,
        b: Warp,
        from: DoubleArray,
        to: DoubleArray,
        worst: Double,
        w: Int,
        h: Int,
        zoom: Double,
    ): Face? {
        if (n >= 7 && worst < 1.2 && curves[m] == null) curves[m] = 0.0
        // Few markers leave much open. What is known of phones and monitors anyway then makes the aim several times as
        // exact, on a flat one too.
        val few = n < 4
        val known = if (few) curves[m] ?: 0.0 else curves[m]?.takeIf { it > 0 }
        if (known == null && worst < 1.2) return null
        val of = marks.filter { it.monitor == m }
        val right = of.maxOf { it.x + it.side } + of.minOf { it.x }
        val low = of.maxOf { it.y + it.side } + of.minOf { it.y }
        val (d, off) =
            Dome.fit(
                b,
                from,
                to,
                max(w, h) * zoom,
                right,
                right / 2,
                low / 2,
                w / 2.0,
                h / 2.0,
                if (n < 7) known else null,
            ) ?: return null
        if (off > 4 || off > worst * .7 && known == null) return null
        if (n >= 5 && off < 2.5) {
            val s = if (n >= 7) .2 else .05
            curves[m] =
                if (known == null || n >= 7 && abs(known - d.curve) > .08) d.curve else known * (1 - s) + d.curve * s
        }
        return d
    }
}
