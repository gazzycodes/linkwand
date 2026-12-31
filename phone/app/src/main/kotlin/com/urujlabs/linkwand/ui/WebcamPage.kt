package com.urujlabs.linkwand.ui

import android.Manifest
import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Size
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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.urujlabs.linkwand.app.Is
import com.urujlabs.linkwand.app.Need
import com.urujlabs.linkwand.core.Box
import com.urujlabs.linkwand.core.Outline
import com.urujlabs.linkwand.webcam.Webcam

/**
 * All that the camera sees, without stretching, whichever way the screen is turned. What others see of it is outlined.
 */
@SuppressLint("ViewConstructor")
class CamView(private val a: MainActivity, private val w: Webcam) : FrameLayout(a), TextureView.SurfaceTextureListener {
    private val picture = TextureView(a)
    private val lines = OutlineView(a)
    private var surface: Surface? = null
    private var size = Size(0, 0)
    private var on = false

    /** Where the outline is going, and where it is on its way there. */
    private var goal: Box? = null
    private var now: Box? = null

    init {
        picture.surfaceTextureListener = this
        addView(picture, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(lines, LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    /** Whether the line around what others see can be seen. */
    val outlined
        get() = goal != null

    fun show(yes: Boolean) {
        on = yes
        give()
    }

    private fun give() {
        val t = picture.surfaceTexture
        if (on && t != null) {
            size = w.shape()
            t.setDefaultBufferSize(size.width, size.height)
            if (surface == null) surface = Surface(t)
            w.show(surface, size)
            fit()
        } else {
            w.show(null)
        }
    }

    override fun onSurfaceTextureAvailable(t: SurfaceTexture, wide: Int, high: Int) = give()

    override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, wide: Int, high: Int) = fit()

    override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}

    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean {
        w.show(null)
        surface = null
        return true
    }

    @Suppress("DEPRECATION") private fun turns() = a.windowManager.defaultDisplay.rotation

    /** News: the phone was turned, films in another size, or others see another part. */
    fun fresh() {
        if (on && size != w.shape()) give()
        val g = w.glass ?: return
        size = w.shape()
        goal = w.outline?.let { Outline.onScreen(it, g.front, -(w.stand.turned + turns())) }
        if (now == null || goal == null) now = goal
        move()
    }

    /** Glides to where it should be, and draws nothing while it's there. */
    private fun move() {
        removeCallbacks(step)
        val to = goal
        val from = now
        if (to != null && from != null && !from.near(to)) {
            now = from.toward(to, 0.34f)
            postOnAnimation(step)
        } else {
            now = to
        }
        fit()
    }

    private val step = Runnable { move() }

    fun fit() {
        val g = w.glass ?: return
        if (width == 0 || height == 0 || size.width == 0) return
        val side = g.sensor % 180 != 0
        val cw = (if (side) size.height else size.width).toFloat()
        val ch = (if (side) size.width else size.height).toFloat()
        val (rw, rh) = if (turns() % 2 == 1) ch to cw else cw to ch
        val (k, left, top) = Outline.fit(rw, rh, now ?: Box.ALL, width.toFloat(), height.toFloat())
        picture.setTransform(
            Matrix().apply {
                postScale(cw / width, ch / height, width / 2f, height / 2f)
                postRotate(-90f * turns(), width / 2f, height / 2f)
                postScale(k, k, width / 2f, height / 2f)
                postTranslate(left + rw * k / 2 - width / 2f, top + rh * k / 2 - height / 2f)
            }
        )
        val whole = RectF(left, top, left + rw * k, top + rh * k)
        lines.show(
            whole,
            now?.let {
                RectF(
                    left + it.left * rw * k,
                    top + it.top * rh * k,
                    left + it.right * rw * k,
                    top + it.bottom * rh * k,
                )
            },
        )
        at.set(whole)
    }

    private val at = RectF()

    /** Where in the camera's picture a touched place is, from 0 to 1, or null beside it. */
    fun place(x: Float, y: Float): Pair<Float, Float>? =
        if (at.isEmpty || !at.contains(x, y)) null else (x - at.left) / at.width() to (y - at.top) / at.height()
}

/** Darkens what others don't see of the camera's picture, and draws a line around what they do. */
private class OutlineView(a: MainActivity) : View(a) {
    private var whole = RectF()
    private var part: RectF? = null
    private val dark = Paint().apply { color = 0x99000000.toInt() }
    private val beside = Paint().apply { color = 0x26FFFFFF }
    private val line =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = a.dp * 2f
            color = 0xF2FFFFFF.toInt()
        }
    private val round = a.dp * 8f
    private val inset = a.dp * 1f

