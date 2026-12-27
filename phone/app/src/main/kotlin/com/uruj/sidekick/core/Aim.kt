package com.uruj.sidekick.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Point to grab: finds the PC's markers in a camera picture and works out which spot on the monitor the phone points at.
 * A marker is 8 by 8 squares: a light ring, a dark ring, and 4 by 4 squares that say which marker it is.
 */
object Marks {
    /** Marker n belongs to monitor n / 8. All turns of all of them differ in at least 5 squares. The PC has the same list. */
    val CODES = intArrayOf(0xDE8C, 0xA520, 0x2EE1, 0x23A7, 0x669D, 0x083D, 0x1506, 0xD3F9, 0xC73B, 0x630E, 0xAED4, 0x5457, 0xF3B6, 0xD122, 0x2647, 0x98C5, 0x10DC, 0xB703, 0xBD8E, 0xB280, 0x4561, 0x575C, 0xC2D6, 0x3B9F, 0xF041, 0x6BEC, 0xEDA9, 0x492B, 0x8A7B, 0x2E1B, 0x29D9, 0x46EE)
    fun light(id: Int, x: Int, y: Int) = when { x == 0 || y == 0 || x == 7 || y == 7 -> true; x == 1 || y == 1 || x == 6 || y == 6 -> false; else -> CODES[id] shr (15 - ((y - 2) * 4 + (x - 2))) and 1 == 1 }
    fun turn(c: Int): Int { var v = 0; for (y in 0..3) for (x in 0..3) v = v shl 1 or (c shr (15 - ((3 - x) * 4 + y)) and 1); return v }
    private val turned = Array(4) { t -> IntArray(CODES.size) { var c = CODES[it]; repeat(t) { c = turn(c) }; c } }
    /** Which marker these 16 squares are and how it's turned, allowing one wrong square. */
    fun find(c: Int): Pair<Int, Int>? { for (t in 0..3) for (i in CODES.indices) if (Integer.bitCount(turned[t][i] xor c) <= 1) return i to t; return null }
}

/** One marker in the picture. [corners] are the outer corners of its dark ring, starting at the marker's own top left. */
class Seen(val id: Int, val corners: DoubleArray)

/** Where the PC put a marker: the dark ring's square, in pixels of its monitor. */
class Mark(val id: Int, val monitor: Int, val x: Double, val y: Double, val side: Double)

