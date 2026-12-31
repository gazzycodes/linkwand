package com.urujlabs.linkwand.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.os.Build
import android.view.Choreographer
import android.view.View
import com.urujlabs.linkwand.core.*
import kotlin.math.*

/**
 * All moving light. Every effect has an end: it asks for the next frame only while there is something left to move, so
 * a screen nobody touches draws nothing at all.
 */
object Fx {
    @Volatile var level = "full"
    /** Frames asked for since the start, so tests can see that a still screen costs nothing. */
    @Volatile var frames = 0L
}

abstract class Alive(c: Context) : View(c), Choreographer.FrameCallback {
    private var on = false
    private var last = 0L

    protected fun wake() {
        if (!on && isAttachedToWindow && Fx.level != "off") {
            on = true
            last = 0
            Choreographer.getInstance().postFrameCallback(this)
        } else {
            if (Fx.level == "off") {
                var n = 0
                while (n++ < 90 && step(.05f)) {}
            }
            invalidate()
        }
    }

    override fun doFrame(t: Long) {
        if (!on) return
        val dt = if (last == 0L) .016f else ((t - last) / 1e9f).coerceIn(.001f, .05f)
        last = t
        Fx.frames++
        on = isShown && step(dt)
        invalidate()
        if (on) Choreographer.getInstance().postFrameCallback(this)
    }

    /** Moves everything on. False when all is still. */
    abstract fun step(dt: Float): Boolean

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        on = false
    }
}

/** The two devices and the light between them. */
class LinkView(c: Context) : Alive(c) {
    private class Beam(var t: Float, val y: Float, val up: Boolean)

    private val beams = ArrayList<Beam>()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val add = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private val r = java.util.Random()
    var on = false
        set(v) {
            if (v != field) {
                field = v
                if (v) burst(false)
                invalidate()
            }
        }

    var pcName = ""
        set(v) {
            if (v != field) {
                field = v
                invalidate()
            }
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        beams.clear()
    }

    fun burst(up: Boolean, n: Int = 16) {
        if (Fx.level == "off" || beams.size > 60) return
        repeat(n) { beams.add(Beam(-it * .05f, r.nextFloat() - .5f, up)) }
        wake()
    }

    override fun step(dt: Float): Boolean {
        for (b in beams) b.t += dt / .95f
        beams.removeAll { it.t >= 1f }
        return beams.isNotEmpty()
    }

