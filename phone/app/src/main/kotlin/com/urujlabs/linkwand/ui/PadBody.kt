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

/** Laid flat: a trackpad, its buttons, and shortcuts that fit the app in front. */
class PadBody(p: ControlPage) : ControlPage.Body(p) {
    private val pointer = Pointer()
    private val glide = Glide()
    private var wheel = 0f
    private var side = 0f
    private var glideAt = 0L
    private var fast = 3.2f
    private val hand: Fingers.Out =
        object : Fingers.Out {
            override fun move(dx: Float, dy: Float, ms: Float) {
                val (x, y) = pointer.move(dx, dy, ms)
                if (x != 0 || y != 0) p.send { move(x, y) }
                pad.removeCallbacks(rest)
                if (pointer.waiting) pad.postDelayed(rest, 16)
            }

            override fun button(b: Int, down: Boolean) {
                p.button(b, down)
                if (down) pad.ring(c = if (b == 0) look.a else look.b)
            }

            override fun scroll(dx: Float, dy: Float) {
                glide.stop()
                val k = fast
                wheel += dy * k
                side -= dx * k
                val v = wheel.toInt()
                val h = side.toInt()
                if (v != 0 || h != 0) {
                    wheel -= v
                    side -= h
                    p.send { wheel(v, if (abs(dx) > abs(dy)) h else 0) }
                }
            }

            override fun fling(vx: Float, vy: Float) {
                glide.start(vy * fast)
                glideAt = SystemClock.uptimeMillis()
                pad.removeCallbacks(roll)
                pad.post(roll)
            }

            override fun zoom(steps: Int) {
                p.feel(pad)
                p.send {
                    key(Vk.CTRL, true)
                    wheel(120 * steps)
                    key(Vk.CTRL, false)
                }
            }

            override fun swipe(dir: Char) {
                p.send {
                    chord(
                        when (dir) {
                            'U' -> listOf(Vk.WIN, Vk.TAB)
                            'D' -> listOf(Vk.WIN, 'D'.code)
                            'L' -> listOf(Vk.ALT, Vk.SHIFT, Vk.TAB)
                            else -> listOf(Vk.ALT, Vk.TAB)
                        }
                    )
                }
            }

            override fun feel() = p.feel(pad)
        }
    private val fingers = Fingers(hand)
    val pad: PadView =
        PadView(a, fingers).apply {
            hint = "Slide to move, tap to click\nTwo fingers scroll"
            /* What steadying still held back from the last touch must not come out in this one. */ begin = {
                removeCallbacks(rest)
                pointer.reset()
            }
        }
    private val roll =
        object : Runnable {
            override fun run() {
                val n = SystemClock.uptimeMillis()
                val v = glide.step((n - glideAt).toFloat())
                glideAt = n
                if (v != 0) p.send { wheel(v) }
                if (glide.moving) pad.postDelayed(this, 16)
            }
        }

    /** What steadying held back arrives also when the finger stops. */
    private val rest = Runnable { hand.move(0f, 0f, 16f) }
    private val shelf = Shelf(a) { all() }
    private val first = click("Click", 0)
    private val second = click("Right click", 1)
    private val keys = Btn(a, "Type", "keyboard") { p.toggleKeys() }
    private var set0: List<Act>? = null

    /** Everything at once, and the way to change it. */
    private fun all() {
        p.feel()
        a.sheet { close ->
            addView(a.label("Buttons for ${app().second}", 20f, look.text, true))
            addView(
                Grid(a).apply { set0?.forEach { x -> addView(Mini(a, x.name, x.icon) { p.act(x) }) } },
                lp(MATCH_PARENT, t = a.dp(16)),
            )
            addView(
                Btn(a, "Change these buttons", "pencil") {
                    close()
                    val e = app()
                    a.open(ButtonsPage(a, e.first, e.second, Sets.forApp(e.first, "")))
                },
                lp(MATCH_PARENT, t = a.dp(16)),
            )
        }
    }

    private val dots = a.square("ellipsis", "More buttons", 58) { all() }
    private val beside = col(a)
    private val under = row(a)

    /**
     * The pad always keeps room for a finger to travel. What doesn't fit beside it any more goes behind the three dots.
     */
    override val view =
        Room(a) { _, h ->
                if (!p.bare) {
                    val k = max(1f, a.resources.configuration.fontScale)
                    val least = a.dp(112)
                    val tile = a.dp((48 + 18 * k).toInt() + 9)
                    if (a.wide) {
                        val b = a.dp(58)
                        shelf.see(h >= b * 3 + a.dp(26) + tile)
                        dots.see(shelf.visibility != View.VISIBLE && h >= b * 4 + a.dp(14))
                        keys.see(!p.typing || h > a.dp(185))
                        beside.see(h > a.dp(118))
                    } else {
                        val row = a.dp(70)
                        under.see(!p.typing || h >= least + row)
                        shelf.see(h >= least + row + tile)
                        dots.see(shelf.visibility != View.VISIBLE)
                    }
                }
            }
            .apply { orientation = LinearLayout.VERTICAL }

