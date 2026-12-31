package com.urujlabs.linkwand.webcam

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
import com.urujlabs.linkwand.app.LinkWand
import com.urujlabs.linkwand.core.Stand
import com.urujlabs.linkwand.link.CamEars
import com.urujlabs.linkwand.link.CamLine
import com.urujlabs.linkwand.link.Frame
import com.urujlabs.linkwand.link.Refused
import java.util.concurrent.CopyOnWriteArraySet
import org.json.JSONObject

/**
 * The phone as the PC's camera. It starts only when someone at the phone says so, and from then on keeps going, through
 * lost Wi-Fi too, until someone stops it.
 *
 * Camera, encoder and line all belong to one thread of their own.
 */
class Webcam(private val s: LinkWand) : CamEars {
    enum class Phase {
        OFF,
        STARTING,
        LIVE,
        RESTING,
        WAITING,
        PAUSED,
    }

    @Volatile
    var phase = Phase.OFF
        private set

    /** Why it stopped by itself, or what is wrong right now. */
    @Volatile
    var trouble = ""
        private set

    /** What the PC said last: its scene, who is looking, which looks there are. */
    @Volatile
    var pc = JSONObject()
        private set

    /** The finished picture as the PC sees it, a small JPEG. */
    @Volatile
    var result: ByteArray? = null
        private set

    @Volatile
    var hot = false
        private set

    val delay
        get() = line?.delay ?: 0

    val glasses: List<Glass> by lazy { Glass.all(s.c) }
    val stand = Stand()

    /**
     * Which part of the upright picture others see: its middle, half its width and height. Null while they see none.
     */
    @Volatile
    var outline: FloatArray? = null
        private set

    /** Hears each new outline. They come often while somebody moves, too often for the whole page to look again. */
    @Volatile var outlined: (() -> Unit)? = null

    /** Someone here wants the microphone on. It is really on once [heard] says so. */
    @Volatile
    var listens = false
        private set

    /** What the microphone lacks, in words for its owner. */
    @Volatile
    var micTrouble = ""
        private set

    @Volatile private var mic: Mic? = null

    /** Android knows that the microphone is wanted, so it may be opened. */
    private var cleared = false
    @Volatile
    var heard = false
        private set

    val level
        get() = mic?.level ?: 0f

    /** What the call has to choose on the PC. Null when the PC has nothing that could pass the sound on. */
    val micName: String?
        get() = pc.optJSONObject("mic")?.optString("to")?.takeIf { it.isNotEmpty() && it != "null" }

    /** An older LinkWand on the PC knows nothing of sound. */
    val micKnown
        get() = pc.has("mic")

    private val thread = HandlerThread("webcam").apply { start() }
    private val h = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    private val lens = Lens(s.c, h) { why -> broke(why) }
    private var encoder: Encoder? = null
    private var size = Size(1280, 720)
    @Volatile private var line: CamLine? = null
    private var screen: Surface? = null
    private var showing = false
    private var shown = Size(0, 0)
    private var peeking = false
    private var outlining = false
    private var resting = false
    private var began = 0L
    private var run = 0

    /** When the video chip last gave a picture, or was last asked for one. */
    private var fresh = 0L
    private var again = false
    private val ears = CopyOnWriteArraySet<() -> Unit>()

    val on
        get() = phase != Phase.OFF

    /** How far it is zoomed, by the lens or on the PC, and how far it goes. The PC decides who does it. */
    val zoom: Triple<Float, Float, Float>
        get() {
            val z =
                pc.optJSONObject("zoom").takeIf { line != null }
                    ?: return glass.let { Triple(lens.zoom, it?.least ?: 1f, minOf(it?.most ?: 1f, 5f)) }
            return Triple(
                z.optDouble("at", 1.0).toFloat(),
                z.optDouble("least", 1.0).toFloat(),
                z.optDouble("most", 1.0).toFloat(),
            )
        }

    private var zoomTo: Float? = null
    val torch
        get() = lens.torch

    val locked
        get() = lens.locked

    val holds
        get() = lens.holds

    val glass: Glass?
        get() =
            glasses.firstOrNull { it.id == s.store.word("cam.lens") }
                ?: glasses.firstOrNull { !it.front }
                ?: glasses.firstOrNull()