    override fun onDraw(c: Canvas) {
        val d = context.dp
        val w = width.toFloat()
        val h = height.toFloat()
        val cy = h * .5f
        val pw = 104 * d
        val ph = 64 * d
        val fw = 38 * d
        val fh = 76 * d
        val fx = w * .2f - fw / 2
        val px = w * .74f - pw / 2
        val x0 = fx + fw + 5 * d
        val x1 = px - 5 * d
        val dim = Look.fade(look.dim, .7f)
        fun wave(y: Float, x: Float) = cy + sin((x - x0) / (x1 - x0) * PI.toFloat()) * y * 46 * d
        p.xfermode = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.3f * d
        p.pathEffect = if (on) null else DashPathEffect(floatArrayOf(2.5f * d, 6 * d), 0f)
        for (i in -3..3) {
            path.rewind()
            var x = x0
            path.moveTo(x, cy)
            while (x < x1) {
                x = min(x + 6 * d, x1)
                path.lineTo(x, wave(i / 6f, x))
            }
            p.shader = if (on) LinearGradient(x0, 0f, x1, 0f, look.b, look.a, Shader.TileMode.CLAMP) else null
            p.color = dim
            p.alpha = ((if (on) .42f - abs(i) * .07f else .35f) * 255).toInt()
            c.drawPath(path, p)
        }
        p.pathEffect = null
        p.style = Paint.Style.FILL
        p.shader = null
        if (!look.light) p.xfermode = add
        for (b in beams) {
            if (b.t < 0) continue
            val e = if (b.t < .5f) 2 * b.t * b.t else 1 - (2 - 2 * b.t).pow(2) / 2
            val x = if (b.up) x0 + (x1 - x0) * e else x1 - (x1 - x0) * e
            val dir = if (b.up) 1 else -1
            for (j in 0..10) {
                val q = x - dir * j * 5 * d
                if (q < x0 || q > x1) continue
                p.color = if (j < 2) look.a else look.b
                p.alpha = ((1 - j / 11f) * sin(b.t * PI.toFloat()) * 255).toInt()
                c.drawCircle(q, wave(b.y, q), (3f - j * .2f) * d, p)
            }
        }
        p.xfermode = null
        fun body(x: Float, y: Float, bw: Float, bh: Float, q: Float) {
            p.style = Paint.Style.FILL
            p.shader = null
            p.color = look.low
            c.drawRoundRect(x, y, x + bw, y + bh, q, q, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 2 * d
            p.color = dim
            p.shader = if (on) LinearGradient(x, y, x + bw, y + bh, look.a, look.b, Shader.TileMode.CLAMP) else null
            c.drawRoundRect(x, y, x + bw, y + bh, q, q, p)
        }
        body(fx, cy - fh / 2, fw, fh, 9 * d)
        body(px, cy - ph / 2 - 5 * d, pw, ph, 7 * d)
        c.drawLine(px + pw / 2, cy + ph / 2 - 5 * d, px + pw / 2, cy + ph / 2 + 6 * d, p)
        c.drawLine(px + pw / 2 - 18 * d, cy + ph / 2 + 7 * d, px + pw / 2 + 18 * d, cy + ph / 2 + 7 * d, p)
        if (pcName.isNotEmpty()) {
            p.style = Paint.Style.FILL
            p.shader = null
            p.color = look.text
            p.textSize = 12.5f * resources.displayMetrics.scaledDensity
            p.textAlign = Paint.Align.CENTER
            p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            val t =
                android.text.TextUtils.ellipsize(
                        pcName,
                        android.text.TextPaint(p),
                        pw - 14 * d,
                        android.text.TextUtils.TruncateAt.END,
                    )
                    .toString()
            c.drawText(t, px + pw / 2, cy, p)
        }
    }
}

/** The trackpad: a field of points that bends and lights up under the fingers. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class PadView(c: Context, val fingers: Fingers) : Alive(c) {
    private class Spot {
        var x = 0f
        var y = 0f
        var e = 0f
        var down = false
    }

    private val spots = Array(3) { Spot() }

    private class Ring(val x: Float, val y: Float, var t: Float, val c: Int)

    private val rings = ArrayList<Ring>()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = c.dp
    private var pts = FloatArray(0)
    private var still: Bitmap? = null

    /** The pointer is over a program that Windows protects: the edge turns into a warning. */
    var shut = false
        set(v) {
            if (v != field) {
                field = v
                still = null
                invalidate()
            }
        }

    private var ox = 0f
    private var oy = 0f
    var hint = "Slide to move"
    private var shader: Any? = null
    private var used = false

    init {
        isClickable = true
        contentDescription = "Trackpad"
        if (Build.VERSION.SDK_INT >= 33)
            try {
                shader = RuntimeShader(CODE)
            } catch (_: Exception) {}
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        fingers.width = w / d
        still = null
        val g = 22 * d
        val nx = (w / g).toInt() + 1
        val ny = (h / g).toInt() + 1
        pts = FloatArray(nx * ny * 2)
        val ox = (w - (nx - 1) * g) / 2
        val oy = (h - (ny - 1) * g) / 2
        for (i in 0 until nx * ny) {
            pts[2 * i] = ox + i % nx * g
            pts[2 * i + 1] = oy + i / nx * g
        }
    }

    /** A finger comes down on an empty pad. */
    var begin: () -> Unit = {}
    private val beat = Runnable {
        fingers.tick(android.os.SystemClock.uptimeMillis())
        plan()
    }

