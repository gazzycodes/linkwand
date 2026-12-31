package com.urujlabs.linkwand.core

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** A flat surface seen from an angle: turns picture points into surface points and back. */
class Warp(val m: DoubleArray) {
    fun x(px: Double, py: Double) = (m[0] * px + m[1] * py + m[2]) / (m[6] * px + m[7] * py + m[8])

    fun y(px: Double, py: Double) = (m[3] * px + m[4] * py + m[5]) / (m[6] * px + m[7] * py + m[8])

    /** Positive for points in front of the camera, when [at] is a point known to be. */
    fun front(px: Double, py: Double, atX: Double, atY: Double) =
        (m[6] * px + m[7] * py + m[8]) * (m[6] * atX + m[7] * atY + m[8]) > 0

    fun back(): Warp? {
        val a = m
        val d =
            a[0] * (a[4] * a[8] - a[5] * a[7]) - a[1] * (a[3] * a[8] - a[5] * a[6]) + a[2] * (a[3] * a[7] - a[4] * a[6])
        if (abs(d) < 1e-300) return null
        return Warp(
            doubleArrayOf(
                a[4] * a[8] - a[5] * a[7],
                a[2] * a[7] - a[1] * a[8],
                a[1] * a[5] - a[2] * a[4],
                a[5] * a[6] - a[3] * a[8],
                a[0] * a[8] - a[2] * a[6],
                a[2] * a[3] - a[0] * a[5],
                a[3] * a[7] - a[4] * a[6],
                a[1] * a[6] - a[0] * a[7],
                a[0] * a[4] - a[1] * a[3],
            )
        )
    }

    /** This warp first, then [n]. */
    fun then(n: Warp) =
        Warp(
            DoubleArray(9) {
                val i = it / 3
                val j = it % 3
                n.m[3 * i] * m[j] + n.m[3 * i + 1] * m[3 + j] + n.m[3 * i + 2] * m[6 + j]
            }
        )

    companion object {
        fun plain(a: Double, b: Double, c: Double, d: Double, e: Double, f: Double) =
            Warp(doubleArrayOf(a, b, c, d, e, f, 0.0, 0.0, 1.0))

        /** The best warp that takes each (from x, y) to (to x, y). Four points or more. */
        fun fit(from: DoubleArray, to: DoubleArray): Warp? {
            val n = from.size / 2
            if (n < 4) return null
            fun norm(p: DoubleArray): DoubleArray {
                var cx = 0.0
                var cy = 0.0
                for (i in 0 until n) {
                    cx += p[2 * i]
                    cy += p[2 * i + 1]
                }
                cx /= n
                cy /= n
                var d = 0.0
                for (i in 0 until n) d += hypot(p[2 * i] - cx, p[2 * i + 1] - cy)
                val s = sqrt(2.0) * n / max(d, 1e-9)
                return doubleArrayOf(s, cx, cy)
            }
            val a = norm(from)
            val b = norm(to)
            val ata = Array(8) { DoubleArray(9) }
            for (i in 0 until n) {
                val x = (from[2 * i] - a[1]) * a[0]
                val y = (from[2 * i + 1] - a[2]) * a[0]
                val u = (to[2 * i] - b[1]) * b[0]
                val v = (to[2 * i + 1] - b[2]) * b[0]
                for (r in
                    arrayOf(
                        doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u),
                        doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v),
                    )) for (j in 0..7) for (k in 0..8) ata[j][k] += r[j] * r[k]
            }
            for (c in 0..7) {
                var p = c
                for (r in c + 1..7) if (abs(ata[r][c]) > abs(ata[p][c])) p = r
                if (abs(ata[p][c]) < 1e-12) return null
                val t = ata[c]
                ata[c] = ata[p]
                ata[p] = t
                for (r in 0..7) if (r != c) {
                    val f = ata[r][c] / ata[c][c]
                    if (f != 0.0) for (k in c..8) ata[r][k] -= f * ata[c][k]
                }
            }
            val h = DoubleArray(9) { if (it == 8) 1.0 else ata[it][8] / ata[it][it] }
            val s = a[0]
            val k = 1 / b[0]
            // Undo the scaling: to-space * h * from-space.
            fun row(i: Int) =
                doubleArrayOf(
                    h[3 * i] * s,
                    h[3 * i + 1] * s,
                    h[3 * i + 2] - s * (h[3 * i] * a[1] + h[3 * i + 1] * a[2]),
                )
            val r0 = row(0)
            val r1 = row(1)
            val r2 = row(2)
            return Warp(
                DoubleArray(9) {
                    val j = it % 3
                    when (it / 3) {
                        0 -> r0[j] * k + r2[j] * b[1]
                        1 -> r1[j] * k + r2[j] * b[2]
                        else -> r2[j]
                    }
                }
            )
        }
    }
}

