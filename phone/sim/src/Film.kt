package com.urujlabs.linkwand.sim

import com.urujlabs.linkwand.core.Box
import com.urujlabs.linkwand.core.Outline
import com.urujlabs.linkwand.core.Sight
import com.urujlabs.linkwand.core.Sizes
import com.urujlabs.linkwand.core.Stand
import com.urujlabs.linkwand.link.*
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.cos
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject

/** A short film in place of a camera, compressed the way phones do it. It plays round and round. */
class Film(file: File) {
    val pictures: List<ByteArray>

    init {
        val all = file.readBytes()
        val starts =
            (0 until all.size - 4).filter {
                all[it].toInt() == 0 && all[it + 1].toInt() == 0 && all[it + 2].toInt() == 0 && all[it + 3].toInt() == 1
            } + all.size
        // A picture is everything up to and including its one slice.
        val list = ArrayList<ByteArray>()
        var from = 0
        for ((at, next) in starts.zipWithNext()) if (all[at + 4].toInt() and 31 in listOf(1, 5)) {
            list.add(all.copyOfRange(from, next))
            from = next
        }
        pictures = list
    }

    fun isKey(i: Int) = i % pictures.size == 0
}

/** A phone that films. */
class Cameraman(private val link: Link, private val film: Film) : CamEars {
    val heard = CopyOnWriteArrayList<JSONObject>()
    val keys = CopyOnWriteArrayList<Long>()
    @Volatile var why: String? = null
    @Volatile var line: CamLine? = null
    @Volatile var resting = false
    @Volatile private var again = false
    @Volatile private var rolling = false

    /** Hears when each picture of the film is sent, by the clock both programs share. */
    var noted: (Int, Long) -> Unit = { _, _ -> }

    override fun told(m: Frame.Msg) {
        heard.add(m.json)
        if (m.t == "rest") {
            resting = m.json.optBoolean("on")
            if (!resting) again = true
        }
    }

    override fun key() {
        keys.add(System.currentTimeMillis())
        again = true
    }

    override fun bits(perSecond: Int) {}

    override fun ended(why: String, final: Boolean) {
        this.why = why
        line = null
    }

    fun live(about: JSONObject = JSONObject()) {
        why = null
        line = link.cam(link.now!!, about, 8_000_000, this).also { heard.add(it.second) }.first
    }

    fun last(t: String) = heard.lastOrNull { it.optString("t") == t }

    fun roll() {
        rolling = true
        Thread {
            var next = System.nanoTime()
            var i = 0
            var turn = 0
            while (rolling) {
                // A real encoder makes a fresh start at once. A film has to go back to its beginning.
                if (again) {
                    again = false
                    i = 0
                }
                if (!resting) {
                    if (film.isKey(i)) began = System.nanoTime() / 1_000_000
                    val b = film.pictures[i % film.pictures.size]
                    noted(i % film.pictures.size, System.currentTimeMillis())
                    line?.picture(ByteArray(CamLine.HEAD) + b, film.isKey(i), false, 0, System.nanoTime() / 1_000_000)
                    i++
                }
                next += 33_333_333
                Thread.sleep(((next - System.nanoTime()) / 1_000_000).coerceAtLeast(0))
                // Once a second, like the real one, also while nobody looks: a phone that says nothing counts as gone.
                if (turn++ % 30 == 0)
                    line?.say(
                        "about",
                        "lens" to lens,
                        "front" to (lens == "1"),
                        "delay" to 100 + turn % 90,
                        "zoom" to 1,
                        "least" to 1,
                        "most" to 8,
                        "lenses" to
                            JSONArray(listOf(obj("id" to "0", "name" to "Back"), obj("id" to "1", "name" to "Front"))),
                    )
            }
        }
            .apply {
                isDaemon = true
                start()
            }
    }

    /** The camera that films: "0" is the back one, "1" the front one. The film is the same. */
    @Volatile var lens = "0"

    /** A tone of 500 Hz for as long as [singing], sent in pieces of 20 ms with some of them late, as over Wi-Fi. */
    @Volatile var singing = false

    /** It claps once whenever the film begins, in place of the tone. */
    @Volatile var clapping = false
    @Volatile private var began = 0L

