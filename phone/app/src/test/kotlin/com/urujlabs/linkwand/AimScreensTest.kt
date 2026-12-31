package com.urujlabs.linkwand

import android.view.MotionEvent
import com.urujlabs.linkwand.ui.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.robolectric.annotation.Config

/** Point to grab and what a grab brings. */
class AimScreensTest : Screens() {
    @Test
    fun grabbing() {
        val a = Rig.open()
        Rig.pair()
        val aim = ControlPage(a, "pad")
        a.open(aim)
        tap(a, "Grab")
        Rig.idle()
        tap(a, "Picture")
        val v = Rig.all(aim.view).first { it is AimView }
        val has = AimView::class.java.getDeclaredField("bmp").apply { isAccessible = true }
        Rig.until { has.get(v) != null }
        Rig.idle()
        Thread.sleep(900)
        shot(a, "26-picture")
        val at = MotionEvent.obtain(0, 0, 0, v.width * .2f, v.height * .44f, 0)
        v.dispatchTouchEvent(at)
        v.dispatchTouchEvent(MotionEvent.obtain(0, 60, 1, at.x, at.y, 0))
        val there = Rig.until {
            Rig.all(a.window.decorView).any { (it as? android.widget.TextView)?.text?.contains("Report.pdf") == true }
        }
        Rig.idle()
        Thread.sleep(900)
        shot(a, "27-grabbed")
        Rig.yes("the file under the finger", there)
        a.back()
        live(a, "moss")
    }

    /** A finger on a monitor that looks small on the phone. */
    @Test
    fun tapping() {
        val a = Rig.open()
        Rig.pair()
        val aim = ControlPage(a, "pad")
        a.open(aim)
        tap(a, "Grab")
        Rig.idle()
        tap(a, "Picture")
        Rig.idle()
        Thread.sleep(900)
        Rig.idle()
        val v = Rig.all(aim.view).first { it is AimView }
        fun at(x: Float, y: Float) {
            val e = MotionEvent.obtain(0, 0, 0, v.width * x, v.height * y, 0)
            v.dispatchTouchEvent(e)
            v.dispatchTouchEvent(MotionEvent.obtain(0, 60, 1, e.x, e.y, 0))
            Rig.idle()
            Thread.sleep(700)
            Rig.idle()
        }
        fun texts() =
            Rig.all(a.window.decorView)
                .filter { it.isShown }
                .mapNotNull { (it as? android.widget.TextView)?.text?.toString() }
        fun has(t: String) = texts().any { it.contains(t) }
        val av = v as AimView
        val den = a.resources.displayMetrics.density
        // The whole monitor is as wide as the phone, so a finger covers three links at once.
        fun spotOf(n: Int): Pair<Float, Float> {
            val k = minOf(v.width / 1920.0, v.height * .72 / 1080)
            return ((v.width - 1920 * k) / 2 + 1300 * k).toFloat() / v.width to
                ((v.height * .86 - 1080 * k) / 2 + (206 + 36 * n) * k).toFloat() / v.height
        }
        Rig.log(true)
        spotOf(3).let { (x, y) -> at(x, y + 7 * den / 2.75f / v.height * 1.3f) }
        Rig.yes(
            "between two links nothing is taken blindly: that place comes closer",
            av.close && has("Tap the one you want") && Rig.log().none { it.has("grab") },
            texts(),
        )
        shot(a, "28-closer")
        Rig.idle(400)
        Rig.yes(
            "then everything seen there is looked up, not only what lies in the middle",
            Rig.until { Rig.log().any { it.optJSONObject("near")?.optBoolean("all") == true } },
            Rig.log().takeLast(3),
        )
        Rig.idle(300)
        at(.5f, .43f)
        var taken: org.json.JSONObject? = null
        fun right() =
            taken?.let {
                it.optDouble("x") == 1110.0 &&
                    (it.optDouble("y") - 206) % 36 == 0.0 &&
                    has("https://example.com/row" + ((it.optDouble("y") - 206) / 36).toInt())
            } == true
        // The PC's answer takes its time on a busy machine, so the card is waited for.
        Rig.until {
            taken = Rig.log().lastOrNull { it.has("grab") }?.getJSONObject("grab")
            right()
        }
        shot(a, "28-taken")
        Rig.yes(
            "then a tap takes the one that is lit",
            right() && Rig.log().count { it.has("grab") } == 1,
            "$taken ${texts()}",
        )
    }

    /** Nobody in a call loses the picture because of a grab. */
    @Test
    fun whileFilming() {
        val a = Rig.open()
        Rig.pair()
        fun texts() =
            Rig.all(a.window.decorView)
                .filter { it.isShown }
                .mapNotNull { (it as? android.widget.TextView)?.text?.toString() }
        webcam("LIVE")
        val p = ControlPage(a, "aim")
        a.open(p)
        Rig.idle()
        Thread.sleep(900)
        Rig.idle()
        Rig.yes(
            "with the webcam on, the PC's picture comes instead of the camera",
            texts().any { it == "Camera" } && texts().any { "The webcam uses the camera" in it },
            texts(),
        )
        shot(a, "45-grab-while-filming")
        tap(a, "Camera")
        Rig.idle()
        Thread.sleep(300)
        Rig.idle()
        Rig.yes("asked for the camera, it stays with the picture", texts().any { it == "Camera" }, texts())
        webcam("OFF")
        tap(a, "Camera")
        Rig.idle()
        Rig.yes(
            "with the webcam off, the camera is there again",
            texts().any { it == "Picture" } && texts().none { it == "Camera" },
            texts(),
        )
    }

