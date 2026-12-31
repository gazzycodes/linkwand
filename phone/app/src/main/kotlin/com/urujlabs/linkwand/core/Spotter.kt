package com.urujlabs.linkwand.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Looks for markers. Keeps its buffers, so use one per camera and one picture at a time. */
class Spotter {
    private var w = 0
    private var h = 0
    private var g = ByteArray(0)
    private var sum = IntArray(0)
    private var dark = ByteArray(0)
    private var path = IntArray(4096)

    /** [y] is the brightness plane of a camera picture. */
    fun look(y: ByteArray, width: Int, height: Int, stride: Int = width): List<Seen> {
        if (w != width || h != height) {
            w = width
            h = height
            g = ByteArray(w * h)
            sum = IntArray((w + 1) * (h + 1))
            dark = ByteArray(w * h)
        }
        // A light blur takes out the monitor's own pixel grid.
        for (r in 0 until h) {
            val i = r * stride
            val o = r * w
            if (r == h - 1) {
                System.arraycopy(y, i, g, o, w)
                continue
            }
            val n = i + stride
            for (c in 0 until w - 1) g[o + c] =
                (((y[i + c].toInt() and 255) +
                        (y[i + c + 1].toInt() and 255) +
                        (y[n + c].toInt() and 255) +
                        (y[n + c + 1].toInt() and 255) +
                        2) shr 2)
                    .toByte()
            g[o + w - 1] = y[i + w - 1]
        }
        for (r in 0 until h) {
            var s = 0
            val o = (r + 1) * (w + 1)
            val u = r * (w + 1)
            val i = r * w
            for (c in 0 until w) {
                s += g[i + c].toInt() and 255
                sum[o + c + 1] = sum[u + c + 1] + s
            }
        }
        val out = ArrayList<Seen>()
        // Near markers fill much of the picture, far ones are tiny: look with a wide and a narrow neighbourhood.
        for (rad in intArrayOf(max(w, h) / 22, max(w, h) / 70)) {
            threshold(max(rad, 6))
            trace(out)
        }
        return out
    }

    private fun threshold(r: Int) {
        for (y in 0 until h) {
            val t = max(0, y - r) * (w + 1)
            val y1 = min(h, y + r + 1)
            val b = y1 * (w + 1)
            val rows = y1 - max(0, y - r)
            val i = y * w
            for (x in 0 until w) {
                val l = max(0, x - r)
                val e = min(w, x + r + 1)
                val m = sum[b + e] - sum[b + l] - sum[t + e] + sum[t + l]
                val v = (g[i + x].toInt() and 255) + 7
                dark[i + x] = if (v * rows * (e - l) < m * 0.93f) 1 else 0
            }
        }
        // A frame of light pixels, so tracing never leaves the picture.
        for (x in 0 until w) {
            dark[x] = 0
            dark[(h - 1) * w + x] = 0
        }
        for (y in 0 until h) {
            dark[y * w] = 0
            dark[y * w + w - 1] = 0
        }
    }

    private fun trace(out: ArrayList<Seen>) {
        val step = intArrayOf(1, w + 1, w, w - 1, -1, -w - 1, -w, -w + 1)
        val longest = 2 * (w + h)
        for (y in 1 until h - 1) {
            var i = y * w + 1
            val end = i + w - 2
            while (i < end) {
                // The left edge of a dark shape nobody has walked around yet.
                if (dark[i].toInt() == 1 && dark[i - 1].toInt() == 0) {
                    var n = 0
                    var p = i
                    var d = 0
                    var from = 4
                    do {
                        dark[p] = 2
                        if (n < longest) {
                            if (n == path.size) path = path.copyOf(n * 2)
                            path[n] = p
                        }
                        n++
                        var k = 0
                        d = (from + 1) and 7
                        while (k < 8 && dark[p + step[d]].toInt() == 0) {
                            d = (d + 1) and 7
                            k++
                        }
                        if (k == 8) break
                        p += step[d]
                        from = (d + 4) and 7
                    } while (p != i || n < 3 && n < longest)
                    if (n in 26 until longest)
                        quad(n)?.let { c -> read(c)?.let { s -> if (out.none { it.id == s.id }) out.add(s) } }
                }
                i++
            }
        }
    }

