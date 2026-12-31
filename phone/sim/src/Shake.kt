package com.urujlabs.linkwand.sim

import com.urujlabs.linkwand.core.*
import java.util.Random
import kotlin.math.*

/**
 * A hand that is never still points the camera at a monitor and presses Grab. How often it takes the wrong thing, how
 * restless the light is and how long it takes to hold on, with the magnet and in the way it was before. The markers are
 * found like in `Curve`, noise included.
 */
object Shake {
    class Screen(val name: String, val w: Int, val h: Int, val wide: Double, val r: Double)

    class Things(val name: String, val all: List<Spot>)

    class Out(
        val wrong: Double,
        val none: Double,
        val jumps: Double,
        val lock: Double,
        val worst: Double,
        val ticks: Double,
        val busiest: Int,
        val took: Double,
        val asks: Double = 0.0,
        val left: Double = 0.0,
    )

    private fun things(s: Screen): List<Things> {
        val win = Spot("w", "window", "", s.w * .2, s.h * .1, s.w * .6, s.h * .8)
        val x = win.x + 60
        val y = win.y + 60
        fun l(n: Int, f: (Int) -> Spot) = (0 until n).map(f) + win
        return listOf(
            Things(
                "links in a list, 22 px apart",
                l(30) { Spot("l$it", "link", "", x, y + it * 22, 90.0 + it % 4 * 30, 17.0) },
            ),
            Things(
                "links in a text",
                l(24) { Spot("t$it", "link", "", x + (it * 137) % 500, y + it / 2 * 40, 70.0 + it % 3 * 40, 18.0) },
            ),
            Things("rows of files", l(24) { Spot("f$it", "file", "", x, y + it * 30, 700.0, 29.0) }),
            Things("file icons", l(28) { Spot("i$it", "file", "", x + it % 7 * 120, y + it / 7 * 130, 104.0, 118.0) }),
        )
    }

