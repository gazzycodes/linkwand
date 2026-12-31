package com.urujlabs.linkwand.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Something on a monitor that the aim can hold on to, in pixels of that monitor. [atX], [atY] is a place that surely
 * belongs to it.
 */
class Spot(
    val key: String,
    val kind: String,
    val name: String,
    val x: Double,
    val y: Double,
    val w: Double,
    val h: Double,
    val atX: Double = x + w / 2,
    val atY: Double = y + h / 2,
    val url: String = "",
) {
    fun far(px: Double, py: Double) = hypot(max(max(x - px, px - x - w), 0.0), max(max(y - py, py - y - h), 0.0))

    val small
        get() = kind != "window"
}

/**
 * Point to grab with a hand that is never quite still. The aim is calmed first, then it holds on to the nearest thing:
 * it takes hold easily, lets go only when the hand clearly moves on, and doesn't jump between neighbours. All reach is
 * counted in dp on the phone's screen, because that is how far the hand moves, however far away or curved the monitor
 * is.
 */
class Magnet(var pull: Float = .5f, var calm: Float = .4f) {
    /** What there is to feel: another thing is held, it is held firmly, or nothing is held any more. */
    enum class Feel {
        NONE,
        NEW,
        FIRM,
        GONE,
    }

    var x = 0.0
        private set

    var y = 0.0
        private set

    var on: Spot? = null
        private set

    var firm = false
        private set

    /** How fast the aim moves, in dp a second. */
    var speed = 0.0
        private set

    private var last = 0L
    private var since = 0L
    private var vx = 0.0
    private var vy = 0.0
    private var next: String? = null
    private var nextSince = 0L
    private var felt = 0L

    private class Was(val ms: Long, val spot: Spot?, val x: Double, val y: Double, val firm: Boolean)

    private val past = ArrayDeque<Was>()

    /** For how long the same thing has been held, in milliseconds. */
    fun steady(ms: Long) = if (on == null || since == 0L) 0L else ms - since

    fun reset() {
        last = 0
        on = null
        firm = false
        next = null
        past.clear()
        vx = 0.0
        vy = 0.0
        speed = 0.0
    }

    /**
     * The aim is at [ax], [ay] now. One dp on the phone covers [unit] pixels there. [all] is what lies around, windows
     * with the front one first.
     */
    fun see(ms: Long, ax: Double, ay: Double, unit: Double, all: List<Spot>): Feel {
        val u = max(unit, 1e-6)
        val dt = (ms - last) / 1000.0
        if (last == 0L || dt > .5 || hypot(ax - x, ay - y) > 160 * u) {
            x = ax
            y = ay
            vx = 0.0
            vy = 0.0
            speed = 0.0
        } else if (dt > 0) {
            // Slow means aiming, and trembling is taken out. Fast means moving on, and the aim must not lag behind.
            val a = share(1.6, dt)
            vx += a * ((ax - x) / dt / u - vx)
            vy += a * ((ay - y) / dt / u - vy)
            speed = hypot(vx, vy)
            val k = if (calm <= 0) 1.0 else share((6.0 - 5.1 * calm) + speed * (.09 - .05 * calm), dt)
            x += k * (ax - x)
            y += k * (ay - y)
        }
        last = ms
        val best = choose(u, all)
        val old = on
        var feel = Feel.NONE
        if (best?.key != old?.key) {
            // Another one has to stay the better one for a moment, unless nothing is held or the hand is on its way
            // anyway.
            if (best?.key != next) {
                next = best?.key
                nextSince = ms
            }
            if (old == null || !old.small || speed > 60 || ms - nextSince >= (30 + 70 * pull)) {
                on = best
                firm = false
                since = ms
                next = null
                feel = if (best == null) Feel.GONE else Feel.NEW
            }
        } else {
            on = best
            next = null
            if (!firm && best != null && ms - since >= 220 && speed < 45) {
                firm = true
                feel = Feel.FIRM
            }
        }
        past.addLast(Was(ms, on, x, y, firm))
        while (past.size > 1 && ms - past.first().ms > 600) past.removeFirst()
        // While the hand sweeps over many things there is nothing to feel: a tick for each would be a buzz.
        if (feel == Feel.NEW || feel == Feel.GONE) {
            if (speed > 70 || ms - felt < 140) feel = Feel.NONE else felt = ms
        }
        return feel
    }

