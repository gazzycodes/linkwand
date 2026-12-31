package com.urujlabs.linkwand

import android.Manifest
import android.view.MotionEvent
import android.view.View
import com.urujlabs.linkwand.link.obj
import com.urujlabs.linkwand.ui.*
import org.junit.*
import org.robolectric.annotation.Config

/** The pad and the remote. */
class ControlScreensTest : Screens() {
    /**
     * The Remote with a sensor for turning: a tap that knocks the phone, two taps, and dragging both ways. What was
     * held is always let go.
     */
    @Test
    fun remote() {
        val sm = Rig.app.getSystemService(android.hardware.SensorManager::class.java)
        val sh = org.robolectric.Shadows.shadowOf(sm)
        val gyro = org.robolectric.shadows.ShadowSensor.newInstance(android.hardware.Sensor.TYPE_GYROSCOPE)
        sh.addSensor(gyro)
        val a = Rig.open()
        Rig.pair()
        Fx.level = "off" /* While something is drawn, the pretend clock here runs ahead. */
        val c = ControlPage(a, "remote")
        a.open(c)
        Rig.idle(300)
        shot(a, "70-remote")
        val orb = Rig.all(c.view).first { it is Orb }
        val click = Rig.find(c.view, "Click")
        var ns = 1_000_000_000L
        val now = { android.os.SystemClock.uptimeMillis() }
        var t0 = 0L
        fun ev(v: View, k: Int) {
            if (k == 0) t0 = now()
            v.dispatchTouchEvent(MotionEvent.obtain(t0, now(), k, 40f, 40f, 0))
        }
        fun turn(rad: Float, ms: Int) {
            repeat(ms / 8) {
                ns += 8_000_000
                val e =
                    org.robolectric.shadows.SensorEventBuilder.newBuilder()
                        .setSensor(gyro)
                        .setTimestamp(ns)
                        .setValues(floatArrayOf(rad, 0f, 0f))
                        .build()
                sh.sendSensorEventToListeners(e)
                Rig.idle(8)
            }
        }
        fun knock(ms: Int) {
            repeat(ms / 16) { i ->
                turn(if (i % 2 == 0) 1.1f else -1.1f, 8)
                Rig.idle(8)
            }
        }
        fun said(f: () -> Unit): String {
            Rig.log(true)
            f()
            Rig.idle(700)
            Thread.sleep(250)
            return Rig.log()
                .mapNotNull { it.optString("input").takeIf { x -> x.isNotEmpty() } }
                .map {
                    when {
                        "Move" in it -> "move"
                        "true" in it -> "down"
                        else -> "up"
                    }
                }
                .fold(ArrayList<String>()) { l, x ->
                    if (l.lastOrNull() != x || x != "move") l.add(x)
                    l
                }
                .joinToString(" ")
        }
        said {
            ev(orb, 0)
            knock(120)
            ev(orb, 1)
        }
            .let { Rig.yes("a tap that knocks the phone clicks and moves nothing", it == "down up", it) }
        said {
            repeat(2) {
                ev(orb, 0)
                knock(110)
                ev(orb, 1)
                Rig.idle(110)
            }
        }
            .let { Rig.yes("two taps are two clicks on one spot", it == "down up down up", it) }
        said {
            ev(orb, 0)
            turn(.9f, 900)
            ev(orb, 1)
        }
            .let { Rig.yes("holding it only moves", it == "move", it) }
        said {
            ev(orb, 0)
            knock(90)
            ev(orb, 1)
            Rig.idle(120)
            ev(orb, 0)
            turn(.9f, 700)
            Rig.idle(400)
            shot(a, "71-remote-holding")
            Rig.yes(
                "it says that it holds",
                click.let { Rig.all(it).any { x -> (x as? android.widget.TextView)?.text == "Holding" } },
            )
            ev(orb, 1)
        }
            .let { Rig.yes("tap, then hold and turn, drags", it == "down move up", it) }
        said {
            ev(click, 0)
            turn(.9f, 700)
            ev(click, 1)
        }
            .let { Rig.yes("holding Click and turning drags", it == "down move up", it) }
        said {
            repeat(2) {
                ev(click, 0)
                knock(110)
                ev(click, 1)
                Rig.idle(100)
            }
        }
            .let { Rig.yes("two taps on Click", it == "down up down up", it) }
        Rig.yes("Click is Click again", Rig.all(click).any { (it as? android.widget.TextView)?.text == "Click" })
        said {
            ev(click, 0)
            turn(.9f, 500)
            a.onWindowFocusChanged(false)
        }
            .let { Rig.yes("a call that comes in lets go", it == "down move up", it) }
        ev(click, 3)
        said {
            ev(orb, 0)
            knock(80)
            ev(orb, 1)
            Rig.idle(100)
            ev(orb, 0)
            turn(.9f, 500)
            tap(a, "Pad")
        }
            .let { Rig.yes("another tab lets go", it == "down move up", it) }
        tap(a, "Remote")
        said {
            ev(click, 0)
            turn(.9f, 400)
            a.back()
        }
            .let { Rig.yes("leaving the page lets go", it == "down move up", it) }
    }

