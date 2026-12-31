package com.urujlabs.linkwand.sim

import com.urujlabs.linkwand.core.*
import kotlin.math.*

/**
 * The first moment of a slide on the Pad: finger down, a short rest, then off in eight directions, slowly to fast, with
 * touches as real screens report them at 60, 120 and 144 a second. Each step the PC would get is looked at.
 */
object Setoff {
    /** [with] came in one piece with it, after the phone was busy. */
    class Touch(val t: Long, val x: Float, val y: Float, val with: List<Touch> = emptyList())

    /**
     * [speed] in dp a second. A finger needs a moment to get going, and [late] is how far many screens let it go before
     * they say so, all at once.
     */
    fun touches(
        hz: Int,
        speed: Float,
        angle: Double,
        late: Float,
        rest: Long = 40,
        ms: Long = 700,
        seed: Int = 1,
    ): List<Touch> {
        val r = kotlin.random.Random(seed)
        val out = ArrayList<Touch>()
        var way = 0.0
        var told = false
        var k = 1
        var t = 0.0
        while (t < ms) {
            val dt = 1000.0 / hz
            t = k++ * dt
            if (t > rest) {
                val v = speed / 1000.0 * min(1.0, (t - rest) / 45.0)
                way += v * dt
            }
            if (!told && way < late) continue
            told = true
            val n = (r.nextFloat() - .5f) * .06f
            out.add(
                Touch(t.roundToLong(), (200 + cos(angle) * way).toFloat() + n, (200 + sin(angle) * way).toFloat() - n)
            )
        }
        return out
    }

    /** The steps in pixels along the way and beside it, with their times. */
    class Step(val t: Long, val along: Double, val beside: Double)

    fun steps(
        l: List<Touch>,
        angle: Double,
        feel: Feel = Feel.USUAL,
        missed: Boolean = true,
    ): Pair<List<Step>, List<String>> {
        val p = Pointer(feel.of(Knob.SPEED), feel.of(Knob.BOOST), feel.of(Knob.STEADY))
        val out = ArrayList<Step>()
        val clicks = ArrayList<String>()
        var now = 0L
        val f =
            Fingers(
                object : Fingers.Out {
                    override fun move(dx: Float, dy: Float, ms: Float) {
                        val (x, y) = p.move(dx, dy, ms)
                        out.add(Step(now, (x * cos(angle) + y * sin(angle)) / 8, (y * cos(angle) - x * sin(angle)) / 8))
                    }

                    override fun button(b: Int, down: Boolean) {
                        clicks.add("$now ${if (down) "down" else "up"}")
                    }

                    override fun scroll(dx: Float, dy: Float) {}

                    override fun fling(vx: Float, vy: Float) {}

                    override fun zoom(steps: Int) {}

                    override fun swipe(dir: Char) {}

                    override fun feel() {}
                }
            )
        f.tap = feel.of(Knob.TAP).toLong()
        f.down(0, 200f, 200f, 0)
        for (q in l) {
            if (missed)
                q.with.let { w ->
                    f.missed(intArrayOf(0), w.size, { _, h -> w[h].x }, { _, h -> w[h].y }) { h -> w[h].t }
                }
            while (f.wake in 0..q.t) {
                now = f.wake
                f.tick(f.wake)
            }
            now = q.t
            f.move(intArrayOf(0), floatArrayOf(q.x), floatArrayOf(q.y), q.t)
        }
        f.up(0, (l.lastOrNull()?.t ?: 0) + 8)
        return out to clicks
    }

    /** What each step would be with nothing held back: the finger's own way with today's speeds. */
    private fun plain(l: List<Touch>, angle: Double): Map<Long, Double> {
        val p = Pointer()
        return l.zipWithNext().associate { (a, b) ->
            val (x, y) = p.move(b.x - a.x, b.y - a.y, (b.t - a.t).coerceAtLeast(1).toFloat())
            b.t to (x * cos(angle) + y * sin(angle)) / 8
        }
    }