    private fun plan() {
        removeCallbacks(beat)
        if (fingers.wake >= 0)
            postDelayed(beat, (fingers.wake - android.os.SystemClock.uptimeMillis()).coerceAtLeast(1))
    }

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        // From the screen's own corner: if the page around the pad moves, the finger didn't.
        if (e.actionMasked == 0) {
            ox = e.rawX - e.x
            oy = e.rawY - e.y
        }
        val i = e.actionIndex
        when (e.actionMasked) {
            0,
            5 -> {
                parent.requestDisallowInterceptTouchEvent(true)
                used = true
                if (e.actionMasked == 0) begin()
                fingers.down(e.getPointerId(i), (e.getRawX(i) - ox) / d, (e.getRawY(i) - oy) / d, e.eventTime)
                if (e.actionMasked == 0 && Build.VERSION.SDK_INT >= 30) requestUnbufferedDispatch(e)
            }
            2 -> {
                val ids = IntArray(e.pointerCount) { e.getPointerId(it) }
                fingers.missed(
                    ids,
                    e.historySize,
                    { i, h -> (e.getHistoricalX(i, h) + e.getRawX(i) - e.getX(i) - ox) / d },
                    { i, h -> (e.getHistoricalY(i, h) + e.getRawY(i) - e.getY(i) - oy) / d },
                ) { h ->
                    e.getHistoricalEventTime(h)
                }
                fingers.move(
                    ids,
                    FloatArray(e.pointerCount) { (e.getRawX(it) - ox) / d },
                    FloatArray(e.pointerCount) { (e.getRawY(it) - oy) / d },
                    e.eventTime,
                )
            }
            1,
            6 -> fingers.up(e.getPointerId(i), e.eventTime)
            3 -> fingers.cancel()
        }
        val gone = if (e.actionMasked == 6 || e.actionMasked == 1 || e.actionMasked == 3) i else -1
        for (k in spots.indices) {
            val s = spots[k]
            if (k < e.pointerCount && k != gone && e.actionMasked != 3) {
                if (!s.down) {
                    s.x = e.getX(k)
                    s.y = e.getY(k)
                }
                s.down = true
            } else s.down = false
            if (s.down) {
                s.x = e.getX(k)
                s.y = e.getY(k)
            }
        }
        plan()
        if (Fx.level != "off") wake() else if (e.actionMasked != 2) invalidate()
        return true
    }

    override fun performClick(): Boolean {
        fingers.down(0, 100f, 100f, 0)
        fingers.up(0, 40)
        fingers.tick(1000)
        return super.performClick()
    }

    /** A ring where something happened. */
    fun ring(x: Float = spots[0].x, y: Float = spots[0].y, c: Int = look.a) {
        if (Fx.level == "off") return
        rings.add(Ring(x, y, 0f, c))
        wake()
    }

    override fun step(dt: Float): Boolean {
        var live = false
        for (s in spots) {
            val to = if (s.down) 1f else 0f
            s.e += (to - s.e) * (1 - exp(-dt * if (s.down) 16f else 5.5f))
            if (s.e < .012f && !s.down) s.e = 0f
            if (s.down && s.e < .985f || !s.down && s.e > 0) live = true
        }
        for (r in rings) r.t += dt / .55f
        rings.removeAll { it.t >= 1 }
        return live || rings.isNotEmpty()
    }

    private fun base(c: Canvas) {
        p.shader = null
        p.style = Paint.Style.FILL
        p.color = look.low
        val r = 22 * d
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
    }

    override fun onDraw(c: Canvas) {
        val r = 22 * d
        val w = width.toFloat()
        val h = height.toFloat()
        val lit = spots.any { it.e > 0 } || rings.isNotEmpty()
        val s = shader
        if (lit && Fx.level == "full" && Build.VERSION.SDK_INT >= 33 && s is RuntimeShader && c.isHardwareAccelerated) {
            s.setFloatUniform("size", w, h)
            s.setFloatUniform("d", d)
            for (k in 0..2) s.setFloatUniform("t$k", spots[k].x, spots[k].y, spots[k].e)
            val q = rings.lastOrNull()
            s.setFloatUniform("ring", q?.x ?: 0f, q?.y ?: 0f, q?.t ?: 2f)
            s.setColorUniform("a", look.a)
            s.setColorUniform("b", look.b)
            s.setColorUniform("base", look.low)
            s.setColorUniform("dot", look.dim)
            s.setFloatUniform("sum", if (look.light) 0f else 1f)
            p.shader = s
            p.style = Paint.Style.FILL
            c.drawRoundRect(0f, 0f, w, h, r, r, p)
            p.shader = null
        } else {
            base(c)
            p.color = Look.fade(look.dim, .34f)
            p.strokeCap = Paint.Cap.ROUND
            p.strokeWidth = 1.9f * d
            p.style = Paint.Style.STROKE
            c.drawPoints(pts, p)
            for (q in spots) if (q.e > 0) {
                val z = 96 * d * (.7f + .3f * q.e)
                p.style = Paint.Style.FILL
                p.shader =
                    RadialGradient(
                        q.x,
                        q.y,
                        z,
                        intArrayOf(Look.fade(look.a, .55f * q.e), Look.fade(look.b, .22f * q.e), 0),
                        floatArrayOf(0f, .45f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                c.drawCircle(q.x, q.y, z, p)
                p.shader = null
            }
            for (q in rings) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 3 * d * (1 - q.t)
                p.color = Look.fade(q.c, 1 - q.t)
                c.drawCircle(q.x, q.y, (18 + 92 * q.t) * d, p)
            }
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.2f * d
        p.color = look.line
        if (shut) {
            p.strokeWidth = 2.6f * d
            p.color = WARNED
            p.pathEffect = DashPathEffect(floatArrayOf(9 * d, 7 * d), 0f)
        }
        val q = p.strokeWidth / 2
        c.drawRoundRect(q, q, w - q, h - q, r, r, p)
        p.pathEffect = null
        p.strokeWidth = 1.2f * d
        if (shut)
            Icons.draw(
                c,
                "lock",
                (w - Fingers.RAIL * d) / 2,
                h / 2,
                min(38 * d, h * .5f),
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WARNED },
            )
        // The strip for scrolling with one finger, marked so it can be found.
        val x = w - Fingers.RAIL * d
        p.color = Look.fade(look.line, .8f)
        c.drawLine(x, 26 * d, x, h - 26 * d, p)
        val pc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = look.dim }
        Icons.draw(c, "chevron-up", x + Fingers.RAIL * d / 2, 30 * d, 20 * d, pc)
        Icons.draw(c, "chevron-down", x + Fingers.RAIL * d / 2, h - 30 * d, 20 * d, pc)
        // The hint keeps inside the pad with any letter size, and makes way for the lock.
        if (!used && !shut) {
            p.style = Paint.Style.FILL
            p.color = look.dim
            p.textAlign = Paint.Align.CENTER
            p.textSize = 15 * resources.displayMetrics.scaledDensity
            val l = hint.split('\n')
            p.textSize *= min(1f, (x - 24 * d) / l.maxOf { p.measureText(it) })
            val row = p.textSize * 1.55f
            if (h > row * l.size + 12 * d)
                l.forEachIndexed { i, t ->
                    c.drawText(t, x / 2, h / 2 + (i - (l.size - 1) / 2f) * row + p.textSize * .35f, p)
                }
        }
    }

    private companion object {
        const val CODE =
            """
uniform float2 size;
uniform float d;
uniform float3 t0;
uniform float3 t1;
uniform float3 t2;
uniform float3 ring;
uniform float sum;
layout(color) uniform half4 a;
layout(color) uniform half4 b;
layout(color) uniform half4 base;
layout(color) uniform half4 dot;

// How far a finger at t.xy pulls the point p towards itself. t.z is how strongly it presses.
float2 pull(float2 p, float3 t) {
    float2 v = p - t.xy;
    float q = length(v) / (92.0 * d);
    return -normalize(v + 0.001) * t.z * exp(-q * q) * q * 26.0 * d;
}

float glow(float2 p, float3 t) {
    float q = length(p - t.xy) / (84.0 * d);
    return t.z * exp(-q * q);
}

half4 main(float2 p) {
    // The ring that runs out from a tap: ring.xy is where, ring.z how far along it is.
    float2 v = p - ring.xy;
    float l = length(v);
    float rr = (16.0 + 150.0 * ring.z) * d;
    float w = ring.z < 1.0 ? exp(-pow((l - rr) / (14.0 * d), 2.0)) * (1.0 - ring.z) : 0.0;
    float2 q = p + pull(p, t0) + pull(p, t1) + pull(p, t2) + (l > 1.0 ? v / l : float2(0)) * w * 12.0 * d;
    float g = glow(p, t0) + glow(p, t1) + glow(p, t2);

    // The grid of dots, bent by all of that.
    float2 c = (fract((q - size * 0.5) / (22.0 * d)) - 0.5) * 22.0 * d;
    float m = clamp(g + w, 0.0, 1.0);
    float k = 1.0 - smoothstep((0.9 + 2.0 * m) * d, (1.9 + 2.2 * m) * d, length(c));
    half3 lit = mix(b.rgb, a.rgb, half(smoothstep(0.0, 0.9, m)));
    half3 o = base.rgb;
    half gg = half(g * g * 0.42 + w * 0.3);
    o = mix(mix(o, lit, gg), o + lit * gg, half(sum));
    o = mix(o, mix(dot.rgb, lit, half(m)), half(k * (0.34 + 0.66 * m)));
    return half4(min(o, half3(1.0)), 1.0);
}"""
    }
}