    /** [shake] says how much the hand trembles, 1 being a usual one. */
    fun run(
        s: Screen,
        t: Things,
        shake: Double,
        pull: Float,
        calm: Float,
        magnet: Boolean,
        n: Int = 300,
        angle: Double = 12.0,
        looks: Boolean = false,
        off: Double = 0.0,
        far: Double = .75,
        cold: Boolean = false,
    ): Out {
        val rnd = Random(11)
        var asks = 0
        var left = 0
        val marks = Curve.marks(s.w, s.h)
        var took = 0.0
        var wrong = 0
        var none = 0
        var jumps = 0
        var held = 0.0
        val locks = ArrayList<Double>()
        var ticks = 0
        var busiest = 0
        val small = t.all.filter { it.small }
        val known = HashMap<Int, Double>()
        if (!cold)
            run {
                val c = Curve.Shot(s.w, s.h, s.wide, s.r, s.wide * 1.6, 5.0, 4.0, s.w / 2.0, s.h / 2.0)
                Aimer(marks, known).see(Curve.seen(marks, c, rnd))
            }
        repeat(n) { k ->
            val goal = small[rnd.nextInt(small.size)]
            val gx = goal.x + goal.w / 2
            val gy = goal.y + goal.h / 2
            val dist = far
            val yaw = (rnd.nextDouble() * 2 - 1) * angle
            val pitch = (rnd.nextDouble() * 2 - 1) * 8
            // One dp on the phone is about .13 degrees of the camera's view.
            val dp = dist * Math.toRadians(.13) / (s.wide / s.w)
            val sx = gx + (rnd.nextDouble() * 2 - 1) * 60 * dp
            val sy = gy + (rnd.nextDouble() * 2 - 1) * 60 * dp
            var ex = rnd.nextGaussian() * .7 * dp
            var ey = rnd.nextGaussian() * .7 * dp
            val bx = rnd.nextGaussian() * off * dp
            val by = rnd.nextGaussian() * off * dp
            val aimer = Aimer(marks, if (cold) HashMap() else known)
            var loose = off
            val m = Magnet(pull, calm)
            var dx = 0.0
            var dy = 0.0
            var tx = 0.0
            var ty = 0.0
            val ph = rnd.nextDouble() * 6
            val f = 7 + 4 * rnd.nextDouble()
            var before: String? = null
            var lock = -1.0
            var lx = sx
            var ly = sy
            var press: Triple<Spot?, Double, Double>? = null
            val felt = ArrayList<Double>()
            val move = .45
            var down = move + .7 + .5 * rnd.nextDouble()
            if (looks) down = move + 2.5
            var right = 0.0
            var fixed = 0.0
            var ms = 0.0
            var i = 0
            while (ms < down + .08) {
                val dt = .033 + .004 * rnd.nextGaussian()
                ms += dt
                i++
                val q = (ms / move).coerceIn(0.0, 1.0)
                val e = q * q * q * (10 - 15 * q + 6 * q * q)
                dx += (-dx * .8 + rnd.nextGaussian() * 1.6 * shake / sqrt(dt) * .8) * dt
                dy += (-dy * .8 + rnd.nextGaussian() * 1.6 * shake / sqrt(dt) * .8) * dt
                tx = sin(ms * 2 * PI * f + ph) * .9 * shake + rnd.nextGaussian() * .3 * shake
                ty = cos(ms * 2 * PI * f * 1.07 + ph) * .9 * shake + rnd.nextGaussian() * .3 * shake
                // Pressing the button pushes the phone.
                val jolt = if (ms > down - .02) 4 * sin(((ms - down + .02) / .1).coerceIn(0.0, 1.0) * PI) else 0.0
                lx = sx + (gx + ex - sx) * e + (dx + tx) * dp
                ly = sy + (gy + ey - sy) * e + (dy + ty + jolt) * dp
                val c = Curve.Shot(s.w, s.h, s.wide, s.r, dist, yaw, pitch, lx, ly)
                val v = aimer.see(Curve.seen(marks, c, rnd))
                if (v == null) continue
                loose = off + looseOf(v)
                val (ax, ay) = v.face.into(640.0, 480.0).let { it.first + bx to it.second + by }
                lx = ax
                ly = ay
                val now: String?
                if (magnet) {
                    if (press == null && ms >= down) {
                        press = m.meant((ms * 1000).toLong())
                    }
                    val fe = m.see((ms * 1000).toLong() + 1, ax, ay, dp, t.all)
                    if (fe != Magnet.Feel.NONE) {
                        ticks++
                        felt += ms
                    }
                    now = m.on?.key
                    if (m.firm && lock < 0 && ms > move * .8 && m.on?.key == goal.key) lock = ms - move
                } else now = small.minByOrNull { it.far(ax, ay) }?.key
                // Someone who looks at what is lit moves on a little when it is the wrong one, a third of a second
                // later, and presses once it is right.
                if (looks && ms < down) {
                    val o = m.on
                    if (o?.key == goal.key) right += dt else right = 0.0
                    if (right > .3) down = ms + .02
                    if (ms > move + .3 && ms - fixed > .33 && o != null && o.key != goal.key) {
                        fixed = ms
                        ex += (gx - o.x - o.w / 2).coerceIn(-4 * dp, 4 * dp) * .7
                        ey += (gy - o.y - o.h / 2).coerceIn(-4 * dp, 4 * dp) * .7
                    }
                }
                if (ms > move + .15 && ms < down) {
                    held += dt
                    if (before != null && now != before) jumps++
                }
                before = now
            }
            // Before, what lay nearest under the aim was taken when the finger came up.
            val got =
                if (magnet) press?.first else small.minByOrNull { it.far(lx, ly) }?.takeIf { it.far(lx, ly) <= 34 }
            took += down - move
            val doubt = magnet && press?.let { (o, px, py) -> rival(o, px, py, dp, t.all, loose) } == true
            if (doubt) asks++
            if (got == null || !got.small) none++
            else if (got.key != goal.key) {
                wrong++
                if (!doubt) left++
            }
            if (lock >= 0) locks += lock
            for (a in felt) busiest = max(busiest, felt.count { it >= a && it < a + 1 })
        }
        locks.sort()
        return Out(
            wrong * 100.0 / n,
            none * 100.0 / n,
            jumps / held,
            if (locks.isEmpty()) -1.0 else locks[locks.size / 2] * 1000,
            if (locks.isEmpty()) -1.0 else locks[locks.size * 9 / 10] * 1000,
            ticks.toDouble() / n,
            busiest,
            took / n,
            asks * 100.0 / n,
            left * 100.0 / n,
        )
    }

    private fun looseOf(v: Aimer.View) = v.loose

    private fun rival(o: Spot?, x: Double, y: Double, dp: Double, all: List<Spot>, loose: Double) =
        Magnet.rivals(o, x, y, dp, all, loose).isNotEmpty()

