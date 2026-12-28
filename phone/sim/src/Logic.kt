package com.uruj.sidekick.sim

import com.uruj.sidekick.core.*
import kotlin.math.*

/** Checks for the phone's own arithmetic. */
object Logic {
    fun run() {
        step("Typing") {
            fun play(vararg s: String): String { var pc = StringBuilder(); var old = ""; for (n in s) { val d = Typed.step(old, n); repeat(d.back) { val e = pc.length; if (e > 0) pc.setLength(e - if (e > 1 && Character.isSurrogatePair(pc[e - 2], pc[e - 1])) 2 else 1) }; pc.append(d.text); old = n }; return pc.toString() }
            for (c in listOf(listOf("h", "he", "hel", "help ", "help me"), listOf("teh", "the "), listOf("a", "a 😀", "a 😁", "a"), listOf("kal milte", "kal milte hain", "kal"), listOf("x😀y", "x😀", "x", ""), listOf("abc", "aXc"), listOf("नमस्", "नमस्ते"))) check("\"${c.last()}\" arrives the same", play(*c.toTypedArray()) == c.last(), play(*c.toTypedArray()))
            check("shortcuts", Vk.parse("Ctrl+Shift+T") == listOf(17, 16, 84) && Vk.parse("ctrl + +") == null || Vk.parse("Ctrl++") == listOf(17, 187)); check("not a key", Vk.parse("Ctrl+Banana") == null && Vk.parse("") == null); check("every ready button works", (listOf("chrome", "explorer", "code", "winword", "powerpnt", "vlc", "teams", "?").flatMap { Sets.forApp(it, "") } + Sets.forApp("chrome", "x - YouTube")).all { it.valid() && (it.icon.isEmpty() || it.icon in com.uruj.sidekick.core.IconData.PATHS) })
        }
        step("Fingers") {
            class Rec : Fingers.Out { val l = ArrayList<String>(); override fun move(dx: Float, dy: Float, ms: Float) { if (l.lastOrNull() != "move") l.add("move") }; override fun button(b: Int, down: Boolean) { l.add((if (down) "down" else "up") + b) }; override fun scroll(dx: Float, dy: Float) { if (l.lastOrNull() != "scroll") l.add("scroll") }; override fun fling(vx: Float, vy: Float) { l.add("fling") }; override fun zoom(steps: Int) { l.add(if (steps > 0) "in" else "out") }; override fun swipe(dir: Char) { l.add("swipe$dir") }; override fun feel() {} }
            fun play(f: (Fingers) -> Unit): String { val r = Rec(); val g = Fingers(r); f(g); return r.l.joinToString(" ") }
            fun Fingers.drag(n: Int, dx: Float, dy: Float, from: Long, spread: Float = 0f): Long { val xs = FloatArray(n) { 100f + 60 * it }; val ys = FloatArray(n) { 200f }; for (i in 0 until n) down(i, xs[i], ys[i], from + i); var t = from; for (k in 1..12) { t += 8; move(IntArray(n) { it }, FloatArray(n) { xs[it] + dx * k / 12 + spread * (if (it == 0) -1 else 1) * k / 12 }, FloatArray(n) { ys[it] + dy * k / 12 }, t) }; return t }
            check("tap", play { it.down(0, 50f, 50f, 0); it.up(0, 80); it.tick(300) } == "down0 up0"); check("double tap", play { it.down(0, 50f, 50f, 0); it.up(0, 80); it.down(0, 51f, 50f, 180); it.up(0, 250) } == "down0 up0 down0 up0")
            check("tap and drag is one press", play { it.down(0, 100f, 200f, 0); it.up(0, 60); val t = it.drag(1, 80f, 0f, 160); it.up(0, t) } == "down0 move up0", play { it.down(0, 100f, 200f, 0); it.up(0, 60); val t = it.drag(1, 80f, 0f, 160); it.up(0, t) }); check("move", play { val t = it.drag(1, 80f, 30f, 0); it.up(0, t) } == "move")
            check("rest, then drag", play { it.down(0, 100f, 200f, 0); it.tick(430); it.move(intArrayOf(0), floatArrayOf(120f), floatArrayOf(200f), 500); it.move(intArrayOf(0), floatArrayOf(140f), floatArrayOf(200f), 510); it.up(0, 520) } == "down0 move up0"); check("two finger tap", play { it.down(0, 50f, 50f, 0); it.down(1, 90f, 50f, 10); it.up(0, 90); it.up(1, 95) } == "down1 up1")
            check("two fingers scroll and glide", play { val t = it.drag(2, 0f, 90f, 0); it.up(0, t + 5); it.up(1, t + 8) } == "scroll fling"); check("pinch", play { val t = it.drag(2, 0f, 0f, 0, 60f); it.up(0, t); it.up(1, t) }.split(" ").let { it.isNotEmpty() && it.all { x -> x == "in" } }); check("three fingers up", play { val t = it.drag(3, 0f, -90f, 0); it.up(0, t); it.up(1, t); it.up(2, t) } == "swipeU"); check("three finger tap", play { for (i in 0..2) it.down(i, 50f * i, 50f, i * 5L); for (i in 0..2) it.up(i, 100L + i) } == "down2 up2")
            check("the edge scrolls with one finger", play { it.down(0, 380f, 100f, 0); for (k in 1..10) it.move(intArrayOf(0), floatArrayOf(380f), floatArrayOf(100f + 9 * k), k * 8L); it.up(0, 82) } == "scroll fling"); check("a finger left behind doesn't jump the pointer", play { val t = it.drag(2, 0f, 60f, 0); it.up(0, t + 200); it.move(intArrayOf(1), floatArrayOf(300f), floatArrayOf(100f), t + 210); it.up(1, t + 220) } == "scroll"); check("losing the screen lets go", play { it.down(0, 100f, 200f, 0); it.tick(430); it.cancel() } == "down0 up0")
        }
        step("Pointer") {
            val p = Pointer(); var x = 0; repeat(100) { x += p.move(0.1f, 0f, 8f).first }; check("slow and exact", abs(x / 8.0 - 10 * Pointer.gain(0.0125f)) < 0.2, "10 dp make ${x / 8} px"); var f = 0; repeat(12) { f += p.move(20f, 0f, 8f).first }; check("a fast swipe crosses the screen", f / 8 in 1000..2200, "240 dp make ${f / 8} px")
            val g = Glide(); g.start(1.5f); var t = 0; var sum = 0; while (g.moving && t < 10000) { sum += g.step(16f); t += 16 }; check("scrolling glides and stops", t in 600..2500 && sum in 200..900, "$sum in $t ms")
        }
        step("How it's held") {
            fun g(deg: Double, roll: Double = 0.0) = Triple((9.8 * sin(Math.toRadians(roll)) * sin(Math.toRadians(deg))).toFloat(), (9.8 * sin(Math.toRadians(deg)) * cos(Math.toRadians(roll))).toFloat(), (9.8 * cos(Math.toRadians(deg))).toFloat())
            fun settle(p: Posture, d: Double, from: Long): Hold? { val (x, y, z) = g(d); for (i in 0..20) p.feel(x, y, z, from + i * 60); return p.now }
            val p = Posture(); check("flat on the desk", settle(p, 2.0, 0) == Hold.FLAT); check("in the hand", settle(p, 40.0, 5000) == Hold.LEAN); check("held up like a camera", settle(p, 88.0, 10000) == Hold.UP); check("lying back, screen above", settle(p, 120.0, 15000) == Hold.LEAN); check("a thick case or a slanted desk is still flat", settle(p, 8.0, 20000) == Hold.FLAT)
            var flips = 0; val q = Posture(); settle(q, 40.0, 0); for (i in 0..200) { val (x, y, z) = g(if (i / 4 % 2 == 0) 40.0 else 85.0); if (q.feel(x, y, z, 5000L + i * 60) != null) flips++ }; check("waving it around changes nothing", flips == 0, flips)
        }
        step("The clipboard's switches") {
            val r = kotlin.random.Random(5); var bad = 0; repeat(4000) { var a = com.uruj.sidekick.link.Share(); var b = com.uruj.sidekick.link.Share(); val skew = r.nextLong(-9000, 9000)
                repeat(14) { i -> when (r.nextInt(4)) { 0 -> a = a.turn(pc = r.nextBoolean(), now = 1_000_000L + i * 50); 1 -> b = b.turn(pc = r.nextBoolean(), now = 1_000_000L + i * 50 + skew); 2 -> b = b.turn(phone = r.nextBoolean(), now = 1_000_000L + i * 50 + skew); else -> { val x = a.merge(b); b = b.merge(a); a = x; if (a != b) bad++ } } }
                val x = a.merge(b); b = b.merge(a); a = x; val t = a.turn(pc = !a.toPc, now = 5); if (a != b || b.merge(t) != t || t.merge(b) != t) bad++ }
            check("both devices always agree, and a turn while connected always counts", bad == 0, bad); val s = com.uruj.sidekick.link.Share(toPc = false, pcAt = 77); check("they survive being written down", com.uruj.sidekick.link.Share.of(org.json.JSONObject(s.json().toString())) == s); check("a missing half is nothing", com.uruj.sidekick.link.Share.of(org.json.JSONObject("{\"pc\":true}")) == null)
        }
        step("Tilt") {
            fun sweep(gx: Float, gy: Float, gz: Float, w: Triple<Float, Float, Float>): Pair<Int, Int> { val t = Tilt(); repeat(60) { t.gravity(gx, gy, gz) }; var x = 0; var y = 0; repeat(50) { val m = t.turn(w.first, w.second, w.third, 0.01f); x += m.first; y += m.second }; return x / 8 to y / 8 }
            val a = sweep(0f, 0f, 9.8f, Triple(0f, 0f, -0.6f)); check("turning right goes right", a.first > 100 && abs(a.second) < 5, a); val b = sweep(0f, 0f, 9.8f, Triple(0.6f, 0f, 0f)); check("lifting the top goes up", b.second < -100 && abs(b.first) < 5, b)
            val c = sweep(0f, 9.8f, 0f, Triple(0f, -0.6f, 0f)); check("also when held upright", c.first > 100 && abs(c.second) < 5, c); val d = sweep(0f, 6.9f, 6.9f, Triple(0f, -0.42f, -0.42f)); check("and half way", d.first > 100 && abs(d.second) < 5, d); val e = sweep(0f, 0f, 9.8f, Triple(0.008f, 0.008f, 0.008f)); check("a still hand keeps it still", e == 0 to 0, e)
        }
    }
}