    fun sing(recording: File? = null) {
        singing = true
        // A plain sound file: 48000 samples a second, one channel, after 44 bytes about it.
        val voice = recording?.readBytes()?.let { it.copyOfRange(44, it.size - (it.size - 44) % 1920) }
        Thread {
            val start = System.nanoTime() / 1_000_000
            var n = 0L
            while (singing) {
                val late = if (n % 7 == 6L) 25 else 0
                Thread.sleep((start + (n + 1) * 20 + late - System.nanoTime() / 1_000_000).coerceAtLeast(0))
                // A piece is made when it's over, so a clap that happened meanwhile is in it.
                val bytes = java.nio.ByteBuffer.allocate(CamLine.HEAD + 1920).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                bytes.position(CamLine.HEAD)
                val clap = began - (start + n * 20)
                for (i in 0 until 960) {
                    val tone = sin((n * 960 + i) / 48000.0 * 500 * 2 * Math.PI) * 12000
                    val loud = !clapping || i / 48.0 >= clap && i / 48.0 < clap + 12
                    bytes.putShort((if (loud) tone else 0.0).toInt().toShort())
                }
                if (voice != null)
                    System.arraycopy(voice, (n * 1920 % voice.size).toInt(), bytes.array(), CamLine.HEAD, 1920)
                line?.sound(bytes.array(), start + n * 20)
                n++
            }
        }
            .apply {
                isDaemon = true
                start()
            }
    }

    fun cut() {
        singing = false
        rolling = false
        line?.close()
        line = null
    }
}

fun cam() = state().getJSONObject("cam")

private fun watch(vararg who: String) = ui("cam:show", "v" to obj("watch" to JSONArray(who.toList()))) as JSONObject

/** Says something to the stand-in for Windows, without changing who looks. */
private fun lab(vararg what: Pair<String, Any>) =
    ui("cam:show", "v" to obj("watch" to JSONArray(listOf("Meetings")), *what)) as JSONObject

private fun paired(dir: File): Pair<Folder, Link> {
    val phone = Folder(File(dir, "a"), "Test Phone")
    val link = Link(phone, 47121)
    link.start()
    ui("addrs", "list" to JSONArray(listOf("127.0.0.1:${link.at}")))
    ui("pair", "on" to true)
    link.pair(Offer.parse(state().getJSONObject("pairing").getString("link"))!!)
    until { !state().getJSONObject("pairing").isNull("asking") }
    ui("answer", "yes" to true)
    check("paired", until { link.now != null })
    return phone to link
}

/** Films into a PC that is already running, for this many seconds. */
fun stream(dir: File, film: Film, seconds: Int, times: File) {
    val (_, link) = paired(dir)
    film(link, film, seconds, times)
    link.stop()
}