    /**
     * The Remote on a phone without that sensor: the finger leads the pointer. And what the page says when Windows
     * shields a program, or when it switched by itself.
     */
    @Test
    fun remoteFinger() {
        val a = Rig.open()
        Rig.pair()
        Fx.level = "off" /* While something is drawn, the pretend clock here runs ahead. */
        val c = ControlPage(a, "remote")
        a.open(c)
        Rig.idle(300)
        val orb = Rig.all(c.view).first { it is Orb }
        val click = Rig.find(c.view, "Click")
        var t0 = 0L
        fun ev(v: View, k: Int, x: Float = 100f) {
            val n = android.os.SystemClock.uptimeMillis()
            if (k == 0) t0 = n
            v.dispatchTouchEvent(MotionEvent.obtain(t0, n, k, x, 100f, 0))
        }
        fun slide(v: View) {
            for (i in 1..25) {
                ev(v, 2, 100f + i * 9)
                Rig.idle(12)
            }
        }
        fun said(f: () -> Unit): String {
            Rig.log(true)
            f()
            Rig.idle(700)
            Thread.sleep(250)
            return Rig.log()
                .mapNotNull { it.optString("input").takeIf { x -> x.isNotEmpty() } }
                .map {
                    when {
                        "Move" in it -> "move"
                        "true" in it -> "down"
                        else -> "up"
                    }
                }
                .fold(ArrayList<String>()) { l, x ->
                    if (l.lastOrNull() != x || x != "move") l.add(x)
                    l
                }
                .joinToString(" ")
        }
        said {
            ev(orb, 0)
            slide(orb)
            ev(orb, 1)
        }
            .let { Rig.yes("sliding moves", it == "move", it) }
        said {
            ev(orb, 0)
            Rig.idle(60)
            ev(orb, 1)
            Rig.idle(100)
            ev(orb, 0)
            slide(orb)
            ev(orb, 1)
        }
            .let { Rig.yes("tap, then slide, drags", it == "down move up", it) }
        said {
            ev(click, 0)
            slide(click)
            ev(click, 1)
        }
            .let { Rig.yes("sliding from Click drags too", it == "down move up", it) }
        said {
            repeat(2) {
                ev(orb, 0)
                Rig.idle(70)
                ev(orb, 1)
                Rig.idle(90)
            }
        }
            .let { Rig.yes("two taps", it == "down up down up", it) }
    }

    @Test
    fun shielded() {
        val a = Rig.open()
        Rig.pair()
        val s = Rig.s
        fun front(over: String, above: Boolean, n: Int, app: String = "Task Manager") {
            Rig.fake(
                "front",
                "app" to
                    obj(
                        "app" to app,
                        "exe" to "x.exe",
                        "title" to "",
                        "above" to above,
                        "over" to over,
                        "refused" to n,
                    ),
            )
            Rig.yes(
                "the phone heard",
                Rig.until {
                    s.front?.optString("over") == over &&
                        s.front?.optInt("refused") == n &&
                        s.front?.optString("app") == app
                },
            )
            Rig.idle(200)
        }
        for (m in listOf("pad", "remote", "aim")) {
            val c = ControlPage(a, m)
            a.open(c)
            front("", false, 3, "Editor")
            fun has(t: String) =
                Rig.all(c.view).any { (it as? android.widget.TextView)?.text?.contains(t) == true && it.isShown }
            Rig.yes("$m: nothing said", !has("protected") && !has("protects"))
            front("Task Manager", true, 3)
            Rig.yes(
                "$m: it says who and what to do",
                has("Task Manager is protected by Windows. Move off it to go on."),
            )
            shot(a, "72-shield-$m")
            front("Task Manager", true, 4)
            Rig.yes("$m: a refused click is said", has("Task Manager didn't get that"))
            shot(a, "73-refused-$m")
            Rig.idle(3000)
            Rig.yes("$m: and then the way out again", has("Move off it"))
            front("", true, 4)
            Rig.yes("$m: only in front", has("is in front and protected"))
            front("", false, 4, "Editor")
            Rig.yes("$m: gone at once", !has("protect"))
            a.back()
        }
    }

