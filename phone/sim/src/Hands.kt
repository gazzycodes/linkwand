package com.urujlabs.linkwand.sim

import com.urujlabs.linkwand.core.*
import java.io.File
import java.util.Random
import kotlin.math.*
import org.json.JSONArray
import org.json.JSONObject

/**
 * A hand that holds the phone and is never quite still. Every tap gives the phone a knock that swings out again.
 * Turning speeds in radians a second.
 */
class Hand(seed: Long, private val shake: Float) {
    private val r = Random(seed)

    private class Knock(val at: Long, val v: FloatArray, val hz: Double)

    private val knocks = ArrayList<Knock>()
    private val ph = FloatArray(6) { r.nextFloat() * 6.28f }
    private val drift = FloatArray(3)
    val turn = FloatArray(3)

    fun knock(t: Long) {
        val v = FloatArray(3) { r.nextGaussian().toFloat() }
        val n = sqrt(v.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(.1f)
        val k = shake * (.35f + .5f * r.nextFloat())
        knocks.add(Knock(t, FloatArray(3) { v[it] / n * k }, 9 + 9 * r.nextDouble()))
        if (knocks.size > 8) knocks.removeAt(0)
    }

    fun rate(t: Long): FloatArray {
        val s = t / 1000.0
        for (i in 0..2) drift[i] = drift[i] * .985f + r.nextGaussian().toFloat() * .006f * shake
        return FloatArray(3) { i ->
            var x =
                turn[i] +
                    drift[i] +
                    shake * (.035f * sin(s * 6.28 * 8.3 + ph[i]) + .025f * sin(s * 6.28 * 3.1 + ph[i + 3])).toFloat()
            for (k in knocks) {
                val a = (t - k.at) / 1000.0
                if (a in 0.0..0.5) x += (k.v[i] * exp(-a / .055) * cos(a * 6.28 * k.hz)).toFloat()
            }
            x
        }
    }
}

/**
 * The Remote screen as the app runs it, driven by such a hand. [old] is how it was up to 0.99: a tap on the round pad
 * already moved the pointer after 90 ms, and Click only ever clicked.
 */
class Couch(
    private val hand: Hand,
    private val old: Boolean,
    private val wait: (Long) -> Unit,
    private val move: (Int, Int) -> Unit,
    private val button: (Boolean) -> Unit,
) {
    var t = 1000L
    private var pad = false
    private var padAt = 0L
    private val tilt = Tilt().apply { repeat(40) { gravity(0f, 6.9f, 6.9f) } }
    val held = ArrayList<Boolean>()
    val grip =
        Grip(
            object : Grip.Out {
                override fun button(down: Boolean) = this@Couch.button(down)

                override fun feel() {}

                override fun held(on: Boolean) {
                    held.add(on)
                }
            }
        )

    fun run(ms: Long, steer: () -> Unit = {}) {
        val end = t + ms
        while (t < end) {
            steer()
            wait(8)
            t += 8
            val v = hand.rate(t)
            val k = .008f * 57.3f
            val follows = if (old) pad && t - padAt >= 90 else grip.moved(v[0] * k, v[1] * k, v[2] * k, t)
            if (follows) {
                val (x, y) = tilt.turn(v[0], v[1], v[2], .008f)
                if (x != 0 || y != 0) move(x, y)
            } else tilt.reset()
            if (!old) grip.tick(t)
        }
    }

    fun padDown() {
        hand.knock(t)
        pad = true
        padAt = t
        if (!old) grip.padDown(t)
    }

    fun padUp() {
        hand.knock(t)
        pad = false
        if (!old) grip.padUp(t)
        else if (t - padAt < 220) {
            button(true)
            button(false)
        }
    }

    fun clickDown() {
        hand.knock(t)
        if (!old) grip.clickDown(t)
    }

    fun clickUp() {
        hand.knock(t)
        if (!old) grip.clickUp(t)
        else {
            button(true)
            button(false)
        }
    }

    fun aim(x: Float, y: Float) {
        hand.turn[0] = y
        hand.turn[1] = -x * .7f
        hand.turn[2] = -x * .7f
    }
}

object Hands {
    /** With numbers only: how often would Windows see a double click, and does anything slip. */
    fun run() {
        class Play(seed: Long, shake: Float, old: Boolean) {
            var x = 0
            var y = 0
            val downs = ArrayList<Triple<Long, Int, Int>>()
            var down = false
            var slip = 0.0
            val log = ArrayList<String>()
            lateinit var c: Couch

            init {
                c =
                    Couch(
                        Hand(seed, shake),
                        old,
                        {},
                        { dx, dy ->
                            x += dx
                            y += dy
                            if (down) slip += hypot(dx.toDouble(), dy.toDouble()) / 8
                            if (log.lastOrNull() != "move") log.add("move")
                        },
                        { on ->
                            down = on
                            log.add(if (on) "down" else "up")
                            if (on) downs.add(Triple(c.t, x / 8, y / 8))
                        },
                    )
            }
        }
        // Windows' own rule: the second press within half a second and at most two pixels away in each direction.
        fun twice(p: Play) =
            p.downs.size == 2 &&
                p.downs[1].first - p.downs[0].first <= 500 &&
                abs(p.downs[1].second - p.downs[0].second) <= 2 &&
                abs(p.downs[1].third - p.downs[0].third) <= 2
        val n = 400
        for ((how, shake) in
            listOf("a calm hand" to .5f, "a usual hand" to 1f, "a shaky hand" to 2f, "a very shaky hand" to 3f)) {
            fun part(old: Boolean, pad: Boolean) =
                (1..n).count { i ->
                    val q = Random(i.toLong())
                    val p = Play(i.toLong(), shake, old)
                    val c = p.c
                    c.run(300)
                    repeat(2) { k ->
                        if (pad) c.padDown() else c.clickDown()
                        c.run(60L + q.nextInt(130))
                        if (pad) c.padUp() else c.clickUp()
                        if (k == 0) c.run(70L + q.nextInt(150))
                    }
                    c.run(400)
                    twice(p) && !p.down
                }
            println(
                "  $how, before this: ${part(true, true)} of $n double taps on the round pad would have opened " +
                    "something"
            )
            val a = part(false, true)
            val b = part(false, false)
            check("$how: two taps on the round pad are a double click", a == n, "$a of $n")
            check("$how: and two taps on Click", b == n, "$b of $n")
            var far = 0.0
            for (i in 1..n) {
                val q = Random(i.toLong())
                val p = Play(i.toLong(), shake, false)
                p.c.run(200)
                p.c.clickDown()
                p.c.run(60L + q.nextInt(440))
                p.c.clickUp()
                p.c.run(300)
                far = max(far, p.slip)
            }
            check("$how: a slow click doesn't slip", far == 0.0, "$far px")
            fun drag(pad: Boolean): Pair<Int, Int> {
                var good = 0
                var stuck = 0
                for (i in 1..n) {
                    val p = Play(i.toLong(), shake, false)
                    val c = p.c
                    c.run(200)
                    if (pad) {
                        c.padDown()
                        c.run(110)
                        c.padUp()
                        c.run(130)
                        c.padDown()
                    } else c.clickDown()
                    c.run(320)
                    c.aim(.5f, .3f)
                    c.run(800)
                    c.aim(0f, 0f)
                    c.run(200)
                    if (pad) c.padUp() else c.clickUp()
                    c.run(500)
                    if (
                        p.log.joinToString(" ") == "down move up" &&
                            c.held == listOf(true, false) &&
                            hypot(p.x / 8.0, p.y / 8.0) > 80
                    )
                        good++
                    if (p.down) stuck++
                }
                return good to stuck
            }
            val (g1, s1) = drag(true)
            val (g2, s2) = drag(false)
            check("$how: tap, then hold and turn drags in one press", g1 == n && s1 == 0, "$g1 of $n, $s1 stuck")
            check("$how: and so does holding Click", g2 == n && s2 == 0, "$g2 of $n, $s2 stuck")
        }
        fun play(f: (Grip) -> Unit): String {
            val l = ArrayList<String>()
            val g =
                Grip(
                    object : Grip.Out {
                        override fun button(down: Boolean) {
                            l.add(if (down) "down" else "up")
                        }

                        override fun feel() {}

                        override fun held(on: Boolean) {
                            l.add(if (on) "held" else "free")
                        }
                    }
                )
            f(g)
            return l.joinToString(" ")
        }
        fun Grip.turn(from: Long, n: Int = 20): Boolean {
            var r = false
            for (i in 1..n) r = moved(1f, 0f, 0f, from + i * 8)
            return r
        }
        check(
            "one tap is one click",
            play {
                it.padDown(0)
                it.padUp(90)
                it.tick(400)
            } == "down up",
        )
        check(
            "holding the round pad only moves",
            play {
                it.padDown(0)
                it.turn(0)
                it.padUp(900)
                it.tick(2000)
            } == "",
        )
        check(
            "a hard turn follows at once",
            play { g ->
                g.padDown(0)
                check("before a tap would be over", g.turn(0, 4))
            } == "",
        )
        check(
            "resting makes it follow too",
            run {
                val g =
                    Grip(
                        object : Grip.Out {
                            override fun button(down: Boolean) {}

                            override fun feel() {}

                            override fun held(on: Boolean) {}
                        }
                    )
                g.padDown(0)
                !g.moved(.01f, 0f, 0f, 150) && g.moved(.01f, 0f, 0f, 230)
            },
        )
        for ((n2, f) in
            listOf<Pair<String, (Grip) -> Unit>>(
                "while dragging with the pad" to
                    { g ->
                        g.padDown(0)
                        g.padUp(80)
                        g.padDown(200)
                        g.turn(200)
                    },
                "while holding Click" to
                    { g ->
                        g.clickDown(0)
                        g.turn(0)
                    },
                "right after a tap" to
                    { g ->
                        g.padDown(0)
                        g.padUp(80)
                    },
                "in the middle of the second tap" to
                    { g ->
                        g.padDown(0)
                        g.padUp(80)
                        g.padDown(200)
                    },
            )) {
            val l = play { g ->
                f(g)
                g.cancel()
                g.tick(5000)
                check("$n2: nothing is left", !g.busy)
            }
            check(
                "losing the screen $n2 lets go",
                l.split(" ").let {
                    it.count { x -> x == "down" } == it.count { x -> x == "up" } &&
                        it.count { x -> x == "held" } == it.count { x -> x == "free" }
                },
                l,
            )
        }
        check(
            "Click while the pad is held",
            play {
                it.padDown(0)
                it.turn(0)
                it.clickDown(1000)
                it.turn(1000)
                it.clickUp(1900)
                it.turn(1900)
                it.padUp(3000)
                it.tick(9000)
            } == "down held free up",
        )
        check(
            "letting go of the pad first",
            play {
                it.padDown(0)
                it.turn(0)
                it.clickDown(1000)
                it.turn(1000)
                it.padUp(1500)
                it.clickUp(1900)
                it.tick(9000)
            } == "down held free up",
        )
        check(
            "Click right after a tap",
            play {
                it.padDown(0)
                it.padUp(80)
                it.clickDown(150)
                it.clickUp(220)
                it.tick(9000)
            } == "down up down up",
        )
    }

