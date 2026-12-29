package com.uruj.sidekick.sim

import com.uruj.sidekick.core.*
import java.util.Random
import kotlin.math.*

/** Monitors that aren't flat: how far off the aim is, seen from the front and from the side. Only the geometry, without pictures. */
object Curve {
    /** A place on the monitor in the camera's picture. [r] is the curve's radius in metres, 0 for flat. */
    class Shot(val w: Int, val h: Int, val wide: Double, val r: Double, val dist: Double, yaw: Double, pitch: Double, val lookX: Double, val lookY: Double, fov: Double = 66.0) {
        private val f = 640 / tan(Math.toRadians(fov / 2)); private val a = Math.toRadians(yaw); private val b = Math.toRadians(pitch)
        private fun solid(x: Double, y: Double): DoubleArray { val mm = wide / w; val u = (x - w / 2.0) * mm; val v = (y - h / 2.0) * mm; return if (r == 0.0) doubleArrayOf(u, v, 0.0) else doubleArrayOf(r * sin(u / r), v, -(r - r * cos(u / r))) }
        private val at = solid(lookX, lookY)
        fun see(x: Double, y: Double): Pair<Double, Double> { val q = solid(x, y); val dx = q[0] - at[0]; val dy = q[1] - at[1]; val dz = q[2] - at[2]; val x1 = dx * cos(a) + dz * sin(a); val z1 = -dx * sin(a) + dz * cos(a); val y1 = dy * cos(b) - z1 * sin(b); val z2 = dy * sin(b) + z1 * cos(b) + dist; return f * x1 / z2 + 640 to f * y1 / z2 + 480 }
    }
    fun marks(w: Int, h: Int): List<Mark> { val unit = min(w, h) / 72; val e = min(w, h) / 45; val s = unit * 8; val r = w - e - s; val b = h - e - s; val cx = (w - s) / 2; val cy = (h - s) / 2; return listOf(e to e, r to e, r to b, e to b, cx to e, cx to b, e to cy, r to cy).mapIndexed { i, p -> Mark(i, 0, p.first + unit.toDouble(), p.second + unit.toDouble(), unit * 6.0) } }