/**
 * A monitor in the picture: [out] says where one of its places is seen, [into] which of its places is seen at a point.
 */
interface Face {
    fun out(x: Double, y: Double): Pair<Double, Double>

    fun into(px: Double, py: Double): Pair<Double, Double>

    /** The same with the picture moved or stretched, like on the phone's screen. */
    fun then(n: Warp): Face

    class Flat(private val f: Warp, private val b: Warp) : Face {
        override fun out(x: Double, y: Double) = b.x(x, y) to b.y(x, y)

        override fun into(px: Double, py: Double) = f.x(px, py) to f.y(px, py)

        override fun then(n: Warp): Face {
            val t = b.then(n)
            return t.back()?.let { Flat(it, t) } ?: this
        }
    }
}

/**
 * A monitor that bends towards the person in front of it. As if it were flat, its middle would be off by dozens of
 * pixels from the side, and often it wouldn't be recognized at all. Eight numbers describe the view: how the phone is
 * turned (three), where it is (three), how far the lens reaches, and how strong the curve is. They are found by making
 * the markers fit.
 */
class Dome
private constructor(
    private val p: DoubleArray,
    private val cx: Double,
    private val cy: Double,
    private val wide: Double,
    private val midX: Double,
    private val midY: Double,
    private val n: Warp?,
    private val back: Warp?,
) : Face {
    /** The part of a full turn the monitor covers, in radians: 0 is flat. */
    val curve
        get() = p[7]

    private val r = turn(p)

    private fun at(x: Double, y: Double, o: DoubleArray) = see(p, r, cx, cy, (x - midX) / wide, (y - midY) / wide, o)

    override fun out(x: Double, y: Double): Pair<Double, Double> {
        val o = DoubleArray(2)
        at(x, y, o)
        return if (n == null) o[0] to o[1] else n.x(o[0], o[1]) to n.y(o[0], o[1])
    }

    override fun into(px: Double, py: Double): Pair<Double, Double> {
        val qx = back?.x(px, py) ?: px
        val qy = back?.y(px, py) ?: py
        var x = midX
        var y = midY
        val o = DoubleArray(2)
        val a = DoubleArray(2)
        val b = DoubleArray(2)
        val e = wide * 1e-4
        repeat(12) {
            at(x, y, o)
            at(x + e, y, a)
            at(x, y + e, b)
            val xx = (a[0] - o[0]) / e
            val yx = (a[1] - o[1]) / e
            val xy = (b[0] - o[0]) / e
            val yy = (b[1] - o[1]) / e
            val d = xx * yy - xy * yx
            if (abs(d) < 1e-12) return x to y
            val ex = qx - o[0]
            val ey = qy - o[1]
            x = (x + (ex * yy - ey * xy) / d).coerceIn(midX - wide, midX + wide)
            y = (y + (ey * xx - ex * yx) / d).coerceIn(midY - wide, midY + wide)
            if (abs(ex) + abs(ey) < 1e-3) return x to y
        }
        return x to y
    }

    override fun then(n: Warp): Face = Dome(p, cx, cy, wide, midX, midY, n, n.back())

    companion object {
        private fun turn(p: DoubleArray): DoubleArray {
            val t = sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2])
            if (t < 1e-9) return doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
            val x = p[0] / t
            val y = p[1] / t
            val z = p[2] / t
            val c = cos(t)
            val s = sin(t)
            val k = 1 - c
            return doubleArrayOf(
                c + x * x * k,
                x * y * k - z * s,
                x * z * k + y * s,
                y * x * k + z * s,
                c + y * y * k,
                y * z * k - x * s,
                z * x * k - y * s,
                z * y * k + x * s,
                c + z * z * k,
            )
        }

        /** [u], [v]: a place on the monitor in monitor widths from its middle. */
        private fun see(p: DoubleArray, r: DoubleArray, cx: Double, cy: Double, u: Double, v: Double, o: DoubleArray) {
            val k = p[7]
            val x: Double
            val z: Double
            if (abs(k) < 1e-4) {
                x = u
                z = -k * u * u / 2
            } else {
                x = sin(k * u) / k
                z = -(1 - cos(k * u)) / k
            }
            val f = exp(p[6])
            val w = (r[6] * x + r[7] * v + r[8] * z + p[5]).coerceAtLeast(1e-6)
            o[0] = f * (r[0] * x + r[1] * v + r[2] * z + p[3]) / w + cx
            o[1] = f * (r[3] * x + r[4] * v + r[5] * z + p[4]) / w + cy
        }

        /**
         * [flat] is the best flat view, to begin with. [pic] and [mon] are the same corners in the picture and on the
         * monitor. [known] is the curve found earlier, when most markers were in view.
         */
        fun fit(
            flat: Warp,
            pic: DoubleArray,
            mon: DoubleArray,
            w: Double,
            wide: Double,
            midX: Double,
            midY: Double,
            cx: Double,
            cy: Double,
            known: Double?,
        ): Pair<Dome, Double>? {
            val f0 = w * .77
            val a = flat.m
            fun col(i: Int): DoubleArray {
                val v =
                    when (i) {
                        2 -> DoubleArray(3) { a[3 * it] * midX + a[3 * it + 1] * midY + a[3 * it + 2] }
                        else -> DoubleArray(3) { a[3 * it + i] * wide }
                    }
                return doubleArrayOf((v[0] - cx * v[2]) / f0, (v[1] - cy * v[2]) / f0, v[2])
            }
            var c1 = col(0)
            var c2 = col(1)
            var t = col(2)
            fun len(v: DoubleArray) = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
            val g = (if (t[2] < 0) -2 else 2) / (len(c1) + len(c2))
            c1 = DoubleArray(3) { c1[it] * g }
            c2 = DoubleArray(3) { c2[it] * g }
            t = DoubleArray(3) { t[it] * g }
            val l1 = len(c1)
            c1 = DoubleArray(3) { c1[it] / l1 }
            val dot = c1[0] * c2[0] + c1[1] * c2[1] + c1[2] * c2[2]
            c2 = DoubleArray(3) { c2[it] - dot * c1[it] }
            val l2 = len(c2)
            if (l2 < 1e-6) return null
            c2 = DoubleArray(3) { c2[it] / l2 }
            val c3 =
                doubleArrayOf(
                    c1[1] * c2[2] - c1[2] * c2[1],
                    c1[2] * c2[0] - c1[0] * c2[2],
                    c1[0] * c2[1] - c1[1] * c2[0],
                )
            // The turn as an axis and an angle, with the monitor turned by [by] on top.
            fun axis(by: Double): DoubleArray {
                val a1 = c1
                val a3 = c3
                val c1 = DoubleArray(3) { a1[it] * cos(by) - a3[it] * sin(by) }
                val c3 = DoubleArray(3) { a1[it] * sin(by) + a3[it] * cos(by) }
                val cs = ((c1[0] + c2[1] + c3[2] - 1) / 2).coerceIn(-1.0, 1.0)
                val th = acos(cs)
                val ax = doubleArrayOf(c2[2] - c3[1], c3[0] - c1[2], c1[1] - c2[0])
                val al = len(ax)
                return when {
                    th < 1e-6 -> DoubleArray(3)
                    al > 1e-6 -> DoubleArray(3) { ax[it] / al * th }
                    else -> {
                        val d = doubleArrayOf(c1[0], c2[1], c3[2])
                        val v = DoubleArray(3) { sqrt(((d[it] + 1) / 2).coerceAtLeast(0.0)) }
                        if (c1[1] + c2[0] < 0) v[1] = -v[1]
                        if (c1[2] + c3[0] < 0) v[2] = -v[2]
                        DoubleArray(3) { v[it] * th }
                    }
                }
            }
            val n = pic.size / 2
            var best: DoubleArray? = null
            var bestE = Double.MAX_VALUE
            val o = DoubleArray(2)
            fun miss(p: DoubleArray, out: DoubleArray): Double {
                val r = turn(p)
                var e = 0.0
                for (i in 0 until n) {
                    see(p, r, cx, cy, (mon[2 * i] - midX) / wide, (mon[2 * i + 1] - midY) / wide, o)
                    out[2 * i] = o[0] - pic[2 * i]
                    out[2 * i + 1] = o[1] - pic[2 * i + 1]
                }
                // What is known of phones and monitors anyway, held loosely: it only decides where the markers leave it
                // open.
                out[2 * n] = (p[6] - ln(f0)) * .6
                out[2 * n + 1] = if (known != null) (p[7] - known) * 40 else (p[7] - .3) * .3
                for (v in out) e += v * v
                return e
            }
            val firm = if (known != null) doubleArrayOf(known) else doubleArrayOf(.1, .7, 1.2)
            // From far to the side, a strong curve looks much like a flat monitor turned the other way, and the search
            // ends there. So when nothing fits, it begins again from both sides.
            for (by in doubleArrayOf(0.0, .6, -.6)) {
                if (bestE < 2 * n) break
                val rot = axis(by)
                for (k0 in firm) {
                    var p = doubleArrayOf(rot[0], rot[1], rot[2], t[0], t[1], t[2], ln(f0), k0)
                    var r = DoubleArray(2 * n + 2)
                    val r2 = DoubleArray(r.size)
                    var e = miss(p, r)
                    var lam = 1e-3
                    for (round in 0 until 30) {
                        val j =
                            Array(8) { c ->
                                val h = 1e-5
                                val q = p.copyOf()
                                q[c] += h
                                val x = DoubleArray(r.size)
                                miss(q, x)
                                DoubleArray(r.size) { (x[it] - r[it]) / h }
                            }
                        val m =
                            Array(8) { a1 ->
                                DoubleArray(9) { b1 ->
                                    var s = 0.0
                                    for (i in r.indices) s += j[a1][i] * (if (b1 == 8) -r[i] else j[b1][i])
                                    s
                                }
                            }
                        var better = false
                        for (attempt in 0 until 6) {
                            val d = solve(m, lam) ?: break
                            val q = DoubleArray(8) { p[it] + d[it] }
                            q[7] = q[7].coerceIn(-.05, 1.6)
                            if (q[5] < .05) {
                                lam *= 10
                                continue
                            }
                            val e2 = miss(q, r2)
                            if (e2 < e) {
                                val gain = (e - e2) / e
                                p = q
                                r = r2.copyOf()
                                e = e2
                                lam = max(lam / 8, 1e-9)
                                better = gain > 1e-5
                                break
                            } else lam *= 10
                        }
                        if (!better) break
                    }
                    if (e < bestE) {
                        bestE = e
                        best = p
                    }
                }
            }
            val p = best ?: return null
            val x = DoubleArray(2 * n + 2)
            miss(p, x)
            var worst = 0.0
            for (i in 0 until n) worst = max(worst, hypot(x[2 * i], x[2 * i + 1]))
            return Dome(p, cx, cy, wide, midX, midY, null, null) to worst
        }

        private fun solve(m: Array<DoubleArray>, lam: Double): DoubleArray? {
            val a = Array(8) { m[it].copyOf() }
            for (i in 0..7) a[i][i] += lam * a[i][i] + 1e-12
            for (c in 0..7) {
                var p = c
                for (r in c + 1..7) if (abs(a[r][c]) > abs(a[p][c])) p = r
                if (abs(a[p][c]) < 1e-14) return null
                val t = a[c]
                a[c] = a[p]
                a[p] = t
                for (r in c + 1..7) {
                    val f = a[r][c] / a[c][c]
                    for (k in c..8) a[r][k] -= f * a[c][k]
                }
            }
            val x = DoubleArray(8)
            for (i in 7 downTo 0) {
                var s = a[i][8]
                for (k in i + 1..7) s -= a[i][k] * x[k]
                x[i] = s / a[i][i]
            }
            return x
        }
    }
}