    fun show(whole: RectF, part: RectF?) {
        if (whole == this.whole && part == this.part) return
        this.whole = whole
        this.part = part
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val p = part ?: return
        c.save()
        c.clipOutRect(p)
        c.drawRect(whole, dark)
        c.restore()
        // Beside a narrow picture others see more of the room, or the chosen background.
        c.save()
        c.clipOutRect(whole)
        c.drawRect(p, beside)
        c.restore()
        c.drawRoundRect(p.left + inset, p.top + inset, p.right - inset, p.bottom - inset, round, round, line)
    }
}

/** The phone as the PC's camera: one big button, the scenes, the looks, and what the lens can do. */
class WebcamPage(a: MainActivity, private var goLive: Boolean = false) : Page(a) {
    private val w = s.webcam
    private val cam = CamView(a, w)
    private val result =
        ImageView(a).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            contentDescription = "The picture others get"
        }
    private val badge =
        a.label("", 13f, Color.WHITE, true, 1).apply {
            background = shape(0xAA000000.toInt(), a.dp(20).toFloat())
            pad(12, 6)
        }
    private val veil =
        a.label("", 15f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF070A13.toInt())
            pad(28, 20)
        }
    private val flip = a.square("switch-camera", "Other camera") { other() }
    private val caption =
        a.label("Others see the bright part", 13f, Color.WHITE, false, 1).apply {
            background = shape(0xAA000000.toInt(), a.dp(20).toFloat())
            pad(12, 6)
            visibility = View.GONE
        }
    private val frame =
        FrameLayout(a).apply {
            background = shape(look.low, a.dp(22).toFloat(), look.line, a.dp(1))
            clipToOutline = true
            addView(cam, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(result, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(veil, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(
                badge,
                FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                    setMargins(a.dp(12), a.dp(12), a.dp(12), 0)
                },
            )
            addView(
                caption,
                FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
                    setMargins(a.dp(12), 0, a.dp(66), a.dp(14))
                },
            )
            addView(
                flip,
                FrameLayout.LayoutParams(a.dp(48), a.dp(48), Gravity.BOTTOM or Gravity.END).apply {
                    setMargins(0, 0, a.dp(10), a.dp(10))
                },
            )
        }

    init {
        veil.setOnClickListener { if (over) again() else live() }
    }

    private val go = Btn(a, "Go live", "video", Kind.MAIN, 58) { live() }
    private val stop = Btn(a, "Stop the camera", "circle-stop", Kind.BAD, 58) { w.stop() }
    private val status =
        a.label("", 14f, look.dim).apply {
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
    private val scenes =
        Pick(
            a,
            listOf(Triple("face", "user", "Face"), Triple("desk", "square", "Desk"), Triple("away", "coffee", "Away")),
            "face",
        ) {
            w.scene(it)
        }
    private val meaning = a.label("", 14f, look.dim).apply { minLines = 3 }
    private val torch = Mini(a, "Light", "flashlight") { w.torch(!w.torch) }
    private val lock =
        Mini(a, "Hold light", "lock", "Hold light and focus") {
            val on = !w.locked
            w.lock(on)
            a.toast(if (on) "Light and focus stay as they are now" else "Light and focus adjust by themselves again")
        }
    private val mine = Mini(a, "Result", "monitor", "Show what others see") { peek(!peeking) }
    private val rest = Mini(a, "Dark", "moon", "Rest the screen") { sleep(true) }
    private val tools = Grid(a, 66, 4)

    /** The camera on the other side, offered when the desk comes on and again when it ends. */
    private val lens =
        Btn(a, "Use the back camera", "switch-camera", Kind.PLAIN, 48) {
            wanted?.let {
                front = if (w.glass?.front == true) w.glass?.id else null
                w.use(it)
                again()
            }
        }
    private var wanted: String? = null
    private var front: String? = null

    /** This phone as the PC's microphone. Off until it's tapped, and one tap closes it again. */
    private val speak = Btn(a, SPEAK, "mic", Kind.PLAIN, 52) { useMic() }
    private val quiet = Btn(a, "Mute the microphone", "mic-off", Kind.BAD, 52) { w.listen(false) }
    private val loud = Bar(a)
    private val voice =
        col(a) {
            addView(speak, lp(MATCH_PARENT))
            addView(quiet, lp(MATCH_PARENT))
            addView(loud, lp(MATCH_PARENT, a.dp(6), l = a.dp(4), t = a.dp(10), r = a.dp(4)))
        }
    private val voiceWords = a.label("", 14f, look.dim)
    private val zoom = col(a)
    private val looks = Strip(a, "looks")
    private val lookBox = col(a)
    private val reactions =
        col(a) {
            addView(a.section("Reactions"))
            addView(
                Grid(a, 66, 4).apply {
                    for ((k, i, n) in REACTIONS) addView(
                        Mini(a, n, i) {
                            w.react(k)
                            tapFeel()
                        }
                    )
                }
            )
        }
    private val first = col(a)
    private val more = col(a)
    private val body = LinearLayout(a)
    override val view: View =
        col(a) {
            addView(top("Webcam", a.square("circle-help", "How it works") { help() }), lp(MATCH_PARENT))
            addView(body, lp(MATCH_PARENT, 0, 1f))
        }
    private var peeking = false

    /** The camera was live and stopped. Then it's really off, until a tap wants to see it again. */
    private var over = false
    private var before = false
    private var built = ""
    private var zoomFor = ""
    private var zoomed = 0L
    private var looksFor = ""
    private var touched = 0L
    private var black: View? = null
    private val ear: () -> Unit = { fill() }

    // ---- laying it out ----

    private fun build() {
        val c = a.resources.configuration
        val wide = a.wide
        val key = "$wide ${c.screenWidthDp}"
        if (key == built) return
        built = key
        for (v in
            listOf(
                frame,
                go,
                stop,
                status,
                scenes,
                meaning,
                lens,
                voice,
                voiceWords,
                tools,
                zoom,
                lookBox,
                reactions,
                first,
                more,
            )) (v.parent as? ViewGroup)?.removeView(v)
        body.removeAllViews()
        body.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        val side =
            col(a) {
                setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(24))
                addView(go, lp(MATCH_PARENT))
                addView(stop, lp(MATCH_PARENT))
                addView(status, lp(MATCH_PARENT, t = a.dp(8), b = a.dp(12)))
                addView(first, lp(MATCH_PARENT))
                addView(scenes, lp(MATCH_PARENT))
                addView(meaning, lp(MATCH_PARENT, l = a.dp(4), t = a.dp(6), r = a.dp(4)))
                addView(lens, lp(MATCH_PARENT, t = a.dp(8)))
                addView(voice, lp(MATCH_PARENT, t = a.dp(12)))
                addView(voiceWords, lp(MATCH_PARENT, l = a.dp(4), t = a.dp(6), r = a.dp(4)))
                addView(tools, lp(MATCH_PARENT, t = a.dp(14)))
                addView(zoom, lp(MATCH_PARENT))
                addView(lookBox, lp(MATCH_PARENT))
                addView(reactions, lp(MATCH_PARENT))
                addView(more, lp(MATCH_PARENT, t = a.dp(16)))
            }
        val scroll =
            ScrollView(a).apply {
                isVerticalScrollBarEnabled = false
                addView(side)
            }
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
        for (b in listOf(torch, lock, mine, rest)) tools.addView(b)
    }

    private fun buildMore() {
        val quality =
            Pick(
                a,
                listOf(Triple("1080", "", "Sharpest"), Triple("720", "", "Lighter")),
                w.pc.optInt("lines", 1080).toString(),
            ) {
                w.set("lines", it.toInt())
            }
        more.addView(
            a.group(
                a.toggle(
                        "Tilt for the desk",
                        "Tip the phone so the camera looks down, and the picture cuts to your desk. Tip it back " +
                            "for your face.",
                        w.pc.optBoolean("tilt", true),
                    ) {
                        w.set("tilt", it)
                    }
                    .apply { tag = "tilt" },
                a.toggle(
                        "Cover for a break",
                        "A hand over the lens, and others see your away card.",
                        w.pc.optBoolean("cover", true),
                    ) {
                        w.set("cover", it)
                    }
                    .apply { tag = "cover" },
                a.toggle(
                    "Go on when the screen is off",
                    "Otherwise the camera pauses as soon as the screen goes dark.",
                    s.store.on("cam.dark"),
                ) {
                    s.store.set("cam.dark", it)
                },
                a.toggle(
                    "Tell me when the PC wants it",
                    "A program there opens the camera, and this phone offers to start.",
                    s.store.on("cam.ask"),
                ) {
                    s.store.set("cam.ask", it)
                },
            ),
            lp(MATCH_PARENT),
        )
        more.addView(a.section("Microphone"))
        more.addView(
            a.group(
                a.toggle(
                    "Clearer voice",
                    "The phone takes out noise and evens out loud and quiet. Switch it off for music, or when " +
                        "your voice sounds thin.",
                    s.store.on("cam.calm"),
                ) {
                    w.calm(it)
                }
            ),
            lp(MATCH_PARENT),
        )
        more.addView(a.section("Picture"))
        more.addView(quality.apply { tag = "lines" }, lp(MATCH_PARENT))
        more.addView(
            a.label(
                "Backgrounds, light, your name and all the rest are on the Webcam page of the PC's window.",
                14f,
                look.dim,
            ),
            lp(MATCH_PARENT, t = a.dp(14), l = a.dp(4)),
        )
    }

    private fun buildFirst() {
        first.removeAllViews()
        if (s.store.on("cam.seen")) return
        first.addView(
            a.group(
                Line(
                    a,
                    "smartphone",
                    "Stand the phone up",
                    "Upright or sideways, both work. Lean it on something, or use a small stand.",
                ),
                Line(a, "video", "Tap Go live", "Nothing on the PC can switch this camera on. Only you can."),
                Line(a, "monitor", "Pick LinkWand Webcam", "In Zoom, Meet, Teams or any other call on the PC."),
            ),
            lp(MATCH_PARENT),
        )
        first.addView(
            Btn(a, "Got it", "check") {
                s.store.set("cam.seen", true)
                buildFirst()
            },
            lp(MATCH_PARENT, t = a.dp(10), b = a.dp(14)),
        )
    }

    /** Called when the screen turns. */
    fun turned() {
        build()
        cam.post { cam.fit() }
        fill()
    }

    // ---- keeping it true ----

    private fun fill() {
        if (!shown) return
        val on = w.on
        val live = w.phase == Webcam.Phase.LIVE || w.phase == Webcam.Phase.RESTING
        if (before && !on) {
            over = true
            cam.show(false)
        }
        if (on) over = false
        before = on
        go.visibility = if (on) View.GONE else View.VISIBLE
        stop.visibility = if (on) View.VISIBLE else View.GONE
        stop.label(if (w.listens) "Stop camera and microphone" else "Stop the camera")
        status.text = words()
        status.setTextColor(
            if (w.trouble.isNotEmpty()) (if (look.light) 0xFF8F5A00.toInt() else Look.WARN) else look.dim
        )
        badge.text =
            when (w.phase) {
                Webcam.Phase.LIVE ->
                    if (w.heard) "Live, microphone on" else if (w.delay > 0) "Live, ${w.delay} ms" else "Live"
                Webcam.Phase.RESTING -> if (w.heard) "Microphone on" else "Ready"
                Webcam.Phase.OFF -> if (over) "Off" else "Only you see this"
                Webcam.Phase.WAITING -> "Waiting"
                Webcam.Phase.PAUSED -> "Paused"
                else -> "Starting"
            }
        badge.background =
            shape(
                if (w.phase == Webcam.Phase.LIVE || w.heard) 0xFFD42A45.toInt() else 0xAA000000.toInt(),
                a.dp(20).toFloat(),
            )
        veil.visibility = if (a.has(Manifest.permission.CAMERA) && w.glass != null && !over) View.GONE else View.VISIBLE
        veil.text =
            if (over) "The camera is off. Tap here to see yourself, or go live again."
            else if (w.glass == null && a.has(Manifest.permission.CAMERA))
                "This phone has no camera that LinkWand can use"
            else "Tap Go live, and Android asks once whether LinkWand may use the camera"
        val scene = w.pc.optString("scene", "face")
        if (live && scenes.now != scene) scenes.choose(scene)
        meaning.text = meaning(scene)
        offer(scene, live)
        w.outline(shown && live && black == null && !peeking)
        cam.fresh()
        caption.visibility = if (cam.outlined && !peeking && veil.visibility == View.GONE) View.VISIBLE else View.GONE
        for (v in listOf(scenes, meaning, reactions, lookBox)) v.visibility = if (live) View.VISIBLE else View.GONE
        voice(live)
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
        for (k in listOf("tilt", "cover")) (more.findViewWithTag<View>(k) as? Line)?.let {
            it.turned(w.pc.optBoolean(k, true))
            it.isEnabled = live
            it.alpha = if (live) 1f else 0.5f
        }
        more.findViewWithTag<Pick>("lines")?.let {
            val n = w.pc.optInt("lines", 1080).toString()
            if (it.now != n) it.choose(n)
            it.alpha = if (live) 1f else 0.5f
            for (i in 0 until it.childCount) it.getChildAt(i).isEnabled = live
        }
        a.window.apply {
            if (on) addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        if (!on) sleep(false)
        if (!live) peek(false)
        w.result
            ?.takeIf { peeking && live }
            ?.let { jpeg ->
                BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.let {
                    result.setImageBitmap(it)
                    result.visibility = View.VISIBLE
                }
            } ?: run { result.visibility = View.GONE }
    }

    /** What the three buttons do, and once one of them hides the face, the way back. */
    private fun meaning(scene: String) =
        when {
            scene == "desk" ->
                "For a phone that looks down at your table. Others see it plain and whole, without your look. " +
                    "Tap Face to show yourself again."
            scene == "away" && w.pc.optBoolean("covered") -> "You're hidden. Take your hand off the lens to come back."
            scene == "away" && w.heard ->
                "You're hidden behind your away card, but your microphone is on. Mute it below for a real break. " +
                    "Tap Face to come back."
            scene == "away" ->
                "You're hidden behind your away card. Tap Face to come back. If its words look backwards in your " +
                    "call, only you see them that way."
            else -> "Face shows you, Desk shows your table, Away hides you behind a card."
        }

    /** The front camera can't look at a table while you look at the phone, so the back one is one tap away. */
    private fun offer(scene: String, live: Boolean) {
        val now = w.glass
        wanted =
            when {
                !live -> null
                scene == "desk" && now?.front == true -> w.glasses.firstOrNull { !it.front }?.id
                scene == "face" && now?.front == false -> front
                else -> null
            }
        if (!live || now?.front == true && scene == "face") front = null
        lens.visibility = if (wanted != null) View.VISIBLE else View.GONE
        lens.label(if (scene == "desk") "Use the back camera" else "Use the front camera again")
    }

    private fun voice(live: Boolean) {
        val there = live && w.micKnown
        voice.visibility = if (there) View.VISIBLE else View.GONE
        voiceWords.visibility = voice.visibility
        speak.visibility = if (w.listens) View.GONE else View.VISIBLE
        quiet.visibility = if (w.listens) View.VISIBLE else View.GONE
        loud.visibility = quiet.visibility
        voiceWords.text =
            when {
                w.micTrouble.isNotEmpty() -> if (w.micTrouble.endsWith(".")) w.micTrouble else "${w.micTrouble}."
                w.heard -> "Others can hear you. In your call, choose ${w.micName ?: "the cable"} as the microphone."
                w.listens -> "Switching it on"
                else -> "Off. Your call uses the PC's own microphone."
            }
        if (w.heard && black == null) {
            view.removeCallbacks(meter)
            view.post(meter)
        }
    }

    /** Shows that it hears something. It only runs while there is something to show. */
    private val meter =
        object : Runnable {
            override fun run() {
                loud.f = if (w.heard) kotlin.math.sqrt(w.level) else 0f
                if (shown && w.heard && black == null) view.postDelayed(this, 80)
            }
        }

    private fun mark(b: Mini, on: Boolean) {
        b.pic?.color = if (on) look.a else look.text
        b.isSelected = on
    }

    private fun words(): String {
        val seen = w.pc.optJSONArray("watching")
        val who = (0 until (seen?.length() ?: 0)).joinToString(" and ") { seen!!.getString(it) }
        val pc = s.link.now?.name ?: s.pcs().firstOrNull()?.name ?: "your PC"
        return when (w.phase) {
            Webcam.Phase.OFF -> w.trouble.ifEmpty { "Your phone becomes the webcam of $pc" }
            Webcam.Phase.STARTING -> "Starting"
            Webcam.Phase.WAITING -> "${w.trouble}. It goes on by itself."
            Webcam.Phase.PAUSED -> "Paused, because the screen went off"
            Webcam.Phase.RESTING -> "Ready. Pick LinkWand Webcam in a call on $pc."
            Webcam.Phase.LIVE ->
                when {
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
        val (at, least, most) = w.zoom
        val key = "${w.glass?.id} ${w.on} $least $most"
        if (key == zoomFor) {
            // Somebody may have zoomed on the PC. A finger on it, or one that just left, knows better.
            val bar = zoom.findViewWithTag<android.widget.SeekBar>("zoom") ?: return
            if (!bar.isPressed && SystemClock.elapsedRealtime() - zoomed > 600)
                bar.progress = Math.round((at - least) / (most - least) * bar.max)
            return
        }
        zoomFor = key
        zoom.removeAllViews()
        if (w.glass == null || !w.on || most <= least * 1.1f) return
        val slider =
            a.slider("Zoom", at, least, most) {
                zoomed = SystemClock.elapsedRealtime()
                w.zoom(it)
            }
        for (i in 0 until slider.childCount) (slider.getChildAt(i) as? android.widget.SeekBar)?.tag = "zoom"
        zoom.addView(slider, lp(MATCH_PARENT, t = a.dp(4)))
    }

    private fun looksRow() {
        val all = w.pc.optJSONArray("looks") ?: return
        val key = all.toString() + w.pc.optString("look")
        if (key == looksFor) return
        looksFor = key
        lookBox.removeAllViews()
        looks.clear()
        (looks.parent as? ViewGroup)?.removeView(looks)
        for (i in 0 until all.length()) {
            val one = all.getJSONObject(i)
            val id = one.optString("id")
            val b =
                Btn(a, one.optString("name"), "", if (id == w.pc.optString("look")) Kind.MAIN else Kind.PLAIN) {
                    w.pick(id)
                    if (!peeking) peek(true)
                }
            looks.add(b)
            if (id == w.pc.optString("look")) looks.reveal(b, false)
        }
        lookBox.addView(a.section("Looks"))
        lookBox.addView(looks, lp(MATCH_PARENT))
    }

    // ---- doing things ----

    private fun live() {
        if (s.pcs().isEmpty()) return a.toast("Pair a PC first")
        if (s.allow.state(Need.CAMERA) == Is.ON) return begin()
        a.allow(Need.CAMERA) {
            if (s.allow.state(Need.CAMERA) == Is.ON) begin() else a.toast("Without the camera there is no picture")
        }
    }

    private fun begin() {
        over = false
        cam.show(true)
        w.start()
    }

    private fun useMic() {
        if (w.micName == null) return noCable()
        if (s.allow.state(Need.MIC) == Is.ON) return w.listen(true)
        a.allow(Need.MIC) {
            if (s.allow.state(Need.MIC) == Is.ON) w.listen(true)
            else a.toast("Without the permission this phone hears nothing")
        }
    }

    /** Says what is missing, and that nothing has to be done for a call to work. */
    private fun noCable() {
        a.sheet { close ->
            addView(a.label("Your PC needs a virtual cable for this", 20f, look.text, true))
            addView(
                a.label("Or simply use your PC's own microphone in the call. It works as it is.", 15f, look.dim),
                lp(MATCH_PARENT, t = a.dp(10)),
            )
            addView(
                Btn(context, "Keep the PC's microphone", "check", Kind.MAIN) { close() },
                lp(MATCH_PARENT, t = a.dp(14)),
            )
            for (t in CABLE) addView(a.label(t, 15f, look.dim), lp(MATCH_PARENT, t = a.dp(12)))
            addView(
                Btn(context, "Try again", "refresh-cw") {
                    close()
                    if (w.micName != null) useMic() else w.listen(true)
                },
                lp(MATCH_PARENT, t = a.dp(16)),
            )
        }
    }

    private fun other() {
        val all = w.glasses
        if (all.size < 2) return
        if (all.size == 2) {
            w.use(all.first { it.id != w.glass?.id }.id)
            again()
            return
        }
        a.sheet { close ->
            addView(a.label("Which camera?", 20f, look.text, true))
            for (g in all) addView(
                Btn(
                    context,
                    g.name,
                    if (g.front) "user" else "smartphone",
                    if (g.id == w.glass?.id) Kind.MAIN else Kind.PLAIN,
                ) {
                    close()
                    w.use(g.id)
                    again()
                },
                lp(MATCH_PARENT, t = a.dp(10)),
            )
        }
    }

    private fun again() {
        over = false
        cam.show(true)
        fill()
    }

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
            a.window.attributes =
                a.window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
            bars(true)
            if (shown) cam.show(true)
            return
        }
        if (black != null || !w.on) return
        val words =
            a.label(
                    if (w.heard) "Camera and microphone are on. Touch to wake." else "Live. Touch to wake.",
                    13f,
                    0xFF6B7280.toInt(),
                )
                .apply { gravity = Gravity.CENTER }
        black =
            FrameLayout(a).apply {
                setBackgroundColor(Color.BLACK)
                contentDescription = "The camera is live. Touch to wake the screen."
                isClickable = true
                addView(
                    View(a).apply { background = shape(0xFFD42A45.toInt(), 99f) },
                    FrameLayout.LayoutParams(a.dp(8), a.dp(8), Gravity.CENTER).apply { bottomMargin = a.dp(34) },
                )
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

    private val idle =
        object : Runnable {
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
    private fun goOn() {
        if (w.phase == Webcam.Phase.PAUSED && w.lit) w.start()
    }

    override fun show() {
        shown = true
        over = false
        touched = now()
        build()
        w.hear(ear)
        w.outlined = { if (shown) cam.fresh() }
        if (a.has(Manifest.permission.CAMERA)) cam.show(true)
        goOn()
        if (goLive) {
            goLive = false
            if (!w.on) live()
        }
        fill()
        view.removeCallbacks(idle)
        view.post(idle)
    }

    override fun hide() {
        sleep(false)
        shown = false
        w.outline(false)
        peek(false)
        // Android can be slow to say that the screen went off, and nobody is at the phone from then on.
        if (!a.getSystemService(PowerManager::class.java).isInteractive) w.darkened()
        w.deaf(ear)
        w.outlined = null
        view.removeCallbacks(idle)
        cam.show(false)
        a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun back(): Boolean {
        if (black == null) return false
        sleep(false)
        return true
    }

    /** Any touch counts as someone being here. */
    fun touch(e: MotionEvent) {
        touched = now()
        if (e.action != MotionEvent.ACTION_UP || !w.on || w.glass == null || e.eventTime - e.downTime > 250) return
        val at = IntArray(2)
        cam.getLocationInWindow(at)
        val (x, y) = cam.place(e.x - at[0], e.y - at[1]) ?: return
        if (black == null && result.visibility != View.VISIBLE) focus(x, y)
    }

    /** Focuses on a touched place. The sensor lies turned in the phone, so the place is turned with it. */
    @Suppress("DEPRECATION")
    private fun focus(x: Float, y: Float) {
        val g = w.glass ?: return
        val turn = ((g.sensor + 360 - 90 * a.windowManager.defaultDisplay.rotation * if (g.front) -1 else 1) / 90) % 4
        val mx = if (g.front) 1 - x else x
        val (sx, sy) =
            when (turn) {
                1 -> y to 1 - mx
                2 -> 1 - mx to 1 - y
                3 -> 1 - y to mx
                else -> mx to y
            }
        w.look(sx, sy)
    }

    private companion object {
        /** After this long without a touch the screen rests by itself. */
        const val REST = 60_000L
        const val SPEAK = "Use this phone's microphone"
        val CABLE =
            listOf(
                "For this phone's microphone, Windows needs a driver, and LinkWand never installs one behind " +
                    "your back. You can do it yourself:",
                "1. On the PC, install a virtual audio cable, for example VB-CABLE by VB-Audio. Its maker asks " +
                    "for a donation at home, and for a licence at work.",
                "2. Restart the PC. If it's quiet then, choose your own speakers again under the sound icon " +
                    "beside the clock.",
                "3. Try again here, and choose CABLE Output as the microphone in your call.",
            )
        val REACTIONS =
            listOf(
                Triple("hearts", "heart", "Hearts"),
                Triple("confetti", "party-popper", "Confetti"),
                Triple("stars", "star", "Stars"),
                Triple("fireworks", "rocket", "Fireworks"),
            )
        val HELP =
            listOf(
                "Go live" to
                    "Only a tap on this phone turns the camera on. While it's live, a notification says so, and " +
                        "one tap there stops it.",
                "In your call" to "Choose LinkWand Webcam as the camera in Zoom, Meet, Teams, OBS or a browser.",
                "Upright or sideways" to
                    "Both work, and you can turn the phone while you're live. Upright, you stay as large as " +
                        "sideways, and your background or a soft blur fills the sides. The bright part of the " +
                        "preview is what others see.",
                "Follow and Closer" to
                    "On the PC's Webcam page, under Framing. Follow me keeps your head in the picture while you " +
                        "move. Without it the picture stays put, and only moves after your head has been cut off for " +
                        "a moment.",
                "Zoom" to
                    "It comes closer to you, wherever you are in the picture, until your head fills it. On Desk, " +
                        "or when the back camera shows a thing, the camera itself zooms, which shows more detail.",
                "Hold light" to
                    "Keeps light, color and focus as they are now, so the picture doesn't get brighter or darker " +
                        "when something moves. It doesn't hold on to you: Follow me does that.",
                "Backwards words" to
                    "Meet, Zoom and Teams flip your own view like a mirror, so words look backwards to you " +
                        "there. Others read them properly.",
                "Dark room" to
                    "Light on your face helps more than any setting: a lamp or a window in front of you, not " +
                        "behind. In the dark every camera gets grainy, and the edge around you gets rougher.",
                "Face to desk" to
                    "Tip the phone until the camera looks down: others see your desk. Tip it back: your face. " +
                        "The buttons do the same.",
                "Face, Desk and Away" to
                    "What others see: you, your table, or a card that hides you. Desk shows the table plain and " +
                        "whole, so looks and Follow are off there, and the back camera is the better one for it. " +
                        "After Away, tap Face to come back.",
                "A short break" to "Put a hand over the lens, or tap Away. Others see your away card.",
                "Battery" to
                    "The heavy work happens on the PC. After a minute the screen here goes nearly black, and " +
                        "while no program looks, the camera sends nothing. For long calls, plug the phone in.",
                "Steadiest picture" to "Stay near the router, or connect a USB cable and switch on USB tethering.",
                "Microphone" to
                    "Your PC keeps using its own microphone. You can use this phone's instead: tap Use this " +
                        "phone's microphone while you're live. The PC needs a virtual audio cable for it, and the " +
                        "button says so if there is none. It's never on by itself, muting really closes it, and the " +
                        "PC can only mute it.",
                "Echo" to
                    "Meet, Zoom and Teams take out the sound of your PC's speakers by themselves. If others " +
                        "still hear themselves, use headphones.",
            )
    }
}
