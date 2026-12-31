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

/** The round pad: a drop of light that leans with the hand. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Orb(c: android.content.Context, private val turns: Boolean, private val out: Out) : Alive(c) {
    interface Out {
        fun down(t: Long)

        fun up(t: Long, sure: Boolean)

        fun tap()

        fun drag(dx: Float, dy: Float, ms: Float, t: Long)
    }

    /** The PC's button is held down: the ring closes in and stays bright until it's let go. */
    var shut = false
        set(v) {
            if (v != field) {
                field = v
                invalidate()
            }
        }

    var grab = false
        set(v) {
            if (v != field) {
                field = v
                wake()
                if (Fx.level == "off") invalidate()
            }
        }

    private var g = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var e = 0f
    private var ox = 0f
    private var oy = 0f
    private var vx = 0f
    private var vy = 0f
    private var held = false
    private var t0 = 0L
    private var lx = 0f
    private var ly = 0f
    private var lt = 0L
    private var far = 0f
    private var ring = 2f

    init {
        isClickable = true
        contentDescription =
            if (turns)
                "Hold and turn the phone to move the pointer. Tap to click, twice to open. Tap, then hold to drag."
            else "Drag to move the pointer. Tap to click, twice to open. Tap, then hold to drag."
    }

    override fun onTouchEvent(m: MotionEvent): Boolean {
        val d = context.dp
        when (m.actionMasked) {
            0 -> {
                parent.requestDisallowInterceptTouchEvent(true)
                held = true
                t0 = m.eventTime
                lx = m.rawX
                ly = m.rawY
                lt = t0
                far = 0f
                out.down(m.eventTime)
                wake()
            }
            2 -> {
                val dx = (m.rawX - lx) / d
                val dy = (m.rawY - ly) / d
                far += hypot(dx, dy)
                if (!turns) {
                    out.drag(dx, dy, (m.eventTime - lt).toFloat(), m.eventTime)
                    if (far > 8) lean(dx * 4, dy * 4)
                }
                lx = m.rawX
                ly = m.rawY
                lt = m.eventTime
            }
            1,
            3 -> {
                val tap = m.actionMasked == 1 && m.eventTime - t0 < Grip.TAP
                held = false
                out.up(m.eventTime, m.actionMasked == 1)
                if (tap) ring = 0f
                wake()
            }
        }
        return true
    }

    fun drop() {
        held = false
        wake()
    }

    override fun performClick(): Boolean {
        out.tap()
        return super.performClick()
    }

    fun lean(x: Float, y: Float) {
        vx += x * 3
        vy += y * 3
        wake()
    }

    override fun step(dt: Float): Boolean {
        e += ((if (held || grab) 1f else 0f) - e) * (1 - exp(-dt * 11))
        g += ((if (grab) 1f else 0f) - g) * (1 - exp(-dt * 16))
        if (!grab && g < .01f) g = 0f else if (grab && g > .99f) g = 1f
        val k = exp(-dt * 9)
        vx *= k
        vy *= k
        ox += (vx - ox) * (1 - exp(-dt * 12))
        oy += (vy - oy) * (1 - exp(-dt * 12))
        if (ring < 1) ring += dt / .45f
        val rest = !held && !grab && g == 0f && e < .01f && abs(ox) + abs(oy) < .4f && ring >= 1
        if (rest) {
            e = 0f
            ox = 0f
            oy = 0f
            vx = 0f
            vy = 0f
        }
        return !rest &&
            !((held || grab) &&
                (g == 0f || g == 1f) &&
                e > .99f &&
                abs(ox) + abs(oy) < .4f &&
                abs(vx) + abs(vy) < .4f &&
                ring >= 1)
    }

    override fun onDraw(c: Canvas) {
        val d = context.dp
        if (Fx.level == "off") g = if (grab) 1f else 0f
        val r = min(width, height) * (.40f - .035f * g)
        val x = width / 2f
        val y = height / 2f
        val m = r * .5f
        val q = hypot(ox, oy).coerceAtLeast(.01f)
        val f = min(q, m) / q
        val bx = x + ox * f
        val by = y + oy * f
        p.style = Paint.Style.FILL
        p.shader =
            RadialGradient(
                bx,
                by,
                r * 1.12f,
                intArrayOf(Look.fade(look.a, .20f + .45f * e), Look.fade(look.b, .16f + .26f * e), 0),
                floatArrayOf(0f, .52f, 1f),
                Shader.TileMode.CLAMP,
            )
        c.drawCircle(x, y, r * 1.12f, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = (2 + 1.5f * e + 5f * g) * d
        if (shut) {
            p.color = WARNED
            p.pathEffect = DashPathEffect(floatArrayOf(9 * d, 7 * d), 0f)
        } else p.shader = SweepGradient(x, y, intArrayOf(look.a, look.b, look.a), null)
        c.drawCircle(x, y, r, p)
        p.shader = null
        p.pathEffect = null
        if (ring < 1) {
            p.color = Look.fade(look.a, 1 - ring)
            p.strokeWidth = 3 * d * (1 - ring)
            c.drawCircle(x, y, r * (1 + .3f * ring), p)
        }
        p.style = Paint.Style.FILL
        p.color = Look.mix(look.card, look.a, g)
        c.drawCircle(bx, by, r * .3f, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.6f * d
        p.color = Look.mix(look.line, look.a, e)
        c.drawCircle(bx, by, r * .3f, p)
        Icons.draw(
            c,
            if (shut) "lock" else "move",
            bx,
            by,
            r * .28f,
            p.apply {
                color = if (shut) WARNED else Look.mix(Look.mix(look.dim, look.a, e), look.on, g)
                style = Paint.Style.FILL
            },
        )
        p.style = Paint.Style.FILL
        p.color = look.dim
        p.textAlign = Paint.Align.CENTER
        p.textSize = 14 * resources.displayMetrics.scaledDensity
        p.typeface = null
        if (grab) p.color = look.text
        val l =
            when {
                grab -> listOf("Holding it", "Let go to drop")
                e < .5f ->
                    listOf(
                        if (turns) "Hold and turn the phone" else "Drag to move",
                        "Tap to click, twice to open",
                        "Tap, then hold to drag",
                    )
                else -> return
            }
        p.alpha = ((if (grab) g else 1 - e * 2) * 255).toInt().coerceIn(0, 255)
        val row = p.textSize * 1.35f
        val n = if (r > 120 * d) l.size else 1
        for (i in 0 until n) {
            val ty = y + r * (if (n > 1) .52f else .56f) + row * i
            val half = sqrt(max(0f, r * r - (ty - y) * (ty - y))) - 10 * d
            val w = p.measureText(l[i])
            val size = p.textSize
            p.textSize = size * min(1f, 2 * half / w)
            if (p.textSize > 9 * d) c.drawText(l[i], x, ty, p)
            p.textSize = size
        }
    }
}

@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Volume(c: android.content.Context, private val set: (Int) -> Unit) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var f = .5f
    private var held = false
    private var sent = -1
    private var at = 0L

    init {
        contentDescription = "Volume"
        isClickable = true
    }

    fun at(v: Float) {
        if (!held && SystemClock.uptimeMillis() - at > 1200 && v != f) {
            f = v.coerceIn(0f, 1f)
            invalidate()
        }
    }

    override fun setEnabled(e: Boolean) {
        super.setEnabled(e)
        alpha = if (e) 1f else .4f
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return true
        when (e.actionMasked) {
            0,
            2 -> {
                parent.requestDisallowInterceptTouchEvent(true)
                held = true
                val r = height / 2f
                f = ((e.x - r) / (width - 2 * r)).coerceIn(0f, 1f)
                val v = (f * 100).roundToInt()
                val n = SystemClock.uptimeMillis()
                if (v != sent && n - at > 45) {
                    sent = v
                    at = n
                    set(v)
                }
                invalidate()
            }
            1,
            3 -> {
                held = false
                at = SystemClock.uptimeMillis()
                val v = (f * 100).roundToInt()
                if (v != sent) {
                    sent = v
                    set(v)
                }
                invalidate()
            }
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        val d = context.dp
        val cy = height / 2f
        val r = height / 2f
        val x0 = r
        val x1 = width - r
        p.shader = null
        p.strokeCap = Paint.Cap.ROUND
        p.style = Paint.Style.STROKE
        p.strokeWidth = 10 * d
        p.color = look.high
        c.drawLine(x0, cy, x1, cy, p)
        val x = x0 + (x1 - x0) * f
        p.shader = LinearGradient(x0, 0f, x1, 0f, look.b, look.a, Shader.TileMode.CLAMP)
        if (f > 0) c.drawLine(x0, cy, x, cy, p)
        p.shader = null
        p.style = Paint.Style.FILL
        p.color = look.text
        c.drawCircle(x, cy, (if (held) 14 else 11) * d, p)
    }
}