    private fun share(hz: Double, dt: Double): Double {
        val r = 2 * PI * hz * dt
        return r / (r + 1)
    }

    private fun choose(u: Double, all: List<Spot>): Spot? {
        val win = all.firstOrNull { !it.small && it.far(x, y) == 0.0 }
        if (pull <= 0) return win
        val reach = 3 + 11.0 * pull
        val old = on?.let { o -> all.firstOrNull { it.key == o.key } }
        // Of things the aim is equally close to, the one whose middle is nearer.
        fun d(s: Spot) = s.far(x, y) / u + .12 * min(hypot(s.x + s.w / 2 - x, s.y + s.h / 2 - y) / u, 20.0)
        val near = all.filter { it.small && it.far(x, y) / u <= reach }.minByOrNull(::d)
        if (old != null && old.small && old.far(x, y) / u <= reach * 1.5 + 1) {
            if (near == null || near.key == old.key) return old
            // How much better the new one would be with the aim right on it. Close neighbours give way sooner, or they
            // could never be reached.
            val full = old.far(near.x + near.w / 2, near.y + near.h / 2) / u
            val need = min(1 + 3.0 * pull, full * (.35 + .25 * pull)) * (if (firm) 1.0 else .5)
            return if (old.far(x, y) / u - near.far(x, y) / u > need) near else old
        }
        if (near != null) return near
        // A window's edge is no place to jump to and fro.
        if (
            old != null &&
                !old.small &&
                win != null &&
                win.key != old.key &&
                old.far(x, y) / u < 1.5 * pull &&
                all.indexOf(old) > all.indexOf(win)
        )
            return old
        return win
    }

    /**
     * What was meant when the button was pressed: pressing jolts the phone, so what was held firmly just before counts.
     * Returns the thing, or null with the calmed aim of that moment.
     */
    fun meant(ms: Long): Triple<Spot?, Double, Double> {
        if (past.isEmpty()) return Triple(null, x, y)
        // What was held longest shortly before the finger came down, the latest moments counting most.
        val l = past.filter { ms - it.ms in 60..420 }.ifEmpty { listOf(past.last()) }
        val sum = HashMap<String?, Double>()
        for (w in l) sum[w.spot?.key] =
            (sum[w.spot?.key] ?: 0.0) + 1.0 / (1 + (ms - w.ms) / 200.0) + (if (w.firm) .3 else 0.0)
        val key = sum.maxByOrNull { it.value }?.key
        val back = l.last { it.spot?.key == key }
        return Triple(back.spot, back.x, back.y)
    }

    companion object {
        /**
         * What else could have been meant as well as [held], with the aim at [x], [y]: things that are hardly further
         * away from it. [loose] is how far off the aim itself can be, in dp. Empty means that it is clear, and a grab
         * takes [held] at once.
         */
        fun rivals(held: Spot?, x: Double, y: Double, unit: Double, all: List<Spot>, loose: Double = 0.0): List<Spot> {
            if (held == null || !held.small) return emptyList()
            val room = SURE + loose
            val mine = held.far(x, y) / unit
            // Something small that lies within something larger was aimed at itself, and the larger one is no question
            // then.
            return all.filter {
                    it.small &&
                        it.key != held.key &&
                        (it.url.isEmpty() || it.url != held.url) &&
                        !(it.x <= held.x + 1 &&
                            it.y <= held.y + 1 &&
                            it.x + it.w >= held.x + held.w - 1 &&
                            it.y + it.h >= held.y + held.h - 1) &&
                        it.far(x, y) / unit - mine < room
                }
                .sortedBy { it.far(x, y) }
        }

        /** A hand that aims at one thing doesn't come closer to its neighbour than this, in dp. */
        const val SURE = .8

        /** Things so close together that the hand can hardly tell them apart. */
        fun crowded(x: Double, y: Double, unit: Double, all: List<Spot>): Boolean {
            val l = all.filter { it.small && it.far(x, y) / unit < 12 }
            if (l.size < 2) return false
            val n = l.minByOrNull { it.far(x, y) } ?: return false
            return l.any {
                it.key != n.key &&
                    hypot(it.x + it.w / 2 - n.x - n.w / 2, it.y + it.h / 2 - n.y - n.h / 2).let { d ->
                        min(d, max(abs(it.y - n.y), abs(it.x - n.x)))
                    } / unit < 5
            }
        }
    }
}
