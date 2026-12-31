package com.urujlabs.linkwand.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.content.res.Configuration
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

/** Everything that steers the PC. Three ways to do it, and the phone picks one by how it's held. */
class ControlPage(a: MainActivity, start: String, private val tuneNow: Boolean = false) : Page(a), SensorEventListener {
    private var mode = start
    private val posture = Posture()
    private var first = true
    private val sensors = a.getSystemService(SensorManager::class.java)
    private val held = LinkedHashSet<Int>()
    private val sticky = LinkedHashMap<Int, Btn>()
    var typing = false
        private set

    /** One line that explains what just happened or why nothing does, with at most one thing to tap. */
    private val note =
        row(a) {
            visibility = View.GONE
            setPadding(a.dp(10), a.dp(5), a.dp(8), a.dp(5))
            minimumHeight = a.dp(48)
        }
    private var told = ""
    private val hush = Runnable { if (told == "auto") tell(null) }

    private fun tell(why: String?, t: String = "", tint: Int = look.text, b: Btn? = null) {
        if (why == null && told.isEmpty()) return
        note.background = null
        note.removeCallbacks(hush)
        told = why ?: ""
        note.removeAllViews()
        note.visibility = if (why == null) View.GONE else View.VISIBLE
        state.visibility = if (why == null) View.VISIBLE else View.GONE
        if (a.tight || a.wide) {
            auto.see(why == null)
            tune.see(why == null && tuning == null)
        }
        if (why == null) return
        note.addView(
            a.label(t, 13f, tint).whole().apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE },
            lp(0, WRAP_CONTENT, 1f),
        )
        if (b != null) note.addView(b, lp(WRAP_CONTENT, l = a.dp(10)))
    }

    fun send(f: Pack.() -> Unit) {
        val p = Pack().apply(f)
        if (!p.empty) {
            val l = s.link.now
            if (l == null) warn("Your PC isn't here right now")
            else if (!l.allows("control"))
                warn(if (l.paused) "Paused on the PC" else "Control is switched off on the PC")
            else l.send(Frame.Input(p.bytes()))
        }
    }

    private var warned = 0L

    private fun warn(t: String) {
        val n = SystemClock.uptimeMillis()
        if (n - warned > 3000) {
            warned = n
            a.toast(t)
        }
    }

    fun feel(v: View = view) {
        if (s.store.on("haptic")) v.tapFeel()
    }

    private val pick =
        Pick(
            a,
            listOf(
                Triple("pad", "touchpad", "Pad"),
                Triple("remote", "tv", "Remote"),
                Triple("aim", "scan-line", "Grab"),
            ),
            mode,
        ) {
            tell(null)
            set(it)
            posture.touched(SystemClock.uptimeMillis())
            first = false
        }
    private val auto =
        Btn(a, "Auto") {
            val on = !s.store.on("auto")
            s.store.set("auto", on)
            paintAuto()
            sense()
            a.toast(if (on) "The screen follows how you hold the phone" else "It stays on what you pick")
        }
    private val state = a.label("", 13f, look.dim, false, 1).foreign()
    private val stage = FrameLayout(a)
    private val desk = LinearLayout(a)
    private var tuning: Tuning? = null
    private val tune =
        Btn(a, "Tune", "sliders-horizontal", tall = 40) {
            feel()
            tune(tuning == null)
        }

    /** While something is tuned, the pad or the round pad is all that shows beside the sliders. */
    val bare
        get() = tuning != null

    private val type = TypeBar(this)
    private val head = row(a)
    private val line = row(a)
    private val home = a.square("arrow-left", "Back") { a.back() }.apply { background = a.touch(0, a.dp(14).toFloat()) }
    private val pad by lazy { PadBody(this) }
    private val remote by lazy { RemoteBody(this) }
    private val aim by lazy { AimBody(this) }
    private var body: Body? = null

    /** While the phone's keyboard leaves little room, the pad gets all of it. */
    override val view: View =
        Room(a) { _, h ->
                val low = typing && h < a.dp(330)
                head.see(!low)
                line.see(!low && line.childCount > 0)
            }
            .apply {
                orientation = LinearLayout.VERTICAL
                auto.pad(12, 6)
                tune.pad(12, 2)
                heads()
                addView(head, lp(MATCH_PARENT))
                addView(line, lp(MATCH_PARENT))
                addView(desk, lp(MATCH_PARENT, 0, 1f))
                arrange()
                addView(type.view, lp(MATCH_PARENT))
            }

    /**
     * One line at the top where there is width for it, else two. With large letters the three ways get a line of their
     * own.
     */
    private fun heads() {
        head.removeAllViews()
        line.removeAllViews()
        head.setPadding(a.dp(6), a.dp(6), a.dp(10), a.dp(2))
        line.setPadding(a.dp(14), a.dp(2), a.dp(10), a.dp(4))
        head.addView(home)
        head.addView(pick, lp(0, WRAP_CONTENT, 1f, l = a.dp(2)))
        val gap = lp(WRAP_CONTENT, l = a.dp(8))
        if (a.wide) {
            head.addView(state, lp(0, WRAP_CONTENT, .55f, l = a.dp(12)))
            head.addView(note, lp(0, WRAP_CONTENT, .8f, l = a.dp(12)))
            head.addView(tune, gap)
            head.addView(auto, lp(WRAP_CONTENT, l = a.dp(8)))
        } else {
            line.minimumHeight = a.dp(54)
            line.addView(state, lp(0, WRAP_CONTENT, 1f))
            line.addView(note, lp(0, WRAP_CONTENT, 1f))
            line.addView(tune, gap)
            (if (a.tight) line else head).addView(auto, lp(WRAP_CONTENT, l = a.dp(8)))
        }
    }

    abstract class Body(val p: ControlPage) {
        val a
            get() = p.a

        val s
            get() = p.s

        abstract val view: View

        open fun show() {}

        open fun hide() {}

        open fun on(e: Event) {}

        open fun back() = false

        open fun lay() {}

        /** A finger is at work here, so how the phone is held changes nothing now. */
        open val taken
            get() = false

        /** Lets go of everything at once. */
        open fun drop() {}

        /** The pointer is over a program that Windows protects. */
        open fun shield(on: Boolean) {}

        /** What can be tuned here, and taking it over at once. */
        open val knobs: List<Knob>
            get() = emptyList()

        open fun tuned() {}
    }

    fun tune(on: Boolean) {
        tuning =
            if (on && body?.knobs?.isNotEmpty() == true) Tuning(a, body!!.knobs, { body?.tuned() }) { tune(false) }
            else null
        arrange()
        body?.lay()
    }

    /** The sliders under the pad, or beside it when the phone lies on its side. */
    private fun arrange() {
        val wide = a.wide
        desk.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        val t = tuning?.view
        // The stage only changes its size. Taken out for a moment, it would lose the camera's picture.
        for (i in desk.childCount - 1 downTo 0) if (desk.getChildAt(i) !== stage) desk.removeViewAt(i)
        val p = if (wide) lp(0, MATCH_PARENT, 1f) else lp(MATCH_PARENT, 0, 1f)
        if (stage.parent == null) desk.addView(stage, p) else stage.layoutParams = p
        if (t != null) {
            t.setPadding(a.dp(12), a.dp(8), a.dp(12), 0)
            desk.addView(t, if (wide) lp(0, MATCH_PARENT, 1.1f) else lp(MATCH_PARENT, 0, 1.35f))
        }
        tune.visibility =
            if (t != null) View.GONE else if (body?.knobs?.isEmpty() == true) View.INVISIBLE else View.VISIBLE
    }

    private fun set(m: String) {
        if (body != null && m == mode && body!!.view.parent != null) return
        mode = m
        pick.choose(m)
        if (m == "aim" && typing) keys(false)
        val old = body
        drop()
        old?.hide()
        val b =
            when (m) {
                "remote" -> remote
                "aim" -> aim
                else -> pad
            }
        body = b
        if (tuning != null) tune(true) else arrange()
        b.lay()
        stage.removeAllViews()
        stage.addView(b.view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (old != null && Fx.level != "off") {
            b.view.alpha = 0f
            b.view.scaleX = .97f
            b.view.scaleY = .97f
            b.view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(170).start()
        } else b.view.alpha = 1f
        b.show()
        b.tuned()
        status()
        // The camera's picture and the frames only line up while the screen stays put.
        a.requestedOrientation =
            if (m == "aim") ActivityInfo.SCREEN_ORIENTATION_NOSENSOR else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    override fun show() {
        if (s.store.on("awake")) a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        s.quickWifi(true)
        first = true
        posture.reset()
        tell(null)
        sense()
        paintAuto()
        if (body == null) set(mode)
        else {
            body!!.show()
            body!!.tuned()
        }
        if (fresh) {
            fresh = false
            if (tuneNow) tune(true)
        }
        status()
    }

    private var fresh = true

    override fun hide() {
        a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        s.quickWifi(false)
        sensors.unregisterListener(this)
        drop()
        body?.hide()
        if (typing) keys(false)
        letGo()
        a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    override fun back(): Boolean {
        if (typing) {
            keys(false)
            return true
        }
        if (tuning != null) {
            tune(false)
            return true
        }
        return body?.back() == true
    }

    fun turned() {
        heads()
        arrange()
        type.lay()
        body?.lay()
    }

    override fun on(e: Event) {
        if (e is Event.Changed && s.link.now == null) drop()
        body?.on(e)
        if (e is Event.Changed || e is Event.Front) status()
    }

    private fun status() {
        val l = s.link.now
        state.text =
            when {
                l == null -> "Looking for your PC"
                l.paused -> "Paused on the PC"
                else -> s.front?.optString("app")?.takeIf { it.isNotEmpty() }?.let { "${l.name}: $it" } ?: l.name
            }
        state.setTextColor(if (l == null || l.paused) warnTint else look.dim)
        shield()
    }

    private var lost = -1
    private var shut = ""
    private val back = Runnable {
        shut = ""
        shield()
    }

    /**
     * Windows keeps programs that run as administrator to itself. Without a word that looks like a fault, so the page
     * changes and says which program it is, what still works and what was just refused.
     */
    private fun shield() {
        val f = s.front?.takeIf { s.link.now?.paused == false }
        val over = f?.optString("over").orEmpty()
        val ahead = if (f?.optBoolean("above") == true) f.optString("app").ifEmpty { "This program" } else ""
        val n = f?.optInt("refused", 0) ?: 0
        val hit = lost >= 0 && n > lost && (over.isNotEmpty() || ahead.isNotEmpty())
        lost = n
        if (body !is AimBody) body?.shield(over.isNotEmpty())
        val k = if (over.isNotEmpty()) "above over $over" else if (ahead.isNotEmpty()) "above $ahead" else ""
        if (k.isEmpty()) {
            if (told.startsWith("above")) {
                feel()
                view.removeCallbacks(back)
                shut = ""
                tell(null)
            }
            return
        }
        if (hit) {
            shut = " refused $n"
            view.removeCallbacks(back)
            view.postDelayed(back, 2600)
            if (s.store.on("haptic"))
                view.performHapticFeedback(
                    if (android.os.Build.VERSION.SDK_INT >= 30) android.view.HapticFeedbackConstants.REJECT
                    else android.view.HapticFeedbackConstants.LONG_PRESS
                )
        } else if (!told.startsWith("above")) feel()
        if (told == k + shut) return
        val name = over.ifEmpty { ahead }
        tell(
            k + shut,
            if (shut.isNotEmpty()) "$name didn't get that. Windows protects it."
            else if (over.isNotEmpty()) "$name is protected by Windows. Move off it to go on."
            else "$name is in front and protected by Windows. Click another window to type there.",
            warnTint,
        )
        note.addView(IconView(a, "lock", 20f, warnTint), 0, lp(WRAP_CONTENT, r = a.dp(9)))
        note.background =
            shape(Look.fade(warnTint, if (shut.isNotEmpty()) .3f else .14f), a.dp(14).toFloat(), warnTint, a.dp(1))
    }

    private val warnTint
        get() = if (look.light) 0xFF8F5A00.toInt() else Look.WARN

    // ---- following the hand ----
    private fun sense() {
        sensors.unregisterListener(this)
        if (s.store.on("auto"))
            (sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER))
                ?.let { sensors.registerListener(this, it, 66_000) }
    }

    private fun paintAuto() {
        val on = s.store.on("auto")
        auto.background = a.touch(if (on) look.a else look.high, a.dp(14).toFloat(), if (on) 0 else look.line)
        auto.text.setTextColor(if (on) look.on else look.dim)
        auto.contentDescription = "Auto: follow how I hold the phone, ${if (on) "on" else "off"}"
        auto.isSelected = on
    }

    override fun onAccuracyChanged(s: Sensor?, n: Int) {}

    /**
     * The page changes by itself only when the phone is clearly held another way, never while something is being done
     * here, and it says so.
     */
    override fun onSensorChanged(e: SensorEvent) {
        val t = SystemClock.uptimeMillis()
        if (
            typing ||
                tuning != null ||
                held.isNotEmpty() ||
                down.isNotEmpty() ||
                body?.taken == true ||
                body?.let { it is AimBody && it.busy } == true
        )
            posture.touched(t)
        val h = posture.feel(e.values[0], e.values[1], e.values[2], t) ?: return
        // How it's held when the screen opens is only the starting point: what was tapped wins.
        if (first) {
            first = false
            return
        }
        // Aiming means moving the phone about, so only laying it down ends that.
        if (mode == "aim" && h != Hold.FLAT) return
        val m =
            when (h) {
                Hold.FLAT -> "pad"
                Hold.LEAN -> "remote"
                Hold.UP -> if (s.store.on("auto.aim") && a.has(Manifest.permission.CAMERA)) "aim" else return
            }
        if (m == mode || a.resources.configuration.orientation != Configuration.ORIENTATION_PORTRAIT) return
        val was = mode
        feel()
        set(m)
        val names = mapOf("pad" to "Pad", "remote" to "Remote", "aim" to "Grab")
        tell(
            "auto",
            when (h) {
                Hold.FLAT -> "The phone lies flat, so this is the Pad."
                Hold.LEAN -> "You picked it up, so this is the Remote."
                Hold.UP -> "You held it up, so this is Grab."
            },
            look.text,
            Btn(a, "Stay on ${names[was]}") {
                feel()
                tell(null)
                s.store.set("auto", false)
                paintAuto()
                sense()
                set(was)
                a.toast("Auto is off. Tap Auto when you want it back.")
            },
        )
        note.postDelayed(hush, 9000)
    }

    /** Any touch on this page. The way the phone moves under a finger isn't a wish to switch. */
    fun touched() = posture.touched(SystemClock.uptimeMillis())

    // ---- the mouse's buttons ----
    private val down = LinkedHashSet<Int>()

    fun button(b: Int, on: Boolean) {
        if (on) down.add(b) else down.remove(b)
        send { button(b, on) }
    }

    /** A call, another app, the lock screen: whatever was held is let go on the PC too. */
    fun drop() {
        body?.drop()
        if (down.isNotEmpty()) {
            val l = down.toList()
            down.clear()
            s.link.now?.send(Frame.Input(Pack().apply { l.forEach { button(it, false) } }.bytes()))
        }
    }

    // ---- keys ----
    fun keys(on: Boolean) {
        typing = on
        type.show(on)
    }

    fun toggleKeys() = keys(!typing)

    fun modifier(vk: Int, b: Btn) {
        feel(b)
        if (held.remove(vk)) send { key(vk, false) }
        else {
            held.add(vk)
            send { key(vk, true) }
        }
        paintMods()
    }

    fun know(vk: Int, b: Btn) {
        sticky[vk] = b
    }

    private fun paintMods() {
        for ((k, b) in sticky) {
            val on = k in held
            b.background = a.touch(if (on) look.a else look.high, a.dp(12).toFloat(), if (on) 0 else look.line)
            b.text.setTextColor(if (on) look.on else look.text)
            b.isSelected = on
        }
    }

    fun letGo() {
        if (held.isNotEmpty()) {
            val h = held.toList()
            held.clear()
            s.link.now?.send(Frame.Input(Pack().apply { h.forEach { key(it, false) } }.bytes()))
            paintMods()
        }
    }

    val mods
        get() = held.isNotEmpty()

    /** Keys from a button. What was held is let go afterwards, so Ctrl doesn't stay on by surprise. */
    fun press(vararg vk: Int) {
        send { chord(vk.toList()) }
        letGo()
    }

    fun act(x: Act) {
        feel()
        if (x.text.isNotEmpty()) send { text(x.text) } else Vk.parse(x.keys)?.let { k -> send { chord(k) } }
        letGo()
    }
}

/** Keeps doing it while the finger stays. */
@SuppressLint("ClickableViewAccessibility")
fun Btn.repeats(f: () -> Unit) = apply {
    val again =
        object : Runnable {
            override fun run() {
                f()
                postDelayed(this, 55)
            }
        }
    setOnTouchListener { v, e ->
        if (e.actionMasked == 0) v.postDelayed(again, 420)
        else if (e.actionMasked == 1 || e.actionMasked == 3) v.removeCallbacks(again)
        false
    }
}

fun Pointer.tune(s: Store) {
    speed = s.num("speed")
    boost = s.num("boost")
    steady = s.num("steady")
}