    /** Four straight sides, or nothing. */
    private fun quad(n: Int): DoubleArray? {
        fun x(i: Int) = path[i] % w
        fun y(i: Int) = path[i] / w
        fun far(px: Int, py: Int): Int {
            var b = 0
            var bd = -1
            for (i in 0 until n) {
                val dx = x(i) - px
                val dy = y(i) - py
                val d = dx * dx + dy * dy
                if (d > bd) {
                    bd = d
                    b = i
                }
            }
            return b
        }
        val a = far(x(0), y(0))
        val c = far(x(a), y(a))
        val ax = x(a)
        val ay = y(a)
        val cx = x(c)
        val cy = y(c)
        val len = hypot((cx - ax).toDouble(), (cy - ay).toDouble())
        if (len < 8) return null
        var b = -1
        var d = -1
        var bm = 0
        var dm = 0
        for (i in 0 until n) {
            val s = (cx - ax) * (y(i) - ay) - (cy - ay) * (x(i) - ax)
            if (s > bm) {
                bm = s
                b = i
            }
            if (s < dm) {
                dm = s
                d = i
            }
        }
        if (b < 0 || d < 0 || bm < len * len * 0.12 || -dm < len * len * 0.12) return null
        val q = intArrayOf(a, b, c, d).sortedArray()
        val o = DoubleArray(8)
        val slack = max(1.6, len * 0.035)
        val l = Array(4) { DoubleArray(3) }
        for (k in 0..3) {
            val s = q[k]
            val e = if (k == 3) q[0] + n else q[k + 1]
            val m = e - s
            if (m < 5) return null
            val cut = max(1, m / 8)
            // A straight line through the side's points, away from the corners.
            var sx = 0.0
            var sy = 0.0
            var xx = 0.0
            var xy = 0.0
            var yy = 0.0
            var t = 0
            for (i in s + cut..e - cut) {
                val px = x(i % n).toDouble()
                val py = y(i % n).toDouble()
                sx += px
                sy += py
                xx += px * px
                xy += px * py
                yy += py * py
                t++
            }
            if (t < 2) return null
            sx /= t
            sy /= t
            xx = xx / t - sx * sx
            xy = xy / t - sx * sy
            yy = yy / t - sy * sy
            val f = 0.5 * kotlin.math.atan2(2 * xy, xx - yy)
            val nx = -kotlin.math.sin(f)
            val ny = kotlin.math.cos(f)
            for (i in s + cut..e - cut) if (abs((x(i % n) - sx) * nx + (y(i % n) - sy) * ny) > slack) return null
            l[k][0] = nx
            l[k][1] = ny
            l[k][2] = nx * sx + ny * sy
        }
        for (k in 0..3) {
            val p = l[(k + 3) and 3]
            val r = l[k]
            if (!cross(p, r, o, k)) return null
            if (hypot(o[2 * k] - x(q[k]), o[2 * k + 1] - y(q[k])) > slack * 3 + 2) return null
        }
        return o
    }

    private fun cross(p: DoubleArray, r: DoubleArray, o: DoubleArray, k: Int): Boolean {
        val z = p[0] * r[1] - p[1] * r[0]
        if (abs(z) < 0.15) return false
        o[2 * k] = (p[2] * r[1] - p[1] * r[2]) / z
        o[2 * k + 1] = (p[0] * r[2] - p[2] * r[0]) / z
        return true
    }

    private fun at(x: Double, y: Double): Double {
        if (x < 0 || y < 0 || x > w - 1.001 || y > h - 1.001) return -1.0
        val i = x.toInt()
        val j = y.toInt()
        val fx = x - i
        val fy = y - j
        val o = j * w + i
        return ((g[o].toInt() and 255) * (1 - fx) + (g[o + 1].toInt() and 255) * fx) * (1 - fy) +
            ((g[o + w].toInt() and 255) * (1 - fx) + (g[o + w + 1].toInt() and 255) * fx) * fy
    }

    private val unit = doubleArrayOf(1.0, 1.0, 7.0, 1.0, 7.0, 7.0, 1.0, 7.0)

