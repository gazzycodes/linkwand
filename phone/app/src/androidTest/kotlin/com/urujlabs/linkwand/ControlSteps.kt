package com.urujlabs.linkwand

import android.app.UiAutomation
import android.content.*
import android.graphics.*
import android.os.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import org.json.*

// The pad, the keys and the remote.

fun Hands.control() {
    open("control")
    check("the trackpad opens", sees("Right click"))
    fake("front", "app" to JSONObject(mapOf("app" to "Browser", "exe" to "chrome", "title" to "x")))
    check(
        "its buttons follow the PC's app",
        sees("New tab", "Reload", "Close tab", ms = 5000),
        texts().joinToString("|").take(300),
    )
    shot("10-pad")
    val r = box(find("Right click")!!)
    val top = r.top
    val x = 300f
    val y = top * .5f
    log(true)
    slide(1, x, y, 300f, 120f)
    check("one finger moves the pointer", until { "Move" in log() })
    log(true)
    touch(x, y)
    check("a tap clicks", until { log().let { "Button(0, true)" in it && "Button(0, false)" in it } })
    SystemClock.sleep(500)
    log(true)
    slide(2, x, y, 0f, -350f)
    check("two fingers scroll", until { "Wheel" in log() })
    SystemClock.sleep(1500)
    log(true)
    val t = SystemClock.uptimeMillis()
    val a = PointF(x, y)
    val b = PointF(x + 170, y)
    ev(t, 0, listOf(a))
    ev(t, 5 or (1 shl 8), listOf(a, b))
    SystemClock.sleep(40)
    ev(t, 6 or (1 shl 8), listOf(a, b))
    ev(t, 1, listOf(a))
    check("a tap with two is a right click", until { "Button(1, true)" in log() })
    SystemClock.sleep(500)
    log(true)
    slide(3, x - 100, y + 200, 0f, -420f, gap = 170f)
    check(
        "three fingers up shows all windows",
        until { log().let { "Key(91" in it && "Key(9," in it } },
        log().take(200),
    )
    log(true)
    tap("Right click")
    check("and there is a plain button", until { "Button(1, true)" in log() })
    // One finger already moving, one more small move, and how long until the PC has it. Asking the PC takes
    // time too, so that is measured on its own.
    val t1 = SystemClock.uptimeMillis()
    ev(t1, 0, listOf(a))
    for (k in 1..6) {
        SystemClock.sleep(8)
        ev(t1, 2, listOf(PointF(a.x + 12 * k, a.y)))
    }
    SystemClock.sleep(200)
    val l = ArrayList<Long>()
    val q = ArrayList<Long>()
    repeat(15) { k ->
        log(true)
        var s = System.nanoTime()
        log()
        q += (System.nanoTime() - s) / 1_000_000
        s = System.nanoTime()
        ev(t1, 2, listOf(PointF(a.x + 72 + 14 * (k + 1), a.y)))
        while (System.nanoTime() - s < 1_500_000_000) if ("Move" in log()) {
            l += (System.nanoTime() - s) / 1_000_000
            break
        }
    }
    ev(t1, 1, listOf(a))
    l.sort()
    q.sort()
    check(
        "the pointer answers quickly",
        l.size >= 13 && l[l.size / 2] - q[q.size / 2] < 60,
        "middle ${l.getOrNull(l.size / 2)} ms, and asking alone takes ${q[q.size / 2]} ms",
    )
    SystemClock.sleep(600)
    // The same again by the clock, so that slow asking can't hide or fake anything: when the finger moved here,
    // when the move arrived there. The two clocks are lined up by the quickest of many questions.
    var good3 = 0
    var round = 0
    // Such a bad time can last longer than the whole test may, so there's an end to waiting for it.
    val enough = SystemClock.uptimeMillis() + 480_000
    while (good3 < 3 && round < 30 && SystemClock.uptimeMillis() < enough) {
        round++
        var best = Long.MAX_VALUE
        var off = 0L
        // The emulator's way to this computer sometimes takes 250 or 500 ms for minutes. Clocks lined up then
        // are worth nothing, so wait for a quick answer.
        val end = SystemClock.uptimeMillis() + 60_000
        var asked = 0
        while (asked++ < 60 || best > 20_000 && SystemClock.uptimeMillis() < end) {
            val s = System.currentTimeMillis() * 1000 + 500
            val n0 = System.nanoTime()
            val there = (fake("now") as Number).toLong()
            val took = (System.nanoTime() - n0) / 1000
            if (took < best) {
                best = took
                off = there - (s + took / 2)
            }
        }
        val t2 = SystemClock.uptimeMillis()
        ev(t2, 0, listOf(a))
        for (k in 1..6) {
            SystemClock.sleep(8)
            ev(t2, 2, listOf(PointF(a.x + 12 * k, a.y)))
        }
        SystemClock.sleep(700)
        log(true)
        val sent = ArrayList<Long>()
        repeat(30) { k ->
            sent += System.currentTimeMillis() * 1000 + 500 + off
            ev(t2, 2, listOf(PointF(a.x + 72 + 10 * (k + 1), a.y)))
            SystemClock.sleep(110)
        }
        SystemClock.sleep(1500)
        val got =
            JSONArray(log())
                .let { j -> (0 until j.length()).map { j.getJSONObject(it) } }
                .filter { "Move" in it.optString("input") }
                .map { it.getLong("us") }
        ev(t2, 1, listOf(a))
        val d = sent.mapNotNull { s -> got.firstOrNull { it >= s - best / 2 - 1000 }?.let { (it - s) / 1000 } }.sorted()
        val what =
            if (d.isEmpty()) "nothing arrived"
            else
                "middle ${d[15.coerceAtMost(d.size - 1)]} ms, slowest in ten ${d[d.size * 9 / 10]} ms, " +
                    "worst ${d.last()} ms, ${got.size} of 30 arrived, clocks within ${best / 2000.0} ms"
        if (best > 20_000) say("        round $round doesn't count, the two clocks couldn't be lined up: $what")
        else {
            good3++
            check("by the clock the pointer is quick, round $round", d.size == 30 && d[15] in -10..60, what)
        }
        SystemClock.sleep(600)
    }
    if (good3 < 3) {
        say("        only $good3 of 3 rounds could be measured by the clock on this machine")
        check("at least one round with clocks lined up", good3 > 0, good3)
    }
    tap("Type")
    SystemClock.sleep(1200)
    shot("11-typing")
    log(true)
    sh("input text hello")
    check(
        "typing",
        until {
            Regex("Text\\(\\\\\"(.*?)\\\\\"\\)").findAll(log()).joinToString("") { it.groupValues[1] } == "hello"
        },
        log().take(300),
    )
    log(true)
    sh("input keyevent 67")
    check("backspace", until { "Key(8," in log() })
    tap("Ctrl")
    log(true)
    sh("input text c")
    check("Ctrl and C", until { "Key(67, true)" in log() }, log().take(200))
    back()
    check("back closes only the typing", sees("Pad") && find("Ctrl") == null)
    ui.setRotation(UiAutomation.ROTATION_FREEZE_90)
    SystemClock.sleep(1500)
    check("sideways it still has everything", sees("Click") && sees("Right click") && sees("Type"))
    shot("12-side")
    tap("Remote")
    SystemClock.sleep(600)
    shot("13-side-remote")
    ui.setRotation(UiAutomation.ROTATION_FREEZE_0)
    SystemClock.sleep(1500)
    fake(
        "media",
        "media" to
            JSONObject(
                mapOf(
                    "title" to "Night drive",
                    "artist" to "Some band",
                    "playing" to true,
                    "vol" to 40,
                    "mute" to false,
                )
            ),
    )
    check("what plays is shown", has("Night drive"))
    shot("14-remote")
    log(true)
    tap("Next")
    check("next", until { "Key(176" in log() }, log().take(200))
    log(true)
    find("Volume")!!.let { box(it) }.let { touch(it.left + it.width() * .8f, it.exactCenterY()) }
    check("volume", until { "volume" in log() })
    pc("pause", "on" to true)
    check("Pause on the PC stops it", has("Paused"))
    log(true)
    tap("Next")
    SystemClock.sleep(800)
    check("nothing gets through", "Key" !in log())
    shot("15-paused")
    pc("pause", "on" to false)
    check("and it comes back", until { find("Paused on the PC") == null })
    ui.setRotation(UiAutomation.ROTATION_UNFREEZE)
    back()
}