    /**
     * What the usual setting must reach. The numbers it had when it was made leave some room, so only something really
     * worse fails.
     */
    fun check() {
        // A menu as many pages have one, 36 pixels a line, seen from the chair and from close by.
        for (s in listOf(SCREENS[0], Screen("curved 34 inch, 1500R", 3440, 1440, .8, 1.5))) for ((far, most) in
            listOf(.75 to 15.0, .45 to 4.0, .3 to 2.0)) {
            val l =
                (0 until 25).flatMap {
                    listOf(
                        Spot("a$it", "link", "", 90.0, 200.0 + it * 36, 190.0, 20.0),
                        Spot("b$it", "link", "", s.w * .58, 200.0 + it * 36, 230.0, 20.0),
                    )
                } + Spot("w", "window", "", 0.0, 0.0, s.w.toDouble(), s.h.toDouble())
            val a = run(s, Things("a menu", l), 1.0, Knob.PULL.usual, Knob.SHAKE.usual, true, far = far)
            check(
                "${s.name}, a menu from $far m: hardly ever the wrong line, and it seldom asks",
                a.left <= 1.5 && a.asks <= most,
                "wrong %.1f%% of the time without asking, now %.1f%%, asks in %.1f%%".format(a.wrong, a.left, a.asks),
            )
        }
        for (s in SCREENS) for (t in things(s)) {
            val a = run(s, t, 1.0, Knob.PULL.usual, Knob.SHAKE.usual, false)
            val b = run(s, t, 1.0, Knob.PULL.usual, Knob.SHAKE.usual, true)
            val c = run(s, t, 1.0, Knob.PULL.usual, Knob.SHAKE.usual, true, looks = true)
            val f = "%.1f"
            check(
                "${s.name}, ${t.name}: calm, right and quick with a usual hand",
                b.jumps <= .4 && b.wrong <= a.wrong + 1 && c.wrong <= 2 && b.lock in 1.0..300.0 && b.busiest <= 6,
                "jumps a second ${f.format(a.jumps)}, now ${f.format(b.jumps)}; wrong ${f.format(a.wrong)}%, now " +
                    "${f.format(b.wrong)}% without looking and ${f.format(c.wrong)}% when looking at the light; held " +
                    "firmly after ${b.lock.toInt()} ms; at most ${b.busiest} ticks in a second",
            )
        }
        for (sh in listOf(2.0)) for (s in SCREENS.take(2)) for (t in things(s).take(3)) {
            val a = run(s, t, sh, .5f, .4f, false)
            val c = run(s, t, sh, .85f, .8f, true, looks = true)
            check(
                "${s.name}, ${t.name}: a hand that shakes twice as much, on Calm",
                c.wrong <= 4 && c.jumps < a.jumps / 5 + .05,
                "wrong %.0f%%, now %.1f%%; jumps a second %.1f, now %.1f".format(a.wrong, c.wrong, a.jumps, c.jumps),
            )
        }
    }

    val SCREENS =
        listOf(
            Screen("flat 27 inch", 2560, 1440, .597, 0.0),
            Screen("curved 34 inch, 1800R", 3440, 1440, .8, 1.8),
            Screen("curved 49 inch, 1000R", 5120, 1440, 1.19, 1.0),
        )

    fun brief(pull: Float, calm: Float) {
        for (sh in listOf(.5, 1.0, 2.0)) {
            val l = SCREENS.flatMap { s ->
                things(s).filter { "icons" !in it.name && "text" !in it.name }.map { run(s, it, sh, pull, calm, true) }
            }
            val e = SCREENS.flatMap { s ->
                things(s)
                    .filter { "icons" !in it.name && "text" !in it.name }
                    .map { run(s, it, sh, pull, calm, true, looks = true) }
            }
            println(
                "      looking: wrong %.1f%% after %.2f s"
                    .format(e.map { it.wrong }.average(), e.map { it.took }.average())
            )
            println(
                "pull %.2f calm %.2f shake %.1f  wrong %.1f%%  jumps/s %.2f  holds %.0f, 90%% %.0f ms"
                    .format(
                        pull,
                        calm,
                        sh,
                        l.map { it.wrong }.average(),
                        l.map { it.jumps }.average(),
                        l.map { it.lock }.average(),
                        l.map { it.worst }.average(),
                    )
            )
        }
    }

    fun table(pull: Float, calm: Float) {
        for (s in SCREENS) for (t in things(s)) for (sh in listOf(.5, 1.0, 2.0)) {
            val a = run(s, t, sh, pull, calm, false)
            val b = run(s, t, sh, pull, calm, true)
            println(
                ("%-22s %-28s shake %.1f  wrong %3.0f%% -> %3.0f%%  none %3.0f%% -> %3.0f%%  jumps/s %4.1f -> " +
                        "%4.1f  holds after %3.0f (90%%: %3.0f) ms  ticks %.1f, at most %d in a second")
                    .format(
                        s.name,
                        t.name,
                        sh,
                        a.wrong,
                        b.wrong,
                        a.none,
                        b.none,
                        a.jumps,
                        b.jumps,
                        b.lock,
                        b.worst,
                        b.ticks,
                        b.busiest,
                    )
            )
        }
    }
}