    private fun read(q: DoubleArray): Seen? {
        // Clockwise in the picture, like the marker itself.
        var area = 0.0
        for (k in 0..3) {
            val n = (k + 1) and 3
            area += q[2 * k] * q[2 * n + 1] - q[2 * n] * q[2 * k + 1]
        }
        if (abs(area) < 100) return null
        val c = if (area > 0) q else doubleArrayOf(q[0], q[1], q[6], q[7], q[4], q[5], q[2], q[3])
        val f = Warp.fit(unit, c) ?: return null
        val v = DoubleArray(64)
        for (y in 0..7) for (x in 0..7) {
            var s = 0.0
            for (dy in doubleArrayOf(0.32, 0.68)) for (dx in doubleArrayOf(0.32, 0.68)) {
                val p = at(f.x(x + dx, y + dy), f.y(x + dx, y + dy))
                if (p < 0) return null
                s += p
            }
            v[y * 8 + x] = s / 4
        }
        var lo = 0.0
        var hi = 0.0
        for (y in 0..7) for (x in 0..7) if (x == 0 || y == 0 || x == 7 || y == 7) hi += v[y * 8 + x]
        else if (x == 1 || y == 1 || x == 6 || y == 6) lo += v[y * 8 + x]
        hi /= 28
        lo /= 20
        if (hi - lo < 18) return null
        val mid = (hi + lo) / 2
        var bad = 0
        var code = 0
        for (y in 0..7) for (x in 0..7) {
            val light = v[y * 8 + x] > mid
            if (x == 0 || y == 0 || x == 7 || y == 7) {
                if (!light) bad++
            } else if (x == 1 || y == 1 || x == 6 || y == 6) {
                if (light) bad++
            } else code = code shl 1 or (if (light) 1 else 0)
        }
        if (bad > 3) return null
        val (id, turn) = Marks.find(code) ?: return null
        val s = sharpen(c, mid)
        return Seen(id, DoubleArray(8) { s[(it + 2 * turn) % 8] + 0.5 }) // the blur shifted everything by half a pixel
    }

    /** Moves each side to where dark really turns to light, between pixels. */
    private fun sharpen(c: DoubleArray, mid: Double): DoubleArray {
        val l = Array(4) { DoubleArray(3) }
        for (k in 0..3) {
            val n = (k + 1) and 3
            val dx = c[2 * n] - c[2 * k]
            val dy = c[2 * n + 1] - c[2 * k + 1]
            val len = hypot(dx, dy)
            val nx = dy / len
            val ny = -dx / len
            val reach = (len / 7).coerceIn(1.5, 6.0)
            var sx = 0.0
            var sy = 0.0
            var xx = 0.0
            var xy = 0.0
            var yy = 0.0
            var t = 0
            for (i in 1..14) {
                val f = 0.08 + 0.84 * (i - 0.5) / 14
                val px = c[2 * k] + dx * f
                val py = c[2 * k + 1] + dy * f
                var last = at(px - nx * reach, py - ny * reach)
                var s = -reach
                if (last < 0) continue
                while (s < reach) {
                    val e = s + 0.5
                    val v = at(px + nx * e, py + ny * e)
                    if (v < 0) break
                    if (last <= mid && v > mid) {
                        val z = s + 0.5 * (mid - last) / (v - last)
                        val ex = px + nx * z
                        val ey = py + ny * z
                        sx += ex
                        sy += ey
                        xx += ex * ex
                        xy += ex * ey
                        yy += ey * ey
                        t++
                        break
                    }
                    last = v
                    s = e
                }
            }
            if (t < 6) return c
            sx /= t
            sy /= t
            val a = 0.5 * kotlin.math.atan2(2 * (xy / t - sx * sy), (xx / t - sx * sx) - (yy / t - sy * sy))
            l[k][0] = -kotlin.math.sin(a)
            l[k][1] = kotlin.math.cos(a)
            l[k][2] = l[k][0] * sx + l[k][1] * sy
        }
        val o = DoubleArray(8)
        for (k in 0..3) {
            if (!cross(l[(k + 3) and 3], l[k], o, k)) return c
            if (hypot(o[2 * k] - c[2 * k], o[2 * k + 1] - c[2 * k + 1]) > 6) return c
        }
        return o
    }
}