    fun hear(f: () -> Unit) {
        ears.add(f)
    }

    fun deaf(f: () -> Unit) {
        ears.remove(f)
    }

    private fun news() {
        main.post {
            for (f in ears) f()
            WebcamService.refresh(s)
        }
    }

    /** What the camera's own thread found out. It never undoes what somebody or the dark has ended meanwhile. */
    private fun become(p: Phase) {
        synchronized(this) {
            if (phase == p || phase == Phase.OFF || phase == Phase.PAUSED) return
            turn(p, "")
        }
        news()
    }

    private fun turn(p: Phase, why: String) {
        Log.i("linkwand", "webcam $phase to $p $why")
        phase = p
    }

    // ---- on and off, always by someone at the phone ----

    /** Goes live. Call it from a tap, while the app is on screen: Android wants both. */
    fun start() {
        if (on && phase != Phase.PAUSED) return
        trouble = ""
        synchronized(this) { turn(Phase.STARTING, "") }
        WebcamService.start(s.c)
        h.post { begin() }
        news()
    }

    fun stop(why: String = "") {
        trouble = why
        listens = false
        micTrouble = ""
        synchronized(this) { turn(Phase.OFF, why) }
        h.post { end() }
        news()
    }

    /** The screen went dark. The camera is off until someone is back at the phone. */
    private fun pause() {
        synchronized(this) {
            if (!on || phase == Phase.PAUSED) return
            turn(Phase.PAUSED, "in the dark")
        }
        h.post { halt() }
        news()
    }

    private fun begin() {
        if (phase != Phase.STARTING) return
        if (glass == null) return broke("This phone has no camera")
        s.quickWifi(true)
        feel(true)
        warm(true)
        watch(true)
        began = now()
        guard.run()
        if (showing) film()
        connect(++run)
    }

    /** Everything off, but ready to go on. */
    private fun halt() {
        run++
        line?.close()
        line = null
        encoder?.close()
        encoder = null
        hush()
        resting = false
        result = null
        outline = null
        feel(false)
        warm(false)
        s.quickWifi(false)
        h.removeCallbacks(beat)
        h.removeCallbacks(guard)
        // The page still shows a picture before it goes live.
        if (showing && lit) film() else lens.close()
    }

    /**
     * Someone ended it, so the page here gets no picture either until it asks again. Waiting for the page to say so
     * would leave the camera on when it's just on its way out.
     */
    private fun end() {
        screen = null
        shown = Size(0, 0)
        showing = false
        halt()
        watch(false)
        main.post { if (!on) WebcamService.stop(s.c) }
    }

    private fun broke(why: String) {
        if (on) stop(why)
        else {
            trouble = why
            news()
        }
    }

    /** Whether the screen has come on again since it went off. The camera waits for that, whatever else happens. */
    @Volatile
    var lit = true
        private set

    private var watching = false