/** A flat surface seen from an angle: turns picture points into surface points and back. */
class Warp(val m: DoubleArray) {
    fun x(px: Double, py: Double) = (m[0] * px + m[1] * py + m[2]) / (m[6] * px + m[7] * py + m[8])
    fun y(px: Double, py: Double) = (m[3] * px + m[4] * py + m[5]) / (m[6] * px + m[7] * py + m[8])
    /** Positive for points in front of the camera, when [at] is a point known to be. */
    fun front(px: Double, py: Double, atX: Double, atY: Double) = (m[6] * px + m[7] * py + m[8]) * (m[6] * atX + m[7] * atY + m[8]) > 0
    fun back(): Warp? {
        val a = m; val d = a[0] * (a[4] * a[8] - a[5] * a[7]) - a[1] * (a[3] * a[8] - a[5] * a[6]) + a[2] * (a[3] * a[7] - a[4] * a[6]); if (abs(d) < 1e-300) return null
        return Warp(doubleArrayOf(a[4] * a[8] - a[5] * a[7], a[2] * a[7] - a[1] * a[8], a[1] * a[5] - a[2] * a[4], a[5] * a[6] - a[3] * a[8], a[0] * a[8] - a[2] * a[6], a[2] * a[3] - a[0] * a[5], a[3] * a[7] - a[4] * a[6], a[1] * a[6] - a[0] * a[7], a[0] * a[4] - a[1] * a[3]))
    }
    /** This warp first, then [n]. */
    fun then(n: Warp) = Warp(DoubleArray(9) { val i = it / 3; val j = it % 3; n.m[3 * i] * m[j] + n.m[3 * i + 1] * m[3 + j] + n.m[3 * i + 2] * m[6 + j] })
    companion object {
        fun plain(a: Double, b: Double, c: Double, d: Double, e: Double, f: Double) = Warp(doubleArrayOf(a, b, c, d, e, f, 0.0, 0.0, 1.0))
        /** The best warp that takes each (from x, y) to (to x, y). Four points or more. */
        fun fit(from: DoubleArray, to: DoubleArray): Warp? {
            val n = from.size / 2; if (n < 4) return null
            fun norm(p: DoubleArray): DoubleArray { var cx = 0.0; var cy = 0.0; for (i in 0 until n) { cx += p[2 * i]; cy += p[2 * i + 1] }; cx /= n; cy /= n; var d = 0.0; for (i in 0 until n) d += hypot(p[2 * i] - cx, p[2 * i + 1] - cy); val s = sqrt(2.0) * n / max(d, 1e-9); return doubleArrayOf(s, cx, cy) }
            val a = norm(from); val b = norm(to); val ata = Array(8) { DoubleArray(9) }
            for (i in 0 until n) {
                val x = (from[2 * i] - a[1]) * a[0]; val y = (from[2 * i + 1] - a[2]) * a[0]; val u = (to[2 * i] - b[1]) * b[0]; val v = (to[2 * i + 1] - b[2]) * b[0]
                for (r in arrayOf(doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u), doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v))) for (j in 0..7) for (k in 0..8) ata[j][k] += r[j] * r[k]
            }
            for (c in 0..7) {
                var p = c; for (r in c + 1..7) if (abs(ata[r][c]) > abs(ata[p][c])) p = r; if (abs(ata[p][c]) < 1e-12) return null; val t = ata[c]; ata[c] = ata[p]; ata[p] = t
                for (r in 0..7) if (r != c) { val f = ata[r][c] / ata[c][c]; if (f != 0.0) for (k in c..8) ata[r][k] -= f * ata[c][k] }
            }
            val h = DoubleArray(9) { if (it == 8) 1.0 else ata[it][8] / ata[it][it] }; val s = a[0]; val k = 1 / b[0]
            // Undo the scaling: to-space * h * from-space.
            fun row(i: Int) = doubleArrayOf(h[3 * i] * s, h[3 * i + 1] * s, h[3 * i + 2] - s * (h[3 * i] * a[1] + h[3 * i + 1] * a[2]))
            val r0 = row(0); val r1 = row(1); val r2 = row(2)
            return Warp(DoubleArray(9) { val j = it % 3; when (it / 3) { 0 -> r0[j] * k + r2[j] * b[1]; 1 -> r1[j] * k + r2[j] * b[2]; else -> r2[j] } })
        }
    }
}

/** Looks for markers. Keeps its buffers, so use one per camera and one picture at a time. */
class Spotter {
    private var w = 0; private var h = 0
    private var g = ByteArray(0); private var sum = IntArray(0); private var dark = ByteArray(0); private var path = IntArray(4096)

    /** [y] is the brightness plane of a camera picture. */
    fun look(y: ByteArray, width: Int, height: Int, stride: Int = width): List<Seen> {
        if (w != width || h != height) { w = width; h = height; g = ByteArray(w * h); sum = IntArray((w + 1) * (h + 1)); dark = ByteArray(w * h) }
        // A light blur takes out the monitor's own pixel grid.
        for (r in 0 until h) { val i = r * stride; val o = r * w; if (r == h - 1) { System.arraycopy(y, i, g, o, w); continue }; val n = i + stride
            for (c in 0 until w - 1) g[o + c] = (((y[i + c].toInt() and 255) + (y[i + c + 1].toInt() and 255) + (y[n + c].toInt() and 255) + (y[n + c + 1].toInt() and 255) + 2) shr 2).toByte(); g[o + w - 1] = y[i + w - 1] }
        for (r in 0 until h) { var s = 0; val o = (r + 1) * (w + 1); val u = r * (w + 1); val i = r * w; for (c in 0 until w) { s += g[i + c].toInt() and 255; sum[o + c + 1] = sum[u + c + 1] + s } }
        val out = ArrayList<Seen>()
        // Near markers fill much of the picture, far ones are tiny: look with a wide and a narrow neighbourhood.
        for (rad in intArrayOf(max(w, h) / 22, max(w, h) / 70)) { threshold(max(rad, 6)); trace(out) }
        return out
    }