/** Against the PC side without Windows, with real decoding and drawing. */
fun webcam(dir: File, film: Film) {
    val (phone, link) = paired(dir)
    val man = Cameraman(link, film)

    step("someone opens the camera on the PC") {
        watch("Meetings")
        val e = phone.next<Event.WantsCam>()
        check("the phone hears who wants it", e?.who == "Meetings")
        check("and its camera is still off", cam().isNull("live"))
    }
    step("the phone goes live") {
        man.live()
        check("the PC says hello, with its looks", man.last("live")?.optJSONArray("looks")?.length() == 16)
        man.roll()
        check("the picture flows", until { cam().getBoolean("flows") && cam().getString("scene") == "face" })
        Thread.sleep(2500)
        val before = watch("Meetings").getInt("count")
        Thread.sleep(2000)
        val rate = (watch("Meetings").getInt("count") - before) / 2.0
        check("programs get new pictures", rate > 5, "$rate a second on this computer")
        check("nothing is late", man.line!!.delay in 1..400, "${man.line!!.delay} ms there and back")
        watch().let {}
        watch("Meetings")
        ui("cam:show", "v" to obj("save" to File(dir, "seen.png").absolutePath))
    }
    step("scenes") {
        man.line!!.say("tilt", "to" to "desk")
        check("tilting cuts to the desk", until { cam().getString("scene") == "desk" })
        check("and the phone hears it", until { man.last("now")?.optString("scene") == "desk" })
        man.line!!.say("tilt", "to" to "face")
        ui("cam:scene", "to" to "away")
        check("the Away button wins", until { man.last("now")?.optString("scene") == "away" })
        man.line!!.say("scene", "to" to "face")
        check("and the phone's button too", until { cam().getString("scene") == "face" })
        man.line!!.say("look", "id" to "aurora")
        check(
            "a look picked on the phone",
            until { cam().getJSONObject("book").getJSONObject("studio").getString("from") == "aurora" },
        )
    }
    step("one zoom, by whoever does it better") {
        fun zoom() = cam().getJSONObject("zoom")
        fun told() = man.last("do")?.optDouble("zoom", 1.0) ?: 1.0
        fun shown() =
            man.last("outline")?.optJSONArray("at")?.let { a -> List(4) { a.getDouble(it) } } ?: List(4) { 0.0 }
        // Without a graphics card a machine draws about one picture a second here, and a face is sure after some of
        // them.
        fun soon(f: () -> Boolean) = until(40_000, f)
        man.line!!.say("outline", "on" to true)
        ui("cam:scene", "to" to "desk")
        until { cam().getString("scene") == "desk" }
        ui("cam:phone", "v" to obj("zoom" to 3))
        check(
            "on the desk the phone's lens zooms",
            until { told() == 3.0 } && !zoom().getBoolean("person"),
            "${zoom()}",
        )
        ui("cam:scene", "to" to "face")
        check(
            "and shows everything again for a face",
            until { told() == 1.0 && zoom().getDouble("at") == 1.0 },
            "${told()} ${zoom()}",
        )
        // Somebody who drags the slider asks again and again.
        check(
            "the back camera finds somebody, so it comes closer to them",
            soon {
                ui("cam:phone", "v" to obj("zoom" to 2))
                Thread.sleep(200)
                zoom().getBoolean("person") && told() == 1.0 && shown()[3] in 0.3..0.42
            },
            "${told()} ${zoom()} ${shown()}",
        )
        man.lens = "1"
        check(
            "another lens begins at the beginning",
            soon { zoom().getDouble("at") == 1.0 && zoom().getDouble("most") == 4.0 && shown()[3] > 0.49 },
            "${zoom()} ${shown()}",
        )
        man.line!!.say("zoom", "to" to 2.5)
        check(
            "the phone's own slider asks here too",
            until { zoom().getDouble("at") == 2.5 && man.last("now")?.optJSONObject("zoom")?.optDouble("at") == 2.5 },
            "${zoom()}",
        )
        check(
            "the front camera shows everything, and the picture comes closer here",
            soon { shown()[3] in 0.24..0.31 && shown()[1] < 0.46 } && told() == 1.0,
            "${told()} ${shown()}",
        )
        man.line!!.say("zoom", "to" to 4)
        // The drawn person's head goes from about 0.18 to 0.57 of the film.
        check(
            "all the way in, the whole head is still there",
            soon { shown().let { it[3] in 0.17..0.24 && it[1] - it[3] < 0.2 && it[1] + it[3] > 0.55 } },
            "${shown()}",
        )
        man.lens = "0"
        soon { zoom().getDouble("at") == 1.0 && shown()[3] > 0.49 }
        man.line!!.say("outline", "on" to false)
    }
    step("the phone outlines what others see") {
        man.line!!.say("outline", "on" to true)
        check("it hears which part that is", until { man.last("outline")?.optJSONArray("at")?.length() == 4 })
        val at = man.last("outline")!!.getJSONArray("at")
        check("a wide picture is seen whole", (0 until 4).all { at.getDouble(it) in 0.499..0.501 }, "$at")
        val many = man.heard.count { it.optString("t") == "outline" }
        Thread.sleep(700)
        check("nothing is sent while it stands still", man.heard.count { it.optString("t") == "outline" } == many)
        ui("cam:set", "patch" to obj("studio" to obj("framing" to obj("close" to 0.5))))
        check("closer makes it smaller", until { (man.last("outline")?.optJSONArray("at")?.optDouble(3) ?: 1.0) < 0.3 })
        man.line!!.say("scene", "to" to "away")
        check("and a break takes it away", until { man.last("outline")?.isNull("at") == true })
        man.line!!.say("scene", "to" to "face")
        ui("cam:set", "patch" to obj("studio" to obj("framing" to obj("close" to 0))))
        man.line!!.say("outline", "on" to false)
    }
    step("the phone as microphone") {
        fun mic() = cam().getJSONObject("mic")
        fun heard() = lab("heard" to true)
        check("it is off", !mic().getBoolean("on") && !man.last("now")!!.getJSONObject("mic").getBoolean("on"))
        man.sing()
        Thread.sleep(500)
        check("sound that nobody switched on goes nowhere", heard().getDouble("seconds") == 0.0)
        lab("cable" to false)
        Thread.sleep(4500)
        man.line!!.say("mic", "on" to true)
        check(
            "without a cable it stays off and says why",
            until { man.last("now")?.optJSONObject("mic")?.optString("why")?.contains("virtual cable") == true } &&
                !mic().getBoolean("on"),
        )
        lab("cable" to true)
        man.line!!.say("mic", "on" to true)
        check(
            "with one it comes on, and the phone hears what to choose",
            until {
                man.last("now")?.optJSONObject("mic")?.let {
                    it.optBoolean("on") && it.optString("to").startsWith("CABLE Output")
                } == true
            },
        )
        Thread.sleep(4000)
        val s = heard()
        check(
            "the tone arrives as it was",
            s.getDouble("waves") in 495.0..505.0 && s.getDouble("loud") in 0.33..0.4,
            "$s",
        )
        check(
            "without clicks or gaps, though some came late",
            s.getDouble("rough") < 0.04 && s.getInt("gaps") == 0,
            "$s",
        )
        check("and the window sees how loud it is", (ui("cam:level") as Number).toDouble() > 0.2)
        // The film's own numbers have to be seen, so no other background now.
        man.line!!.say("look", "id" to "natural")
        // Another look can be quicker to draw. The sound comes closer within a moment.
        Thread.sleep(2000)
        man.clapping = true
        Thread.sleep(14_000)
        val claps = lab("claps" to true)
        // People notice sound that is more than 45 ms early or 125 ms late (ITU-R BT.1359).
        check(
            "a clap is heard when it's seen",
            claps.getInt("claps") >= 3 && claps.getDouble("later") in -45.0..125.0 && claps.getDouble("apart") < 60,
            "$claps",
        )
        man.clapping = false
        ui("cam:mute")
        check(
            "the PC can mute it, and the phone is told",
            until { man.last("do")?.has("mic") == true && man.last("do")?.optBoolean("mic") == false } &&
                !mic().getBoolean("on"),
        )
        val end = heard().getDouble("seconds")
        Thread.sleep(400)
        check("from then on nothing more is played", heard().getDouble("seconds") - end < 0.05)
        man.singing = false
    }
    step("nobody looks") {
        watch()
        check("the phone may rest", until { man.resting })
        watch("Recorder")
        check("and wakes at once", until(1500) { !man.resting })
        check("with a picture", until { cam().getString("scene") == "face" && cam().getBoolean("flows") })
    }
    step("stopping") {
        ui("pause", "on" to true)
        check("pausing the phone on the PC ends it", until { man.why == "Paused on the PC" }, man.why)
        check("and it can't start again", refused { man.live() } == "Paused on the PC")
        ui("pause", "on" to false)
        until { link.now?.paused == false }
        ui("set", "key" to "webcam", "value" to false)
        check("switched off on the PC", refused { man.live() } == "The webcam is switched off on the PC")
        ui("set", "key" to "webcam", "value" to true)
        man.live()
        check("live again", until { cam().getBoolean("flows") })
        repeat(5) {
            man.line!!.close()
            man.live()
        }
        Thread.sleep(700)
        check(
            "gone and back in one breath, it stays",
            man.why == null && man.line != null && !cam().isNull("live"),
            man.why,
        )
        man.cut()
        check(
            "the phone stops, the PC shows the away card",
            until { cam().isNull("live") && cam().getString("scene") == "away" },
        )
    }
    // The program there is held still, as when the PC falls asleep in the middle of a call.
    System.getenv("LINKWAND_PC")?.let { pc ->
        step("the PC vanishes without a word") {
            fun hold(on: Boolean) = ProcessBuilder("kill", if (on) "-STOP" else "-CONT", pc).start().waitFor()
            man.live()
            man.roll()
            check("live", until { cam().getBoolean("flows") })
            Thread.sleep(1500)
            hold(true)
            try {
                Thread.sleep(6000)
                check("a short silence changes nothing", man.why == null)
                check("then the phone knows, and can wait for it", until(6000) { man.why != null }, man.why)
            } finally {
                hold(false)
            }
            check(
                "and goes live again once it is back",
                until(20_000) {
                    try {
                        man.live()
                        true
                    } catch (_: Exception) {
                        false
                    }
                } && until { cam().getBoolean("flows") },
            )
            man.cut()
        }
    }
    link.stop()
}

