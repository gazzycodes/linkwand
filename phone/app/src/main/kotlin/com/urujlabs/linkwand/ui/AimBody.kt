package com.urujlabs.linkwand.ui

import android.Manifest
import android.annotation.SuppressLint
import android.graphics.*
import android.hardware.*
import android.net.Uri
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
import org.json.JSONObject

/** Point to grab. With the camera, or with a picture of the screen for those who would rather tap than aim. */
class AimBody(p: ControlPage) : ControlPage.Body(p) {
    private val spotter = Spotter()
    @Volatile private var aimer: Aimer? = null
    private var info: JSONObject? = null
    var picture = false
        private set

    var alive = false
        private set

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
    val over: AimView =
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

    fun say(t: String) {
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

    /** What came over, on a card at the top. */
    private fun got(r: JSONObject, l: Session, m: Int, held: Spot? = null) {
        say("")
        over.catch()
        shut()
        closer.visibility = View.GONE
        if (held?.small == true) over.light(m, org.json.JSONArray(listOf(held.x, held.y, held.w, held.h)))
        val taken = GrabCard(this, r, l, m, held).view
        card.addView(taken, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = a.dp(8) })
        if (Fx.level != "off") {
            taken.translationY = -a.dp(160).toFloat()
            taken.scaleX = .6f
            taken.scaleY = .6f
            taken.alpha = 0f
            taken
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

    /** The cross on that card. */
    fun close() {
        shut()
        if (paused) usePicture(false)
    }

    private fun shut() {
        card.removeAllViews()
        over.light(0, null)
    }

    // ---- throwing ----
    fun refill() {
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
        fun seen() = a.contentResolver.getType(u)?.let { it.startsWith("image/") || it.startsWith("video/") } == true
        s.send(listOf(u), at?.let { (m, x, y) -> obj("m" to m, "x" to x, "y" to y) }) { m ->
            if (m == null) a.toast("That couldn't be read")
            else a.toast(if (at == null) "Sent to the PC: ${s.link.now?.place(seen()) ?: "Downloads"}" else "Thrown")
        }
    }
}