    /** What the camera screen draws, with a made-up monitor behind it, seen from the side. */
    private fun live(a: MainActivity, n: String) {
        val o = AimView(a, Nothing)
        o.monitors(JSONArray("[{\"n\":0,\"w\":1920,\"h\":1080}]"))
        o.windows(
            JSONArray(
                "[{\"m\":0,\"x\":100,\"y\":80,\"w\":900,\"h\":700,\"app\":\"Reader\"},{\"m\":0,\"x\":1040,\"y\":60,\"w\":800,\"h\":900,\"app\":\"Browser\"}]"
            )
        )
        (a.window.decorView as android.view.ViewGroup).addView(o)
        o.setBackgroundColor(0xFF1B2030.toInt())
        o.found(
            0,
            com.urujlabs.linkwand.core.Warp.fit(
                    doubleArrayOf(0.0, 0.0, 1920.0, 0.0, 1920.0, 1080.0, 0.0, 1080.0),
                    doubleArrayOf(60.0, 700.0, 1010.0, 760.0, 1000.0, 1330.0, 70.0, 1300.0),
                )!!
                .let { com.urujlabs.linkwand.core.Face.Flat(it.back()!!, it) },
        )
        Rig.shoot(o, "28-live-$n")
        (o.parent as android.view.ViewGroup).removeView(o)
    }

    private object Nothing : AimView.Out {
        val asked = ArrayList<Triple<Double, Double, Double>>()
        val felt = ArrayList<com.urujlabs.linkwand.core.Magnet.Feel>()
        val taps = ArrayList<Triple<Double, Double, Double>>()
        var tight = false

        override fun tap(m: Int, x: Double, y: Double, unit: Double) {
            taps += Triple(x, y, unit)
        }

        override fun zoom(k: Float) {}

        override fun feel(f: com.urujlabs.linkwand.core.Magnet.Feel) {
            felt += f
        }

        override fun near(m: Int, x: Double, y: Double, unit: Double) {
            asked += Triple(x, y, unit)
        }

        override fun crowded(on: Boolean) {
            tight = on
        }
    }

