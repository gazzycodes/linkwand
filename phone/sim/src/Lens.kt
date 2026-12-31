package com.urujlabs.linkwand.sim

import com.urujlabs.linkwand.core.*
import java.util.Random
import kotlin.math.*

/** A made-up camera in front of a made-up monitor: how far off is "Point to grab", and when does it stop working? */
object Lens {
    const val W = 1920
    const val H = 1080
    val unit = H / 72
    val edge = H / 45
    val marks: List<Mark> = run {
        val s = unit * 8
        val r = W - edge - s
        val b = H - edge - s
        val cx = (W - s) / 2
        val cy = (H - s) / 2
        listOf(edge to edge, r to edge, r to b, edge to b, cx to edge, cx to b, edge to cy, r to cy).mapIndexed { i, p
            ->
            Mark(i, 0, p.first + unit.toDouble(), p.second + unit.toDouble(), unit * 6.0)
        }
    }

    /** A desktop with windows full of text, light or dark, and the markers on top. */
    fun desktop(rnd: Random, darkMode: Boolean): FloatArray {
        val a = FloatArray(W * H)
        fun box(x: Int, y: Int, w: Int, h: Int, v: Float) {
            for (j in max(0, y) until min(H, y + h)) for (i in max(0, x) until min(W, x + w)) a[j * W + i] = v
        }
        for (y in 0 until H) for (x in 0 until W) a[y * W + x] =
            (60 + 60 * sin(x / 300.0) + 50 * cos(y / 200.0)).toFloat().coerceIn(5f, 250f)
        repeat(5) {
            val x = rnd.nextInt(1300)
            val y = rnd.nextInt(600)
            val w = 400 + rnd.nextInt(700)
            val h = 300 + rnd.nextInt(500)
            val bg = if (darkMode) 28f else 245f
            val fg = if (darkMode) 210f else 30f
            box(x, y, w, h, bg)
            box(x, y, w, 30, if (darkMode) 50f else 200f)
            var ly = y + 44
            while (ly < y + h - 14) {
                var lx = x + 14
                while (lx < x + w - 60) {
                    val n = 10 + rnd.nextInt(50)
                    var c = lx
                    while (c < lx + n) {
                        box(c, ly, 2 + rnd.nextInt(4), 11, fg)
                        c += 7
                    }
                    lx += n + 8
                }
                ly += 20
            }
        }
        box(0, H - 48, W, 48, if (darkMode) 20f else 235f)
        for ((i, m) in marks.withIndex()) for (y in 0..7) for (x in 0..7) box(
            (m.x - unit).toInt() + x * unit,
            (m.y - unit).toInt() + y * unit,
            unit,
            unit,
            if (Marks.light(i, x, y)) 235f else 12f,
        )
        return a
    }

    /** From monitor pixels to camera pixels. The monitor is 24 inches; angles in degrees, distance in metres. */
    fun camera(
        cw: Int,
        ch: Int,
        fov: Double,
        dist: Double,
        yaw: Double,
        pitch: Double,
        roll: Double,
        lookX: Double,
        lookY: Double,
    ): Warp {
        val mm = 0.531 / W
        val f = cw / 2.0 / tan(Math.toRadians(fov / 2))
        val (a, b, c) = listOf(yaw, pitch, roll).map { Math.toRadians(it) }
        // The camera sits [dist] from the point it looks at and turns around it.
        fun rot(x: Double, y: Double, z: Double): DoubleArray {
            val x1 = x * cos(a) + z * sin(a)
            val z1 = -x * sin(a) + z * cos(a)
            val y1 = y * cos(b) - z1 * sin(b)
            val z2 = y * sin(b) + z1 * cos(b)
            return doubleArrayOf(x1 * cos(c) - y1 * sin(c), x1 * sin(c) + y1 * cos(c), z2)
        }
        val ex = rot(1.0, 0.0, 0.0)
        val ey = rot(0.0, 1.0, 0.0)
        val ox = -lookX * mm
        val oy = -lookY * mm
        val t = DoubleArray(3) { ex[it] * ox + ey[it] * oy + if (it == 2) dist else 0.0 }
        val r = Array(3) { doubleArrayOf(ex[it] * mm, ey[it] * mm, t[it]) }
        return Warp(
            DoubleArray(9) {
                val j = it % 3
                when (it / 3) {
                    0 -> f * r[0][j] + cw / 2.0 * r[2][j]
                    1 -> f * r[1][j] + ch / 2.0 * r[2][j]
                    else -> r[2][j]
                }
            }
        )
    }

