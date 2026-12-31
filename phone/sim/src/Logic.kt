package com.urujlabs.linkwand.sim

import com.urujlabs.linkwand.core.*
import kotlin.math.*

/** Checks for the phone's own arithmetic. */
object Logic {
    fun run() {
        step("Typing") {
            fun play(vararg s: String): String {
                var pc = StringBuilder()
                var old = ""
                for (n in s) {
                    val d = Typed.step(old, n)
                    repeat(d.back) {
                        val e = pc.length
                        if (e > 0)
                            pc.setLength(e - if (e > 1 && Character.isSurrogatePair(pc[e - 2], pc[e - 1])) 2 else 1)
                    }
                    pc.append(d.text)
                    old = n
                }
                return pc.toString()
            }
            for (c in
                listOf(
                    listOf("h", "he", "hel", "help ", "help me"),
                    listOf("teh", "the "),
                    listOf("a", "a 😀", "a 😁", "a"),
                    listOf("kal milte", "kal milte hain", "kal"),
                    listOf("x😀y", "x😀", "x", ""),
                    listOf("abc", "aXc"),
                    listOf("नमस्", "नमस्ते"),
                )) check(
                "\"${c.last()}\" arrives the same",
                play(*c.toTypedArray()) == c.last(),
                play(*c.toTypedArray()),
            )
            check(
                "shortcuts",
                Vk.parse("Ctrl+Shift+T") == listOf(17, 16, 84) && Vk.parse("ctrl + +") == null ||
                    Vk.parse("Ctrl++") == listOf(17, 187),
            )
            check("not a key", Vk.parse("Ctrl+Banana") == null && Vk.parse("") == null)
            check(
                "every ready button works",
                (listOf("chrome", "explorer", "code", "winword", "powerpnt", "vlc", "teams", "?").flatMap {
                        Sets.forApp(it, "")
                    } + Sets.forApp("chrome", "x - YouTube"))
                    .all { it.valid() && (it.icon.isEmpty() || it.icon in com.urujlabs.linkwand.core.IconData.PATHS) },
            )
        }
        step("Fingers") {
            class Rec : Fingers.Out {
                val l = ArrayList<String>()

                override fun move(dx: Float, dy: Float, ms: Float) {
                    if (l.lastOrNull() != "move") l.add("move")
                }

                override fun button(b: Int, down: Boolean) {
                    l.add((if (down) "down" else "up") + b)
                }

                override fun scroll(dx: Float, dy: Float) {
                    if (l.lastOrNull() != "scroll") l.add("scroll")
                }

                override fun fling(vx: Float, vy: Float) {
                    l.add("fling")
                }

                override fun zoom(steps: Int) {
                    l.add(if (steps > 0) "in" else "out")
                }

                override fun swipe(dir: Char) {
                    l.add("swipe$dir")
                }

                override fun feel() {}
            }
            fun play(f: (Fingers) -> Unit): String {
                val r = Rec()
                val g = Fingers(r)
                f(g)
                return r.l.joinToString(" ")
            }
            fun Fingers.drag(n: Int, dx: Float, dy: Float, from: Long, spread: Float = 0f): Long {
                val xs = FloatArray(n) { 100f + 60 * it }
                val ys = FloatArray(n) { 200f }
                for (i in 0 until n) down(i, xs[i], ys[i], from + i)
                var t = from
                for (k in 1..12) {
                    t += 8
                    move(
                        IntArray(n) { it },
                        FloatArray(n) { xs[it] + dx * k / 12 + spread * (if (it == 0) -1 else 1) * k / 12 },
                        FloatArray(n) { ys[it] + dy * k / 12 },
                        t,
                    )
                }
                return t
            }
            check(
                "tap",
                play {
                    it.down(0, 50f, 50f, 0)
                    it.up(0, 80)
                    it.tick(300)
                } == "down0 up0",
            )
            check(
                "double tap",
                play {
                    it.down(0, 50f, 50f, 0)
                    it.up(0, 80)
                    it.down(0, 51f, 50f, 180)
                    it.up(0, 250)
                } == "down0 up0 down0 up0",
            )
            check(
                "tap and drag is one press",
                play {
                    it.down(0, 100f, 200f, 0)
                    it.up(0, 60)
                    val t = it.drag(1, 80f, 0f, 160)
                    it.up(0, t)
                } == "down0 move up0",
                play {
                    it.down(0, 100f, 200f, 0)
                    it.up(0, 60)
                    val t = it.drag(1, 80f, 0f, 160)
                    it.up(0, t)
                },
            )
            check(
                "move",
                play {
                    val t = it.drag(1, 80f, 30f, 0)
                    it.up(0, t)
                } == "move",
            )
            check(
                "rest, then drag",
                play {
                    it.down(0, 100f, 200f, 0)
                    it.tick(430)
                    it.move(intArrayOf(0), floatArrayOf(120f), floatArrayOf(200f), 500)
                    it.move(intArrayOf(0), floatArrayOf(140f), floatArrayOf(200f), 510)
                    it.up(0, 520)
                } == "down0 move up0",
            )
            check(
                "two finger tap",
                play {
                    it.down(0, 50f, 50f, 0)
                    it.down(1, 90f, 50f, 10)
                    it.up(0, 90)
                    it.up(1, 95)
                } == "down1 up1",
            )
            check(
                "two fingers scroll and glide",
                play {
                    val t = it.drag(2, 0f, 90f, 0)
                    it.up(0, t + 5)
                    it.up(1, t + 8)
                } == "scroll fling",
            )
            check(
                "pinch",
                play {
                        val t = it.drag(2, 0f, 0f, 0, 60f)
                        it.up(0, t)
                        it.up(1, t)
                    }
                    .split(" ")
                    .let { it.isNotEmpty() && it.all { x -> x == "in" } },
            )
            check(
                "three fingers up",
                play {
                    val t = it.drag(3, 0f, -90f, 0)
                    it.up(0, t)
                    it.up(1, t)
                    it.up(2, t)
                } == "swipeU",
            )
            check(
                "three finger tap",
                play {
                    for (i in 0..2) it.down(i, 50f * i, 50f, i * 5L)
                    for (i in 0..2) it.up(i, 100L + i)
                } == "down2 up2",
            )
            check(
                "the edge scrolls with one finger",
                play {
                    it.down(0, 380f, 100f, 0)
                    for (k in 1..10) it.move(intArrayOf(0), floatArrayOf(380f), floatArrayOf(100f + 9 * k), k * 8L)
                    it.up(0, 82)
                } == "scroll fling",
            )
            check(
                "a finger left behind doesn't jump the pointer",
                play {
                    val t = it.drag(2, 0f, 60f, 0)
                    it.up(0, t + 200)
                    it.move(intArrayOf(1), floatArrayOf(300f), floatArrayOf(100f), t + 210)
                    it.up(1, t + 220)
                } == "scroll",
            )
            check(
                "losing the screen lets go",
                play {
                    it.down(0, 100f, 200f, 0)
                    it.tick(430)
                    it.cancel()
                } == "down0 up0",
            )
        }
        fun play2(ms: Long, tap: Long): String {
            val l = ArrayList<String>()
            val g =
                Fingers(
                    object : Fingers.Out {
                        override fun move(dx: Float, dy: Float, ms: Float) {}

                        override fun button(b: Int, down: Boolean) {
                            l.add(if (down) "down" else "up")
                        }

                        override fun scroll(dx: Float, dy: Float) {}

                        override fun fling(vx: Float, vy: Float) {}

                        override fun zoom(steps: Int) {}

                        override fun swipe(dir: Char) {}

                        override fun feel() {}
                    }
                )
            g.tap = tap
            g.down(0, 50f, 50f, 0)
            g.up(0, ms)
            g.tick(ms + 300)
            return l.joinToString(" ")
        }
        step("Clicking and dragging while the phone itself points") { Hands.run() }
        step("The Pad: setting off from where the pointer is") { Setoff.run() }
        step("Pointer") {
            val p = Pointer()
            var x = 0
            repeat(100) { x += p.move(0.1f, 0f, 8f).first }
            check("slow and exact", abs(x / 8.0 - 10 * Pointer.gain(0.0125f)) < 0.2, "10 dp make ${x / 8} px")
            var f = 0
            repeat(12) { f += p.move(20f, 0f, 8f).first }
            check("a fast swipe crosses the screen", f / 8 in 1000..2200, "240 dp make ${f / 8} px")
            val g = Glide()
            g.start(1.5f)
            var t = 0
            var sum = 0
            while (g.moving && t < 10000) {
                sum += g.step(16f)
                t += 16
            }
            check("scrolling glides and stops", t in 600..2500 && sum in 200..900, "$sum in $t ms")
        }
        step("Tuning") {
            // What it did before there was anything to tune: the usual must feel exactly the same.
            fun was(v: Float) = 1.1f + 7f * (v / (v + 1.15f)).pow(1.5f)
            val r = kotlin.random.Random(3)
            val p = Pointer()
            var rx = 0f
            var ry = 0f
            var off = 0
            repeat(5000) {
                val dx = r.nextFloat() * 20 - 10
                val dy = r.nextFloat() * 20 - 10
                val ms = 4 + r.nextFloat() * 16
                val g = was(hypot(dx, dy) / ms) * 8
                rx += dx * g
                ry += dy * g
                val x = rx.toInt()
                val y = ry.toInt()
                rx -= x
                ry -= y
                if (p.move(dx, dy, ms) != x to y) off++
            }
            check("the usual feels as before, to the last eighth of a pixel", off == 0, off)
            fun far(p: Pointer, dp: Float, n: Int): Int {
                var x = 0
                repeat(n) { x += p.move(dp / n, 0f, 8f).first }
                repeat(400) { x += p.move(0f, 0f, 8f).first }
                return x / 8
            }
            val flat = Pointer(boost = 0f)
            val slow = far(flat, 100f, 200)
            val quick = far(flat, 100f, 5)
            check("no extra reach: only the distance counts", abs(slow - quick) <= 1, "$slow and $quick px")
            val u = far(Pointer(), 100f, 5)
            val more = far(Pointer(boost = 2f), 100f, 5)
            check("more reach goes further when quick", more > u * 1.5 && u > quick, "$quick, $u, $more px")
            var last = 0f
            var up = true
            for (i in 0..100) for (b in listOf(0f, .3f, .7f, 1f, 1.5f, 2f)) {
                if (Pointer.gain(i / 20f, b) <= 0f) up = false
            }
            for (b in listOf(.2f, 1f, 2f)) {
                last = 0f
                for (i in 0..100) {
                    val g = Pointer.gain(i / 20f, b)
                    if (g < last) up = false
                    last = g
                }
            }
            check("faster never means shorter", up)
            // A hand that shakes 8 times a second while it slides slowly to the right.
            fun shaky(st: Float): Pair<Double, Int> {
                val q = Pointer(steady = st)
                var x = 0
                var y = 0
                var lo = 0
                var hi = 0
                var prev = 0f
                for (i in 1..400) {
                    val w = 1.2f * sin(i * .008f * 2 * PI.toFloat() * 8)
                    val m = q.move(.12f, w - prev, 8f)
                    prev = w
                    x += m.first
                    y += m.second
                    if (i > 60) {
                        lo = min(lo, y)
                        hi = max(hi, y)
                    }
                }
                return (hi - lo) / 8.0 to x / 8
            }
            val a0 = shaky(0f)
            val a7 = shaky(.7f)
            val a1 = shaky(1f)
            check(
                "a shaking finger draws a calmer line",
                a7.first < a0.first * .75 && a1.first < a7.first,
                "${a0.first}, ${a7.first}, ${a1.first} px up and down",
            )
            check(
                "and still gets where it wants",
                abs(a7.second - a0.second) < a0.second * .1,
                "${a0.second} and ${a7.second} px",
            )
            for (st in listOf(.2f, .7f, 1f)) {
                val q = Pointer(steady = st)
                val e = far(q, 60f, 30)
                val w = far(Pointer(), 60f, 30)
                check("nothing of a slide is lost at $st", abs(e - w) <= 1, "$e of $w px")
            }
            fun lag(st: Float): Int {
                val q = Pointer(steady = st)
                var x = 0
                repeat(12) { x += q.move(10f, 0f, 8f).first }
                return x / 8
            }
            check(
                "a quick slide hardly waits",
                lag(1f) > lag(0f) * .9,
                "${lag(1f)} of ${lag(0f)} px when the finger stops",
            )
            fun turn(t: Tilt, w: Float, n: Int = 100): Int {
                repeat(60) { t.gravity(0f, 0f, 9.8f) }
                var x = 0
                repeat(n) { x += t.turn(0f, 0f, -w, .01f).first }
                return x / 8
            }
            check(
                "ignoring small movements",
                turn(Tilt(still = .05f), .04f) == 0 &&
                    turn(Tilt(), .04f) > 0 &&
                    turn(Tilt(still = 0f), .01f) > 0 &&
                    turn(Tilt(still = .05f), .6f) > turn(Tilt(), .6f) * .8,
                "${turn(Tilt(), .04f)} px as usual, ${turn(Tilt(still = .05f), .6f)} of ${turn(Tilt(), .6f)} px " +
                    "when really turning",
            )
            check("holding perfectly still with nothing ignored", turn(Tilt(still = 0f), 0f) == 0)
            fun wave(c: Float): Double {
                val t = Tilt(steady = c)
                repeat(60) { t.gravity(0f, 0f, 9.8f) }
                var y = 0
                var lo = 0
                var hi = 0
                for (i in 1..300) {
                    y += t.turn(.12f * sin(i * .01f * 2 * PI.toFloat() * 9), 0f, 0f, .01f).second
                    if (i > 60) {
                        lo = min(lo, y)
                        hi = max(hi, y)
                    }
                }
                return (hi - lo) / 8.0
            }
            check("a shaking hand too", wave(.7f) < wave(0f) * .6, "${wave(0f)} and ${wave(.7f)} px")
            check(
                "a longer tap counts when allowed",
                play2(300, 220) == "" && play2(300, 320) == "down up",
                play2(300, 320),
            )
            val of = { f: Feel -> { k: Knob -> f.of(k) } }
            check(
                "every name is found again, and nothing is out of range",
                Feel.entries.all { Feel.now(Knob.PAD, of(it)) == it && Feel.now(Knob.REMOTE, of(it)) == it } &&
                    Feel.entries.all { f -> Knob.entries.all { f.of(it) in it.lo..it.hi } },
            )
            check(
                "a moved slider is a mix of one's own",
                Feel.now(Knob.PAD) { if (it == Knob.SPEED) 1.02f else it.usual } == null,
            )
        }
        step("How it's held") {
            fun g(deg: Double, roll: Double = 0.0) =
                Triple(
                    (9.8 * sin(Math.toRadians(roll)) * sin(Math.toRadians(deg))).toFloat(),
                    (9.8 * sin(Math.toRadians(deg)) * cos(Math.toRadians(roll))).toFloat(),
                    (9.8 * cos(Math.toRadians(deg))).toFloat(),
                )
            var clock = 0L
            val r = java.util.Random(5)

            /**
             * Moves from one tilt to another in [ms] and answers what it decided on the way. The hand sways by [sway]
             * degrees, slowly and with some trembling; a table doesn't.
             */
            fun Posture.go(
                from: Double,
                to: Double,
                ms: Long,
                sway: Double = 0.0,
                wide: Double = 0.0,
                hz: Double = .13,
                touch: Long = 0,
            ): List<Hold> {
                val out = ArrayList<Hold>()
                val a = r.nextDouble() * 6
                val b = r.nextDouble() * 6
                var t = 0L
                while (t < ms) {
                    t += 66
                    clock += 66
                    if (touch > 0 && t % touch < 66) touched(clock)
                    val d =
                        from +
                            (to - from) * t / ms +
                            wide * sin(t / 1000.0 * 6.28 * hz + a) +
                            sway * (.6 * sin(t / 1000.0 * 6.28 * 1.7 + b) + .3 * r.nextGaussian())
                    val (x, y, z) = g(d.coerceIn(0.0, 179.0), sway * 2 * sin(t / 1000.0 * 6.28 * .21 + b))
                    val k = 1 + sway * .008 * r.nextGaussian().toFloat()
                    feel(x * k.toFloat(), y * k.toFloat(), z * k.toFloat(), clock)?.let { out.add(it) }
                }
                return out
            }
            val p = Posture()
            p.go(2.0, 2.0, 1500)
            check("lying on the desk at the start", p.now == Hold.FLAT)
            check("picked up", p.go(2.0, 42.0, 700) + p.go(42.0, 42.0, 2500, 1.0) == listOf(Hold.LEAN), p.now)
            check(
                "raised to the monitor",
                p.go(42.0, 90.0, 800) + p.go(90.0, 90.0, 2500, 1.2) == listOf(Hold.UP),
                p.now,
            )
            check("lowered again", p.go(90.0, 40.0, 800) + p.go(40.0, 40.0, 2500, 1.0) == listOf(Hold.LEAN), p.now)
            check(
                "put down on a cushion that isn't level",
                p.go(40.0, 8.0, 900) + p.go(8.0, 8.0, 2500, .05) == listOf(Hold.FLAT),
                p.now,
            )
            fun flips(start: Double, f: Posture.() -> List<Hold>): Int {
                var n = 0
                for (k in 1..60) {
                    val q = Posture()
                    q.go(start, start, 1500, .8)
                    n += q.f().size
                }
                return n
            }
            flips(38.0) { go(38.0, 38.0, 300_000, 1.5, 14.0) }
                .let { check("five minutes on the sofa, 60 times: it never switches", it == 0, it) }
            flips(20.0) { go(20.0, 20.0, 300_000, 1.5, 9.0) }
                .let { check("holding it nearly flat in the hand", it == 0, it) }
            flips(45.0) { go(45.0, 45.0, 120_000, 4.0, 13.0, 1.9) }.let { check("walking about", it == 0, it) }
            flips(50.0) { go(50.0, 88.0, 12_000, 1.0) + go(88.0, 88.0, 120_000, 1.0, 5.0) }
                .let { check("ending up upright in bed isn't pointing at the monitor", it == 0, it) }
            flips(40.0) { go(40.0, 85.0, 400, 1.0) + go(85.0, 40.0, 400, 1.0) + go(40.0, 40.0, 5000, 1.0) }
                .let { check("a short wave changes nothing", it == 0, it) }
            flips(40.0) { go(40.0, 5.0, 600, .5, touch = 200) + go(5.0, 5.0, 8000, .0, touch = 400) }
                .let { check("nothing switches under a finger", it == 0, it) }
            run {
                val q = Posture()
                q.go(40.0, 40.0, 1500, .8)
                q.touched(clock)
                val none = q.go(5.0, 5.0, 2400).isEmpty()
                check("nor for a while after it, and then it does", none && q.go(5.0, 5.0, 1500) == listOf(Hold.FLAT))
            }
            // Laid down on a phone whose gravity creeps up to the truth: how long until the Pad is there, from the
            // moment it lies.
            fun creep(late: Double): Long {
                val q = Posture()
                q.go(39.0, 39.0, 2000, .5)
                val t0 = clock
                var g = 39.0
                for (k in 1..200) {
                    clock += 66
                    g += (3.0 - g) * (1 - exp(-66 / late))
                    val a = g * PI / 180
                    if (q.feel(0f, (9.8 * sin(a)).toFloat(), (9.8 * cos(a)).toFloat(), clock) == Hold.FLAT)
                        return clock - t0
                }
                return -1
            }
            listOf(1.0, 150.0, 300.0, 600.0)
                .associateWith { creep(it) }
                .let { m ->
                    check(
                        "laid down, the Pad comes soon, also where gravity creeps",
                        m[1.0]!! in 1..1000 && m[150.0]!! in 1..1300 && m[300.0]!! in 1..1700 && m[600.0]!! in 1..2600,
                        m.entries.joinToString { "${it.key.toInt()} ms late: ${it.value} ms" },
                    )
                }
            flips(12.0) { go(12.0, 12.0, 300_000, 1.5, 5.0) }
                .let { check("five minutes nearly level in the hand, 60 times: it stays", it == 0, it) }
            for ((n, f) in
                listOf<Pair<String, Posture.() -> List<Hold>>>(
                    "put down" to { go(38.0, 3.0, 800, 1.0) + go(3.0, 3.0, 2500) },
                    "raised" to { go(38.0, 90.0, 900, 1.0) + go(90.0, 90.0, 2500, 1.5) },
                )) flips(38.0, f).let { check("a real change still counts, $n 60 times", it == 60, it) }
        }
        step("Codes in messages") {
            val yes =
                listOf(
                    "123456 is your verification code" to "123456",
                    "Your OTP is 4821. Valid for 10 minutes." to "4821",
                    "Use 481 920 to sign in. This code expires in 5 minutes" to "481920",
                    "G-553311 is your verification code." to "553311",
                    "<#> 771204 is the OTP for txn of Rs. 1,499.00 at SHOP on card ending 9921. Call 18001234 if " +
                        "not you" to "771204",
                    "Dein Sicherheitscode lautet: 90817" to "90817",
                    "Votre code est 123-456" to "123456",
                    "Ваш код: 5512" to "5512",
                    "您的验证码是 332211，请勿泄露" to "332211",
                    "認証コード：554433" to "554433",
                    "인증번호 [998877] 입력" to "998877",
                    "आपका ओटीपी 654321 है" to "654321",
                    "Your login code: X7K9Q2" to "X7K9Q2",
                    "One-time password: 20264411" to "20264411",
                    "Code 2048 is for your parcel box" to "2048",
                    "OTP for order 5521198 is 330044" to "330044",
                )
            val no =
                listOf(
                    "Meet me at 1830 by gate 12",
                    "Your bill of Rs 4500 is due",
                    "Rs. 25000 debited from a/c XX1234. PIN changes are free",
                    "Call 98300123 for details",
                    "Use code SAVE20 for a discount",
                    "See you in 2026, the code for the party comes later",
                    "The code review is at 14:30",
                    "Room 4012",
                    "Order 5521198 has shipped",
                    "",
                    "code",
                    "Your code is on its way",
                    "Score 120-118 in overtime",
                )
            for ((t, c) in yes) check("found in: ${t.take(44)}", Codes.find(t) == c, Codes.find(t))
            for (t in no) check("none in: ${t.take(44)}", Codes.find(t) == null, Codes.find(t))
            val r = kotlin.random.Random(9)
            val bits = "code otp 123456 4821 Rs. 12:30 +91 ends in 881-223 A7B9C2 验证码 \n , . : / 2026".split(" ")
            val t = System.nanoTime()
            repeat(20000) { Codes.find((1..r.nextInt(1, 40)).joinToString(" ") { bits.random(r) }) }
            val us = (System.nanoTime() - t) / 20_000_000
            check("20000 jumbled messages, quickly", us < 500, "$us us each")
            val u = System.nanoTime()
            Codes.find("code " + "1 ".repeat(400_000))
            Codes.find("code " + "A1".repeat(400_000))
            check("a huge one doesn't hold it up", System.nanoTime() - u < 200_000_000)
        }
        step("The clipboard's switches") {
            val r = kotlin.random.Random(5)
            var bad = 0
            repeat(4000) {
                var a = com.urujlabs.linkwand.link.Share()
                var b = com.urujlabs.linkwand.link.Share()
                val skew = r.nextLong(-9000, 9000)
                repeat(14) { i ->
                    when (r.nextInt(4)) {
                        0 -> a = a.turn(pc = r.nextBoolean(), now = 1_000_000L + i * 50)
                        1 -> b = b.turn(pc = r.nextBoolean(), now = 1_000_000L + i * 50 + skew)
                        2 -> b = b.turn(phone = r.nextBoolean(), now = 1_000_000L + i * 50 + skew)
                        else -> {
                            val x = a.merge(b)
                            b = b.merge(a)
                            a = x
                            if (a != b) bad++
                        }
                    }
                }
                val x = a.merge(b)
                b = b.merge(a)
                a = x
                val t = a.turn(pc = !a.toPc, now = 5)
                if (a != b || b.merge(t) != t || t.merge(b) != t) bad++
            }
            check("both devices always agree, and a turn while connected always counts", bad == 0, bad)
            val s = com.urujlabs.linkwand.link.Share(toPc = false, pcAt = 77)
            check(
                "they survive being written down",
                com.urujlabs.linkwand.link.Share.of(org.json.JSONObject(s.json().toString())) == s,
            )
            check(
                "a missing half is nothing",
                com.urujlabs.linkwand.link.Share.of(org.json.JSONObject("{\"pc\":true}")) == null,
            )
        }
        step("Tilt") {
            fun sweep(gx: Float, gy: Float, gz: Float, w: Triple<Float, Float, Float>): Pair<Int, Int> {
                val t = Tilt()
                repeat(60) { t.gravity(gx, gy, gz) }
                var x = 0
                var y = 0
                repeat(50) {
                    val m = t.turn(w.first, w.second, w.third, 0.01f)
                    x += m.first
                    y += m.second
                }
                return x / 8 to y / 8
            }
            val a = sweep(0f, 0f, 9.8f, Triple(0f, 0f, -0.6f))
            check("turning right goes right", a.first > 100 && abs(a.second) < 5, a)
            val b = sweep(0f, 0f, 9.8f, Triple(0.6f, 0f, 0f))
            check("lifting the top goes up", b.second < -100 && abs(b.first) < 5, b)
            val c = sweep(0f, 9.8f, 0f, Triple(0f, -0.6f, 0f))
            check("also when held upright", c.first > 100 && abs(c.second) < 5, c)
            val d = sweep(0f, 6.9f, 6.9f, Triple(0f, -0.42f, -0.42f))
            check("and half way", d.first > 100 && abs(d.second) < 5, d)
            val e = sweep(0f, 0f, 9.8f, Triple(0.008f, 0.008f, 0.008f))
            check("a still hand keeps it still", e == 0 to 0, e)
        }
    }
}