    private fun threshold(r: Int) {
        for (y in 0 until h) {
            val t = max(0, y - r) * (w + 1); val y1 = min(h, y + r + 1); val b = y1 * (w + 1); val rows = y1 - max(0, y - r); val i = y * w
            for (x in 0 until w) { val l = max(0, x - r); val e = min(w, x + r + 1); val m = sum[b + e] - sum[b + l] - sum[t + e] + sum[t + l]; val v = (g[i + x].toInt() and 255) + 7
                dark[i + x] = if (v * rows * (e - l) < m * 0.93f) 1 else 0 }
        }
        // A frame of light pixels, so tracing never leaves the picture.
        for (x in 0 until w) { dark[x] = 0; dark[(h - 1) * w + x] = 0 }; for (y in 0 until h) { dark[y * w] = 0; dark[y * w + w - 1] = 0 }
    }

    private fun trace(out: ArrayList<Seen>) {
        val step = intArrayOf(1, w + 1, w, w - 1, -1, -w - 1, -w, -w + 1); val longest = 2 * (w + h)
        for (y in 1 until h - 1) { var i = y * w + 1; val end = i + w - 2
            while (i < end) {
                // The left edge of a dark shape nobody has walked around yet.
                if (dark[i].toInt() == 1 && dark[i - 1].toInt() == 0) {
                    var n = 0; var p = i; var d = 0; var from = 4
                    do { dark[p] = 2; if (n < longest) { if (n == path.size) path = path.copyOf(n * 2); path[n] = p }; n++
                        var k = 0; d = (from + 1) and 7; while (k < 8 && dark[p + step[d]].toInt() == 0) { d = (d + 1) and 7; k++ }
                        if (k == 8) break; p += step[d]; from = (d + 4) and 7
                    } while (p != i || n < 3 && n < longest)
                    if (n in 26 until longest) quad(n)?.let { c -> read(c)?.let { s -> if (out.none { it.id == s.id }) out.add(s) } }
                }
                i++
            } }
    }

    /** Four straight sides, or nothing. */
    private fun quad(n: Int): DoubleArray? {
        fun x(i: Int) = path[i] % w
        fun y(i: Int) = path[i] / w
        fun far(px: Int, py: Int): Int { var b = 0; var bd = -1; for (i in 0 until n) { val dx = x(i) - px; val dy = y(i) - py; val d = dx * dx + dy * dy; if (d > bd) { bd = d; b = i } }; return b }
        val a = far(x(0), y(0)); val c = far(x(a), y(a)); val ax = x(a); val ay = y(a); val cx = x(c); val cy = y(c); val len = hypot((cx - ax).toDouble(), (cy - ay).toDouble()); if (len < 8) return null
        var b = -1; var d = -1; var bm = 0; var dm = 0
        for (i in 0 until n) { val s = (cx - ax) * (y(i) - ay) - (cy - ay) * (x(i) - ax); if (s > bm) { bm = s; b = i }; if (s < dm) { dm = s; d = i } }
        if (b < 0 || d < 0 || bm < len * len * 0.12 || -dm < len * len * 0.12) return null
        val q = intArrayOf(a, b, c, d).sortedArray(); val o = DoubleArray(8); val slack = max(1.6, len * 0.035); val l = Array(4) { DoubleArray(3) }
        for (k in 0..3) {
            val s = q[k]; val e = if (k == 3) q[0] + n else q[k + 1]; val m = e - s; if (m < 5) return null; val cut = max(1, m / 8)
            // A straight line through the side's points, away from the corners.
            var sx = 0.0; var sy = 0.0; var xx = 0.0; var xy = 0.0; var yy = 0.0; var t = 0; for (i in s + cut..e - cut) { val px = x(i % n).toDouble(); val py = y(i % n).toDouble(); sx += px; sy += py; xx += px * px; xy += px * py; yy += py * py; t++ }; if (t < 2) return null
            sx /= t; sy /= t; xx = xx / t - sx * sx; xy = xy / t - sx * sy; yy = yy / t - sy * sy; val f = 0.5 * kotlin.math.atan2(2 * xy, xx - yy); val nx = -kotlin.math.sin(f); val ny = kotlin.math.cos(f)
            for (i in s + cut..e - cut) if (abs((x(i % n) - sx) * nx + (y(i % n) - sy) * ny) > slack) return null
            l[k][0] = nx; l[k][1] = ny; l[k][2] = nx * sx + ny * sy
        }
        for (k in 0..3) { val p = l[(k + 3) and 3]; val r = l[k]; if (!cross(p, r, o, k)) return null; if (hypot(o[2 * k] - x(q[k]), o[2 * k + 1] - y(q[k])) > slack * 3 + 2) return null }
        return o
    }
    private fun cross(p: DoubleArray, r: DoubleArray, o: DoubleArray, k: Int): Boolean { val z = p[0] * r[1] - p[1] * r[0]; if (abs(z) < 0.15) return false; o[2 * k] = (p[2] * r[1] - p[1] * r[2]) / z; o[2 * k + 1] = (p[0] * r[2] - p[2] * r[0]) / z; return true }