    /** The clipboard's switches: on the first screen, in Settings and on the PC they always say the same. */
    @Test
    fun switches() {
        val a = Rig.open()
        Rig.pair()
        val s = Rig.s
        a.back()
        a.now!!.show()
        Rig.idle(300)
        val clip = Rig.app.getSystemService(android.content.ClipboardManager::class.java)
        fun there() =
            Rig.state().getJSONObject("settings").let { it.getBoolean("clip_in") to it.getBoolean("clip_out") }
        // The pretend Android stamps copies with a clock of its own, so the real time is put there by hand.
        fun copied(t: String) {
            clip.setPrimaryClip(android.content.ClipData.newPlainText("x", t))
            val d = clip.primaryClipDescription!!
            android.content.ClipDescription::class
                .java
                .getDeclaredMethod("setTimestamp", Long::class.javaPrimitiveType)
                .apply { isAccessible = true }
                .invoke(d, System.currentTimeMillis())
            check(clip.primaryClipDescription!!.timestamp > 1_700_000_000_000L)
        }
        shot(a, "60-ways-both")
        tap(a, "To PC")
        Rig.yes("one tap switches it off on the PC", Rig.until { there() == (false to true) })
        shot(a, "61-ways-from")
        copied("while off")
        Thread.sleep(5)
        Rig.log(true)
        Rig.yes("opening the app sends nothing", s.sendClip(false) == com.urujlabs.linkwand.app.LinkWand.Copied.OFF)
        Rig.yes("the keyboard's copy stays here", !s.sendText("from the keyboard", false))
        Rig.yes(
            "a tap on Copy to PC still sends one",
            s.sendClip(true) == com.urujlabs.linkwand.app.LinkWand.Copied.ONCE &&
                Rig.until { Rig.log().any { it.optString("clip") == "while off" } },
        )
        copied("still off")
        Thread.sleep(5)
        Rig.log(true)
        tap(a, "To PC")
        Rig.until { there() == (true to true) }
        Rig.yes(
            "switched on again, what was copied before stays here",
            s.sendClip(false) == com.urujlabs.linkwand.app.LinkWand.Copied.SAME,
        )
        Thread.sleep(300)
        Rig.idle(300)
        Rig.yes("nothing went out", Rig.log().none { it.has("clip") })
        Thread.sleep(20)
        copied("fresh")
        Rig.yes("what is copied after it goes", s.sendClip(false) == com.urujlabs.linkwand.app.LinkWand.Copied.SENT)
        Rig.yes(
            "and the keyboard's copy too",
            s.sendText("from the keyboard", false) &&
                Rig.until { Rig.log().any { it.optString("clip") == "from the keyboard" } },
        )
        Rig.ui("set", "key" to "clip_out", "value" to false)
        Rig.yes("switched on the PC, seen here", Rig.until { !s.share().toPhone })
        shot(a, "62-ways-to")
        Rig.fake("text", "text" to "secret")
        Thread.sleep(300)
        Rig.idle(200)
        Rig.yes("nothing comes", clip.primaryClip?.getItemAt(0)?.text != "secret")
        tap(a, "To PC")
        Rig.until { there() == (false to false) }
        shot(a, "63-ways-off")
        a.open(SettingsPage(a))
        shot(a, "64-ways-settings")
        val v =
            (a.now!!.view as android.view.ViewGroup).getChildAt(1).let { (it as android.view.ViewGroup).getChildAt(0) }
        Rig.shoot(v, "65-ways-settings-all", h = 0)
        tap(a, "Copies on the PC come here")
        Rig.yes("Settings turns the same switch", Rig.until { there() == (false to true) })
        Rig.ui("set", "key" to "clip_in", "value" to true)
        Rig.yes(
            "and follows the PC",
            Rig.until {
                (Rig.find(a.window.decorView, "Copies here go to the PC") as android.view.ViewGroup).let { l ->
                    (0 until l.childCount).map { l.getChildAt(it) }.filterIsInstance<Toggle>().single().on
                }
            },
        )
        val kept = com.urujlabs.linkwand.app.Store(Rig.app).pcs().first().share
        Rig.yes("written down for the next start", kept == s.share())
        val n = com.urujlabs.linkwand.app.Notes.steady(s)
        Rig.yes(
            "the notification has them",
            n.actions.map { it.title.toString() } == listOf("Send copy", "To PC: on", "From PC: on"),
            n.actions.map { it.title }.toString() + n.extras.getCharSequence("android.text"),
        )
    }