    /** What the sensor would record: glare, blur, noise, and the stripes a camera sees on a monitor. */
    fun photo(
        d: FloatArray,
        m: Warp,
        cw: Int,
        ch: Int,
        rnd: Random,
        blur: Double,
        noise: Double,
        gain: Double,
        moire: Double,
        room: Double,
    ): ByteArray {
        val inv = m.back()!!
        val o = FloatArray(cw * ch)
        val at = m.x(W / 2.0, H / 2.0)
        val px = hypot(m.x(W / 2.0 + 1, H / 2.0) - at, m.y(W / 2.0 + 1, H / 2.0) - m.y(W / 2.0, H / 2.0))
        val n = if (px < 0.7) 3 else 2
        val f1 = 0.15 + rnd.nextDouble() * 0.5
        val f2 = 0.1 + rnd.nextDouble() * 0.4
        for (y in 0 until ch) for (x in 0 until cw) {
            var s = 0.0
            for (j in 0 until n) for (i in 0 until n) {
                val u = x + (i + 0.5) / n - 0.5
                val v = y + (j + 0.5) / n - 0.5
                val sx = inv.x(u, v)
                val sy = inv.y(u, v)
                s +=
                    if (
                        sx >= 0 &&
                            sy >= 0 &&
                            sx < W &&
                            sy < H &&
                            inv.front(u, v, m.x(W / 2.0, H / 2.0), m.y(W / 2.0, H / 2.0))
                    )
                        d[sy.toInt() * W + sx.toInt()].toDouble() *
                            gain *
                            (1 + moire * sin(sx * f1 + sy * 0.11) * sin(sy * f2))
                    else if (sx > -25 && sy > -25 && sx < W + 25 && sy < H + 25) 15.0 else room
            }
            o[y * cw + x] = (s / (n * n)).toFloat()
        }
        val r = ceil(blur * 2.5).toInt()
        val k =
            FloatArray(2 * r + 1) { exp(-(it - r).toDouble().pow(2) / (2 * blur * blur + 1e-9)).toFloat() }
                .let { a ->
                    val s = a.sum()
                    FloatArray(a.size) { a[it] / s }
                }
        val t = FloatArray(cw * ch)
        for (y in 0 until ch) for (x in 0 until cw) {
            var s = 0f
            for (i in -r..r) s += o[y * cw + (x + i).coerceIn(0, cw - 1)] * k[i + r]
            t[y * cw + x] = s
        }
        return ByteArray(cw * ch) {
            val x = it % cw
            val y = it / cw
            var s = 0f
            for (i in -r..r) s += t[(y + i).coerceIn(0, ch - 1) * cw + x] * k[i + r]
            (s + rnd.nextGaussian() * noise).roundToInt().coerceIn(0, 255).toByte()
        }
    }

    class Case(
        val name: String,
        val dist: ClosedFloatingPointRange<Double>,
        val angle: Double,
        val fov: Double,
        val blur: Double,
        val noise: Double,
        val gain: Double = 1.0,
        val moire: Double = 0.05,
        val roll: Double = 8.0,
        val dark: Boolean = false,
        val must: Double = 0.95,
    )

