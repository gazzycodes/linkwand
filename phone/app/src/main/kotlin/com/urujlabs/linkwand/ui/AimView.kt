package com.urujlabs.linkwand.ui

import android.annotation.SuppressLint
import android.graphics.*
import android.hardware.*
import android.os.SystemClock
import android.text.*
import android.view.*
import android.widget.*
import com.urujlabs.linkwand.app.*
import com.urujlabs.linkwand.core.*
import com.urujlabs.linkwand.link.*
import kotlin.math.*
import org.json.JSONObject

/** The PC's windows, drawn as light over the camera's picture. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class AimView(c: android.content.Context, private val out: Out) : Alive(c) {
    interface Out {
        fun tap(m: Int, x: Double, y: Double, unit: Double)

        fun zoom(k: Float)

        fun feel(f: Magnet.Feel)

        fun near(m: Int, x: Double, y: Double, unit: Double)

        fun crowded(on: Boolean)

        /** Another part of the still picture can be seen now. */
        fun turned() {}
    }

    /** Holds on to things, so that a shaking hand doesn't matter. */
    val magnet = Magnet()
    private val bases = HashMap<Long, Pair<String, String>>()
    private var small = listOf<Pair<Spot, Long>>()
    private var smallOn = -1
    private var tight = false
    private var tightAt = 0L
    var unit = 1.0
        private set

    private var loose = 0.0
    private val frame = DoubleArray(4)
    private var frameOf: String? = null

    private class Win(
        val m: Int,
        val x: Double,
        val y: Double,
        val w: Double,
        val h: Double,
        val name: String,
        val id: Long = 0,
    ) {
        val spot = Spot("w$id $name", "window", name, x, y, w, h)
    }

    private var wins = listOf<Win>()
    private val size = HashMap<Int, Pair<Double, Double>>()
    @Volatile private var map: Face? = null
    @Volatile private var mon = 0
    private var bmp: Bitmap? = null
    private var fade = 0f
    private var ring = 2f
    private var rx = 0f
    private var ry = 0f
    private var toss = 2f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val d = c.dp
    private val shown = HashMap<Int, FloatArray>()

    init {
        isClickable = true
        contentDescription = "Your PC's screen"
    }

    fun monitors(a: org.json.JSONArray) {
        size.clear()
        for (i in 0 until a.length()) {
            val m = a.getJSONObject(i)
            size[m.getInt("n")] = m.getDouble("w") to m.getDouble("h")
        }
    }

    fun sizeOf(m: Int) = size[m] ?: (1.0 to 1.0)

    fun windows(a: org.json.JSONArray) {
        wins =
            (0 until a.length())
                .map { a.getJSONObject(it) }
                .map {
                    Win(
                        it.getInt("m"),
                        it.getDouble("x"),
                        it.getDouble("y"),
                        it.getDouble("w"),
                        it.getDouble("h"),
                        it.optString("app").ifEmpty { it.optString("title") },
                        it.optLong("id"),
                    )
                }
        postInvalidate()
    }

    fun clear() {
        bmp = null
        map = null
        wins = emptyList()
        small = emptyList()
        magnet.reset()
        frameOf = null
        crowd(false)
        shown.clear()
        fade = 0f
        invalidate()
    }

    /** From the camera's thread: where the monitor is in this view, or nothing. */
    fun found(m: Int, w: Face?, off: Double = 0.0) {
        if (bmp != null) return
        map = w
        loose = off
        if (w != null) mon = m
        post {
            if (map != null) pull()
            if (map != null || fade > 0) wake()
        }
    }

    private var seen = 0L

    /** Lets the magnet work on where the aim is now. */
    private fun pull() {
        val n = SystemClock.uptimeMillis()
        if (n - seen > 700) magnet.reset()
        val q = raw() ?: return
        seen = n
        val f = map ?: return
        val (ex, ey) = f.into(width / 2.0 + 10 * d, height * .42)
        unit = max(hypot(ex - q.second, ey - q.third) / 10, .2)
        if (smallOn != mon) {
            small = emptyList()
            smallOn = mon
        }
        val l = small.map { it.first }
        val feel = magnet.see(n, q.second, q.third, unit, l + wins.filter { it.m == mon }.map { it.spot })
        if (feel != Magnet.Feel.NONE) out.feel(feel)
        if (magnet.pull > 0 && magnet.speed < 90) out.near(mon, magnet.x, magnet.y, unit)
        if (magnet.speed < 60) crowd(Magnet.crowded(magnet.x, magnet.y, unit, l))
    }

    private fun crowd(on: Boolean) {
        val n = SystemClock.uptimeMillis()
        if (on) tightAt = n
        val v = on || tight && bmp == null && map != null && n - tightAt < 900
        if (v != tight) {
            tight = v
            out.crowded(v)
        }
    }

    /**
     * What the PC found around a place. What it had no time to look at this time stays for a moment, unless something
     * else is there now.
     */
    fun around(m: Int, l: List<Spot>, base: JSONObject? = null) {
        base?.let { bases[it.optLong("window")] = it.optString("kind") to it.optString("name") }
        if (m != mon) return
        val n = SystemClock.uptimeMillis()
        small =
            l.map { it to n } +
                small.filter { (o, t) ->
                    n - t < 5400 &&
                        l.none {
                            it.key == o.key ||
                                it.x < o.x + o.w && o.x < it.x + it.w && it.y < o.y + o.h && o.y < it.y + it.h
                        }
                }
        smallOn = m
        if (bmp != null) invalidate()
    }

    /** The aim as it is held now, for the button. */
    fun meant(): Triple<Int, Spot?, Pair<Double, Double>>? {
        if (raw() == null) return null
        val (o, x, y) = magnet.meant(SystemClock.uptimeMillis())
        return Triple(mon, o, x to y)
    }

    /**
     * Whether something else lies hardly further from the aim than what was held. What has been lit steadily for a
     * while was seen and is meant.
     */
    fun rivals(o: Spot?, x: Double, y: Double) =
        Magnet.rivals(
                o,
                x,
                y,
                unit,
                small.map { it.first },
                if (loose < 1 && magnet.steady(SystemClock.uptimeMillis()) > 700) -.4 else loose,
            )
            .isNotEmpty()

    /** The middle of what is seen of the monitor in the still picture, and how far it goes from there. */
    fun part(): Pair<Int, DoubleArray>? {
        val f = map ?: return null
        if (bmp == null || width == 0) return null
        val (w, h) = sizeOf(mon)
        val (l, t) = f.into(0.0, 0.0)
        val (r, b) = f.into(width.toDouble(), height * .86)
        val x0 = l.coerceIn(0.0, w)
        val y0 = t.coerceIn(0.0, h)
        val x1 = r.coerceIn(0.0, w)
        val y1 = b.coerceIn(0.0, h)
        return if (x1 - x0 < 5 || y1 - y0 < 5) null
        else mon to doubleArrayOf((x0 + x1) / 2, (y0 + y1) / 2, max(x1 - x0, y1 - y0) / 2)
    }

    fun aimed() =
        if (raw() == null) null
        else magnet.on?.takeIf { it.small }.let { o -> Triple(mon, o?.atX ?: magnet.x, o?.atY ?: magnet.y) }

    fun mark() {
        rx = width / 2f
        ry = height * .42f
    }

    private fun raw() = if (bmp != null) null else spot(width / 2f, height * .42f)

    fun picture(b: Bitmap, j: JSONObject) {
        if (bmp == null || mon != j.getInt("m")) {
            z = 1f
            ox = 0f
            oy = 0f
        }
        bmp = b
        mon = j.getInt("m")
        size[mon] = j.getDouble("w") to j.getDouble("h")
        windows(j.getJSONArray("windows"))
        place()
        fade = 1f
        invalidate()
    }

    private companion object {
        const val MOST = 16f
    }

    private var z = 1f
    private var ox = 0f
    private var oy = 0f

    /** Fits the picture, then applies the zoom, and keeps it from being pushed off the screen. */
    private fun place() {
        bmp ?: return
        val (w, h) = sizeOf(mon)
        val k = min(width / w, height * .72 / h) * z
        val roomX = max(0.0, (w * k - width) / 2).toFloat()
        val roomY = max(0.0, (h * k - height * .6) / 2).toFloat()
        ox = ox.coerceIn(-roomX, roomX)
        oy = oy.coerceIn(-roomY, roomY)
        map =
            Warp.plain(k, 0.0, (width - w * k) / 2 + ox, 0.0, k, (height * .86 - h * k) / 2 + oy).let {
                Face.Flat(it.back()!!, it)
            }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = place()

    /** Puts a light around one thing on the monitor, like the link that was picked. Nothing takes it away. */
    fun light(m: Int, box: org.json.JSONArray?) {
        lit = box?.let { b -> Win(m, b.getDouble(0), b.getDouble(1), b.getDouble(2), b.getDouble(3), "") }
        invalidate()
    }

    private var lit: Win? = null

    fun catch() {
        ring = 0f
        wake()
    }

    fun toss() {
        toss = 0f
        wake()
    }

    private val pinch =
        ScaleGestureDetector(
            c,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(g: ScaleGestureDetector): Boolean {
                    if (bmp == null) {
                        out.zoom(g.scaleFactor)
                        return true
                    }
                    val n = (z * g.scaleFactor).coerceIn(1f, MOST)
                    val f = n / z
                    z = n
                    val cx = g.focusX - width / 2f
                    val cy = g.focusY - height * .43f
                    ox = cx + (ox - cx) * f
                    oy = cy + (oy - cy) * f
                    place()
                    invalidate()
                    return true
                }
            },
        )
    private var many = false
    private var moved = false
    private var lx = 0f
    private var ly = 0f
    private var x0 = 0f
    private var y0 = 0f

    override fun onTouchEvent(e: MotionEvent): Boolean {
        pinch.onTouchEvent(e)
        when (e.actionMasked) {
            0 -> {
                many = false
                moved = false
                x0 = e.x
                y0 = e.y
            }
            5 -> many = true
            2 ->
                if (bmp != null && !many && z > 1f && (moved || hypot(e.x - x0, e.y - y0) > 12 * d)) {
                    if (moved) {
                        ox += e.x - lx
                        oy += e.y - ly
                        place()
                        invalidate()
                    }
                    moved = true
                    lx = e.x
                    ly = e.y
                }
            1 ->
                if (many || moved) {
                    if (bmp != null) out.turned()
                } else if (hypot(e.x - x0, e.y - y0) < 24 * d) {
                    val s = spot(e.x, e.y)
                    if (s != null) {
                        rx = e.x
                        ry = e.y
                        catch()
                        val f = map
                        val u =
                            if (f == null) 1.0
                            else
                                f.into(e.x + 10.0 * d, e.y.toDouble()).let { q ->
                                    hypot(q.first - s.second, q.second - s.third) / 10
                                }
                        out.tap(s.first, s.second, s.third, u)
                    }
                }
        }
        return true
    }

    private fun spot(x: Float, y: Float): Triple<Int, Double, Double>? {
        val f = map ?: return null
        val (w, h) = sizeOf(mon)
        val (px, py) = f.into(x.toDouble(), y.toDouble())
        return if (px in 0.0..w && py in 0.0..h) Triple(mon, px, py) else null
    }

    fun middle() =
        raw()?.let {
            mark()
            if (seen == 0L) it else Triple(it.first, magnet.x, magnet.y)
        }

    /** The picture is so large that a finger can tell things apart. */
    val close
        get() = bmp != null && z * min(width / sizeOf(mon).first, height * .72 / sizeOf(mon).second) > .9 * d

    /** Shows a part of the picture so large that everything in it is easy to hit. */
    fun closeTo(x: Double, y: Double) {
        val (w, h) = sizeOf(mon)
        if (width == 0) return
        z = (1.2f * d / min(width / w, height * .72 / h).toFloat()).coerceIn(1f, MOST)
        val k = min(width / w, height * .72 / h) * z
        ox = ((w / 2 - x) * k).toFloat()
        oy = ((h / 2 - y) * k).toFloat()
        place()
        invalidate()
    }

    override fun step(dt: Float): Boolean {
        val to = if (map != null) 1f else 0f
        fade += (to - fade) * (1 - exp(-dt * 10))
        if (fade < .01f) fade = 0f
        if (ring < 1) ring += dt / .6f
        if (toss < 1) toss += dt / .5f
        // The light jumps from the middle onto what is held, and from one thing to the next.
        val o = magnet.on?.takeIf { it.small && bmp == null && map != null }
        var slide = false
        if (o == null) frameOf = null
        else {
            if (frameOf == null) {
                val u = unit * 18
                frame[0] = magnet.x - u
                frame[1] = magnet.y - u
                frame[2] = 2 * u
                frame[3] = 2 * u
            }
            frameOf = o.key
            val e = 3 + unit
            val k = 1 - exp(-dt * 24.0)
            val t = doubleArrayOf(o.x - e, o.y - e, o.w + 2 * e, o.h + 2 * e)
            for (i in 0..3) {
                val g = t[i] - frame[i]
                frame[i] += g * k
                if (abs(g) > unit) slide = true else if (abs(g) < unit * .3) frame[i] = t[i]
            }
        }
        return slide || ring < 1 || toss < 1 || bmp == null && (map != null && fade < .99f || map == null && fade > 0)
    }

    override fun onDraw(c: Canvas) {
        val m = map
        val b = bmp
        if (b != null && m != null) {
            val (w, h) = sizeOf(mon)
            p.reset()
            p.isAntiAlias = true
            p.isFilterBitmap = true
            c.drawBitmap(
                b,
                null,
                m.out(0.0, 0.0).let { q ->
                    val e = m.out(w, h)
                    RectF(q.first.toFloat(), q.second.toFloat(), e.first.toFloat(), e.second.toFloat())
                },
                p,
            )
        }
        if (m != null && fade > 0) {
            var hit = false
            val held = magnet.on
            // The front window last, so it lies on top like on the PC.
            val vis = wins.filter { it.m == mon }.take(8)
            val tiny = b == null && held?.small == true
            val on =
                if (b != null || held == null) null
                else if (tiny) vis.firstOrNull { it.spot.far(magnet.x, magnet.y) == 0.0 }
                else vis.firstOrNull { it.spot.key == held.key }
            for (w in vis.asReversed()) {
                val front = w === on && !tiny
                val i = vis.indexOf(w)
                val q = corners(m, w.x, w.y, w.w, w.h)
                if (q.any { it.isNaN() || abs(it) > 30000 }) continue
                // Follows softly, so a shaking hand doesn't make the light shiver.
                val o = shown[i]
                val z =
                    if (o == null || b != null || abs(o[0] - q[0]) > 60 * d) q
                    else FloatArray(q.size) { o[it] + (q[it] - o[it]) * .55f }
                shown[i] = z
                path.rewind()
                path.moveTo(z[0], z[1])
                for (k in 1 until z.size / 2) path.lineTo(z[2 * k], z[2 * k + 1])
                path.close()
                p.reset()
                p.isAntiAlias = true
                if (front) {
                    hit = true
                    p.style = Paint.Style.FILL
                    p.color = Look.fade(look.a, .16f * fade)
                    c.drawPath(path, p)
                }
                p.style = Paint.Style.STROKE
                p.strokeJoin = Paint.Join.ROUND
                p.strokeWidth = (if (front) 9 else 5) * d
                p.color = Look.fade(if (front) look.a else look.b, .22f * fade)
                c.drawPath(path, p)
                p.strokeWidth = (if (front) 2.6f else 1.5f) * d
                p.color = Look.fade(if (front) look.a else look.b, (if (front) 1f else .8f) * fade)
                c.drawPath(path, p)
                if (front) tag(c, called(w), (z[0] + z[8]) / 2, max(z[1], z[9]))
            }
            // While something small is held, only that stands out.
            if (b == null && held != null && tiny && frameOf != null) {
                hit = true
                val q = corners(m, frame[0], frame[1], frame[2], frame[3])
                if (q.none { it.isNaN() || abs(it) > 30000 }) {
                    path.rewind()
                    path.moveTo(q[0], q[1])
                    for (k in 1 until q.size / 2) path.lineTo(q[2 * k], q[2 * k + 1])
                    path.close()
                    val firm = magnet.firm
                    p.reset()
                    p.isAntiAlias = true
                    p.style = Paint.Style.FILL
                    p.color = Look.fade(look.a, (if (firm) .3f else .16f) * fade)
                    c.drawPath(path, p)
                    p.style = Paint.Style.STROKE
                    p.strokeJoin = Paint.Join.ROUND
                    p.strokeWidth = 9 * d
                    p.color = Look.fade(look.a, .25f * fade)
                    c.drawPath(path, p)
                    p.strokeWidth = (if (firm) 3.2f else 2f) * d
                    p.color = Look.fade(look.a, fade)
                    c.drawPath(path, p)
                    tag(
                        c,
                        (if (held.kind == "link") "Link: " else "File: ") + held.name,
                        (q[0] + q[8]) / 2,
                        min(q[1], q[9]) - 24 * d,
                    )
                }
            }
            // In the enlarged picture everything that can be taken has a line around it.
            if (b != null && smallOn == mon) {
                p.reset()
                p.isAntiAlias = true
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.6f * d
                p.color = Look.fade(look.a, .75f)
                for ((o, _) in small) {
                    val q = m.out(o.x - 1, o.y - 1)
                    val e = m.out(o.x + o.w + 1, o.y + o.h + 1)
                    if ((e.second - q.second) > 14 * d)
                        c.drawRoundRect(
                            q.first.toFloat(),
                            q.second.toFloat(),
                            e.first.toFloat(),
                            e.second.toFloat(),
                            4 * d,
                            4 * d,
                            p,
                        )
                }
            }
            lit?.takeIf { it.m == mon }
                ?.let { w ->
                    val e = 5.0
                    val q = corners(m, w.x - e, w.y - e, w.w + 2 * e, w.h + 2 * e)
                    if (q.none { it.isNaN() || abs(it) > 30000 }) {
                        path.rewind()
                        path.moveTo(q[0], q[1])
                        for (k in 1 until q.size / 2) path.lineTo(q[2 * k], q[2 * k + 1])
                        path.close()
                        p.reset()
                        p.isAntiAlias = true
                        p.style = Paint.Style.FILL
                        p.color = Look.fade(look.a, .28f)
                        c.drawPath(path, p)
                        p.style = Paint.Style.STROKE
                        p.strokeJoin = Paint.Join.ROUND
                        p.strokeWidth = 3 * d
                        p.color = look.a
                        c.drawPath(path, p)
                    }
                }
            if (b == null) sight(c, hit, magnet.firm && tiny)
        } else if (b == null) sight(c, false, false)
        if (ring < 1)
            for (k in 0..1) {
                val t = (ring * 1.3f - k * .3f).coerceIn(0f, 1f)
                if (t <= 0 || t >= 1) continue
                p.reset()
                p.isAntiAlias = true
                p.style = Paint.Style.STROKE
                p.strokeWidth = 5 * d * (1 - t)
                p.color = Look.fade(if (k == 0) look.a else look.b, 1 - t)
                c.drawCircle(rx, ry, (12 + 130 * t) * d, p)
            }
        if (toss < 1) {
            val t = toss
            p.reset()
            p.isAntiAlias = true
            val y = height * (1f - .58f * t)
            p.style = Paint.Style.STROKE
            p.strokeCap = Paint.Cap.ROUND
            for (k in 0..6) {
                p.strokeWidth = (6 - k * .6f) * d
                p.color = Look.fade(if (k % 2 == 0) look.a else look.b, (1 - t) * (1 - k / 8f))
                val x = width / 2f + (k - 3) * 9 * d * (1 - t)
                c.drawLine(x, y, x, y + 90 * d * (1 - t), p)
            }
        }
    }

    /** What a grab takes from a window as a whole. */
    private fun called(w: Win): String {
        val (k, n) = bases[w.id] ?: return w.name
        return when (k) {
            "page" -> "Page: $n"
            "folder" -> "Folder: $n"
            "shut" -> "Private: ${w.name}"
            else -> "Window: ${w.name}"
        }
    }

    /** The name of what is held, on a small plate that always stays on the screen. */
    private fun tag(c: Canvas, name: String, x: Float, y: Float) {
        val t = name.trim().let { if (it.length > 34) it.take(33).trimEnd() + "\u2026" else it }
        if (t.isEmpty()) return
        p.reset()
        p.isAntiAlias = true
        p.style = Paint.Style.FILL
        p.textSize = 14 * resources.displayMetrics.scaledDensity
        p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        val tw = p.measureText(t)
        val tx = x.coerceIn(tw / 2 + 16 * d, max(tw / 2 + 16 * d, width - tw / 2 - 16 * d))
        val ty = y.coerceIn(78 * d, height * .7f)
        p.color = Look.fade(look.a, fade)
        c.drawRoundRect(tx - tw / 2 - 11 * d, ty - 15 * d, tx + tw / 2 + 11 * d, ty + 15 * d, 15 * d, 15 * d, p)
        p.color = look.on
        c.drawText(t, tx - tw / 2, ty + 5 * d, p)
    }

    /**
     * Around the edge of something on the monitor, with points between the corners because a curved monitor bends its
     * long sides.
     */
    private fun corners(m: Face, x: Double, y: Double, w: Double, h: Double) =
        FloatArray(16 * 2).also { a ->
            for (i in 0 until 16) {
                val t = (i % 4) / 4.0
                val (u, v) =
                    when (i / 4) {
                        0 -> t to 0.0
                        1 -> 1.0 to t
                        2 -> 1 - t to 1.0
                        else -> 0.0 to 1 - t
                    }
                val (px, py) = m.out(x + w * u, y + h * v)
                a[2 * i] = px.toFloat()
                a[2 * i + 1] = py.toFloat()
            }
        }

    private fun sight(c: Canvas, hit: Boolean, firm: Boolean) {
        val x = width / 2f
        val y = height * .42f
        val r = (if (firm) 13 else if (hit) 17 else 22) * d
        p.reset()
        p.isAntiAlias = true
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2.4f * d
        p.strokeCap = Paint.Cap.ROUND
        p.color = if (hit) look.a else Color.WHITE
        for (k in 0..3) c.drawArc(x - r, y - r, x + r, y + r, k * 90 + 20f, 50f, false, p)
        p.style = Paint.Style.FILL
        c.drawCircle(x, y, 2.4f * d, p)
    }
}