    /** The card at the bottom follows the finger up over the picture, whole, and flies off when let go. */
    @Test
    fun throwing() {
        val a = Rig.open(Manifest.permission.CAMERA)
        Rig.pair()
        val aim = ControlPage(a, "pad")
        a.open(aim)
        tap(a, "Grab")
        Rig.idle(500)
        val h = Rig.all(aim.view).first { it is HandCard } as HandCard
        h.load(
            android.graphics.Bitmap.createBitmap(200, 200, android.graphics.Bitmap.Config.ARGB_8888).apply {
                eraseColor(0xFFFF8800.toInt())
            },
            "Photo",
            "Swipe it up",
        )
        shot(a, "38-rest")
        fun drawn(): android.graphics.Bitmap {
            val v = a.window.decorView
            return android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
                .also { v.draw(android.graphics.Canvas(it)) }
        }
        fun orange(b: android.graphics.Bitmap) =
            (0 until b.height step 6).flatMap { y ->
                (0 until b.width step 6).filter { x -> b.getPixel(x, y) == 0xFFFF8800.toInt() }.map { y }
            }
        val was = orange(drawn())
        val d = a.resources.displayMetrics.density
        val t = android.os.SystemClock.uptimeMillis()
        fun ev(k: Int, y: Float, ms: Long) {
            val e = MotionEvent.obtain(t, t + ms, k, h.width / 2f, h.height / 2f, 0)
            e.offsetLocation(0f, y - h.translationY)
            h.onTouchEvent(MotionEvent.obtain(t, t + ms, k, h.width / 2f, 2000 + y, 0))
        }
        ev(0, 0f, 0)
        for (i in 1..10) ev(2, -24 * d * i, 20L * i)
        val now = orange(drawn())
        shot(a, "38-thrown")
        Rig.yes(
            "it can be seen whole on its way up",
            was.size > 20 && now.size > was.size * .9 && Math.abs(now.average() - was.average() + 240 * d) < 12 * d,
            "${was.size} points at ${was.average().toInt()}, then ${now.size} at ${now.average().toInt()}",
        )
        ev(3, -240 * d, 300)
        Rig.idle(400)
        Rig.yes("not let go to send, it goes back", h.translationY == 0f, h.translationY)
    }

    /** Tuning: the pad stays beside the sliders, and every change counts at once. */
    private fun tuned(n: String) {
        org.robolectric.Shadows.shadowOf(Rig.app.getSystemService(android.hardware.SensorManager::class.java))
            .addSensor(org.robolectric.shadows.ShadowSensor.newInstance(android.hardware.Sensor.TYPE_GYROSCOPE))
        val a = Rig.open()
        Rig.pair()
        a.back()
        for (m in listOf("pad", "remote")) {
            val c = ControlPage(a, m)
            a.open(c)
            tap(a, "Tune")
            Rig.idle(200)
            shot(a, "$n-$m")
            tap(a, "Quick")
            Rig.idle(60)
            shot(a, "$n-$m-quick")
            Rig.yes("$n $m: a name sets it", Rig.s.store.num(if (m == "pad") "speed" else "tilt") > 1.3f)
            tap(a, "Reset")
            Rig.yes("$n $m: reset", Rig.s.store.num("speed") == 1f && Rig.s.store.num("tilt") == 1f)
            tap(a, "Done")
            Rig.idle(100)
            Rig.yes(
                "$n $m: the usual page is back",
                Rig.all(c.view).any {
                    it is android.widget.TextView && it.isShown && it.text.toString().startsWith("Click")
                },
            )
            a.back()
        }
    }

    @Test fun tuning() = tuned("90")

    @Test @Config(qualifiers = "w360dp-h640dp-320dpi", fontScale = 1.3f) fun smallTuning() = tuned("91-small")

    @Test @Config(qualifiers = "w873dp-h393dp-land-440dpi") fun sideTuning() = tuned("92-side")
}