    /**
     * The pairing code in the PC's window, about 7 cm wide on the same monitor, read by the same code as in the app.
     */
    fun code(
        count: Int,
        level: com.google.zxing.qrcode.decoder.ErrorCorrectionLevel =
            com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.L,
    ) {
        val link =
            "linkwand://pair?v=1&s=MaqZtJs7nYrW_qwHBmGh8A&f=Ii2y9cX6f_FejMIZKER5QJ6DgUYKCskVwJRzMf4rl2Y&n=DESKTOP-4F7K2QX"
        val q = com.google.zxing.qrcode.encoder.Encoder.encode(link, level).matrix
        val px = 264.0 / q.width
        val x0 = 660
        val y0 = 300
        val d =
            FloatArray(W * H) { i ->
                val x = i % W
                val y = i / W
                if (x in x0 - 18 until x0 + 282 && y in y0 - 18 until y0 + 282) {
                    val a = floor((x - x0) / px).toInt()
                    val b = floor((y - y0) / px).toInt()
                    if (a in 0 until q.width && b in 0 until q.width && q.get(a, b).toInt() == 1) 12f else 240f
                } else 18f
            }
        for (c in
            listOf(
                Case("20 to 35 cm", 0.2..0.35, 25.0, 66.0, 1.0, 4.0),
                Case("35 to 60 cm", 0.35..0.6, 25.0, 66.0, 1.0, 4.0, must = 0.8),
                Case("60 to 90 cm, zoom 1.8x", 0.6..0.9, 25.0, 40.0, 1.0, 5.0, must = 0.8),
                Case("a shaky hand, 20 to 35 cm", 0.2..0.35, 20.0, 66.0, 2.2, 6.0, must = 0.8),
                Case("strong stripes", 0.2..0.35, 25.0, 66.0, 1.0, 5.0, moire = 0.25, must = 0.8),
                Case("steep, up to 45 degrees", 0.2..0.35, 45.0, 66.0, 1.0, 4.0, must = 0.7),
            )) {
            val hit =
                (0 until count)
                    .map { k ->
                        java.util.concurrent.CompletableFuture.supplyAsync {
                            val rnd = Random(c.name.hashCode() * 31L + k)
                            fun span(a: Double) = (rnd.nextDouble() * 2 - 1) * a
                            val m =
                                camera(
                                    1280,
                                    960,
                                    c.fov,
                                    c.dist.start + rnd.nextDouble() * (c.dist.endInclusive - c.dist.start),
                                    span(c.angle),
                                    span(c.angle * 0.7),
                                    span(20.0),
                                    x0 + 132 + span(40.0),
                                    y0 + 132 + span(40.0),
                                )
                            val p = photo(d, m, 1280, 960, rnd, c.blur, c.noise, c.gain, c.moire, 60.0)
                            val s = Scan()
                            (0..1).any { s.look(p, 1280, 960) == link }
                        }
                    }
                    .count { it.get() }
            check(
                "pairing code, ${c.name}: read in ${hit * 100 / count}% of single pictures",
                hit >= count * c.must,
                "${q.width} squares wide",
            )
        }
    }