    private fun at(x: Double, y: Double): Double {
        if (x < 0 || y < 0 || x > w - 1.001 || y > h - 1.001) return -1.0; val i = x.toInt(); val j = y.toInt(); val fx = x - i; val fy = y - j; val o = j * w + i
        return ((g[o].toInt() and 255) * (1 - fx) + (g[o + 1].toInt() and 255) * fx) * (1 - fy) + ((g[o + w].toInt() and 255) * (1 - fx) + (g[o + w + 1].toInt() and 255) * fx) * fy
    }

    private val unit = doubleArrayOf(1.0, 1.0, 7.0, 1.0, 7.0, 7.0, 1.0, 7.0)
    private fun read(q: DoubleArray): Seen? {
        // Clockwise in the picture, like the marker itself.
        var area = 0.0; for (k in 0..3) { val n = (k + 1) and 3; area += q[2 * k] * q[2 * n + 1] - q[2 * n] * q[2 * k + 1] }; if (abs(area) < 100) return null
        val c = if (area > 0) q else doubleArrayOf(q[0], q[1], q[6], q[7], q[4], q[5], q[2], q[3])
        val f = Warp.fit(unit, c) ?: return null; val v = DoubleArray(64)
        for (y in 0..7) for (x in 0..7) { var s = 0.0; for (dy in doubleArrayOf(0.32, 0.68)) for (dx in doubleArrayOf(0.32, 0.68)) { val p = at(f.x(x + dx, y + dy), f.y(x + dx, y + dy)); if (p < 0) return null; s += p }; v[y * 8 + x] = s / 4 }
        var lo = 0.0; var hi = 0.0; for (y in 0..7) for (x in 0..7) if (x == 0 || y == 0 || x == 7 || y == 7) hi += v[y * 8 + x] else if (x == 1 || y == 1 || x == 6 || y == 6) lo += v[y * 8 + x]; hi /= 28; lo /= 20
        if (hi - lo < 18) return null; val mid = (hi + lo) / 2; var bad = 0; var code = 0
        for (y in 0..7) for (x in 0..7) { val light = v[y * 8 + x] > mid; if (x == 0 || y == 0 || x == 7 || y == 7) { if (!light) bad++ } else if (x == 1 || y == 1 || x == 6 || y == 6) { if (light) bad++ } else code = code shl 1 or (if (light) 1 else 0) }
        if (bad > 3) return null
        val (id, turn) = Marks.find(code) ?: return null
        val s = sharpen(c, mid); return Seen(id, DoubleArray(8) { s[(it + 2 * turn) % 8] + 0.5 }) // the blur shifted everything by half a pixel
    }

