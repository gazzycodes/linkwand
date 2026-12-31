package com.urujlabs.linkwand.ui

import android.annotation.SuppressLint
import android.graphics.*
import android.hardware.*
import android.os.SystemClock
import android.text.*
import android.view.*
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import com.urujlabs.linkwand.app.*
import com.urujlabs.linkwand.core.*
import com.urujlabs.linkwand.link.*
import kotlin.math.*

/** Leaning back: hold the round pad and turn the phone. Media, volume and the keys a film needs. */
class RemoteBody(p: ControlPage) : ControlPage.Body(p), SensorEventListener {
    private val sensors = a.getSystemService(SensorManager::class.java)
    private val gyro = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val grav =
        sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val tilt = Tilt()
    private val pointer = Pointer()
    private var last = 0L
    private val grip =
        Grip(
            object : Grip.Out {
                override fun button(down: Boolean) = p.button(0, down)

                override fun feel() = p.feel(view)

                override fun held(on: Boolean) {
                    orb.grab = on
                    click.label(if (on) "Holding" else "Click")
                }
            }
        )
    private val orb: Orb =
        Orb(
            a,
            gyro != null,
            object : Orb.Out {
                override fun down(t: Long) {
                    grip.padDown(t)
                    listen()
                }

                override fun up(t: Long, sure: Boolean) {
                    if (sure) grip.padUp(t) else grip.cancel()
                    listen()
                }

                override fun tap() {
                    p.feel(view)
                    p.send { click() }
                }

                override fun drag(dx: Float, dy: Float, ms: Float, t: Long) = slide(dx, dy, ms, t)
            },
        )

    /** Without the sensor for turning, the finger itself leads the pointer. */
    private fun slide(dx: Float, dy: Float, ms: Float, t: Long) {
        if (grip.moved(dx * .22f, dy * .22f, 0f, t)) {
            val (x, y) = pointer.move(dx, dy, ms)
            if (x != 0 || y != 0) p.send { move(x, y) }
        }
        plan()
    }

    private val beat = Runnable {
        grip.tick(SystemClock.uptimeMillis())
        plan()
    }

    private fun plan() {
        view.removeCallbacks(beat)
        if (grip.wake >= 0) view.postDelayed(beat, (grip.wake - SystemClock.uptimeMillis()).coerceAtLeast(1))
    }

    /** The sensor runs only while a finger holds the round pad or Click. */
    private var on = false

    private fun listen() {
        plan()
        if (gyro == null || on == grip.listening) return
        on = grip.listening
        if (on) {
            tilt.reset()
            last = 0
            sensors.registerListener(this, gyro, 8000)
            grav?.let { sensors.registerListener(this, it, 20000) }
        } else {
            sensors.unregisterListener(this)
        }
    }

    override fun shield(on: Boolean) {
        orb.shut = on
    }

    override val taken
        get() = grip.busy

    override fun drop() {
        grip.cancel()
        orb.drop()
        click.isPressed = false
        listen()
    }

    /**
     * Down when the finger comes down and up when it leaves, like the button of a mouse. What lies in between is a
     * drag.
     */
    @SuppressLint("ClickableViewAccessibility")
    private val click: Btn =
        Btn(a, "Click", kind = Kind.MAIN, tall = 56) {
                p.feel()
                p.send { click() }
            }
            .apply {
                var lx = 0f
                var ly = 0f
                var lt = 0L
                setOnTouchListener { v, e ->
                    when (e.actionMasked) {
                        0 -> {
                            v.parent.requestDisallowInterceptTouchEvent(true)
                            v.isPressed = true
                            v.drawableHotspotChanged(e.x, e.y)
                            lx = e.rawX
                            ly = e.rawY
                            lt = e.eventTime
                            grip.clickDown(e.eventTime)
                            listen()
                        }
                        2 -> {
                            if (gyro == null)
                                slide(
                                    (e.rawX - lx) / a.dp,
                                    (e.rawY - ly) / a.dp,
                                    (e.eventTime - lt).coerceAtLeast(1).toFloat(),
                                    e.eventTime,
                                )
                            lx = e.rawX
                            ly = e.rawY
                            lt = e.eventTime
                        }
                        1,
                        3 -> {
                            v.isPressed = false
                            if (e.actionMasked == 1) grip.clickUp(e.eventTime) else grip.cancel()
                            listen()
                        }
                    }
                    true
                }
            }
    private val title = a.label("", 16f, look.text, true, 1).foreign().apply { gravity = Gravity.CENTER }
    private val artist = a.label("", 13f, look.dim, false, 1).foreign().apply { gravity = Gravity.CENTER }
    private val play =
        a.square("play", "Play or pause", 64) {
            p.feel()
            p.press(Vk.PLAY)
        }
    private val vol =
        Volume(a) { v ->
            val l = s.link.now
            if (l != null)
                s.link.later {
                    try {
                        s.link.ask(l, "act", "what" to "volume", "to" to v)
                    } catch (e: Exception) {
                        a.runOnUiThread { a.toast(e.message ?: "") }
                    }
                }
        }
    private val mute =
        a.square("volume-2", "Mute") {
            p.feel()
            p.press(Vk.MUTE)
        }
    private val keys =
        row(a) {
            gravity = Gravity.CENTER
            addView(
                a.square("skip-back", "Previous", 54) {
                    p.feel()
                    p.press(Vk.PREV)
                }
            )
            addView(play, lp(a.dp(84), a.dp(64), l = a.dp(14), r = a.dp(14)))
            addView(
                a.square("skip-forward", "Next", 54) {
                    p.feel()
                    p.press(Vk.NEXT)
                }
            )
        }
    private val sound =
        row(a) {
            addView(mute)
            addView(vol, lp(0, a.dp(48), 1f, l = a.dp(10)))
        }
    private val playing = col(a) {}