    /** The markers this picture shows, each corner a little off like in a real one. */
    fun seen(m: List<Mark>, c: Shot, rnd: Random) = m.mapNotNull { k -> val p = listOf(k.x to k.y, k.x + k.side to k.y, k.x + k.side to k.y + k.side, k.x to k.y + k.side).map { (a, b) -> c.see(a, b) }; if (p.all { it.first in 2.0..1278.0 && it.second in 2.0..958.0 }) Seen(k.id, DoubleArray(8) { val q = p[it / 2]; (if (it % 2 == 0) q.first else q.second) + rnd.nextGaussian() * .15 }) else null }
    fun run() {
        for ((name, w, h, wide, r) in listOf(Five("a flat 24 inch monitor", 1920, 1080, .531, 0.0), Five("a 34 inch monitor, curve 1800R", 3440, 1440, .8, 1.8), Five("a 27 inch monitor, curve 1500R", 2560, 1440, .597, 1.5), Five("a 49 inch monitor, curve 1000R", 5120, 1440, 1.19, 1.0)))
            for ((from, angle) in listOf("from the front" to 8.0, "from the side" to 35.0)) for (warm in listOf(false, true)) {
                val m = marks(w, h); val rnd = Random(4); val known = HashMap<Int, Double>(); val flat = ArrayList<Double>(); val bent = ArrayList<Double>(); var none = 0; val lone = java.util.TreeMap<Int, Int>(); val n = 400
                if (warm) { val c = Shot(w, h, wide, r, wide * 1.6, 5.0, 4.0, w / 2.0, h / 2.0); Aimer(m, known).see(m.map { k -> Seen(k.id, DoubleArray(8) { val q = listOf(k.x to k.y, k.x + k.side to k.y, k.x + k.side to k.y + k.side, k.x to k.y + k.side)[it / 2].let { (a, b) -> c.see(a, b) }; (if (it % 2 == 0) q.first else q.second) + rnd.nextGaussian() * .15 }) }) }
                repeat(n) { fun span(a: Double) = (rnd.nextDouble() * 2 - 1) * a
                    val x = w * (.12 + .76 * rnd.nextDouble()); val y = h * (.12 + .76 * rnd.nextDouble()); val yaw = if (angle > 20) (if (rnd.nextBoolean()) 1 else -1) * (20 + 25 * rnd.nextDouble()) else span(8.0)
                    val c = Shot(w, h, wide, r, wide * (.9 + .5 * rnd.nextDouble()), yaw, span(12.0), x, y); val seen = m.mapNotNull { k -> val p = listOf(k.x to k.y, k.x + k.side to k.y, k.x + k.side to k.y + k.side, k.x to k.y + k.side).map { (a, b) -> c.see(a, b) }; if (p.all { it.first in 2.0..1278.0 && it.second in 2.0..958.0 }) Seen(k.id, DoubleArray(8) { val q = p[it / 2]; (if (it % 2 == 0) q.first else q.second) + rnd.nextGaussian() * .15 }) else null }
                    val v = Aimer(m, if (warm) known else HashMap()).see(seen); if (v == null) { none++; lone[seen.size] = (lone[seen.size] ?: 0) + 1; return@repeat }; val (px, py) = c.see(x, y); val from = DoubleArray(seen.size * 8) { seen[it / 8].corners[it % 8] }; val to = DoubleArray(seen.size * 8) { val k = m.first { q -> q.id == seen[it / 8].id }; when (it % 8) { 0, 6 -> k.x; 2, 4 -> k.x + k.side; 1, 3 -> k.y; else -> k.y + k.side } }; Warp.fit(from, to)?.let { f -> flat += hypot(f.x(px, py) - x, f.y(px, py) - y) }; val (bx, by) = v.face.into(px, py); bent += hypot(bx - x, by - y) }
                flat.sort(); bent.sort()
                fun List<Double>.s(q: Double) = if (isEmpty()) "-" else "%.0f".format(this[(size * q).toInt()])
                val limit = if (warm) .95 else .75; check("$name, $from, ${if (warm) "seen whole once before" else "at first sight"}: exact enough for a link", none < n * .05 && bent.isNotEmpty() && bent[(bent.size * limit).toInt()] < 12, "curve found ${"%.2f".format(known[0] ?: 0.0)} of ${"%.2f".format(if (r == 0.0) 0.0 else wide / r)}, off by ${bent.s(.5)} px typically and ${bent.s(.95)} px at worst, as if flat ${flat.s(.5)} and ${flat.s(.95)} px, nothing in $none of $n${if (none > 0) ", with this many markers in the picture: $lone" else ""}") }
    }
    /** How far off the aim is from close by, when only a few markers are in the picture: in dp on the phone, by how far away it is. */
    fun close(noise: Double = .2) { for ((name, w, h, wide, r) in listOf(Five("flat 27", 2560, 1440, .597, 0.0), Five("34 inch, 1500R", 3440, 1440, .8, 1.5), Five("27 inch, 1500R", 2560, 1440, .597, 1.5))) for (warm in listOf(false, true)) for (dist in listOf(.2, .3, .4, .55, .75)) {
        val m = marks(w, h); val rnd = Random(9); val known = HashMap<Int, Double>(); if (warm) repeat(6) { val c = Shot(w, h, wide, r, wide * .9, (rnd.nextDouble() * 2 - 1) * 15, 4.0, w * (.3 + .4 * rnd.nextDouble()), h / 2.0); Aimer(m, known).see(seen(m, c, rnd)) }
        val off = java.util.TreeMap<Int, ArrayList<Double>>(); var none = 0; val n = 1500; repeat(n) { val x = w * (.05 + .9 * rnd.nextDouble()); val y = h * (.08 + .84 * rnd.nextDouble()); val c = Shot(w, h, wide, r, dist, (rnd.nextDouble() * 2 - 1) * 15, (rnd.nextDouble() * 2 - 1) * 12, x, y); val s = seen(m, c, rnd); val v = Aimer(m, HashMap(known)).see(s); if (v == null) { none++; return@repeat }; val (bx, by) = v.face.into(640.0, 480.0); val dp = dist * Math.toRadians(.13) / (wide / w); off.getOrPut(s.size) { ArrayList() } += hypot(bx - x, by - y) / dp }
        println("%-16s %-12s %.2f m  sees nothing %3.0f%%  ".format(name, if (warm) "curve known" else "unknown", dist, none * 100.0 / n) + off.entries.joinToString("  ") { (k, l) -> l.sort(); "$k markers (%.0f%%): off %.1f, 90%% %.1f, 98%% %.1f dp".format(l.size * 100.0 / n, l[l.size / 2], l[l.size * 9 / 10], l[l.size * 98 / 100]) }) } }
    fun learn() { for ((name, w, h, wide, r) in listOf(Five("34 inch, 1500R", 3440, 1440, .8, 1.5), Five("27 inch, 1500R", 2560, 1440, .597, 1.5), Five("34 inch, 1800R", 3440, 1440, .8, 1.8), Five("49 inch, 1000R", 5120, 1440, 1.19, 1.0), Five("flat 27", 2560, 1440, .597, 0.0))) for (k in 4..8) { val m = marks(w, h); val rnd = Random(9); val l = ArrayList<Double>(); var none = 0
        repeat(4000) { val x = w * (.05 + .9 * rnd.nextDouble()); val y = h * (.08 + .84 * rnd.nextDouble()); val c = Shot(w, h, wide, r, wide * (.5 + rnd.nextDouble()), (rnd.nextDouble() * 2 - 1) * 20, (rnd.nextDouble() * 2 - 1) * 12, x, y); val s = seen(m, c, rnd); if (s.size == k) { val known = HashMap<Int, Double>(); Aimer(m, known).see(s); known[0]?.let { l += it } ?: none++ } }; l.sort(); if (l.size > 5) println("%-15s %d markers: curve %.3f, found in %d of %d, 5%% %.3f, middle %.3f, 95%% %.3f".format(name, k, if (r == 0.0) 0.0 else wide / r, l.size, l.size + none, l[l.size / 20], l[l.size / 2], l[l.size * 19 / 20])) else println("$name $k: ${l.size} of ${l.size + none}") } }
    data class Five(val a: String, val b: Int, val c: Int, val d: Double, val e: Double)
}