/** Against the real Windows app: films for a while and writes down when each picture left. */
fun film(link: Link, film: Film, seconds: Int, to: File) {
    val man = Cameraman(link, film)
    man.lens = "1"
    val times = to.bufferedWriter()
    man.noted = { number, at ->
        times.write("$number $at\n")
        times.flush()
    }
    man.live()
    man.roll()
    val song = System.getenv("LINKWAND_SING")
    val sings = song != null
    if (sings) man.sing(File(song).takeIf { it.exists() })
    for (second in 1..seconds) {
        Thread.sleep(1000)
        // The owner of this phone keeps tapping until the microphone has been on once.
        if (sings && second % 2 == 0 && man.heard.none { it.optJSONObject("mic")?.optBoolean("on") == true })
            man.line?.say("mic", "on" to true)
        if (second % 10 == 0)
            println(
                "  after $second s: ${man.line?.delay} ms there and back, ${man.keys.size} fresh " +
                    "starts${man.why?.let { ", ended: $it" } ?: ""}"
            )
    }
    check("the line held", man.line != null && man.why == null, man.why)
    man.cut()
}

/** How it stands, and how it copes with a slow network. No PC needed. */
fun webcamLogic() {
    fun Stand.hold(pitch: Double, roll: Double, front: Boolean, ms: Long, from: Long): Long {
        // Pitch 0 is upright, 90 lies on its back. Roll turns it to the right.
        val p = Math.toRadians(pitch)
        val r = Math.toRadians(roll)
        var t = from
        while (t < from + ms) {
            feel(
                (9.8 * -sin(r) * cos(p)).toFloat(),
                (9.8 * cos(r) * cos(p)).toFloat(),
                (9.8 * sin(p)).toFloat(),
                front,
                t,
            )
            t += 100
        }
        return t
    }
    // The PC hangs up as soon as it reads the goodbye. The phone must not take that for a broken link, however busy it
    // is.
    step("Saying goodbye") {
        val broken = java.util.concurrent.atomic.AtomicInteger()
        val until = System.nanoTime() + 6_000_000_000
        var n = 0
        val busy =
            List(Runtime.getRuntime().availableProcessors() * 3) {
                Thread { while (System.nanoTime() < until) Math.sqrt(n.toDouble()) }
                    .apply {
                        isDaemon = true
                        start()
                    }
            }
        while (System.nanoTime() < until) {
            n++
            val gone = java.util.concurrent.CountDownLatch(1)
            val hears =
                object : java.io.InputStream() {
                    override fun read(): Int {
                        gone.await()
                        return -1
                    }
                }
            val says =
                object : java.io.OutputStream() {
                    override fun write(b: Int) {}

                    override fun write(b: ByteArray, o: Int, k: Int) {
                        if ("bye" in String(b, o, k)) gone.countDown()
                    }
                }
            val l =
                CamLine(
                    Pipe(hears, says),
                    java.net.Socket(),
                    1_000_000,
                    object : CamEars {
                        override fun told(m: Frame.Msg) {}

                        override fun key() {}

                        override fun bits(perSecond: Int) {}

                        override fun ended(why: String, final: Boolean) {
                            broken.incrementAndGet()
                        }
                    },
                )
            l.run()
            l.close()
            gone.await()
        }
        busy.forEach { it.join() }
        Thread.sleep(400)
        check("no goodbye is taken for a broken link", broken.get() == 0, "${broken.get()} of $n")
    }
    step("how the webcam stands") {
        for ((roll, turned) in listOf(0.0 to 0, 90.0 to 1, 180.0 to 2, 270.0 to 3)) {
            val s = Stand()
            s.hold(5.0, roll, false, 600, 0)
            check("turned by ${roll.toInt()} degrees", s.turned == turned && s.sight == Sight.AHEAD, "${s.turned}")
        }
        val s = Stand()
        var t = s.hold(0.0, 90.0, false, 600, 0)
        t = s.hold(40.0, 90.0, false, 600, t)
        check("leaning a little stays with the face", s.sight == Sight.AHEAD)
        t = s.hold(65.0, 90.0, false, 200, t)
        check("a short dip doesn't count", s.sight == Sight.AHEAD)
        t = s.hold(65.0, 20.0, false, 600, t)
        check(
            "tipped over looks at the desk, and stays turned as it was",
            s.sight == Sight.DOWN && s.turned == 1,
            "${s.sight} ${s.turned}",
        )
        t = s.hold(40.0, 90.0, false, 600, t)
        check("not quite back is still the desk", s.sight == Sight.DOWN)
        t = s.hold(20.0, 90.0, false, 600, t)
        check("back up is the face", s.sight == Sight.AHEAD)
        t = s.hold(-90.0, 0.0, false, 1500, t)
        check("lying on its screen looks at nothing", s.sight == Sight.UP)
        val f = Stand()
        f.hold(-65.0, 0.0, true, 600, 0)
        check("the front camera looks down the other way", f.sight == Sight.DOWN)
        for ((roll, needs) in listOf(90.0 to 2, 270.0 to 0)) {
            val u = Stand()
            u.hold(0.0, roll, false, 600, 0)
            check(
                "lying on its side by ${roll.toInt()} degrees, the usual back camera needs $needs quarters",
                u.upright(90, false) == needs,
                "${u.upright(90, false)}",
            )
        }
        val n = Stand()
        n.hold(0.0, 0.0, false, 600, 0)
        check("upright, the usual sensors need a quarter", n.upright(90, false) == 1 && n.upright(270, true) == 3)
    }
    step("what others see, outlined on the phone") {
        fun near(b: Box, l: Double, t: Double, r: Double, d: Double) =
            b.near(Box(l.toFloat(), t.toFloat(), r.toFloat(), d.toFloat()))
        val at = floatArrayOf(0.4f, 0.3f, 0.2f, 0.1f)
        check("the back camera's picture is as it is", near(Outline.onScreen(at, false, 0), 0.2, 0.2, 0.6, 0.4))
        check("the front camera's preview is a mirror", near(Outline.onScreen(at, true, 0), 0.4, 0.2, 0.8, 0.4))
        check(
            "a phone on its side whose screen stays upright",
            near(Outline.onScreen(at, false, 1), 0.6, 0.2, 0.8, 0.6),
        )
        check("four turns are none", near(Outline.onScreen(at, false, -4), 0.2, 0.2, 0.6, 0.4))
        val (k, left, top) = Outline.fit(300f, 400f, Box(-0.5f, 0.1f, 1.5f, 0.9f), 600f, 600f)
        check(
            "a picture that is narrower than what others see fits beside it",
            k == 1f && left == 150f && top == 100f,
            "$k $left $top",
        )
        val (whole, x, y) = Outline.fit(300f, 400f, Box.ALL, 600f, 400f)
        check("without an outline the picture stands in the middle", whole == 1f && x == 150f && y == 0f)
    }
    step("which size it films in") {
        val usual = listOf(1920 to 1440, 1920 to 1080, 1440 to 1080, 1280 to 960, 1280 to 720, 640 to 480, 3840 to 2160)
        val narrow = 4f / 3
        check("on its side it films wide", Sizes.order(usual, 1080, false, narrow).first() == 1920 to 1080)
        check("upright it films broad", Sizes.order(usual, 1080, true, narrow).first() == 1440 to 1080)
        check(
            "a phone that lacks this size takes the next",
            Sizes.order(usual - (1440 to 1080), 1080, true, narrow).first() == 1280 to 960,
        )
        check("the lighter picture upright", Sizes.order(usual, 720, true, narrow).first().second in 480..960)
        check(
            "a wide sensor shows no more in 4:3, so it stays wide",
            Sizes.order(usual, 1080, true, 16f / 9).first() == 1920 to 1080,
        )
        check(
            "a camera with nothing but a wide size",
            Sizes.order(listOf(1280 to 720), 1080, true, narrow) == listOf(1280 to 720, 1280 to 720),
        )
    }
    step("a slow network") {
        val p = Pace(8_000_000)
        var now = 0L
        for (i in 1..200) {
            now += 33
            p.sent(i, now)
            p.got(i, now + 20)
        }
        check("a good one gets the full picture", p.bits == 8_000_000 && p.delay in 15..25)
        var lighter = 0
        var drop = false
        // It stops answering for a second and a half.
        for (i in 201..245) {
            now += 33
            when (p.sent(i, now)) {
                Pace.Turn.LIGHTER -> lighter++
                Pace.Turn.DROP -> {
                    drop = true
                    break
                }
                else -> {}
            }
        }
        check(
            "first lighter, then leaving some out",
            lighter >= 1 && drop && p.bits < 5_000_000,
            "${p.bits / 1000} kbit",
        )
        p.got(245, now)
        check("clear again", p.clear)
        for (i in 246..1200) {
            now += 33
            p.sent(i, now)
            p.got(i, now + 20)
        }
        check("back to the full picture after a while", p.bits == 8_000_000, "${p.bits / 1000} kbit")
        val q = Pace(8_000_000)
        now = 0
        for (i in 1..3000) {
            now += 33
            q.sent(i, now)
            if (i > 6) q.got(i - 6, now)
        }
        check("a steady delay of 200 ms is left alone", q.bits == 8_000_000, "${q.bits / 1000} kbit")
    }
}