    fun run() {
        val bad = ArrayList<String>()
        val first = HashMap<Pair<Int, Int>, Double>()
        val waits = HashMap<Int, Long>()
        var same = 0
        var off = 0
        var worst = 0.0
        for (hz in listOf(60, 120, 144)) for (speed in listOf(16, 40, 100, 300, 900)) for (dir in 0..7) for (late in
            listOf(0f, 1.5f, 3f)) {
            val a = dir * PI / 4
            val l = touches(hz, speed.toFloat(), a, late, seed = dir + 1)
            val (s, c) = steps(l, a)
            val name = "$hz Hz, $speed dp a second, direction $dir, screen late by $late"
            if (c.isNotEmpty()) {
                bad += "$name: $c"
                continue
            }
            val m = s.filter { it.along != 0.0 || it.beside != 0.0 }
            if (m.isEmpty()) {
                bad += "$name: never moved"
                continue
            }
            val full = plain(l, a)
            val go = s.first().t - 1000 / hz
            val steady = full.values.toList().takeLast(12).average()
            first.merge(hz to speed, s.first().along, ::maxOf)
            waits.merge(speed, m.first().t - 40, ::maxOf)
            worst = max(worst, m.maxOf { abs(it.beside) })
            // Growing, never a leap: it takes at least 50 ms to full speed, so no step may be longer than the one
            // before by more than that share of a full one.
            val leap = 1000.0 / hz / 50
            var before = 0.0
            for (q in s.takeWhile { it.t < go + 110 }) {
                if (q.along - before > steady * leap + .5)
                    bad += "$name: from %.1f to %.1f px at ${q.t} ms, full is %.1f".format(before, q.along, steady)
                if (q.along < before * .55 - .8) bad += "$name: falls from %.1f to %.1f".format(before, q.along)
                before = q.along
            }
            // And from then on every step is what it always was.
            for (q in s) if (q.t > go + Fingers.RAMP + 1000 / hz) {
                if (abs(q.along - (full[q.t] ?: 0.0)) <= .26) same++ else off++
            }
        }
        check(
            "eight directions, five speeds, three screens: each start grows from nothing",
            bad.isEmpty(),
            "${bad.size}: ${bad.take(5)}",
        )
        check(
            "the longest first step",
            first.values.max() < 6.0,
            first.entries.sortedWith(compareBy({ it.key.first }, { it.key.second })).joinToString {
                "${it.key.first} Hz at ${it.key.second}: %.1f px".format(it.value)
            },
        )
        check("after that the speeds are what they were", off == 0, "$same steps the same, $off not")
        check("straight ahead from the first step on", worst < 1.0, "%.2f px beside".format(worst))
        check(
            "no long wait",
            waits[16]!! < 330 && waits[40]!! < 230 && waits[100]!! < 110 && waits[300]!! < 80,
            "from the finger's start to the pointer's: ${waits.toSortedMap()}",
        )
        // A finger that sets off slowly, from the moment it touches: how long the pointer stands still, or whether
        // resting picks something up instead.
        val still =
            listOf(4, 6, 8, 10, 12, 16, 24, 40, 100).associateWith { v ->
                (0..7)
                    .map { d ->
                        val a = d * PI / 4
                        val l =
                            (1..125).map { k ->
                                Touch(
                                    k * 8L,
                                    (200 + cos(a) * v * k * .008).toFloat(),
                                    (200 + sin(a) * v * k * .008).toFloat(),
                                )
                            }
                        val (s, c) = steps(l, a)
                        if (c.isNotEmpty()) -1L else s.firstOrNull { it.along != 0.0 || it.beside != 0.0 }?.t ?: 9999L
                    }
                    .let { if (-1L in it) -1L else it.max() }
            }
        check(
            "a slow finger: still for a third of a second at most, and even at 4 dp a second it moves instead of " +
                "picking up",
            still.filterKeys { it >= 6 }.values.all { it in 0..333 } && still[4]!! in 0..419,
            still.entries.joinToString {
                "${it.key} dp a second: ${if (it.value < 0) "picks up instead" else "${it.value} ms"}"
            },
        )
        // A pixel or two, right after touching.
        val near =
            (0..7).map { d ->
                val a = d * PI / 4
                val l = ArrayList<Touch>()
                var w = 0.0
                var t = 0L
                while (w < 4.0) {
                    t += 8
                    if (t > 60) w += .008 * 8
                    l.add(Touch(t, (200 + cos(a) * w).toFloat(), (200 + sin(a) * w).toFloat()))
                }
                steps(l, a).let { (s, c) -> s.sumOf { it.along } to c.size }
            }
        check(
            "a nudge of 4 dp in half a second: a pixel or two",
            near.all { it.first in .8..3.4 && it.second == 0 },
            near.map { "%.1f".format(it.first) },
        )
        // The same small nudge while the phone is busy for a moment, at every moment of it: what the screen saw
        // meanwhile comes in one piece with the next touch.
        val whole =
            (1..55).map { k ->
                val w = max(0L, k * 8L - 40) * .01
                Touch(k * 8L, (200 + w).toFloat(), 200f)
            }
        val usual = steps(whole, 0.0).first.sumOf { it.along }
        fun busy(from: Long, ms: Long): List<Touch> {
            val hit = whole.filter { it.t >= from && it.t < from + ms }
            val rest = whole - hit.toSet()
            if (hit.isEmpty()) return whole
            val next = rest.firstOrNull { it.t >= from + ms }
            val last = next ?: hit.last()
            return rest.filter { it.t < from } +
                Touch(last.t, last.x, last.y, if (next != null) hit else hit.dropLast(1)) +
                rest.filter { it.t > last.t }
        }
        for (ms in listOf(50L, 100L, 150L, 200L, 300L)) {
            fun least(missed: Boolean) =
                (8L..430L step 8).minOf { from -> steps(busy(from, ms), 0.0, missed = missed).first.sumOf { it.along } }
            val now = least(true)
            check(
                "a nudge loses nothing when the phone is busy for $ms ms",
                now >= usual - .3,
                "%.1f px at least, %.1f px undisturbed, %.1f px if only the last touch counted"
                    .format(now, usual, least(false)),
            )
        }
        // Nothing that isn't a slide moves the pointer.
        val r = kotlin.random.Random(5)
        var moved = 0
        var clicked = 0
        repeat(400) {
            val ms = 40L + r.nextLong(150)
            val dx = r.nextFloat() * 6 - 3
            val dy = r.nextFloat() * 6 - 3
            val l = (1..(ms / 8).toInt()).map { k -> Touch(k * 8L, 200 + dx * k * 8 / ms, 200 + dy * k * 8 / ms) }
            val (s, c) = steps(l, 0.0)
            if (s.isNotEmpty()) moved++
            if (c.size == 1) clicked++
        }
        check(
            "400 taps with a rolling finger: each clicks, none moves the pointer",
            moved == 0 && clicked == 400,
            "$moved moved, $clicked clicked",
        )
        var picked = 0
        repeat(200) {
            val l =
                (1..70).map { k ->
                    val q = 1 - exp(-k / 6.0)
                    Touch(
                        k * 8L,
                        (200 + 1.8 * q + (r.nextFloat() - .5) * .5).toFloat(),
                        (200 - 1.1 * q + (r.nextFloat() - .5) * .5).toFloat(),
                    )
                }
            val (s, c) = steps(l, 0.0)
            if (s.isEmpty() && c.firstOrNull() == "420 down") picked++
        }
        check(
            "200 resting fingers that settle and tremble: each picks up, none moves the pointer",
            picked == 200,
            picked,
        )
        for (feel in Feel.entries) {
            val l = touches(120, 40f, 0.0, 1.5f)
            val (s, c) = steps(l, 0.0, feel)
            check(
                "${feel.title}: it sets off gently too",
                s.isNotEmpty() && s.first().along < 1.0 && c.isEmpty(),
                "${s.take(6).map { "%.2f".format(it.along) }} $c",
            )
        }
    }
}