fun Hands.settingOff() {
    open("control")
    check("the trackpad opens", sees("Tune"))
    val d = targetContext.resources.displayMetrics
    val u = d.density
    val x0 = d.widthPixels * .4f
    val y0 = d.heightPixels * .4f

    /**
     * Down, a short rest, then this many dp a second for so long, in this direction: what the PC gets, in pixels along
     * the way.
     */
    fun go(v: Float, ms: Int, a: Double): List<Double> {
        log(true)
        val t = SystemClock.uptimeMillis()
        ev(t, 0, listOf(PointF(x0, y0)), t)
        var p = PointF(x0, y0)
        for (k in 1..(ms / 8)) {
            SystemClock.sleep(7)
            val w = max(0, k * 8 - 40) * v / 1000 * u
            p = PointF(x0 + (cos(a) * w).toFloat(), y0 + (sin(a) * w).toFloat())
            ev(t, 2, listOf(p), t + 8L * k)
        }
        ev(t, 1, listOf(p), t + ms + 8L)
        SystemClock.sleep(700)
        return Regex("Move\\((-?\\d+), (-?\\d+)\\)")
            .findAll(log())
            .map { (it.groupValues[1].toInt() * cos(a) + it.groupValues[2].toInt() * sin(a)) / 8 }
            .toList()
    }
    for ((name, v) in listOf("slowly" to 40f, "at medium speed" to 250f, "fast" to 700f)) {
        val l = (0..7).map { go(v, 420, it * PI / 4) }
        val full = l.map { it.takeLast(8).average() }
        val worst = l.maxOf { it.firstOrNull() ?: 99.0 }
        val leap =
            l.indices.maxOf { i ->
                (listOf(0.0) + l[i]).zipWithNext { p, q -> q - p }.max() / full[i].coerceAtLeast(1.0)
            }
        check(
            "$name in eight directions: it sets off from the spot, without a skip",
            l.all { it.isNotEmpty() } && worst <= max(1.0, full.average() * .3) && leap < .5,
            "first step %.2f px at most, a full one %.1f, the longest growth %.2f of that"
                .format(worst, full.average(), leap),
        )
    }

    /**
     * A touch every 8 ms, like a screen. [busy] is a while in which the phone hears nothing and then gets all of it at
     * once.
     */
    fun creep(v: Float, ms: Int, a: Double, busy: IntRange = IntRange.EMPTY): Double {
        log(true)
        val t = SystemClock.uptimeMillis()
        ev(t, 0, listOf(PointF(x0, y0)), t)
        var p = PointF(x0, y0)
        var told = 0L
        fun at(k: Long): PointF {
            val w = max(0L, k - 40) * v / 1000 * u
            return PointF(x0 + (cos(a) * w).toFloat(), y0 + (sin(a) * w).toFloat())
        }
        while (true) {
            SystemClock.sleep(6)
            val n = SystemClock.uptimeMillis() - t
            if (n > ms) break
            if (n.toInt() in busy) continue
            val l = (told / 8 + 1..n / 8).map { t + it * 8 to at(it * 8) }
            if (l.isEmpty()) continue
            told = n
            p = l.last().second
            bundle(t, l)
        }
        (told / 8 + 1..ms / 8L)
            .map { t + it * 8 to at(it * 8) }
            .let {
                if (it.isNotEmpty()) {
                    p = it.last().second
                    bundle(t, it)
                }
            }
        ev(t, 1, listOf(p), SystemClock.uptimeMillis())
        SystemClock.sleep(700)
        val l = log()
        if ("Button" in l) say("        the button went down after a nudge of 4 dp")
        return Regex("Move\\((-?\\d+), (-?\\d+)\\)").findAll(l).sumOf {
            (it.groupValues[1].toInt() * cos(a) + it.groupValues[2].toInt() * sin(a)) / 8
        }
    }
    val nudge = (0..7).map { creep(10f, 440, it * PI / 4) }
    check("a nudge of 4 dp is a pixel or two", nudge.all { it in .5..4.0 }, nudge.map { "%.1f".format(it) })
    val held = (0..7).map { creep(10f, 440, it * PI / 4, 150..320) }
    check(
        "also when the phone is busy in the middle of it",
        held.all { it in .5..4.0 },
        held.map { "%.1f".format(it) },
    )
    if (!linked()) {
        say("        the link was gone for a moment")
        until(40000) { linked() }
    }
    log(true)
    repeat(5) {
        touch(x0 + it * 3, y0)
        SystemClock.sleep(450)
    }
    SystemClock.sleep(400)
    check("taps don't move it", "Move" !in log() && "Button" in log(), log().take(200))
    back()
}

