package com.uruj.sidekick.ui

import android.Manifest
import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.PowerManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.uruj.sidekick.app.Is
import com.uruj.sidekick.app.Need
import com.uruj.sidekick.webcam.Webcam
import kotlin.math.max

/** What the camera sees, without stretching, whichever way the screen is turned. */
@SuppressLint("ViewConstructor")
class CamView(private val a: MainActivity, private val w: Webcam) : TextureView(a), TextureView.SurfaceTextureListener {
    private var surface: Surface? = null
    private var on = false
    init { surfaceTextureListener = this }

    fun show(yes: Boolean) { on = yes; give() }

    private fun give() {
        val t = surfaceTexture
        if (on && t != null) {
            val s = w.shape()
            t.setDefaultBufferSize(s.width, s.height)
            if (surface == null) surface = Surface(t)
            w.show(surface)
            fit()
        } else {
            w.show(null)
        }
    }

    override fun onSurfaceTextureAvailable(t: SurfaceTexture, wide: Int, high: Int) = give()
    override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, wide: Int, high: Int) = fit()
    override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}
    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { w.show(null); surface = null; return true }

    @Suppress("DEPRECATION")
    fun fit() {
        val g = w.glass ?: return
        if (width == 0 || height == 0) return
        val s = w.shape()
        val side = g.sensor % 180 != 0
        val cw = (if (side) s.height else s.width).toFloat()
        val ch = (if (side) s.width else s.height).toFloat()
        val turned = a.windowManager.defaultDisplay.rotation
        val (rw, rh) = if (turned % 2 == 1) ch to cw else cw to ch
        val k = max(width / rw, height / rh)
        setTransform(Matrix().apply {
            postScale(cw / width, ch / height, width / 2f, height / 2f)
            postRotate(-90f * turned, width / 2f, height / 2f)
            postScale(k, k, width / 2f, height / 2f)
        })
    }
}

