package com.urujlabs.linkwand.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.graphics.*
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import com.urujlabs.linkwand.app.Need
import com.urujlabs.linkwand.link.*

/** Scans the PC's code and waits for the yes on the PC. */
class PairPage(a: MainActivity, private var offer: Offer? = null) : Page(a) {
    private val scan = com.urujlabs.linkwand.core.Scan()
    private var n = 0
    private val cam = Cam(a, { say(it, true) }) { y, w, h, st -> if (offer == null) look(y, w, h, st) }
    private val text =
        a.label("Point at the code on your PC", 18f, 0xFFFFFFFF.toInt(), true).apply { gravity = Gravity.CENTER }
    private val more =
        a.label("Open LinkWand on the PC to see it", 15f, 0xD9FFFFFF.toInt()).apply { gravity = Gravity.CENTER }
    private val again = Btn(a, "Try again", "refresh-cw", Kind.MAIN) { restart() }
    private val finder = Finder(a)
    private val began = System.currentTimeMillis()

    override val dark
        get() = true

    override val view: View =
        FrameLayout(a).apply {
            setBackgroundColor(Color.BLACK)
            addView(cam, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(finder, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(
                a.square("x", "Close") { a.back() },
                FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { setMargins(a.dp(12), a.dp(12), 0, 0) },
            )
            addView(
                col(a) {
                    gravity = Gravity.CENTER_HORIZONTAL
                    background = shape(0xCC070A13.toInt(), a.dp(24).toFloat())
                    pad(20, 18)
                    addView(text)
                    addView(more, lp(WRAP_CONTENT, t = a.dp(6)))
                    again.visibility = View.GONE
                    addView(again, lp(MATCH_PARENT, t = a.dp(14)))
                },
                FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
                    setMargins(a.dp(16), 0, a.dp(16), a.dp(20))
                },
            )
        }

    @SuppressLint("SourceLockedOrientationActivity")
    override fun show() {
        a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_NOSENSOR
        s.listenHard(true)
        val o = offer
        when {
            // Another page got there first, or this one missed the news. It can't leave before it is fully there.
            paired() != null -> view.post { if (a.now === this) paired()?.let { done(it) } }
            o != null -> found(o)
            else -> restart()
        }
    }

    override fun hide() {
        cam.close()
        s.link.stopPairing()
        s.listenHard(false)
        view.removeCallbacks(slow)
        view.removeCallbacks(eye)
        a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    private fun restart() {
        offer = null
        again.visibility = View.GONE
        finder.done = false
        if (a.has(Manifest.permission.CAMERA)) begin()
        else {
            text.text = "The camera reads the code on your PC"
            more.text = "Pictures are looked at on this phone and never stored"
            a.allow(Need.CAMERA) {
                if (a.has(Manifest.permission.CAMERA)) begin()
                else {
                    say(
                        "Without the camera",
                        true,
                        "Scan the code with your phone's own camera app and open the link it shows. Or allow the " +
                            "camera after all.",
                    )
                    again.label("Allow the camera")
                }
            }
        }
    }

    private fun begin() {
        again.label("Try again")
        n = 0
        retries = 0
        retried = 0
        cam.zoom = 1f
        text.text = "Point at the code on your PC"
        more.text = open
        // After a failure it still counts as open, so it has to be closed before it can start again.
        cam.close()
        cam.open()
        view.removeCallbacks(eye)
        view.postDelayed(eye, 500)
    }

    private val open = "Open LinkWand on the PC to see it"
    private var retried = 0L
    private var retries = 0

    /**
     * Some cameras stop sending pictures. What's on screen then looks fine and can never be read, so it's started
     * again.
     */
    private val eye =
        object : Runnable {
            override fun run() {
                if (offer != null || again.visibility == View.VISIBLE) return
                val q = cam.quiet
                val n = SystemClock.uptimeMillis()
                if (q > 3000) {
                    if (more.text != WAITING) more.text = WAITING
                    if (n - retried > 4000) {
                        retried = n
                        if (++retries > 3) {
                            cam.close()
                            say(
                                "The camera gives no picture",
                                true,
                                "Try again. Or scan the code with your phone's own camera app and open the link " +
                                    "it shows.",
                            )
                            return
                        }
                        cam.again()
                    }
                } else if (q < 900) {
                    retries = 0
                    if (more.text == WAITING) more.text = open
                }
                view.postDelayed(this, 500)
            }
        }

    private fun look(y: ByteArray, w: Int, h: Int, stride: Int) {
        n++
        // From further away the squares are too small, so look closer now and then.
        if (n % 60 == 0) cam.zoom = floatArrayOf(1f, 1.8f, 3f)[n / 60 % 3]
        val r = scan.look(y, w, h, stride) ?: return
        val o = Offer.parse(r)
        view.post { if (offer == null) if (o != null) found(o) else more.text = "That's another kind of code" }
    }

    private fun found(o: Offer) {
        offer = o
        finder.done = true
        view.tapFeel()
        cam.close()
        text.text = "Found ${o.name.ifEmpty { "your PC" }}"
        more.text = "Now say yes on its screen"
        s.link.start()
        s.link.pair(o)
        view.postDelayed(slow, 14000)
    }

    private val slow = Runnable {
        if (s.link.pairing) {
            more.text =
                "Still waiting. If the PC doesn't ask, check that both are on the same Wi-Fi, and not on a guest " +
                    "network."
            again.visibility = View.VISIBLE
        }
    }

    private fun say(t: String, retry: Boolean, m: String = "") {
        text.text = t
        more.text = m
        again.visibility = if (retry) View.VISIBLE else View.GONE
    }

    override fun on(e: Event) {
        when (e) {
            is Event.Paired -> done(e.pc)
            is Event.PairFailed -> {
                view.removeCallbacks(slow)
                say(e.why, true)
            }
            else -> paired()?.let { done(it) }
        }
    }

    /** The PC whose code this page read, once it is paired. */
    private fun paired(): Pc? {
        val id = Id.hex(offer?.print ?: return null)
        return s.pcs().firstOrNull { it.id == id && it.since >= began }
    }

    private fun done(pc: Pc) {
        view.removeCallbacks(slow)
        s.start()
        a.toast("Paired with ${pc.name}")
        if (s.allow.open().isEmpty()) a.back() else a.replace(SetupPage(a))
    }
}

private const val WAITING = "Waiting for the camera"

/** Corners of light around the place to put the code. */
class Finder(c: android.content.Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    var done = false
        set(v) {
            field = v
            invalidate()
        }

    override fun onDraw(c: Canvas) {
        val d = context.dp
        val r = minOf(width, height) * .36f
        val x = width / 2f
        val y = height * .42f
        val q = 34 * d
        val o = 22 * d
        p.style = Paint.Style.FILL
        p.color = 0x66000000
        val hole =
            Path().apply {
                fillType = Path.FillType.EVEN_ODD
                addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
                addRoundRect(x - r, y - r, x + r, y + r, o, o, Path.Direction.CW)
            }
        c.drawPath(hole, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 4.5f * d
        p.strokeCap = Paint.Cap.ROUND
        p.shader =
            LinearGradient(
                x - r,
                y - r,
                x + r,
                y + r,
                if (done) Look.OK else look.a,
                if (done) Look.OK else look.b,
                Shader.TileMode.CLAMP,
            )
        val k = Path()
        for (sx in listOf(-1, 1)) for (sy in listOf(-1, 1)) {
            val cx = x + sx * r
            val cy = y + sy * r
            k.moveTo(cx, cy - sy * (o + q))
            k.lineTo(cx, cy - sy * o)
            k.quadTo(cx, cy, cx - sx * o, cy)
            k.lineTo(cx - sx * (o + q), cy)
        }
        c.drawPath(k, p)
        p.shader = null
        if (done) Icons.draw(c, "check", x, y, 72 * d, p.apply { color = Look.OK }, 2.4f)
    }
}