    /** Moves each side to where dark really turns to light, between pixels. */
    private fun sharpen(c: DoubleArray, mid: Double): DoubleArray {
        val l = Array(4) { DoubleArray(3) }
        for (k in 0..3) {
            val n = (k + 1) and 3; val dx = c[2 * n] - c[2 * k]; val dy = c[2 * n + 1] - c[2 * k + 1]; val len = hypot(dx, dy); val nx = dy / len; val ny = -dx / len; val reach = (len / 7).coerceIn(1.5, 6.0)
            var sx = 0.0; var sy = 0.0; var xx = 0.0; var xy = 0.0; var yy = 0.0; var t = 0
            for (i in 1..14) { val f = 0.08 + 0.84 * (i - 0.5) / 14; val px = c[2 * k] + dx * f; val py = c[2 * k + 1] + dy * f; var last = at(px - nx * reach, py - ny * reach); var s = -reach; if (last < 0) continue
                while (s < reach) { val e = s + 0.5; val v = at(px + nx * e, py + ny * e); if (v < 0) break; if (last <= mid && v > mid) { val z = s + 0.5 * (mid - last) / (v - last); val ex = px + nx * z; val ey = py + ny * z; sx += ex; sy += ey; xx += ex * ex; xy += ex * ey; yy += ey * ey; t++; break }; last = v; s = e } }
            if (t < 6) return c; sx /= t; sy /= t; val a = 0.5 * kotlin.math.atan2(2 * (xy / t - sx * sy), (xx / t - sx * sx) - (yy / t - sy * sy)); l[k][0] = -kotlin.math.sin(a); l[k][1] = kotlin.math.cos(a); l[k][2] = l[k][0] * sx + l[k][1] * sy
        }
        val o = DoubleArray(8); for (k in 0..3) { if (!cross(l[(k + 3) and 3], l[k], o, k)) return c; if (hypot(o[2 * k] - c[2 * k], o[2 * k + 1] - c[2 * k + 1]) > 6) return c }; return o
    }
}

/** What the camera sees, turned into places on the PC's monitors. Holds on for a moment when a shaky picture shows nothing. */
class Aimer(val marks: List<Mark>) {
    class View(val monitor: Int, val toScreen: Warp, val toPicture: Warp, val count: Int, val atX: Double, val atY: Double)
    var view: View? = null; private set
    private var missed = 0; private val byId = marks.associateBy { it.id }

    fun see(list: List<Seen>): View? {
        val best = list.filter { byId.containsKey(it.id) }.groupBy { byId.getValue(it.id).monitor }.maxByOrNull { it.value.size }
        val v = best?.let { (m, s) ->
            val from = DoubleArray(s.size * 8); val to = DoubleArray(s.size * 8)
            s.forEachIndexed { i, e -> val k = byId.getValue(e.id); val c = doubleArrayOf(k.x, k.y, k.x + k.side, k.y, k.x + k.side, k.y + k.side, k.x, k.y + k.side); for (j in 0..7) { from[i * 8 + j] = e.corners[j]; to[i * 8 + j] = c[j] } }
            val f = Warp.fit(from, to); val b = f?.back(); if (f == null || b == null) null else {
                // One misread marker would bend everything. All corners have to agree.
                var worst = 0.0; for (i in 0 until from.size / 2) worst = max(worst, hypot(b.x(to[2 * i], to[2 * i + 1]) - from[2 * i], b.y(to[2 * i], to[2 * i + 1]) - from[2 * i + 1]))
                // One tiny marker says too little about the rest of the monitor.
                val side = hypot(from[2] - from[0], from[3] - from[1]); if (worst > 9 || s.size == 1 && side < 26 || s.size == 2 && side < 11) null else View(m, f, b, s.size, from[0], from[1]) }
        }
        if (v != null) { missed = 0; view = v } else if (++missed > 6) view = null
        return view
    }
}
