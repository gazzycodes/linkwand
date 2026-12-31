package com.urujlabs.linkwand.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.*
import android.hardware.*
import android.net.Uri
import android.os.SystemClock
import android.text.*
import android.view.*
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import com.urujlabs.linkwand.app.*
import com.urujlabs.linkwand.core.*
import com.urujlabs.linkwand.link.*
import kotlin.math.*
import org.json.JSONObject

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

/** Typing on the PC with whatever keyboard this phone uses. */
class TypeBar(private val p: ControlPage) {
    private val a = p.a
    private var old = MARK
    private var mine = false
    private val field =
        object : EditText(a) {
                override fun onKeyPreIme(k: Int, e: KeyEvent): Boolean {
                    if (k == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP) {
                        p.keys(false)
                        return true
                    }
                    return super.onKeyPreIme(k, e)
                }
            }
            .apply {
                setTextColor(look.text)
                setHintTextColor(look.dim)
                textSize = 17f
                background = shape(look.low, a.dp(14).toFloat(), look.a, a.dp(1))
                pad(14, 11)
                maxLines = 3
                minHeight = a.dp(48)
                contentDescription = "Type on the PC"
                imeOptions =
                    EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NONE
                inputType =
                    InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
                setText(MARK)
                setSelection(1)
                addTextChangedListener(
                    object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, x: Int, y: Int, z: Int) {}

                        override fun onTextChanged(s: CharSequence?, x: Int, y: Int, z: Int) {}

                        override fun afterTextChanged(e: Editable) {
                            if (!mine) changed(e)
                        }
                    }
                )
            }
    private val keys =
        Strip(a, "keys", 6).apply {
            for ((n, k) in listOf("Ctrl" to Vk.CTRL, "Alt" to Vk.ALT, "Shift" to Vk.SHIFT, "Win" to Vk.WIN)) {
                lateinit var b: Btn
                b = Btn(a, n) { p.modifier(k, b) }
                p.know(k, b)
                add(b.pad(10, 6))
            }
            for ((n, k) in listOf("Esc" to Vk.ESC, "Tab" to Vk.TAB, "Del" to Vk.DEL)) add(
                Btn(a, n) {
                        p.feel()
                        p.press(k)
                    }
                    .pad(10, 6)
            )
            for ((i, n, k) in
                listOf(
                    Triple("arrow-left", "Left", Vk.LEFT),
                    Triple("arrow-up", "Up", Vk.UP),
                    Triple("arrow-down", "Down", Vk.DOWN),
                    Triple("arrow-right", "Right", Vk.RIGHT),
                )) add(
                a.square(i, n) {
                        p.feel()
                        p.press(k)
                    }
                    .repeats { p.press(k) }
            )
            for (k in
                listOf(
                    "Home",
                    "End",
                    "PageUp",
                    "PageDown",
                    "PrintScreen",
                    "F1",
                    "F2",
                    "F3",
                    "F4",
                    "F5",
                    "F6",
                    "F7",
                    "F8",
                    "F9",
                    "F10",
                    "F11",
                    "F12",
                )) add(
                Btn(a, k.replace("Page", "Page ").replace("PrintS", "Print s")) {
                        p.feel()
                        p.press(Vk.NAMES[k]!!)
                    }
                    .pad(10, 6)
            )
        }
    private val entry = row(a)
    private val enter =
        a.square("corner-down-left", "Enter") {
            p.feel()
            p.press(Vk.ENTER)
            clear()
        }
    private val shut = a.square("chevron-down", "Hide keyboard") { p.keys(false) }
    val view =
        col(a) {
            visibility = View.GONE
            setPadding(a.dp(10), a.dp(6), a.dp(10), a.dp(8))
            background = shape(look.card, 0f)
        }

    init {
        lay()
    }

    /** Keys above the words, or beside them where the screen is wide and low. */
    fun lay() {
        view.removeAllViews()
        entry.removeAllViews()
        if (a.wide) entry.addView(keys, lp(0, WRAP_CONTENT, 1.25f, r = a.dp(8)))
        else view.addView(keys, lp(MATCH_PARENT, b = a.dp(7)))
        entry.addView(field, lp(0, WRAP_CONTENT, 1f))
        entry.addView(enter, lp(WRAP_CONTENT, l = a.dp(8)))
        entry.addView(shut, lp(WRAP_CONTENT, l = a.dp(8)))
        view.addView(entry, lp(MATCH_PARENT))
    }

    /** An invisible letter always comes first, so deleting in an empty field is noticed too. */
    private fun changed(e: Editable) {
        val t = e.toString()
        if (!t.startsWith(MARK)) {
            val rest = t.replace(MARK, "")
            p.send {
                repeat(old.length - 1) { chord(listOf(Vk.BACK)) }
                if (old.length == 1) chord(listOf(Vk.BACK))
                text(rest)
            }
            put(rest)
            return
        }
        val s = Typed.step(old.drop(1), t.drop(1))
        old = t
        // With Ctrl or another key held, a letter is a shortcut, not text.
        if (p.mods && s.text.length == 1 && s.back == 0) {
            val k = Vk.of(s.text[0])
            if (k != null) {
                p.press(k)
                put(t.drop(1).dropLast(1))
                return
            }
        }
        p.send {
            repeat(s.back) { chord(listOf(Vk.BACK)) }
            if (s.text.isNotEmpty()) text(s.text)
        }
        if ('\n' in s.text) clear() else if (t.length > 900 && t.endsWith(" ")) put(t.takeLast(200))
    }

    private fun put(t: String) {
        mine = true
        old = MARK + t
        field.setText(old)
        field.setSelection(old.length)
        mine = false
        a.getSystemService(InputMethodManager::class.java).restartInput(field)
    }

    private fun clear() {
        field.post { put("") }
    }

    fun show(on: Boolean) {
        val m = a.getSystemService(InputMethodManager::class.java)
        if (on) {
            view.visibility = View.VISIBLE
            put("")
            field.requestFocus()
            field.post { m.showSoftInput(field, 0) }
        } else {
            m.hideSoftInputFromWindow(field.windowToken, 0)
            field.clearFocus()
            view.visibility = View.GONE
            p.letGo()
        }
    }

    private companion object {
        const val MARK = "\u200B"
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

private fun Pointer.tune(s: Store) {
    speed = s.num("speed")
    boost = s.num("boost")
    steady = s.num("steady")
}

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

/** Point to grab. With the camera, or with a picture of the screen for those who would rather tap than aim. */
class AimBody(p: ControlPage) : ControlPage.Body(p) {
    private val spotter = Spotter()
    @Volatile private var aimer: Aimer? = null
    private var info: JSONObject? = null
    private var picture = false
    private var alive = false
    private var lost = 0
    private var found = false
    private var zoomStep = 0
    private var asked = 0L
    var busy = false
        private set

    private val cam =
        Cam(
            a,
            { t ->
                say(t)
                usePicture(true)
            },
        ) { y, w, h, st ->
            seen(spotter.look(y, w, h, st), w, h)
        }
    private val over: AimView =
        AimView(
            a,
            object : AimView.Out {
                override fun tap(m: Int, x: Double, y: Double, unit: Double) = tapped(m, x, y, unit)

                override fun zoom(k: Float) {
                    cam.zoom *= k
                    zoomStep = -1
                }

                override fun feel(f: Magnet.Feel) {
                    if (s.store.on("haptic")) view.magnetFeel(f)
                }

                override fun near(m: Int, x: Double, y: Double, unit: Double) = look(m, x, y, unit)

                override fun crowded(on: Boolean) {
                    closer.visibility = if (on && card.childCount == 0) View.VISIBLE else View.GONE
                }

                override fun turned() {
                    view.removeCallbacks(rest)
                    view.postDelayed(rest, 260)
                }
            },
        )

    /** Shows itself when things lie so close together that a hand can hardly tell them apart. */
    private val closer: Btn =
        Btn(a, "Zoom in", "zoom-in", tall = 48) {
                p.feel()
                over.aimed()?.let { (m, x, y) ->
                    mon = m
                    focus = Triple(x, y, m)
                    usePicture(true)
                }
            }
            .apply {
                visibility = View.GONE
                contentDescription = "Zoom in, to pick from things close together"
            }
    private var focus: Triple<Double, Double, Int>? = null
    private var held: Pair<Long, Triple<Int, Spot?, Pair<Double, Double>>?>? = null

    /** The still picture came by itself, because it wasn't clear what was meant. After that the camera goes on. */
    private var paused = false
    @Volatile private var unclear: Triple<Int, Double, Double>? = null
    override val knobs
        get() = Knob.GRAB

    override fun tuned() {
        over.magnet.pull = s.store.num(Knob.PULL.key)
        over.magnet.calm = s.store.num(Knob.SHAKE.key)
    }

    private val text =
        a.label("", 15f, 0xFFFFFFFF.toInt(), true, 3).apply {
            gravity = Gravity.CENTER
            background = shape(0xCC070A13.toInt(), a.dp(16).toFloat())
            pad(16, 10)
            visibility = View.GONE
        }
    private val flip =
        Btn(a, "Picture", "image") {
            p.feel()
            usePicture(!picture)
        }
    private val again = a.square("refresh-cw", "New picture") { shoot() }
    private val next =
        a.square("monitor", "Next monitor") {
            mon++
            shoot()
        }
    private val doClick =
        Btn(a, "Tap grabs", "hand") {
            p.feel()
            clicking = !clicking
            paint()
        }
    private val here: Btn =
        Btn(a, "Grab", "crosshair", Kind.MAIN, 56) {
                val h = held?.takeIf { SystemClock.uptimeMillis() - it.first < 2500 }?.second ?: over.meant()
                held = null
                if (h == null) say("Point at the monitor first")
                else {
                    over.mark()
                    if (doubt(h)) pause(h.first, h.third.first, h.third.second)
                    else grab(h.first, h.third.first, h.third.second, h.second)
                }
            }
            .apply {
                contentDescription = "Grab the middle"
                // What was held when the finger came down counts, because pressing pushes the phone.
                @SuppressLint("ClickableViewAccessibility")
                fun watch() = setOnTouchListener { _, e ->
                    if (e.actionMasked == 0) held = SystemClock.uptimeMillis() to over.meant()
                    false
                }
                watch()
            }
    private var clicking = false
    private var mon = 0
    private val card = FrameLayout(a)
    private var load: Uri? = null
    private var loadText = ""
    private val hand = HandCard(a) { throwIt(it) }
    override val view: View =
        FrameLayout(a).apply {
            setBackgroundColor(0xFF05070D.toInt())
            clipChildren = false /* The card flies out of its row, up over the picture. */
            addView(cam, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(over, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(
                Flow(a, 8, true).apply {
                    addView(flip)
                    addView(doClick)
                    addView(again)
                    addView(next)
                },
                FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP).apply {
                    setMargins(a.dp(12), a.dp(10), a.dp(12), 0)
                },
            )
            addView(
                col(a) {
                    clipChildren = false
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(text, lp(WRAP_CONTENT, b = a.dp(10)))
                    addView(closer, lp(WRAP_CONTENT, b = a.dp(10)))
                    addView(card, lp(MATCH_PARENT))
                    hand.minimumHeight = a.dp(76)
                    if (a.tight) {
                        here.minimumHeight = a.dp(60)
                        addView(hand, lp(MATCH_PARENT))
                        addView(here, lp(MATCH_PARENT, t = a.dp(8)))
                    } else {
                        here.minimumHeight = a.dp(76)
                        addView(
                            row(a) {
                                clipChildren = false
                                addView(hand, lp(0, MATCH_PARENT, 1f))
                                addView(here, lp(WRAP_CONTENT, MATCH_PARENT, l = a.dp(8)))
                            },
                            lp(MATCH_PARENT),
                        )
                    }
                },
                FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
                    setMargins(a.dp(12), 0, a.dp(12), a.dp(12))
                },
            )
        }

    private fun say(t: String) {
        a.runOnUiThread {
            text.text = t
            text.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    /** While it is tuned, only the aim itself shows beside the sliders. */
    override fun lay() = paint()

    private fun paint() {
        hand.visibility = if (p.bare) View.GONE else View.VISIBLE
        flip.visibility = if (p.bare && !picture) View.GONE else View.VISIBLE
        flip.label(if (picture) "Camera" else "Picture")
        flip.pic!!.set(if (picture) "camera" else "image")
        val v = if (picture && !p.bare) View.VISIBLE else View.GONE
        again.visibility = v
        doClick.visibility = v
        next.visibility = if (picture && !p.bare && count > 1) View.VISIBLE else View.GONE
        doClick.label(if (clicking) "Tap clicks" else "Tap grabs")
        doClick.pic!!.set(if (clicking) "mouse-pointer-2" else "hand")
        here.visibility = if (picture || p.bare) View.GONE else View.VISIBLE
        cam.visibility = if (picture) View.INVISIBLE else View.VISIBLE
    }

    override fun show() {
        alive = true
        shut()
        refill()
        if (s.link.now?.allows("grab") == false) {
            say("Point to grab is switched off on the PC")
            return
        }
        usePicture(picture)
    }

    override fun hide() {
        alive = false
        cam.close()
        over.clear()
        view.removeCallbacks(beat)
        watch()
        s.link.now?.let { l -> if (info != null) s.link.later { s.link.ask(l, "aim", "on" to false) } }
        info = null
        aimer = null
    }

    override fun back(): Boolean {
        if (card.childCount > 0) {
            shut()
            return true
        }
        if (picture && focus != null) {
            usePicture(false)
            return true
        }
        return false
    }

    override fun on(e: Event) {
        if (e is Event.Changed && alive && !picture && info == null && s.link.now != null) begin()
    }

    /**
     * People in a call must not lose the picture because someone looks for a file. While the webcam films, the PC's own
     * picture stands in for the camera.
     */
    private fun filming() = s.webcam.on && s.webcam.phase != com.urujlabs.linkwand.webcam.Webcam.Phase.PAUSED

    private fun usePicture(want: Boolean) {
        val on = want || filming()
        if (on && !want) a.toast("The webcam uses the camera, so here is your PC's picture")
        picture = on
        if (!on) {
            focus = null
            paused = false
        }
        unclear = null
        closer.visibility = View.GONE
        paint()
        if (on) {
            cam.close()
            view.removeCallbacks(beat)
            watch()
            if (info != null) {
                info = null
                aimer = null
                s.link.now?.let { l -> s.link.later { s.link.ask(l, "aim", "on" to false) } }
            }
            shoot()
        } else {
            over.clear()
            if (!a.has(Manifest.permission.CAMERA))
                a.allow(Need.CAMERA) {
                    if (a.has(Manifest.permission.CAMERA)) usePicture(false)
                    else {
                        usePicture(true)
                    }
                }
            else {
                cam.open()
                watch()
                begin()
            }
        }
    }

    private fun begin() {
        val l = s.link.now ?: return say("Looking for your PC")
        say("Point at the monitor")
        s.link.later {
            val r =
                try {
                    s.link.ask(l, "aim", "on" to true).json
                } catch (e: Exception) {
                    say(e.message ?: "")
                    return@later
                }
            if (!alive || picture) {
                s.link.ask(l, "aim", "on" to false)
                return@later
            }
            val ms = r.getJSONArray("monitors")
            val marks =
                (0 until ms.length()).flatMap { i ->
                    val m = ms.getJSONObject(i)
                    val k = m.getJSONArray("marks")
                    (0 until k.length())
                        .map { k.getJSONObject(it) }
                        .map {
                            Mark(
                                it.getInt("id"),
                                m.getInt("n"),
                                it.getDouble("x"),
                                it.getDouble("y"),
                                it.getDouble("s"),
                            )
                        }
                }
            unknown = false
            info = r
            aimer = Aimer(marks, bends(l.pc.id, ms))
            lost = 0
            found = false
            zoomStep = 0
            view.post {
                over.monitors(ms)
                over.windows(r.getJSONArray("windows"))
                view.removeCallbacks(beat)
                view.postDelayed(beat, 900)
            }
        }
    }

    /** Keeps the markers up and the windows current. When this stops, the PC takes the markers down. */
    private val beat =
        object : Runnable {
            override fun run() {
                val l = s.link.now
                if (l != null && info != null)
                    s.link.later {
                        val w = s.link.ask(l, "aim", "on" to true, "keep" to true).json.getJSONArray("windows")
                        view.post { over.windows(w) }
                    }
                if (alive && !picture) view.postDelayed(this, 1000)
            }
        }

    /**
     * Watches that pictures keep coming. Without them nothing may look as if it could be grabbed, and the camera is
     * started again.
     */
    private val eye =
        object : Runnable {
            override fun run() {
                if (!alive || picture) return
                val q = cam.quiet
                val n = SystemClock.uptimeMillis()
                if (q > 900) {
                    blind(true)
                    if (q > 3000 && n - retried > 4000) {
                        retried = n
                        if (++retries > 3) {
                            a.toast("The camera gives no picture, so here is your PC's")
                            usePicture(true)
                            return
                        }
                        cam.again()
                    }
                } else {
                    retries = 0
                    blind(false)
                }
                view.postDelayed(this, 300)
            }
        }
    private var isBlind = false
    private var retried = 0L
    private var retries = 0

    private fun blind(on: Boolean) {
        if (on) over.found(-1, null)
        if (on == isBlind) return
        isBlind = on
        found = false
        held = null
        here.isEnabled = !on
        here.alpha = if (on) .4f else 1f
        if (on) closer.visibility = View.GONE
        say(if (on) "Waiting for the camera" else "Point at the monitor")
    }

    private fun watch() {
        view.removeCallbacks(eye)
        retries = 0
        retried = SystemClock.uptimeMillis()
        if (isBlind) {
            isBlind = false
            here.isEnabled = true
            here.alpha = 1f
        }
        if (alive && !picture) view.postDelayed(eye, 300)
    }

    private fun seen(l: List<Seen>, w: Int, h: Int) {
        val m = aimer ?: return
        val v = m.see(l, w, h, cam.zoom.toDouble())
        keep()
        val t = cam.toView ?: return
        if (v != null) {
            if (!found) {
                found = true
                say("Aim at something, then tap Grab")
            }
            lost = 0
            over.found(v.monitor, v.face.then(t), if (m.stale) max(v.loose, 4.0) else v.loose)
        } else {
            over.found(-1, null)
            lost++
            // Nothing for a second: from across the room the markers are too small, so look closer, step by step, and
            // start over.
            if (lost == 18) {
                found = false
                say("Point at the monitor")
            }
            if (lost % 26 == 0 && zoomStep >= 0 && cam.most > 1.5f) {
                zoomStep = (zoomStep + 1) % 4
                cam.zoom = floatArrayOf(1f, 2f, 3.2f, 5f)[zoomStep]
            }
        }
    }

    @Volatile private var asking = false
    @Volatile private var unknown = false
    private var askAt = 0L
    private var ax = 0.0
    private var ay = 0.0
    private var am = -1

    /** What lies around a place: the small things to hold on to, and what a grab takes there otherwise. */
    private fun ask(
        l: Session,
        m: Int,
        x: Double,
        y: Double,
        r: Double,
        all: Boolean = false,
    ): Pair<List<Spot>, JSONObject?> {
        val o =
            s.link
                .ask(
                    l,
                    "near",
                    "m" to m,
                    "x" to x,
                    "y" to y,
                    "r" to r.coerceIn(50.0, if (all) 900.0 else 260.0),
                    "all" to all,
                )
                .json
        if (!all) unclear = if (o.optBoolean("maybe")) Triple(m, x, y) else null
        val j = o.getJSONArray("spots")
        return (0 until j.length())
            .map { j.getJSONObject(it) }
            .map { q ->
                val b = q.getJSONArray("box")
                val at = q.getJSONArray("at")
                val key = q.optString("url").ifEmpty { q.optString("name") }
                Spot(
                    "$key ${b.getInt(0)} ${b.getInt(1)}",
                    q.optString("kind"),
                    q.optString("name").ifEmpty { q.optString("url").substringAfter("://") },
                    b.getDouble(0),
                    b.getDouble(1),
                    b.getDouble(2),
                    b.getDouble(3),
                    at.getDouble(0),
                    at.getDouble(1),
                    q.optString("url"),
                )
            } to o.optJSONObject("base")
    }

    /** Asks for that while aiming, but only when the hand is slow and the aim has come to a new place. */
    private fun look(m: Int, x: Double, y: Double, unit: Double) {
        val n = SystemClock.uptimeMillis()
        if (asking || unknown || n - askAt < 200 || m == am && n - askAt < 1600 && hypot(x - ax, y - ay) < 4 * unit)
            return
        val l = s.link.now ?: return
        asking = true
        askAt = n
        ax = x
        ay = y
        am = m
        s.link.later {
            try {
                val (v, b) = ask(l, m, x, y, unit * 18)
                view.post { over.around(m, v, b) }
            }
            // A PC with an older version, or one that is busy. Then only windows hold the aim.
            catch (e: Exception) {
                if (e.message?.contains("know") == true) unknown = true
            } finally {
                asking = false
            }
        }
    }

    /**
     * A finger on the picture. It covers a lot of a monitor that looks small there, so what it takes is looked up and
     * lit first, and when it could be one of several, that place comes closer.
     */
    private fun tapped(m: Int, x: Double, y: Double, unit: Double) {
        val l = s.link.now
        if (l == null || unknown || busy || picture && clicking) {
            if (!busy) grab(m, x, y)
            return
        }
        p.feel()
        busy = true
        say("Looking there")
        s.link.later {
            val (v, b) =
                try {
                    ask(l, m, x, y, unit * 16)
                } catch (e: Exception) {
                    if (e.message?.contains("know") == true) unknown = true
                    view.post {
                        busy = false
                        if (alive) grab(m, x, y)
                    }
                    return@later
                }
            view.post {
                busy = false
                if (!alive) return@post
                over.around(m, v, b)
                val c = v.filter { it.far(x, y) <= unit * 14 }.sortedBy { it.far(x, y) }
                if (
                    (c.size > 1 && c[1].far(x, y) - c[0].far(x, y) < unit * 3.5 ||
                        !picture && c.isEmpty() && unclear != null) && !over.close && l.allows("shots")
                ) {
                    if (picture) {
                        say("Tap the one you want")
                        over.closeTo(x, y)
                        view.post(rest)
                    } else pause(m, x, y)
                } else if (picture && c.isEmpty() && unclear != null)
                    say("No link can be read there. Tap its title instead")
                else grab(m, x, y, c.firstOrNull())
            }
        }
    }

    /**
     * Whether something else could have been meant as well: neighbours hardly further from the aim, or a picture on a
     * page whose link nobody could tell.
     */
    private fun doubt(h: Triple<Int, Spot?, Pair<Double, Double>>): Boolean {
        val l = s.link.now
        if (l == null || unknown || over.magnet.pull <= 0 || !l.allows("shots")) return false
        val (x, y) = h.third
        return over.rivals(h.second, x, y) ||
            h.second?.small != true &&
                unclear?.let { (m, ux, uy) -> m == h.first && hypot(ux - x, uy - y) < 12 * over.unit } == true
    }

    /**
     * The page moved after the light had found its links: now another one lies where that one was, and it is nowhere
     * near.
     */
    private fun moved(r: JSONObject, on: Spot?): Boolean {
        if (on == null || on.kind != "link" || on.url.isEmpty()) return false
        val l =
            r.getJSONArray("items")
                .let { j -> (0 until j.length()).map { j.getJSONObject(it) } }
                .filter { it.optString("kind") == "link" }
        return l.any { it.optInt("far") <= 0 } && l.none { it.optString("url") == on.url }
    }

    /** Holds the picture still there and brings it close, so that a finger can pick. */
    private fun pause(m: Int, x: Double, y: Double) {
        say("Tap the one you want")
        if (s.store.on("haptic")) view.magnetFeel(Magnet.Feel.NEW)
        mon = m
        focus = Triple(x, y, m)
        usePicture(true)
        paused = true
    }

    /** Looks up everything that can be taken in the part of the still picture that is seen now. */
    private val rest = Runnable {
        val l = s.link.now
        val b = over.part()
        if (l != null && b != null && alive && picture && !unknown && over.close)
            s.link.later {
                try {
                    val (v, o) = ask(l, b.first, b.second[0], b.second[1], b.second[2], true)
                    view.post { if (alive && picture) over.around(b.first, v, o) }
                } catch (_: Exception) {}
            }
    }

    private var count = 1
    private var bend: HashMap<Int, Double> = HashMap()
    private var bendKeys = mapOf<Int, String>()
    private var bendWas = mapOf<Int, Double>()

    /** How each monitor of this PC is curved, as learned earlier. From close by, only that makes the aim exact. */
    private fun bends(pc: String, ms: org.json.JSONArray): HashMap<Int, Double> {
        bendKeys =
            (0 until ms.length())
                .map { ms.getJSONObject(it) }
                .associate { it.getInt("n") to "bend $pc ${it.getInt("n")} ${it.optInt("w")}x${it.optInt("h")}" }
        bend = HashMap()
        for ((n, k) in bendKeys) s.store.word(k).toDoubleOrNull()?.let { bend[n] = it }
        bendWas = HashMap(bend)
        return bend
    }

    private fun keep() {
        for ((n, v) in bend) if (abs(v - (bendWas[n] ?: -1.0)) > .01) {
            bendWas = HashMap(bend)
            bendKeys[n]?.let { s.store.set(it, "%.4f".format(java.util.Locale.ROOT, v)) }
        }
    }

    private fun shoot() {
        val l = s.link.now ?: return say("Looking for your PC")
        say("Getting the picture")
        s.link.later {
            try {
                val near = focus
                val r = s.link.ask(l, "shot", "m" to mon, "max" to if (near != null) 4000 else 2000)
                count = r.json.optInt("count", 1)
                if (mon >= count) mon = 0
                val b = BitmapFactory.decodeByteArray(r.blob, 0, r.blob.size)
                view.post {
                    if (alive && picture) {
                        over.picture(b, r.json)
                        near?.let { f ->
                            if (f.third == mon) {
                                over.closeTo(f.first, f.second)
                                rest.run()
                            }
                        }
                        say(
                            if (clicking) "Tap to click there"
                            else if (near != null) "Tap the one you want" else "Tap what you want"
                        )
                        paint()
                    }
                }
            } catch (e: Exception) {
                mon = 0
                val t = e.message ?: "That didn't work"
                if (focus == null) say(t)
                else
                    view.post {
                        if (alive && picture) {
                            usePicture(false)
                            a.toast(t)
                        }
                    }
            }
        }
    }

    private fun grab(m: Int, x0: Double, y0: Double, on: Spot? = null) {
        val x = if (on?.small == true) on.atX else x0
        val y = if (on?.small == true) on.atY else y0
        val l = s.link.now ?: return a.toast("Your PC isn't here right now")
        if (picture && clicking) {
            val (w, h) = over.sizeOf(m)
            p.feel()
            p.send {
                place(m, x / w, y / h)
                click()
            }
            view.postDelayed({ if (alive) shoot() }, 450)
            return
        }
        if (s.store.on("haptic")) view.takenFeel()
        busy = true
        say("Taking it")
        s.link.later {
            val r =
                try {
                    s.link.ask(l, "grab", "m" to m, "x" to x, "y" to y).json
                } catch (e: Exception) {
                    say(e.message ?: "That didn't work")
                    busy = false
                    return@later
                }
            r.put("ax", x).put("ay", y)
            view.post {
                busy = false
                if (alive) {
                    if (
                        !picture &&
                            over.magnet.pull > 0 &&
                            l.allows("shots") &&
                            (r.optBoolean("maybe") && on?.small != true || moved(r, on))
                    )
                        pause(m, x0, y0)
                    else got(r, l, m, on)
                }
            }
        }
    }

    /** What came over. A file starts on its way at once, a page waits for a tap. */
    private fun got(r: JSONObject, l: Session, m: Int, held: Spot? = null) {
        say("")
        val items = r.getJSONArray("items").let { j -> (0 until j.length()).map { j.getJSONObject(it) } }
        over.catch()
        shut()
        closer.visibility = View.GONE
        if (held?.small == true) over.light(m, org.json.JSONArray(listOf(held.x, held.y, held.w, held.h)))
        val pictureOf =
            Btn(a, "Picture", tall = 44) {
                val q = r.optJSONObject("shot")
                val name = r.optString("title").ifEmpty { "Screen" }
                s.link.later {
                    try {
                        val f =
                            if (q == null) s.link.ask(l, "shot", "window" to r.getLong("window"), "max" to 4000)
                            else s.link.ask(l, "shot", "m" to m, "whole" to true)
                        saved(f.blob, name)
                    } catch (e: Exception) {
                        a.toast(e.message ?: "That didn't work")
                    }
                }
            }
        val body =
            col(a) {
                background = shape(look.card, a.dp(20).toFloat(), look.a, a.dp(1))
                pad(8, 8)
            }
        val files = items.filter { it.has("path") }
        // What was lit is what is taken, also when the PC sees something else first by now.
        val webs =
            items
                .filter { it.optString("kind") in listOf("link", "page") }
                .let { l ->
                    if (held?.kind != "link" || l.any { it.optString("url") == held.url }) l
                    else
                        (listOf(
                            obj(
                                "kind" to "link",
                                "url" to held.url,
                                "name" to held.name,
                                "far" to 0,
                                "box" to org.json.JSONArray(listOf(held.x, held.y, held.w, held.h)),
                            )
                        ) +
                            l.filter { it.optString("kind") == "link" }.take(2) +
                            l.filter { it.optString("kind") == "page" })
                }
        val close =
            a.square("x", "Close", 48) {
                shut()
                if (paused) usePicture(false)
            }
        // Never more than three things to do with what was taken: the thing itself, the words, the picture.
        val words =
            if (r.has("window") && !r.optBoolean("shut") && r.optString("exe") != "explorer")
                Btn(a, "Text", tall = 44) { words(l, r, m) }
            else null
        fun three(main: View?) =
            row(a) {
                listOfNotNull(main, words, if (r.optBoolean("shut")) null else pictureOf).forEachIndexed { i, b ->
                    addView(b, lp(0, WRAP_CONTENT, if (b === main) 1.3f else 1f, l = if (i > 0) a.dp(7) else 0))
                }
            }
        when {
            webs.isNotEmpty() &&
                (files.isEmpty() || webs.any { it.optString("kind") == "link" && it.optInt("far") <= 3 }) -> {
                val box = col(a)
                body.addView(box, lp(MATCH_PARENT))
                val first =
                    webs.firstOrNull { !held?.url.isNullOrEmpty() && it.optString("url") == held?.url }
                        ?: webs[0].takeIf { it.optString("kind") == "link" && it.optInt("far") <= 16 }
                        ?: webs.last()
                fun pick(w: JSONObject) {
                    box.removeAllViews()
                    val u = w.getString("url")
                    val link = w.optString("kind") == "link"
                    over.light(m, if (link) w.optJSONArray("box") else null)
                    box.addView(
                        Line(
                                a,
                                if (link) "link" else "globe",
                                w.optString("name").ifEmpty { u },
                                u,
                                tail =
                                    row(a) {
                                        addView(
                                            a.square("copy", "Copy link", 48) {
                                                a.getSystemService(android.content.ClipboardManager::class.java)
                                                    .setPrimaryClip(
                                                        android.content.ClipData.newPlainText(LinkWand.MARK, u)
                                                    )
                                                a.toast("Link copied")
                                            }
                                        )
                                        addView(
                                            close.also { (it.parent as? ViewGroup)?.removeView(it) },
                                            lp(WRAP_CONTENT, l = a.dp(6)),
                                        )
                                    },
                            )
                            .outside(2, true)
                    )
                    if (webs.size > 1)
                        box.addView(
                            Flow(a, 7).apply {
                                for (x in webs) addView(
                                    Btn(
                                            a,
                                            if (x.optString("kind") == "page") "Whole page"
                                            else
                                                x.optString("name")
                                                    .ifEmpty { x.getString("url").substringAfter("://") }
                                                    .let {
                                                        if (it.length > 24) it.take(23).trimEnd() + "\u2026" else it
                                                    },
                                            tall = 40,
                                        ) {
                                            p.feel()
                                            pick(x)
                                        }
                                        .apply {
                                            val on = x === w
                                            background =
                                                a.touch(
                                                    if (on) Look.fade(look.a, .22f) else look.high,
                                                    a.dp(12).toFloat(),
                                                    if (on) look.a else look.line,
                                                )
                                            isSelected = on
                                            text.maxLines = 1
                                            text.foreign()
                                        }
                                )
                            },
                            lp(MATCH_PARENT, l = a.dp(6), r = a.dp(6), b = a.dp(9)),
                        )
                    if (webs.size == 1 && !link)
                        box.addView(
                            a.label(
                                if (picture) "No link right there. Zoom in with two fingers to hit one."
                                else "No link right there. Rest the crosshair on one until it lights up.",
                                13f,
                                look.dim,
                            ),
                            lp(MATCH_PARENT, l = a.dp(10), r = a.dp(10), b = a.dp(9)),
                        )
                    listOfNotNull(words, pictureOf).forEach { (it.parent as? ViewGroup)?.removeView(it) }
                    box.addView(
                        three(
                            Btn(a, "Open here", kind = Kind.MAIN, tall = 44) {
                                try {
                                    a.startActivity(
                                        android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(u))
                                    )
                                } catch (_: Exception) {
                                    a.toast("No browser on this phone")
                                }
                            }
                        ),
                        lp(MATCH_PARENT),
                    )
                }
                pick(first)
            }
            files.isNotEmpty() -> {
                val one = files.size == 1
                val folder = one && files[0].optString("kind") == "folder"
                val n =
                    files[0].optString("name").ifEmpty { files[0].getString("path") } +
                        if (one) "" else " and ${files.size - 1} more"
                val take = {
                    val mv =
                        s.link.get(l.pc.id, obj("paths" to org.json.JSONArray(files.map { it.getString("path") })), n)
                    follow(mv, body)
                }
                body.addView(
                    Line(
                            a,
                            if (folder) "folder" else fileIcon(n, false),
                            n,
                            if (folder) "A folder on your PC" else "Coming over",
                            tail = close,
                        )
                        .outside()
                )
                body.addView(
                    three(if (folder) Btn(a, "Get the folder", "download", Kind.MAIN, 44) { take() } else null)
                )
                if (!folder) take()
            }
            else -> {
                body.addView(
                    Line(
                            a,
                            "app-window",
                            r.optString("title").ifEmpty { "Desktop" },
                            if (r.optBoolean("shut")) "This app doesn't let anyone read or picture its window"
                            else if (words != null)
                                "No file or page to take from here, but its words and its picture are yours"
                            else "No file or page to take from here, but its picture is yours",
                            tail = close,
                        )
                        .outside()
                )
                body.addView(three(null))
            }
        }
        card.addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = a.dp(8) })
        if (Fx.level != "off") {
            body.translationY = -a.dp(160).toFloat()
            body.scaleX = .6f
            body.scaleY = .6f
            body.alpha = 0f
            body
                .animate()
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(320)
                .setInterpolator(android.view.animation.OvershootInterpolator(1.1f))
                .start()
        }
    }

    private fun shut() {
        card.removeAllViews()
        over.light(0, null)
    }

    /** The words of the window, to copy whole or in part. They are shown here and kept nowhere. */
    private fun words(l: Session, r: JSONObject, m: Int) {
        say("Reading")
        s.link.later {
            val t =
                try {
                    s.link
                        .ask(
                            l,
                            "read",
                            "window" to r.getLong("window"),
                            "m" to m,
                            "x" to r.optDouble("ax"),
                            "y" to r.optDouble("ay"),
                            wait = 40,
                        )
                        .json
                } catch (e: Exception) {
                    say("")
                    a.runOnUiThread {
                        a.toast(
                            if (e.message?.contains("doesn't know") == true) "Update LinkWand on the PC first"
                            else e.message ?: "That didn't work"
                        )
                    }
                    return@later
                }
            view.post {
                say("")
                if (!alive) return@post
                val body = t.optString("text")
                a.sheet { close ->
                    addView(
                        a.label(
                            if (t.optString("how") == "selected") "What is selected" else "The words of this window",
                            20f,
                            look.text,
                            true,
                        )
                    )
                    addView(
                        a.label(
                            when (t.optString("how")) {
                                "seen" -> "Read off its picture, so look it over. Hold a word to copy only a part."
                                else -> "Hold a word to copy only a part."
                            },
                            14f,
                            look.dim,
                        ),
                        lp(MATCH_PARENT, t = a.dp(6)),
                    )
                    addView(
                        Tall(a, a.dp(340)).apply {
                            background = shape(look.low, a.dp(14).toFloat(), look.line, a.dp(1))
                            addView(
                                a.label(body, 16f, look.text).apply {
                                    setTextIsSelectable(true)
                                    pad(14, 12)
                                    tag = "words"
                                }
                            )
                        },
                        lp(MATCH_PARENT, t = a.dp(12)),
                    )
                    addView(
                        row(a) {
                            addView(Btn(a, "Close") { close() }, lp(0, WRAP_CONTENT, 1f))
                            addView(
                                Btn(a, "Copy all", "copy", Kind.MAIN) {
                                    a.getSystemService(android.content.ClipboardManager::class.java)
                                        .setPrimaryClip(android.content.ClipData.newPlainText(LinkWand.MARK, body))
                                    close()
                                    a.toast("Copied")
                                },
                                lp(0, WRAP_CONTENT, 1.3f, l = a.dp(8)),
                            )
                        },
                        lp(MATCH_PARENT, t = a.dp(14)),
                    )
                }
            }
        }
    }

    private fun follow(m: Move, body: LinearLayout) {
        val line = body.getChildAt(0) as Line
        val tick =
            object : Runnable {
                override fun run() {
                    line.sub(Moves.words(m))
                    line.bar.visibility = if (m.state == "go") View.VISIBLE else View.GONE
                    line.bar.f = if (m.p.total > 0) m.p.done.toFloat() / m.p.total else 0f
                    if (m.state == "go" || m.state == "wait") line.postDelayed(this, 200)
                    else if (m.state == "done") {
                        p.feel()
                        m.got.firstOrNull()?.let { u ->
                            (body.getChildAt(1) as LinearLayout).addView(
                                Btn(a, "Open", "external-link", Kind.MAIN, 44) { Moves.open(a, u) },
                                0,
                                lp(0, WRAP_CONTENT, 1.2f, r = a.dp(7)),
                            )
                        }
                    }
                }
            }
        line.post(tick)
    }

    private fun saved(b: ByteArray, name: String) {
        val n = Names.clean(name).take(60) + ".jpg"
        val o =
            s.things
                .sink(JSONObject(), true)
                .open(n, b.size.toLong(), System.currentTimeMillis(), "shot/${System.nanoTime()}")
        o.add(b, b.size)
        val u = o.keep()
        a.toast("Saved to your photos")
        view.post {
            if (alive) {
                refill()
            }
        }
    }

    // ---- throwing ----
    private fun refill() {
        s.link.later {
            val u = if (load == null && s.things.photos) s.things.newest() else load
            val t = u?.let {
                try {
                    s.things.thumb(it, 160)
                } catch (_: Exception) {
                    null
                }
            }
            val n = u?.let { s.things.item(it)?.name }
            view.post {
                hand.load(
                    t,
                    if (u == null) "Pick a photo or file" else n ?: "Your newest photo",
                    if (u == null) "Tap to choose" else "Swipe up to throw it at the PC",
                )
                hand.ref = u
                hand.setOnClickListener { choose() }
            }
        }
    }

    private fun choose() {
        a.sheet { close ->
            addView(a.label("What do you want to throw?", 20f, look.text, true))
            addView(
                a.group(
                    Line(a, "image", "My newest photo", if (s.things.photos) "" else "Needs access to photos") {
                        close()
                        if (s.things.photos) {
                            load = null
                            refill()
                        } else
                            a.allow(Need.PHOTOS) {
                                load = null
                                refill()
                            }
                    },
                    Line(a, "file", "A file or photo") {
                        close()
                        a.pick { u ->
                            load = u.firstOrNull()
                            refill()
                        }
                    },
                    Line(a, "clipboard-copy", "What I copied") {
                        close()
                        ClipActivity.say(a, s.sendClip(true))
                    },
                ),
                lp(MATCH_PARENT, t = a.dp(14)),
            )
        }
    }

    private fun throwIt(u: Uri?) {
        if (u == null) return choose()
        val at = over.middle()
        p.feel()
        over.toss()
        fun seen() =
            a.contentResolver.getType(u)?.let { it.startsWith("image/") || it.startsWith("video/") } == true
        s.send(listOf(u), at?.let { (m, x, y) -> obj("m" to m, "x" to x, "y" to y) }) { m ->
            if (m == null) a.toast("That couldn't be read")
            else a.toast(if (at == null) "Sent to the PC: ${s.link.now?.place(seen()) ?: "Downloads"}" else "Thrown")
        }
    }
}