    fun run(count: Int): Boolean {
        code(count)
        val cw = 1280
        val ch = 960
        var fine = true
        val cases =
            listOf(
                Case("at the desk, 50 to 90 cm", 0.5..0.9, 25.0, 66.0, 1.0, 4.0),
                Case("at the desk, dark windows", 0.5..0.9, 25.0, 66.0, 1.0, 6.0, dark = true),
                Case("steep angle, up to 50 degrees", 0.6..1.0, 50.0, 66.0, 1.0, 4.0, must = 0.9),
                Case("phone held sideways or upside down", 0.5..0.9, 20.0, 66.0, 1.0, 4.0, roll = 180.0),
                Case("very close, 25 to 45 cm", 0.25..0.45, 15.0, 66.0, 1.0, 4.0, must = 0.8),
                Case("shaky hand", 0.5..0.9, 20.0, 66.0, 2.4, 6.0, must = 0.85),
                Case("bright monitor in a dark room", 0.5..0.9, 20.0, 66.0, 1.6, 7.0, gain = 1.45),
                Case("dim monitor, noisy picture", 0.5..0.9, 20.0, 66.0, 1.2, 9.0, gain = 0.35, must = 0.9),
                Case("strong stripes", 0.5..0.9, 20.0, 66.0, 0.8, 5.0, moire = 0.3, must = 0.85),
                Case("from the couch, 2 to 3 m, no zoom", 2.0..3.0, 25.0, 66.0, 1.0, 5.0, must = 0.0),
                Case("from the couch, 2 to 3 m, zoom 3x", 2.0..3.0, 25.0, 24.5, 1.2, 6.0, must = 0.9),
                Case("from the bed, 3 to 4.5 m, zoom 4x", 3.0..4.5, 25.0, 18.5, 1.3, 6.0, must = 0.9),
            )
        for (c in cases) {
            val tasks =
                (0 until count)
                    .map { k ->
                        java.util.concurrent.CompletableFuture.supplyAsync {
                            val rnd = Random(c.name.hashCode() * 31L + k)
                            fun span(a: Double) = (rnd.nextDouble() * 2 - 1) * a
                            val tx = W * (0.15 + 0.7 * rnd.nextDouble())
                            val ty = H * (0.15 + 0.7 * rnd.nextDouble())
                            val m =
                                camera(
                                    cw,
                                    ch,
                                    c.fov,
                                    c.dist.start + rnd.nextDouble() * (c.dist.endInclusive - c.dist.start),
                                    span(c.angle),
                                    span(c.angle * 0.7),
                                    span(c.roll),
                                    tx,
                                    ty,
                                )
                            val p =
                                photo(
                                    desktop(rnd, c.dark),
                                    m,
                                    cw,
                                    ch,
                                    rnd,
                                    c.blur,
                                    c.noise,
                                    c.gain,
                                    c.moire,
                                    40.0 + rnd.nextInt(120),
                                )
                            val s = Spotter()
                            val a = Aimer(marks)
                            val seen = s.look(p, cw, ch)
                            val v = a.see(seen)
                            // The finger taps somewhere on the visible monitor.
                            var worst = -1.0
                            if (v != null) {
                                for (i in 0..8) {
                                    val x = cw * (0.2 + 0.3 * (i % 3))
                                    val y = ch * (0.2 + 0.3 * (i / 3))
                                    val inv = m.back()!!
                                    val rx = inv.x(x, y)
                                    val ry = inv.y(x, y)
                                    if (rx in 0.0..W.toDouble() && ry in 0.0..H.toDouble())
                                        worst =
                                            max(
                                                worst,
                                                v.face.into(x, y).let { q -> hypot(q.first - rx, q.second - ry) },
                                            )
                                }
                            }
                            Triple(seen.size, worst, seen.any { it.id >= 8 })
                        }
                    }
                    .map { it.get() }
            val hit = tasks.filter { it.second in 0.0..60.0 }
            val e = hit.map { it.second }.sorted()
            val rate = hit.size.toDouble() / count
            check(
                "${c.name}: found in ${(rate * 100).roundToInt()}% of single pictures",
                rate >= c.must,
                if (e.isEmpty()) "nothing"
                else
                    "off by ${"%.1f".format(e[e.size / 2])} px typically, " +
                        "${"%.0f".format(e[(e.size * 0.95).toInt().coerceAtMost(e.size - 1)])} px at worst, " +
                        "${"%.1f".format(tasks.map { it.first }.average())} markers",
            )
            if (rate < c.must) fine = false
            check(
                "  nothing read wrongly",
                tasks.none { it.second > 60 || it.third },
                tasks.count { it.second > 60 || it.third },
            )
        }
        // Pictures without any marker must stay empty.
        val rnd = Random(5)
        val junk = ByteArray(cw * ch) { rnd.nextInt(256).toByte() }
        check("noise shows no markers", Spotter().look(junk, cw, ch).isEmpty())
        val m = camera(cw, ch, 66.0, 0.7, 10.0, 5.0, 3.0, 900.0, 500.0)
        val p = photo(desktop(Random(1), false), m, cw, ch, Random(2), 1.0, 4.0, 1.0, 0.05, 90.0)
        val s = Spotter()
        repeat(30) { s.look(p, cw, ch) }
        val t = System.nanoTime()
        repeat(20) { s.look(p, cw, ch) }
        check("speed", true, "${(System.nanoTime() - t) / 20_000_000.0} ms a picture on this computer")
        System.getProperty("save")?.let { f ->
            val i = java.awt.image.BufferedImage(cw, ch, java.awt.image.BufferedImage.TYPE_BYTE_GRAY)
            i.raster.setDataElements(0, 0, cw, ch, p)
            javax.imageio.ImageIO.write(i, "png", java.io.File(f))
        }
        return fine
    }
}