    /**
     * On a real Windows desktop, with the hand's shaking added: what a person does with a mouse, done with the Remote.
     */
    fun windows(dir: File, shots: File, send: (IntArray) -> Unit, monitor: Pair<Int, Int>) {
        fun cursor() = (fake("cursor") as JSONArray).let { it.getInt(0) to it.getInt(1) }
        fun all() = (fake("windows") as JSONArray).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        fun win(f: (JSONObject) -> Boolean): JSONObject? {
            var w: JSONObject? = null
            until(20000) {
                w = all().firstOrNull(f)
                w != null
            }
            return w
        }
        fun spot(id: Long, name: String): Pair<Int, Int>? {
            var r: Pair<Int, Int>? = null
            until(8000) {
                val l = fake("find", "id" to id, "name" to name) as? JSONArray ?: return@until false
                r =
                    (0 until l.length())
                        .map { l.getJSONObject(it) }
                        .filter {
                            // Not the same name in Explorer's tree on the left, which scrolls away under the pointer.
                            it.getInt("w") > 4 && it.getInt("x") > 80 + 165
                        }
                        .minByOrNull { it.getInt("w") * it.getInt("h") }
                        ?.let { it.getInt("x") + it.getInt("w") / 2 to it.getInt("y") + it.getInt("h") / 2 }
                r != null
            }
            return r
        }
        fun put(w: JSONObject, x: Int, y: Int, ww: Int, h: Int) {
            fake("put", "id" to w.getLong("id"), "x" to x, "y" to y, "w" to ww, "h" to h)
            Thread.sleep(900)
        }
        var seed = 1L
        val b = { on: Boolean -> send(intArrayOf(2, 0, if (on) 1 else 0)) }
        fun couch(shake: Float) =
            Couch(
                Hand(seed++, shake),
                false,
                { Thread.sleep(it) },
                { x, y -> send(intArrayOf(1, x shr 8 and 255, x and 255, y shr 8 and 255, y and 255)) },
                b,
            )

        /** Turns the phone until the pointer is there, by looking at it the way a person does. */
        fun Couch.lead(x: Int, y: Int, near: Int = 7): Boolean {
            var n = 0
            var ok = false
            repeat(900) {
                if (ok) return@repeat
                run(8) {
                    if (n++ % 4 == 0) {
                        val (cx, cy) = cursor()
                        val dx = x - cx
                        val dy = y - cy
                        val far = hypot(dx.toDouble(), dy.toDouble())
                        if (far <= near) {
                            aim(0f, 0f)
                            ok = true
                        } else {
                            val v = (far / 260).coerceIn(.12, 1.1)
                            aim((dx / far * v).toFloat(), (dy / far * v).toFloat().let { -it })
                        }
                    }
                }
            }
            aim(0f, 0f)
            return ok
        }
        fun at(p: Pair<Int, Int>) {
            fake("place", "x" to p.first, "y" to p.second)
            Thread.sleep(150)
        }
        val home =
            File(dir, "sofa").apply {
                deleteRecursively()
                mkdirs()
            }
        val inner = File(home, "Inner folder").apply { mkdirs() }
        File(home, "drag me.txt").writeText("x")
        File(home, "drag me too.txt").writeText("y")
        File(inner, "found it.txt").writeText("z")
        fun open(d: File): JSONObject? {
            ProcessBuilder("cmd", "/c", "start", "", "explorer.exe", d.path).start()
            return win { it.getString("title").contains(d.name) }
        }
        for ((k, shake) in listOf(1f, 1.6f, 2f).withIndex()) for (pad in listOf(true, false)) {
            val how =
                "${if (pad) "two taps on the round pad" else "two taps on Click"}, shaking " +
                    "${listOf("as usual", "more", "a lot")[k]}"
            val w = open(home)
            if (w == null) {
                check("a folder opened", false, fake("windows"))
                return
            }
            put(w, 80, 60, 820, 560)
            val p = spot(w.getLong("id"), "Inner folder")
            if (p == null) {
                check("the folder is on the screen", false)
                return
            }
            at(p)
            val c = couch(shake)
            c.run(200)
            if (k == 0 && pad) fake("screen", "path" to File(shots, "20-before.png").absolutePath)
            repeat(2) {
                if (pad) c.padDown() else c.clickDown()
                c.run(110)
                if (pad) c.padUp() else c.clickUp()
                c.run(130)
            }
            c.run(300)
            val inside =
                until(6000) {
                    all().any { it.getLong("id") == w.getLong("id") && it.getString("title").contains("Inner folder") }
                }
            check("$how: the folder opens", inside, all().map { it.getString("title") })
            if (!inside) fake("screen", "path" to File(shots, "20-$k-$pad.png").absolutePath)
            ProcessBuilder(
                    "powershell",
                    "-NoProfile",
                    "-Command",
                    "(New-Object -ComObject Shell.Application).Windows() | ForEach-Object { \$_.Quit() }",
                )
                .start()
                .waitFor()
            until(8000) { all().none { it.getLong("id") == w.getLong("id") } }
        }
        for ((name, pad) in listOf("drag me.txt" to true, "drag me too.txt" to false)) {
            val w = open(home) ?: break
            put(w, 80, 60, 820, 560)
            val from = spot(w.getLong("id"), name) ?: spot(w.getLong("id"), name.removeSuffix(".txt"))
            val to = spot(w.getLong("id"), "Inner folder")
            if (from == null || to == null) {
                check("both are on the screen", false, "$from $to")
                continue
            }
            at(from)
            val c = couch(1f)
            c.run(200)
            if (pad) {
                c.padDown()
                c.run(110)
                c.padUp()
                c.run(130)
                c.padDown()
            } else c.clickDown()
            c.run(320)
            val there = c.lead(to.first, to.second)
            c.run(350)
            fake("screen", "path" to File(shots, "21-drag-$pad.png").absolutePath)
            if (pad) c.padUp() else c.clickUp()
            c.run(300)
            check(
                "${if (pad) "tap, then hold the round pad" else "holding Click"}: a file is dragged into a folder",
                there && until(8000) { File(inner, name).exists() && !File(home, name).exists() },
                "$there ${home.list()?.toList()} ${inner.list()?.toList()}",
            )
            ProcessBuilder(
                    "powershell",
                    "-NoProfile",
                    "-Command",
                    "(New-Object -ComObject Shell.Application).Windows() | ForEach-Object { \$_.Quit() }",
                )
                .start()
                .waitFor()
            Thread.sleep(800)
        }
        // A window with words: selecting some of them, and moving the window by its title.
        val area =
            javax.swing.JTextArea("one two three four five six seven eight nine ten\n".repeat(12)).apply {
                font = java.awt.Font("Dialog", 0, 18)
            }
        val f = javax.swing.JFrame("Words to pick")
        javax.swing.SwingUtilities.invokeAndWait {
            f.add(javax.swing.JScrollPane(area))
            f.setSize(560, 360)
            f.setLocation(200, 160)
            f.isAlwaysOnTop = true
            f.isVisible = true
        }
        Thread.sleep(1200)
        val scale = f.graphicsConfiguration.defaultTransform.scaleX
        val o = area.locationOnScreen
        for (pad in listOf(true, false)) {
            javax.swing.SwingUtilities.invokeAndWait { area.select(0, 0) }
            at(((o.x + 40) * scale).toInt() to ((o.y + 14) * scale).toInt())
            val c = couch(1f)
            c.run(200)
            if (pad) {
                c.padDown()
                c.run(110)
                c.padUp()
                c.run(130)
                c.padDown()
            } else c.clickDown()
            c.run(320)
            c.lead(((o.x + 300) * scale).toInt(), ((o.y + 90) * scale).toInt(), 9)
            c.run(120)
            if (pad) c.padUp() else c.clickUp()
            c.run(200)
            check(
                "${if (pad) "tap and hold" else "holding Click"}: words are selected",
                until(3000) { (area.selectedText?.length ?: 0) > 40 },
                area.selectedText?.length,
            )
        }
        val was = f.location
        at(((was.x + 220) * scale).toInt() to ((was.y + 14) * scale).toInt())
        val c = couch(1f)
        c.run(200)
        c.clickDown()
        c.run(320)
        c.lead(((was.x + 420) * scale).toInt(), ((was.y + 134) * scale).toInt())
        c.run(150)
        c.clickUp()
        c.run(200)
        check(
            "holding Click on its title moves a window",
            until(3000) { f.location.let { it.x - was.x > 150 && it.y - was.y > 80 } },
            "$was ${f.location}",
        )
        val now = f.location
        at(((now.x + 300) * scale).toInt() to ((now.y + 200) * scale).toInt())
        val e = couch(1f)
        e.run(300)
        e.lead(monitor.first / 3, monitor.second - 200, 20)
        check("and afterwards nothing is held any more", f.location == now, f.location)
        javax.swing.SwingUtilities.invokeAndWait { f.dispose() }
    }
}