    private val light =
        object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action == Intent.ACTION_SCREEN_ON) {
                    lit = true
                    news()
                } else darkened()
            }
        }

    /** Looks for itself, too: a busy phone can take many seconds to tell its apps that the screen went off. */
    private val guard =
        object : Runnable {
            override fun run() {
                h.removeCallbacks(this)
                if (!power.isInteractive && !s.store.on("cam.dark")) return darkened()
                h.postDelayed(this, 1000)
            }
        }

    private fun watch(on: Boolean) {
        if (watching == on) return
        watching = on
        lit = true
        if (!on) return s.c.unregisterReceiver(light)
        s.c.registerReceiver(light, IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) })
    }

    /** The screen is off. Without the owner's word the camera doesn't go on in the dark. */
    fun darkened() {
        lit = false
        if (!s.store.on("cam.dark")) pause()
    }

    // ---- the line to the PC ----

    /** Opens the line, now or as soon as the PC is there. */
    private fun connect(mine: Int) {
        if (!wanted(mine)) return
        val to = s.link.now
        if (to == null) {
            wait(if (s.pcs().isEmpty()) "Pair a PC first" else "Waiting for your PC", mine)
            return
        }
        if (!to.settings.has("webcam")) return stop("Update LinkWand on the PC, then it can use this camera")
        if (!to.allows("webcam"))
            return stop(if (to.paused) "The PC has paused this phone" else "The webcam is switched off on the PC")
        film()
        Thread {
            try {
                val about = lens.json(glasses).put("w", size.width).put("h", size.height)
                val (l, first) = s.link.cam(to, about, bits(), Ears(mine))
                h.post { if (wanted(mine)) joined(l, first) else l.close() }
            } catch (e: Refused) {
                if (mine == run) stop(e.message ?: "The PC said no")
            } catch (_: Exception) {
                h.post { wait("Waiting for your PC", mine) }
            }
        }
            .apply {
                isDaemon = true
                start()
            }
    }

    /** Whether this run still goes on. In the dark nothing connects. */
    private fun wanted(mine: Int) = mine == run && on && phase != Phase.PAUSED

    /** What one line says. Its end means something only for the run it belongs to. */
    private inner class Ears(private val mine: Int) : CamEars by this@Webcam {
        override fun ended(why: String, final: Boolean) = gone(mine, why, final)
    }

    private fun wait(why: String, mine: Int) {
        if (!wanted(mine)) return
        trouble = why
        become(Phase.WAITING)
        news()
        h.postDelayed({ connect(mine) }, 800)
    }

    private fun joined(l: CamLine, first: JSONObject) {
        line = l
        trouble = ""
        resting = false
        heard(first)
        l.say("tilt", "to" to stand.sight.word)
        if (peeking) l.say("peek", "on" to true)
        if (outlining) l.say("outline", "on" to true)
        if (listens) l.say("mic", "on" to true)
        lens.film(true)
        fresh = now()
        again = false
        encoder?.key()
        become(Phase.LIVE)
        h.removeCallbacks(beat)
        h.post(beat)
    }

    /** Once a second the PC hears that this end is alive, and how it is doing. */
    private val beat =
        object : Runnable {
            override fun run() {
                line?.say("about", *about())
                if (now() - fresh > SILENT && !resting && line != null) silent()
                h.postDelayed(this, 1000)
            }
        }

    /** The camera runs and nothing comes out of the video chip. A new one mostly helps. If not, it says so. */
    private fun silent() {
        fresh = now()
        if (again) {
            trouble = "This camera gives no picture right now. Try the other one, or stop and go live again."
            return news()
        }
        again = true
        encoder?.close()
        encoder = null
        film()
    }

    private fun about(): Array<Pair<String, Any?>> {
        val all = lens.json(glasses).put("w", size.width).put("h", size.height).put("delay", delay).put("hot", hot)
        return all.keys().asSequence().map { it to all.get(it) }.toList().toTypedArray()
    }

    override fun told(m: Frame.Msg) {
        when (m.t) {
            "now" -> {
                heard(m.json)
                news()
            }
            "peek" -> {
                result = m.blob
                news()
            }
            "outline" -> {
                outline = m.json.optJSONArray("at")?.let { at -> FloatArray(4) { at.optDouble(it).toFloat() } }
                main.post { outlined?.invoke() }
            }
            "rest" -> h.post { rest(m.json.optBoolean("on")) }
            "do" -> h.post { wish(m.json) }
        }
    }

    private fun heard(j: JSONObject) {
        val before = pc.optInt("lines", 1080)
        pc = j
        if (j.optInt("lines", 1080) != before) h.post { film() }
        j.optJSONObject("mic")?.let { m -> h.post { agree(m) } }
    }

    private fun rest(on: Boolean) {
        if (line == null) return
        resting = on
        fresh = now()
        lens.film(!on)
        if (!on) encoder?.key()
        become(if (on) Phase.RESTING else Phase.LIVE)
    }

    private fun wish(j: JSONObject) {
        if (j.has("zoom")) lens.zoom(j.optDouble("zoom", 1.0).toFloat())
        if (j.has("torch")) lens.torch(j.optBoolean("torch"))
        // Nobody on the PC can switch it on, only off.
        if (j.has("mic") && !j.optBoolean("mic")) listen(false)
        if (j.has("lock")) lens.lock(j.optBoolean("lock"))
        j.optString("lens").let { id -> if (glasses.any { it.id == id }) use(id) }
        line?.say("about", *about())
        news()
    }

    override fun key() {
        h.post { encoder?.key() }
    }

    override fun bits(perSecond: Int) {
        h.post { encoder?.bits(perSecond) }
    }

    override fun ended(why: String, final: Boolean) = gone(run, why, final)

    private fun gone(mine: Int, why: String, final: Boolean) {
        h.post {
            if (!wanted(mine)) return@post
            line = null
            hush()
            if (final) return@post stop(why)
            wait("Waiting for your PC", mine)
        }
    }

    // ---- the camera ----

    private fun bits() = if (size.height > 800) 9_000_000 else 5_000_000

    /** Sets camera and encoder up for how things are now. */
    private fun film() {
        val g = glass ?: return
        val want = shape()
        if (on && phase != Phase.PAUSED) {
            if (encoder == null || want != size) {
                encoder?.close()
                size = want
                encoder =
                    try {
                        Encoder(want, 30, bits(), h, ::picture) { broke("This phone's video chip stopped") }
                    } catch (_: Exception) {
                        return broke("This phone's video chip isn't free")
                    }
            }
        } else {
            size = want
        }
        lens.open(g, screen, encoder?.surface)
    }

    private fun picture(bytes: ByteArray, key: Boolean, taken: Long) {
        val g = lens.glass ?: return
        fresh = now()
        if (again) {
            again = false
            if (trouble.isNotEmpty()) {
                trouble = ""
                news()
            }
        }
        if (!resting) line?.picture(bytes, key, g.front, stand.upright(g.sensor, g.front), taken)
    }

    /** The size of what the camera draws, for whoever shows it. */
    fun shape(): Size {
        val g = glass ?: return size
        val key = Triple(g.id, if (hot) 720 else pc.optInt("lines", 1080), stand.upright(g.sensor, g.front) % 2 == 1)
        val known = best
        if (known != null && known.first == key) return known.second
        return g.size(key.second, key.third).also { best = key to it }
    }

    /** Asking the video chips takes a while, so the answer is kept until something changes. */
    @Volatile private var best: Pair<Any, Size>? = null

    /** The page shows the camera here, or no longer. */
    fun show(on: Surface?, size: Size = Size(0, 0)) {
        h.post {
            if (screen === on && showing == (on != null) && size == shown) return@post
            screen = on
            shown = size
            showing = on != null
            if (this.on && phase != Phase.PAUSED || showing && lit) film() else lens.close()
        }
    }

    fun use(id: String) {
        s.store.set("cam.lens", id)
        h.post {
            fresh = now()
            film()
            encoder?.key()
            line?.say("about", *about())
        }
        news()
    }

    /** A finger on the slider asks for more than anybody can see, so the newest wish goes out a few times a second. */
    fun zoom(z: Float) {
        h.post {
            if (zoomTo == null)
                h.postDelayed(
                    {
                        val to = zoomTo ?: return@postDelayed
                        zoomTo = null
                        if (pc.has("zoom")) line?.say("zoom", "to" to to) ?: lens.zoom(to) else lens.zoom(to)
                    },
                    50,
                )
            zoomTo = z
        }
    }

    fun torch(on: Boolean) {
        h.post {
            lens.torch(on)
            news()
        }
    }

    fun lock(on: Boolean) {
        h.post {
            lens.lock(on)
            news()
        }
    }

    fun look(x: Float, y: Float) {
        h.post {
            lens.look(x, y)
            news()
        }
    }

    // ---- the microphone ----

    /**
     * On, only by a tap here, or off. The PC first says whether it can pass the sound on, and only then it is opened.
     */
    fun listen(on: Boolean) {
        if (listens == on) return
        listens = on && this.on
        micTrouble = ""
        line?.say("mic", "on" to listens)
        h.post {
            hush()
            cleared = false
            if (listens) h.postDelayed(late, 4000)
        }
        if (this.on) WebcamService.listens(s.c)
        news()
    }

    /** The PC never answered. */
    private val late = Runnable {
        if (listens && mic == null && line != null) deny("The PC didn't answer. Try once more.")
    }

    private fun agree(m: JSONObject) {
        val why = m.optString("why").takeIf { it.isNotEmpty() && it != "null" }
        when {
            !listens -> {}
            m.optBoolean("on") -> open()
            mic != null || why != null -> deny(why ?: "The PC muted it")
        }
    }

    private fun deny(why: String) {
        listen(false)
        micTrouble = why
        news()
    }

    /** The service has told Android. */
    internal fun hearNow() {
        h.post {
            cleared = true
            open()
        }
    }

    private fun open() {
        // Without a line, what the PC said last is from before. Opened on that word, it would be taken for muted right
        // after.
        if (!listens || !cleared || line == null || mic != null || pc.optJSONObject("mic")?.optBoolean("on") != true)
            return
        h.removeCallbacks(late)
        try {
            mic = Mic(s.store.on("cam.calm"), h, { bytes, taken -> line?.sound(bytes, taken) }) { t -> micNews(t) }
        } catch (e: Exception) {
            Log.w("linkwand", "no microphone: $e")
            return deny("Another app may be using the microphone. Close it and try again.")
        }
        heard = true
        news()
    }

    private fun micNews(t: Mic.Trouble) {
        if (mic == null) return
        if (t == Mic.Trouble.BROKEN) return deny("The microphone stopped. Switch it on again.")
        micTrouble =
            if (t == Mic.Trouble.TAKEN) "Another app uses the microphone right now, so others hear nothing" else ""
        news()
    }

    /** Closed, not only quiet. */
    private fun hush() {
        h.removeCallbacks(late)
        mic?.close()
        mic = null
        heard = false
    }

    /** The other way to listen, from now on. */
    fun calm(on: Boolean) {
        s.store.set("cam.calm", on)
        h.post {
            if (mic != null) {
                hush()
                open()
            }
        }
    }

    // ---- wishes for the PC ----

    fun scene(to: String) {
        line?.say("scene", "to" to to)
    }

    fun react(kind: String) {
        line?.say("react", "kind" to kind)
    }

    fun pick(look: String) {
        line?.say("look", "id" to look)
    }

    fun set(key: String, value: Any) {
        line?.say("set", key to value)
    }

    /** Has the PC send its finished picture back, small. */
    fun peek(on: Boolean) {
        peeking = on
        if (!on) result = null
        line?.say("peek", "on" to on)
    }

    /** Has the PC say which part of the picture others see. Only while the page is there to draw it. */
    fun outline(on: Boolean) {
        if (outlining == on) return
        outlining = on
        if (!on) outline = null
        line?.say("outline", "on" to on)
    }

    // ---- how it stands, and how warm it gets ----

    private val sensors = s.c.getSystemService(SensorManager::class.java)
    private val gravity =
        object : SensorEventListener {
            private var x = 0f
            private var y = 0f
            private var z = 9.8f

            override fun onAccuracyChanged(s: Sensor?, a: Int) {}

            override fun onSensorChanged(e: SensorEvent) {
                x += (e.values[0] - x) * 0.4f
                y += (e.values[1] - y) * 0.4f
                z += (e.values[2] - z) * 0.4f
                felt(x, y, z)
            }
        }

    /** Ten times a second is enough to notice a tilt, and next to nothing for the battery. */
    private fun feel(on: Boolean) {
        sensors.unregisterListener(gravity)
        if (on)
            sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                sensors.registerListener(gravity, it, 100_000, h)
            }
    }

    internal fun felt(x: Float, y: Float, z: Float) {
        val before = stand.sight
        val turned = stand.turned
        if (!stand.feel(x, y, z, glass?.front == true, SystemClock.elapsedRealtime())) return
        if (stand.sight != before) line?.say("tilt", "to" to stand.sight.word)
        if (stand.turned != turned) {
            outline = null
            if (shape() != size) film()
        }
        news()
    }

    private val power = s.c.getSystemService(PowerManager::class.java)
    private val heat = PowerManager.OnThermalStatusChangedListener { level ->
        h.post {
            val now = level >= PowerManager.THERMAL_STATUS_SEVERE
            if (now != hot) {
                hot = now
                if (on) film()
                news()
            }
        }
    }

    private fun warm(on: Boolean) {
        try {
            if (on) power.addThermalStatusListener(heat) else power.removeThermalStatusListener(heat)
        } catch (_: Exception) {}
        if (!on) hot = false
    }

    private fun now() = SystemClock.elapsedRealtime()

    private companion object {
        const val SILENT = 4000L
    }
}