/** Scrolls when what it holds is taller than [most]. */
private class Tall(c: android.content.Context, private val most: Int) : ScrollView(c) {
    override fun onMeasure(w: Int, h: Int) =
        super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(most, View.MeasureSpec.AT_MOST))
}

/** What waits in the hand: swipe it up, or use its button. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class HandCard(a: MainActivity, private val go: (Uri?) -> Unit) : LinearLayout(a) {
    var ref: Uri? = null
    private val pic =
        ImageView(a).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = shape(look.high, a.dp(11).toFloat())
            clipToOutline = true
        }
    private val t = a.label("", 15f, look.text, true, 2).foreign()
    private val d = a.label("", 13f, look.dim, false, 2)
    private var y0 = 0f
    private var t0 = 0L

    init {
        gravity = Gravity.CENTER_VERTICAL
        background = a.touch(look.card, a.dp(18).toFloat(), look.line)
        pad(9, 8)
        isClickable = true
        isFocusable = true
        addView(pic, lp(a.dp(48), a.dp(48), r = a.dp(10)))
        addView(
            col(a) {
                addView(t)
                addView(d, lp(MATCH_PARENT, t = a.dp(3)))
            },
            lp(0, WRAP_CONTENT, 1f),
        )
        addView(a.square("send", "Throw it at the PC", 48) { go(ref) })
    }

    fun load(b: Bitmap?, name: String, say: String) {
        pic.setImageBitmap(b)
        t.text = name
        d.text = say
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == 0) {
            y0 = e.rawY
            t0 = e.eventTime
        }
        return e.actionMasked == 2 && y0 - e.rawY > dp(12)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            0 -> {
                y0 = e.rawY
                t0 = e.eventTime
            }
            2 -> {
                val u = min(0f, e.rawY - y0)
                if (u < -dp(8)) {
                    parent.requestDisallowInterceptTouchEvent(true)
                    isPressed = false
                    cancelLongPress()
                    translationY = u
                }
            }
            1,
            3 -> {
                val u = e.rawY - y0
                val v = u / max(1, e.eventTime - t0)
                if (e.actionMasked == 1 && (u < -dp(90) || u < -dp(40) && v < -.5f * context.dp)) {
                    animate()
                        .translationY(-dp(620).toFloat())
                        .scaleX(.25f)
                        .scaleY(.25f)
                        .alpha(0f)
                        .setDuration(260)
                        .withEndAction {
                            translationY = dp(90).toFloat()
                            scaleX = 1f
                            scaleY = 1f
                            animate().translationY(0f).alpha(1f).setDuration(200).start()
                        }
                        .start()
                    go(ref)
                    return true
                }
                if (translationY != 0f) {
                    animate().translationY(0f).setDuration(160).start()
                    return true
                }
            }
        }
        return super.onTouchEvent(e)
    }
}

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