    /**
     * The volume has a line of its own, or stands beside Play where the screen is low and long, which leaves room for
     * every button below.
     */
    private fun played() {
        val line = a.wide && a.resources.configuration.screenWidthDp >= 760
        for (v in listOf<View>(title, artist, keys, sound)) (v.parent as? ViewGroup)?.removeView(v)
        playing.removeAllViews()
        playing.addView(title, lp(MATCH_PARENT))
        playing.addView(artist, lp(MATCH_PARENT, t = a.dp(if (line) 1 else 3)))
        if (line)
            playing.addView(
                row(a) {
                    addView(keys, lp(WRAP_CONTENT))
                    addView(sound, lp(0, WRAP_CONTENT, 1f, l = a.dp(14)))
                },
                lp(MATCH_PARENT, t = a.dp(6)),
            )
        else {
            playing.addView(keys, lp(MATCH_PARENT, t = a.dp(10)))
            playing.addView(sound, lp(MATCH_PARENT, t = a.dp(12)))
        }
    }

    private val clicks =
        LinearLayout(a).apply {
            val up = a.tight
            orientation = if (up) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            addView(
                row(a) {
                    addView(click, lp(0, MATCH_PARENT, 1.15f))
                    addView(
                        Btn(a, "Right click", tall = 56) {
                                grip.calm(SystemClock.uptimeMillis())
                                p.feel()
                                p.send { click(1) }
                            }
                            .apply { pad(10, 6) },
                        lp(0, MATCH_PARENT, 1f, l = a.dp(8)),
                    )
                },
                if (up) lp(MATCH_PARENT) else lp(0, WRAP_CONTENT, 1f),
            )
            addView(
                row(a) {
                    for ((i, n, k) in
                        listOf(
                            Triple("chevron-up", "Scroll up", 1),
                            Triple("chevron-down", "Scroll down", -1),
                        )) addView(
                        a.square(i, n, 56) { p.send { wheel(120 * k) } }.repeats { p.send { wheel(60 * k) } },
                        if (up) lp(0, WRAP_CONTENT, 1f, l = if (k < 0) a.dp(8) else 0)
                        else lp(WRAP_CONTENT, l = a.dp(8)),
                    )
                },
                if (up) lp(MATCH_PARENT, t = a.dp(8)) else lp(WRAP_CONTENT),
            )
        }

    private fun tile(i: String, t: String, f: () -> Unit) = Mini(a, t, i, click = f)

    private val more =
        Grid(a, most = 8).apply {
            addView(tile("keyboard", "Type") { p.toggleKeys() })
            for ((i, t, k) in
                listOf(
                    Triple("maximize", "Full screen", listOf('F'.code)),
                    Triple("arrow-left", "Back", listOf(Vk.ALT, Vk.LEFT)),
                    Triple("x", "Esc", listOf(Vk.ESC)),
                    Triple("corner-down-left", "Enter", listOf(Vk.ENTER)),
                    Triple("app-window", "Switch app", listOf(Vk.ALT, Vk.TAB)),
                )) addView(
                tile(i, t) {
                    p.feel()
                    p.press(*k.toIntArray())
                }
            )
            addView(tile("lock", "Lock PC") { power("lock") })
            addView(tile("moon", "Sleep PC") { power("sleep") })
        }
    private val body = LinearLayout(a)