fun Hands.tuning() {
    open("control")
    if (!linked()) {
        say("        the link was gone for a moment")
        check("it comes back", until(40000) { linked() } && sees("Test PC: ", ms = 8000))
    }
    tap("Tune")
    check(
        "the pad and the sliders are both there",
        sees("Usual") && sees("Pointer speed"),
        texts().joinToString("|").take(300),
    )
    shot("16-tune")
    val top = box(find("Reset")!!).top
    val y = top * .7f
    // The same slide each time, with the same times on it, however slow this machine is.
    fun far(): Int {
        log(true)
        val t = SystemClock.uptimeMillis()
        ev(t, 0, listOf(PointF(200f, y)), t)
        for (k in 1..24) {
            SystemClock.sleep(11)
            ev(t, 2, listOf(PointF(200f + 14 * k, y)), t + 10L * k)
        }
        ev(t, 1, listOf(PointF(200f + 14 * 24, y)), t + 245)
        SystemClock.sleep(900)
        return Regex("Move\\((-?\\d+)").findAll(log()).sumOf { it.groupValues[1].toInt() } / 8
    }
    val usual = far()
    tap("Quick")
    val quick = far()
    check("Quick goes further at once", quick > usual * 1.3, "$usual and $quick px")
    tap("Exact")
    val exact = far()
    check("Exact goes less far", exact < usual * .8 && exact > 0, "$exact px")
    tap("Calm")
    val calm = far()
    check("Calm still arrives", calm > usual * .5 && calm < usual, "$calm px")
    tap("Usual")
    val bar =
        nodes()
            .first { it.className == "android.widget.SeekBar" && it.contentDescription == "Pointer speed" }
            .let { box(it) }
    touch(bar.left + bar.width() * .97f, bar.exactCenterY())
    SystemClock.sleep(400)
    val own = far()
    check("a slider counts at once", own > usual * 1.7, "$own px")
    check("it is called a mix of one's own", has("Your own mix"))
    shot("17-tuned")
    tap("Reset")
    val again = far()
    check(
        "Reset brings the usual back",
        kotlin.math.abs(again - usual) < usual * .1 + 8,
        "$again and $usual px",
    )
    tap("Done")
    check("and the buttons are back", sees("Right click"))
    tap("Remote")
    tap("Tune")
    check("tilt has its own", sees("Tilt speed", "Pointer speed"))
    shot("18-tune-tilt")
    back()
    check("back closes only the tuning", sees("Click") && find("Reset") == null)
    back()
}

fun Hands.ring() {
    pc("find_phone", "on" to true)
    check("it rings", until { "Here I am" in sh("dumpsys notification --noredact") })
    pc("find_phone", "on" to false)
    check(
        "and stops",
        until { "Here I am" !in sh("dumpsys notification --noredact").substringBefore("mArchive") },
    )
}