    /**
     * The light on the camera's picture holds on to things while the hand shakes, and the enlarged picture makes close
     * things easy to hit.
     */
    @Test
    fun magnet() {
        val a = Rig.open()
        val o = AimView(a, Nothing)
        (a.window.decorView as android.view.ViewGroup).addView(o)
        o.setBackgroundColor(0xFF1B2030.toInt())
        Rig.shoot(o, "29-empty")
        val w = o.width
        val h = o.height
        val out = Nothing
        o.monitors(JSONArray("[{\"n\":0,\"w\":2560,\"h\":1440}]"))
        o.windows(
            JSONArray(
                "[{\"id\":7,\"m\":0,\"x\":1200,\"y\":100,\"w\":1200,\"h\":1200,\"app\":\"Browser\"},{\"id\":8,\"m\":0,\"x\":100,\"y\":80,\"w\":1000,\"h\":900,\"app\":\"Reader\"}]"
            )
        )
        // The phone looks at [x], [y] on the monitor, [k] of its own pixels for each one there.
        fun look(x: Double, y: Double, k: Double = .4) {
            o.found(
                0,
                com.urujlabs.linkwand.core.Warp.plain(k, 0.0, w / 2.0 - x * k, 0.0, k, h * .42 - y * k).let {
                    com.urujlabs.linkwand.core.Face.Flat(it.back()!!, it)
                },
            )
            Rig.idle(33)
        }
        val r = java.util.Random(2)
        fun shake(x: Double, y: Double, n: Int, px: Double) =
            repeat(n) { look(x + r.nextGaussian() * px, y + r.nextGaussian() * px) }
        shake(1800.0, 700.0, 12, 4.0)
        Rig.yes("a window is held first", o.meant()?.second?.name == "Browser", o.meant()?.second?.name)
        Rig.yes(
            "the PC is asked what lies there",
            out.asked.isNotEmpty() && kotlin.math.abs(out.asked.last().first - 1800) < 40,
            out.asked.size,
        )
        val rows =
            (0 until 12).map {
                com.urujlabs.linkwand.core.Spot(
                    "row$it",
                    "link",
                    if (it == 5) "A link with quite a long name in the middle of the page" else "Row $it",
                    1650.0,
                    600.0 + it * 22,
                    280.0,
                    17.0,
                    1660.0,
                    608.0 + it * 22,
                    "https://example.com/$it",
                )
            }
        val u = out.asked.last().third
        o.around(0, rows, JSONObject("{\"window\":7,\"kind\":\"page\",\"name\":\"Some page\"}"))
        out.felt.clear()
        shake(1800.0, 600.0 + 5 * 22 + 8, 40, 5.0)
        Rig.yes(
            "a link is held, though the hand shakes",
            o.meant()?.second?.url == "https://example.com/5",
            o.meant()?.second?.name,
        )
        Rig.yes(
            "felt twice at most: a tick, then a firm one",
            out.felt.size <= 3 && out.felt.last() == com.urujlabs.linkwand.core.Magnet.Feel.FIRM,
            out.felt,
        )
        Rig.yes("things close together offer to zoom in", out.tight)
        Rig.shoot(o, "29-held")
        out.felt.clear()
        shake(1800.0, 600.0 + 9 * 22 + 8, 40, 5.0)
        Rig.yes(
            "moving on takes the next one",
            o.meant()?.second?.url == "https://example.com/9",
            o.meant()?.second?.name,
        )
        Rig.yes("without a buzz on the way", out.felt.size <= 4, out.felt)
        shake(400.0, 400.0, 30, 5.0)
        Rig.yes("and lets go for another window", o.meant()?.second?.name == "Reader", o.meant()?.second?.name)
        Rig.yes("nothing is close together there", !out.tight)
        Rig.shoot(o, "29-window")
        o.magnet.pull = 0f
        shake(1800.0, 600.0 + 5 * 22 + 8, 20, 5.0)
        Rig.yes("switched off, only windows count", o.meant()?.second?.name == "Browser", o.meant()?.second?.name)
        o.magnet.pull = .5f
        shake(1800.0, 600.0 + 5 * 22 + 8, 20, 5.0)
        // A finger on the camera's picture, a little beside a link.
        fun touch(x: Float, y: Float) {
            o.dispatchTouchEvent(MotionEvent.obtain(0, 0, 0, x, y, 0))
            o.dispatchTouchEvent(MotionEvent.obtain(0, 60, 1, x, y, 0))
            Rig.idle(60)
        }
        out.taps.clear()
        look(1800.0, 718.0)
        touch(w / 2f - 16, h * .42f + 1)
        Rig.yes(
            "a tap says which place was meant",
            out.taps.last().let {
                kotlin.math.abs(it.first - 1760) < 2 && kotlin.math.abs(it.second - 720) < 4 && it.third > 6
            },
            out.taps.last(),
        )
        val b = android.graphics.Bitmap.createBitmap(1280, 720, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(b).apply {
            drawColor(0xFF33415A.toInt())
            val p = android.graphics.Paint().apply { color = 0xFFDDE6F5.toInt() }
            for (s in rows) drawRect(
                (s.x / 2).toFloat(),
                (s.y / 2 + 2).toFloat(),
                ((s.x + s.w) / 2).toFloat(),
                ((s.y + s.h) / 2 - 2).toFloat(),
                p,
            )
        }
        o.picture(b, JSONObject("{\"m\":0,\"w\":2560,\"h\":1440,\"windows\":[]}"))
        o.closeTo(1790.0, 718.0)
        Rig.shoot(o, "29-close")
        out.taps.clear()
        val d = a.resources.displayMetrics.density
        touch(w / 2f, h * .43f)
        Rig.yes(
            "in the enlarged picture a finger can tell things apart",
            o.close && rows[5].far(out.taps.last().first, out.taps.last().second) < 3,
            out.taps.last(),
        )
        out.taps.clear()
        touch(w / 2f, h * .43f + 26 * d)
        Rig.yes(
            "and the next one lies a finger's width below",
            rows[6].far(out.taps.last().first, out.taps.last().second) < 3,
            out.taps.last(),
        )
        (o.parent as android.view.ViewGroup).removeView(o)
    }

    @Test
    fun tuneAim() {
        val a = Rig.open()
        Rig.pair()
        val c = ControlPage(a, "aim", true)
        a.open(c)
        Rig.idle(300)
        shot(a, "29-tune")
        fun has(t: String) =
            Rig.all(a.window.decorView).any { it.isShown && (it as? android.widget.TextView)?.text?.toString() == t }
        Rig.yes("the pull can be tuned", has("Magnetic pull") && has("Calm a shaky hand"))
        Rig.yes("the usual is right for most people", has("Right for most people"))
        tap(a, "Exact")
        Rig.idle(100)
        Rig.yes(
            "a preset is kept",
            kotlin.math.abs(Rig.s.store.num("aim.pull") - .2f) < .001f,
            Rig.s.store.num("aim.pull"),
        )
        tap(a, "Reset")
        Rig.idle(100)
        Rig.yes("and back again", kotlin.math.abs(Rig.s.store.num("aim.pull") - .5f) < .001f)
        a.back()
        a.back()
        a.open(SettingsPage(a))
        Rig.idle(200)
        Rig.yes(
            "it is in Settings too",
            Rig.all(a.window.decorView).any {
                (it as? android.widget.TextView)?.text?.toString() == "How Point to grab feels"
            },
        )
    }
}