    private fun roll(v: View) =
        ScrollView(a).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(v, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

    /** Fills the screen when it's tall enough, and scrolls when it isn't. */
    override val view = FrameLayout(a)

    init {
        lay()
    }

    /**
     * Upright everything is in one column. On its side the round pad gets its own half and stays whole there, while the
     * buttons beside it scroll.
     */
    override fun lay() {
        val wide = a.wide
        played()
        for (v in listOf<View>(playing, orb, clicks, more)) (v.parent as? ViewGroup)?.removeView(v)
        body.removeAllViews()
        (body.parent as? ViewGroup)?.removeView(body)
        view.removeAllViews()
        view.addView(if (wide && !p.bare) body else roll(body), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (p.bare) {
            body.orientation = LinearLayout.VERTICAL
            body.setPadding(a.dp(14), 0, a.dp(14), 0)
            orb.minimumHeight = a.dp(120)
            body.addView(orb, lp(MATCH_PARENT, 0, 1f))
            return
        }
        body.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        body.setPadding(a.dp(14), a.dp(2), a.dp(14), a.dp(14))
        if (wide) {
            orb.minimumHeight = a.dp(120)
            body.addView(
                roll(
                    col(a) {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(playing, lp(MATCH_PARENT))
                        addView(clicks, lp(MATCH_PARENT, t = a.dp(8)))
                        addView(more, lp(MATCH_PARENT, t = a.dp(8)))
                    }
                ),
                lp(0, MATCH_PARENT, 1.25f),
            )
            body.addView(orb, lp(0, MATCH_PARENT, 1f, l = a.dp(8)))
        } else {
            orb.minimumHeight = a.dp(190)
            body.addView(playing, lp(MATCH_PARENT))
            body.addView(orb, lp(MATCH_PARENT, 0, 1f, t = a.dp(4)))
            body.addView(clicks, lp(MATCH_PARENT))
            body.addView(more, lp(MATCH_PARENT, t = a.dp(10)))
        }
    }

    private fun power(w: String) {
        val l = s.link.now ?: return a.toast("Your PC isn't here right now")
        val go = {
            s.link.later {
                try {
                    s.link.ask(l, "act", "what" to w)
                } catch (e: Exception) {
                    a.toast(e.message ?: "That didn't work")
                }
            }
        }
        if (w == "lock") go()
        else
            a.ask(
                "Put the PC to sleep?",
                "The phone can't wake it again. You'll need its keyboard or power button.",
                "Sleep",
            ) {
                go()
            }
    }

    override fun onAccuracyChanged(x: Sensor?, n: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        val v = e.values
        if (e.sensor.type != Sensor.TYPE_GYROSCOPE) {
            tilt.gravity(v[0], v[1], v[2])
            return
        }
        if (last == 0L) {
            last = e.timestamp
            return
        }
        val dt = ((e.timestamp - last) / 1e9f).coerceIn(0f, .05f)
        last = e.timestamp
        val k = dt * 57.3f
        val follows = grip.moved(v[0] * k, v[1] * k, v[2] * k, SystemClock.uptimeMillis())
        if (grip.wake < 0) view.removeCallbacks(beat)
        if (!follows) {
            tilt.reset()
            return
        }
        val (x, y) = tilt.turn(v[0], v[1], v[2], dt)
        if (x != 0 || y != 0) {
            p.send { move(x, y) }
            orb.lean(x / 8f, y / 8f)
        }
    }

    private fun media() {
        val m = s.media
        val t = m?.optString("title").orEmpty()
        title.text = t.ifEmpty { "Nothing playing" }
        artist.text = m?.optString("artist").orEmpty()
        artist.visibility = if (artist.text.isEmpty()) View.GONE else View.VISIBLE
        play.pic!!.set(if (m?.optBoolean("playing") == true) "pause" else "play")
        vol.isEnabled = m?.has("vol") == true
        mute.pic!!.set(if (m?.optBoolean("mute") == true) "volume-x" else "volume-2")
        m?.optDouble("vol")?.takeIf { !it.isNaN() }?.let { vol.at((it / 100).toFloat()) }
    }

    override val knobs
        get() = if (gyro != null) Knob.REMOTE else listOf(Knob.SPEED, Knob.BOOST, Knob.STEADY)

    override fun tuned() {
        pointer.tune(s.store)
        tilt.speed = s.store.num("tilt")
        tilt.still = s.store.num("still")
        tilt.steady = s.store.num("calm")
    }

    override fun show() = media()

    override fun hide() {
        drop()
        view.removeCallbacks(beat)
    }

    override fun on(e: Event) {
        if (e is Event.Media || e is Event.Changed) media()
    }
}

val WARNED
    get() = if (look.light) 0xFF8F5A00.toInt() else Look.WARN