/** The phone as the PC's camera: one big button, the scenes, the looks, and what the lens can do. */
class WebcamPage(a: MainActivity, private var goLive: Boolean = false) : Page(a) {
    private val w = s.webcam
    private val cam = CamView(a, w)
    private val result = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(Color.BLACK); visibility = View.GONE; contentDescription = "The picture others get" }
    private val badge = a.label("", 13f, Color.WHITE, true, 1).apply { background = shape(0xAA000000.toInt(), a.dp(20).toFloat()); pad(12, 6) }
    private val veil = a.label("", 15f, Color.WHITE).apply { gravity = Gravity.CENTER; setBackgroundColor(0xFF070A13.toInt()); pad(28, 20) }
    private val flip = a.square("switch-camera", "Other camera") { other() }
    private val frame = FrameLayout(a).apply {
        background = shape(look.low, a.dp(22).toFloat(), look.line, a.dp(1))
        clipToOutline = true
        addView(cam, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(result, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(veil, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(badge, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply { setMargins(a.dp(12), a.dp(12), a.dp(12), 0) })
        addView(flip, FrameLayout.LayoutParams(a.dp(48), a.dp(48), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, a.dp(10), a.dp(10)) })
    }
    init { veil.setOnClickListener { if (over) again() else live() } }
    private val go = Btn(a, "Go live", "video", Kind.MAIN, 58) { live() }
    private val stop = Btn(a, "Stop the camera", "circle-stop", Kind.BAD, 58) { w.stop() }
    private val status = a.label("", 14f, look.dim).apply { gravity = Gravity.CENTER; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    private val scenes = Pick(a, listOf(Triple("face", "user", "Face"), Triple("desk", "square", "Desk"), Triple("away", "coffee", "Away")), "face") { w.scene(it) }
    private val meaning = a.label("", 14f, look.dim).apply { minLines = 2 }
    private val torch = a.square("flashlight", "Light", 52) { w.torch(!w.torch) }
    private val lock = a.square("lock", "Lock focus and light", 52) { w.lock(!w.locked); a.toast(if (w.locked) "Focus and light move again" else "Focus and light stay as they are") }
    private val mine = a.square("monitor", "Show what others see", 52) { peek(!peeking) }
    private val rest = a.square("moon", "Rest the screen", 52) { sleep(true) }
    private val tools = row(a)
    private val zoom = col(a)
    private val looks = row(a)
    private val lookBox = col(a)
    private val reactions = col(a) {
        addView(a.section("Reactions"))
        addView(row(a) { for ((k, i, n) in REACTIONS) addView(named(a.square(i, n, 52) { w.react(k); tapFeel() }, n), side(childCount)) })
    }
    private val first = col(a)
    private val more = col(a)
    private val body = LinearLayout(a)
    override val view: View = col(a) {
        addView(top("Webcam", a.square("circle-help", "How it works") { help() }), lp(MATCH_PARENT))
        addView(body, lp(MATCH_PARENT, 0, 1f))
    }
    private var peeking = false

    /** The camera was live and stopped. Then it's really off, until a tap wants to see it again. */
    private var over = false
    private var before = false
    private var built = ""
    private var zoomFor = ""
    private var looksFor = ""
    private var touched = 0L
    private var black: View? = null
    private val ear: () -> Unit = { fill() }

    // ---- laying it out ----

    private fun build() {
        val c = a.resources.configuration
        val wide = c.screenWidthDp > c.screenHeightDp
        val key = "$wide ${c.screenWidthDp}"
        if (key == built) return
        built = key
        for (v in listOf(frame, go, stop, status, scenes, meaning, tools, zoom, lookBox, reactions, first, more)) (v.parent as? ViewGroup)?.removeView(v)
        body.removeAllViews()
        body.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        val side = col(a) {
            setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(24))
            addView(go, lp(MATCH_PARENT))
            addView(stop, lp(MATCH_PARENT))
            addView(status, lp(MATCH_PARENT, t = a.dp(8), b = a.dp(12)))
            addView(first, lp(MATCH_PARENT))
            addView(scenes, lp(MATCH_PARENT))
            addView(meaning, lp(MATCH_PARENT, l = a.dp(4), t = a.dp(6), r = a.dp(4)))
            addView(tools, lp(MATCH_PARENT, t = a.dp(12)))
            addView(zoom, lp(MATCH_PARENT))
            addView(lookBox, lp(MATCH_PARENT))
            addView(reactions, lp(MATCH_PARENT))
            addView(more, lp(MATCH_PARENT, t = a.dp(16)))
        }
        val scroll = ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(side) }
        if (wide) {
            body.addView(frame, lp(0, MATCH_PARENT, 1.25f, l = a.dp(16), b = a.dp(16)))
            body.addView(scroll, lp(0, MATCH_PARENT, 1f))
        } else {
            body.addView(frame, lp(MATCH_PARENT, (c.screenHeightDp * a.dp * 0.36f).toInt(), l = a.dp(16), r = a.dp(16)))
            body.addView(scroll, lp(MATCH_PARENT, 0, 1f))
        }
        if (tools.childCount == 0) buildTools()
        if (more.childCount == 0) buildMore()
        buildFirst()
    }

    private fun buildTools() {
        for ((b, n) in listOf(torch to "Light", lock to "Lock", mine to "Result", rest to "Dark")) tools.addView(named(b, n), side(tools.childCount))
    }

    /** A picture alone leaves people guessing, so the button's word stands below it. */
    private fun named(b: Btn, word: String) = col(a) {
        addView(b, lp(MATCH_PARENT))
        addView(a.label(word, 13f, look.dim, false, 1).apply { gravity = Gravity.CENTER; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, lp(MATCH_PARENT, t = a.dp(4)))
    }

    private fun side(before: Int) = lp(0, WRAP_CONTENT, 1f, l = if (before > 0) a.dp(8) else 0)

    private fun buildMore() {
        val quality = Pick(a, listOf(Triple("1080", "", "Sharpest"), Triple("720", "", "Lighter")), w.pc.optInt("lines", 1080).toString()) { w.set("lines", it.toInt()) }
        more.addView(a.group(
            a.toggle("Tilt for the desk", "Tip the phone so the camera looks down, and the picture cuts to your desk. Tip it back for your face.", w.pc.optBoolean("tilt", true)) { w.set("tilt", it) }.apply { tag = "tilt" },
            a.toggle("Cover for a break", "A hand over the lens, and others see your away card.", w.pc.optBoolean("cover", true)) { w.set("cover", it) }.apply { tag = "cover" },
            a.toggle("Go on when the screen is off", "Otherwise the camera pauses as soon as the screen goes dark.", s.store.on("cam.dark")) { s.store.set("cam.dark", it) },
            a.toggle("Tell me when the PC wants it", "A program there opens the camera, and this phone offers to start.", s.store.on("cam.ask")) { s.store.set("cam.ask", it) }), lp(MATCH_PARENT))
        more.addView(a.section("Picture"))
        more.addView(quality.apply { tag = "lines" }, lp(MATCH_PARENT))
        more.addView(a.label("Backgrounds, light, your name and all the rest are on the Webcam page of the PC's window.", 14f, look.dim), lp(MATCH_PARENT, t = a.dp(14), l = a.dp(4)))
    }

    private fun buildFirst() {
        first.removeAllViews()
        if (s.store.on("cam.seen")) return
        first.addView(a.group(
            Line(a, "smartphone", "Stand the phone up", "Sideways gives the best picture. Lean it on something, or use a small stand.").apply { more.maxLines = 3 },
            Line(a, "video", "Tap Go live", "Nothing on the PC can switch this camera on. Only you can.").apply { more.maxLines = 3 },
            Line(a, "monitor", "Pick Sidekick Webcam", "In Zoom, Meet, Teams or any other call on the PC.").apply { more.maxLines = 3 }), lp(MATCH_PARENT))
        first.addView(Btn(a, "Got it", "check") { s.store.set("cam.seen", true); buildFirst() }, lp(MATCH_PARENT, t = a.dp(10), b = a.dp(14)))
    }

    /** Called when the screen turns. */
    fun turned() { build(); cam.post { cam.fit() }; fill() }

    // ---- keeping it true ----

    private fun fill() {
        if (!shown) return
        val on = w.on
        val live = w.phase == Webcam.Phase.LIVE || w.phase == Webcam.Phase.RESTING
        if (before && !on) { over = true; cam.show(false) }
        if (on) over = false
        before = on
        go.visibility = if (on) View.GONE else View.VISIBLE
        stop.visibility = if (on) View.VISIBLE else View.GONE
        status.text = words()
        status.setTextColor(if (w.trouble.isNotEmpty()) (if (look.light) 0xFF8F5A00.toInt() else Look.WARN) else look.dim)
        badge.text = when (w.phase) {
            Webcam.Phase.LIVE -> if (w.delay > 0) "Live, ${w.delay} ms" else "Live"
            Webcam.Phase.RESTING -> "Ready"
            Webcam.Phase.OFF -> if (over) "Off" else "Only you see this"
            Webcam.Phase.WAITING -> "Waiting"
            Webcam.Phase.PAUSED -> "Paused"
            else -> "Starting"
        }
        badge.background = shape(if (w.phase == Webcam.Phase.LIVE) 0xFFD42A45.toInt() else 0xAA000000.toInt(), a.dp(20).toFloat())
        veil.visibility = if (a.has(Manifest.permission.CAMERA) && w.glass != null && !over) View.GONE else View.VISIBLE
        veil.text = if (over) "The camera is off. Tap here to see yourself, or go live again." else if (w.glass == null && a.has(Manifest.permission.CAMERA)) "This phone has no camera that Sidekick can use" else "Tap Go live, and Android asks once whether Sidekick may use the camera"
        val scene = w.pc.optString("scene", "face")
        if (live && scenes.now != scene) scenes.choose(scene)
        meaning.text = meaning(scene)
        for (v in listOf(scenes, meaning, reactions, lookBox)) v.visibility = if (live) View.VISIBLE else View.GONE
        torch.isEnabled = w.glass?.torch == true && on
        lock.isEnabled = on
        mine.isEnabled = live
        rest.isEnabled = on
        flip.visibility = if (w.glasses.size > 1) View.VISIBLE else View.GONE
        tools.visibility = if (on) View.VISIBLE else View.GONE
        mark(torch, w.torch)
        mark(lock, w.locked)
        mark(mine, peeking)
        zoomBar()
        looksRow()
        for (k in listOf("tilt", "cover")) (more.findViewWithTag<View>(k) as? Line)?.let { it.turned(w.pc.optBoolean(k, true)); it.isEnabled = live; it.alpha = if (live) 1f else 0.5f }
        more.findViewWithTag<Pick>("lines")?.let { val n = w.pc.optInt("lines", 1080).toString(); if (it.now != n) it.choose(n); it.alpha = if (live) 1f else 0.5f; for (i in 0 until it.childCount) it.getChildAt(i).isEnabled = live }
        a.window.apply { if (on) addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        if (!on) sleep(false)
        if (!live) peek(false)
        w.result?.takeIf { peeking && live }?.let { jpeg -> BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.let { result.setImageBitmap(it); result.visibility = View.VISIBLE } } ?: run { result.visibility = View.GONE }
    }

    /** What the three buttons do, and once one of them hides the face, the way back. */
    private fun meaning(scene: String) = when {
        scene == "desk" -> "Others see your table. Tap Face to show yourself again."
        scene == "away" && w.pc.optBoolean("covered") -> "You're hidden. Take your hand off the lens to come back."
        scene == "away" -> "You're hidden behind your away card. Tap Face to come back."
        else -> "Face shows you, Desk shows your table, Away hides you behind a card."
    }

    private fun mark(b: Btn, on: Boolean) { b.pic?.color = if (on) look.a else look.text; b.isSelected = on }

    private fun words(): String {
        val seen = w.pc.optJSONArray("watching")
        val who = (0 until (seen?.length() ?: 0)).joinToString(" and ") { seen!!.getString(it) }
        val pc = s.link.now?.name ?: s.pcs().firstOrNull()?.name ?: "your PC"
        return when (w.phase) {
            Webcam.Phase.OFF -> w.trouble.ifEmpty { "Your phone becomes the webcam of $pc" }
            Webcam.Phase.STARTING -> "Starting"
            Webcam.Phase.WAITING -> "${w.trouble}. It goes on by itself."
            Webcam.Phase.PAUSED -> "Paused, because the screen went off"
            Webcam.Phase.RESTING -> "Ready. Pick Sidekick Webcam in a call on $pc."
            Webcam.Phase.LIVE -> when {
                w.trouble.isNotEmpty() -> w.trouble
                w.hot -> "The phone is hot, so the picture is lighter for a while"
                w.pc.optBoolean("covered") -> "The lens is covered, so others see your away card"
                who.isEmpty() -> "On $pc"
                w.pc.optString("scene") == "away" -> "Your away card is what $who shows"
                w.pc.optString("scene") == "desk" -> "$who can see your table"
                else -> "$who can see you"
            }
        }
    }

    private fun zoomBar() {
        val g = w.glass
        val key = "${g?.id} ${w.on}"
        if (key == zoomFor) return
        zoomFor = key
        zoom.removeAllViews()
        if (g != null && w.on && g.most > g.least * 1.1f) zoom.addView(a.slider("Zoom", w.zoom, g.least, minOf(g.most, 5f)) { w.zoom(it) }, lp(MATCH_PARENT, t = a.dp(4)))
    }

    private fun looksRow() {
        val all = w.pc.optJSONArray("looks") ?: return
        val key = all.toString() + w.pc.optString("look")
        if (key == looksFor) return
        val at = (lookBox.getChildAt(1) as? HorizontalScrollView)?.scrollX ?: 0
        looksFor = key
        lookBox.removeAllViews()
        looks.removeAllViews()
        (looks.parent as? ViewGroup)?.removeView(looks)
        for (i in 0 until all.length()) {
            val one = all.getJSONObject(i)
            val id = one.optString("id")
            looks.addView(Btn(a, one.optString("name"), "", if (id == w.pc.optString("look")) Kind.MAIN else Kind.PLAIN, 44) { w.pick(id); if (!peeking) peek(true) }, lp(WRAP_CONTENT, l = if (i > 0) a.dp(8) else 0))
        }
        lookBox.addView(a.section("Looks"))
        lookBox.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(looks); post { scrollTo(at, 0) } }, lp(MATCH_PARENT))
    }

    // ---- doing things ----

    private fun live() {
        if (s.pcs().isEmpty()) return a.toast("Pair a PC first")
        if (s.allow.state(Need.CAMERA) == Is.ON) return begin()
        a.allow(Need.CAMERA) { if (s.allow.state(Need.CAMERA) == Is.ON) begin() else a.toast("Without the camera there is no picture") }
    }
    private fun begin() { over = false; cam.show(true); w.start() }

    private fun other() {
        val all = w.glasses
        if (all.size < 2) return
        if (all.size == 2) { w.use(all.first { it.id != w.glass?.id }.id); again(); return }
        a.sheet { close ->
            addView(a.label("Which camera?", 20f, look.text, true))
            for (g in all) addView(Btn(context, g.name, if (g.front) "user" else "smartphone", if (g.id == w.glass?.id) Kind.MAIN else Kind.PLAIN) { close(); w.use(g.id); again() }, lp(MATCH_PARENT, t = a.dp(10)))
        }
    }
    private fun again() { over = false; cam.show(true); fill() }

    private fun peek(on: Boolean) {
        if (peeking == on) return
        peeking = on
        w.peek(on)
        fill()
    }

    /** Nearly black, so the screen costs next to nothing during a long call. A touch brings it back. */
    @SuppressLint("ClickableViewAccessibility")
    private fun sleep(on: Boolean) {
        val root = a.window.decorView as ViewGroup
        if (!on) {
            black?.let { root.removeView(it) } ?: return
            black = null
            touched = now()
            a.window.attributes = a.window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
            bars(true)
            if (shown) cam.show(true)
            return
        }
        if (black != null || !w.on) return
        val words = a.label("Live. Touch to wake.", 13f, 0xFF6B7280.toInt()).apply { gravity = Gravity.CENTER }
        black = FrameLayout(a).apply {
            setBackgroundColor(Color.BLACK)
            contentDescription = "The camera is live. Touch to wake the screen."
            isClickable = true
            addView(View(a).apply { background = shape(0xFFD42A45.toInt(), 99f) }, FrameLayout.LayoutParams(a.dp(8), a.dp(8), Gravity.CENTER).apply { bottomMargin = a.dp(34) })
            addView(words, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
            setOnClickListener { sleep(false) }
        }
        root.addView(black, ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        a.window.attributes = a.window.attributes.apply { screenBrightness = 0.01f }
        bars(false)
        // The camera needn't draw here either while nobody looks at it.
        cam.show(false)
        peek(false)
    }

    private fun bars(on: Boolean) {
        if (Build.VERSION.SDK_INT < 30) return
        val c = a.window.insetsController ?: return
        if (on) c.show(WindowInsets.Type.systemBars()) else c.hide(WindowInsets.Type.systemBars())
    }

    private fun help() = a.sheet { close ->
        addView(a.label("How it works", 20f, look.text, true))
        for ((t, d) in HELP) {
            addView(a.label(t, 16f, look.text, true), lp(MATCH_PARENT, t = a.dp(14)))
            addView(a.label(d, 15f, look.dim), lp(MATCH_PARENT, t = a.dp(3)))
        }
        addView(Btn(context, "Got it", "check", Kind.MAIN) { close() }, lp(MATCH_PARENT, t = a.dp(18)))
    }

    // ---- coming and going ----

    private var shown = false
    private fun now() = android.os.SystemClock.elapsedRealtime()
    private val idle = object : Runnable {
        override fun run() {
            if (!shown) return
            goOn()
            if (w.on && black == null && now() - touched > REST) sleep(true)
            fill()
            view.postDelayed(this, 1000)
        }
    }

    /**
     * Back at the phone after the screen went dark: that is the person this camera waits for. A page can also come up
     * just as the screen goes off, so that alone doesn't count.
     */
    private fun goOn() { if (w.phase == Webcam.Phase.PAUSED && w.lit) w.start() }

    override fun show() {
        shown = true
        over = false
        touched = now()
        build()
        w.hear(ear)
        if (a.has(Manifest.permission.CAMERA)) cam.show(true)
        goOn()
        if (goLive) { goLive = false; if (!w.on) live() }
        fill()
        view.removeCallbacks(idle)
        view.post(idle)
    }

    override fun hide() {
        sleep(false)
        shown = false
        peek(false)
        // Android can be slow to say that the screen went off, and nobody is at the phone from then on.
        if (!a.getSystemService(PowerManager::class.java).isInteractive) w.darkened()
        w.deaf(ear)
        view.removeCallbacks(idle)
        cam.show(false)
        a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun back(): Boolean { if (black == null) return false; sleep(false); return true }

    /** Any touch counts as someone being here. */
    fun touch(e: MotionEvent) {
        touched = now()
        if (e.action != MotionEvent.ACTION_UP || !w.on || w.glass == null || e.eventTime - e.downTime > 250) return
        val at = IntArray(2)
        cam.getLocationInWindow(at)
        val x = (e.x - at[0]) / cam.width
        val y = (e.y - at[1]) / cam.height
        if (x in 0f..1f && y in 0f..1f && black == null && result.visibility != View.VISIBLE) focus(x, y)
    }

    /** Focuses on a touched place. The sensor lies turned in the phone, so the place is turned with it. */
    @Suppress("DEPRECATION")
    private fun focus(x: Float, y: Float) {
        val g = w.glass ?: return
        val turn = ((g.sensor + 360 - 90 * a.windowManager.defaultDisplay.rotation * if (g.front) -1 else 1) / 90) % 4
        val mx = if (g.front) 1 - x else x
        val (sx, sy) = when (turn) { 1 -> y to 1 - mx; 2 -> 1 - mx to 1 - y; 3 -> 1 - y to mx; else -> mx to y }
        w.look(sx, sy)
    }

    private companion object {
        /** After this long without a touch the screen rests by itself. */
        const val REST = 60_000L
        val REACTIONS = listOf(Triple("hearts", "heart", "Hearts"), Triple("confetti", "party-popper", "Confetti"), Triple("stars", "star", "Stars"), Triple("fireworks", "rocket", "Fireworks"))
        val HELP = listOf(
            "Go live" to "Only a tap on this phone turns the camera on. While it's live, a notification says so, and one tap there stops it.",
            "In your call" to "Choose Sidekick Webcam as the camera in Zoom, Meet, Teams, OBS or a browser.",
            "Face to desk" to "Tip the phone until the camera looks down: others see your desk. Tip it back: your face. The buttons do the same.",
            "Face, Desk and Away" to "What others see: you, your table, or a card that hides you. After Away, tap Face to come back.",
            "A short break" to "Put a hand over the lens, or tap Away. Others see your away card.",
            "Battery" to "The heavy work happens on the PC. After a minute the screen here goes nearly black, and while no program looks, the camera sends nothing. For long calls, plug the phone in.",
            "Steadiest picture" to "Stay near the router, or connect a USB cable and switch on USB tethering.",
            "Sound" to "The picture only. Your PC keeps using its own microphone.")
    }
}