    init {
        lay()
    }

    /** Press and hold works too: the PC's button stays down as long as this one. */
    @SuppressLint("ClickableViewAccessibility")
    private fun click(t: String, b: Int) =
        Btn(a, t) {}
            .apply {
                setOnTouchListener { v, e ->
                    when (e.actionMasked) {
                        0 -> {
                            p.feel(v)
                            v.isPressed = true
                            v.drawableHotspotChanged(e.x, e.y)
                            p.button(b, true)
                        }
                        1,
                        3 -> {
                            v.isPressed = false
                            p.button(b, false)
                            if (e.actionMasked == 1) p.letGo()
                        }
                    }
                    true
                }
                setOnClickListener { p.send { click(b) } }
            }

    override fun lay() {
        for (v in listOf(pad, first, second, keys, dots, shelf, beside, under)) (v.parent as? ViewGroup)?.removeView(v)
        beside.removeAllViews()
        under.removeAllViews()
        view.removeAllViews()
        view.setPadding(a.dp(10), a.dp(2), a.dp(10), a.dp(10))
        if (p.bare) {
            view.addView(pad, lp(MATCH_PARENT, 0, 1f))
            return
        }
        if (a.wide) {
            val w = a.dp((104 + 22 * a.resources.configuration.fontScale).toInt())
            beside.gravity = Gravity.CENTER
            beside.addView(first, lp(w, 0, 1f))
            beside.addView(second, lp(w, 0, 1f, t = a.dp(7)))
            beside.addView(keys, lp(w, t = a.dp(7)))
            beside.addView(dots, lp(w, t = a.dp(7)))
            view.addView(
                row(a) {
                    addView(pad, lp(0, MATCH_PARENT, 1f))
                    addView(beside, lp(WRAP_CONTENT, MATCH_PARENT, l = a.dp(8)))
                },
                lp(MATCH_PARENT, 0, 1f),
            )
            view.addView(shelf, lp(MATCH_PARENT, t = a.dp(8)))
        } else {
            val h = a.dp(58)
            for (v in listOf(first, second, keys)) v.minimumHeight = h
            under.addView(first, lp(0, MATCH_PARENT, 1.3f))
            under.addView(keys, lp(0, MATCH_PARENT, 1f, l = a.dp(8)))
            under.addView(second, lp(0, MATCH_PARENT, 1.3f, l = a.dp(8)))
            under.addView(dots, lp(WRAP_CONTENT, MATCH_PARENT, l = a.dp(8)))
            view.addView(pad, lp(MATCH_PARENT, 0, 1f))
            view.addView(under, lp(MATCH_PARENT, t = a.dp(9)))
            view.addView(shelf, lp(MATCH_PARENT, t = a.dp(9)))
        }
    }

    private fun app() =
        s.front?.let { it.optString("exe") to it.optString("app") }?.takeIf { it.first.isNotEmpty() }
            ?: ("all" to "every app")

    private fun chips() {
        val (e, _) = app()
        val l =
            s.store.acts(e)
                ?: Sets.forApp(e, s.front?.optString("title") ?: "").let {
                    if (it === Sets.ANY) s.store.acts("all") ?: it else it
                }
        if (l == set0) return
        set0 = l
        shelf.set(l.map { x -> Mini(a, x.name, x.icon) { p.act(x) } })
    }

    override val knobs
        get() = Knob.PAD

    override fun tuned() {
        pointer.tune(s.store)
        fingers.tap = s.store.num("tap.ms").toLong()
        fast = 3.2f * s.store.num("scroll") * if (s.store.on("natural")) 1 else -1
    }

    override fun show() {
        fingers.tapping = s.store.on("tap")
        fingers.three = s.store.on("three")
        fingers.pinch = s.store.on("pinch")
        set0 = null
        chips()
    }

    override fun shield(on: Boolean) {
        pad.shut = on
    }

    override val taken
        get() = fingers.busy

    override fun drop() {
        fingers.cancel()
        first.isPressed = false
        second.isPressed = false
    }

    override fun hide() {
        fingers.cancel()
        glide.stop()
    }

    override fun on(e: Event) {
        if (e is Event.Front) chips()
    }
}
