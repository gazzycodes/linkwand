package com.urujlabs.linkwand

import android.content.*
import android.graphics.*
import android.net.Uri
import android.os.*
import org.json.*

// The link: pairing, staying connected, resting and parting.

fun Hands.pairing() {
    // The questions after pairing have a test of their own, tools/ci/allow.py.
    if (Build.VERSION.SDK_INT >= 33) ui.grantRuntimePermission(pkg, "android.permission.POST_NOTIFICATIONS")
    open()
    check("a new phone is told what to do", sees("Scan the code on your PC"))
    shot("01-first")
    pc("addrs", "list" to JSONArray(listOf("127.0.0.1:47111")))
    pc("pair", "on" to true)
    val code = state().getJSONObject("pairing").getString("link")
    sh("am start -a android.intent.action.VIEW -d '$code' $pkg").let {}
    if (!sees("Pair", ms = 4000))
        targetContext.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(code)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    check("it asks before pairing", sees("Pair"))
    shot("02-ask")
    tap("Pair")
    check("the PC asks too", until(15000) { !state().getJSONObject("pairing").isNull("asking") })
    shot("03-waiting")
    pc("answer", "yes" to true)
    check("connected", until(15000) { linked() })
    check("the setup begins", sees("Photos and videos"))
    shot("04-setup")
    tap("Skip all")
    tap("Done")
    check("the phone says so", has("Connected"))
    shot("04-home")
    if (sees("Got it", ms = 1500)) tap("Got it")
    check("the first tips go away with one tap", find("Got it") == null)
}

fun Hands.asleep() {
    sh("input keyevent 3")
    SystemClock.sleep(1000)
    sh("input keyevent 223")
    SystemClock.sleep(3000)
    sh("cmd deviceidle force-idle")
    SystemClock.sleep(8000)
    log(true)
    fake("text", "text" to "while asleep")
    SystemClock.sleep(1500)
    val on = linked()
    say("        in deep sleep the link is ${if (on) "still there" else "gone"}")
    sh("cmd deviceidle unforce")
    sh("input keyevent 224")
    sh("wm dismiss-keyguard")
    check("awake it is connected again", until(20000) { linked() })
    open()
    check("and shows it", has("Connected"))
    fake("text", "text" to "after sleep")
    check(
        "copies work again",
        until { main { board.primaryClip?.getItemAt(0)?.text?.toString() } == "after sleep" },
    )
}

fun Hands.losingWifi() {
    open()
    sh("svc wifi disable")
    SystemClock.sleep(4000)
    shot("40-nowifi")
    sh("svc wifi enable")
    check("it finds back by itself", until(40000) { linked() })
    check("and shows it", has("Connected", 15000))
}

fun Hands.resting() {
    // An earlier step may have left another page open, and right after the Home key Android holds an app back
    // for some seconds.
    open()
    repeat(3) { if (!sees("Copy to PC", ms = 7000)) back() }
    check(
        "the first screen is up",
        sees("Copy to PC") && find("Grab the middle") == null,
        texts().joinToString("|").take(200),
    )
    SystemClock.sleep(4000)
    val f = frames()
    val c = ticks()
    SystemClock.sleep(20000)
    val f2 = frames()
    val c2 = ticks()
    check(
        "a still home screen draws nothing",
        f2 - f <= 3,
        "${f2 - f} frames in 20 s, ${(c2 - c) * 10} ms of processor",
    )
    open("control")
    SystemClock.sleep(3500)
    val g = frames()
    SystemClock.sleep(10000)
    check("nor does a still trackpad", frames() - g <= 3, "${frames() - g} frames in 10 s")
    back()
    sh("input keyevent 3")
    SystemClock.sleep(2500)
    val d = ticks()
    SystemClock.sleep(40000)
    val u = (ticks() - d) * 10
    check("in the background it rests", u < 400, "$u ms of processor in 40 s")
    check("still connected", linked())
}

fun Hands.unpairing() {
    pc("unpair", "id" to state().getJSONArray("phones").getJSONObject(0).getString("id"))
    check("the phone forgets too", sees("Scan the code on your PC", ms = 12000))
    shot("60-unpaired")
    check(
        "the notification is gone",
        until { "Connected to" !in sh("dumpsys notification --noredact").substringBefore("mArchive") },
    )
}

fun Hands.scanner() {
    if (state().getJSONArray("phones").length() > 0)
        pc("unpair", "id" to state().getJSONArray("phones").getJSONObject(0).getString("id"))
    open()
    ui.grantRuntimePermission(pkg, "android.permission.CAMERA")
    check("nothing is paired", sees("Scan the code on your PC", ms = 12000))
    tap("Scan the code on your PC")
    check(
        "the scanner shows what the camera sees",
        has("Point at the code") && until(15000) { live() == null },
        live(),
    )
    fun hang(why: String?) =
        cameraView()!!.let { c ->
            c.javaClass
                .getDeclaredMethod("stop")
                .apply { isAccessible = true }
                .let { m ->
                    val h =
                        c.javaClass.getDeclaredMethod("getH").apply { isAccessible = true }.invoke(c)
                            as android.os.Handler
                    h.post { m.invoke(c) }
                }
            if (why != null)
                c.javaClass
                    .getDeclaredField("fail")
                    .apply { isAccessible = true }
                    .get(c)
                    .let { f -> @Suppress("UNCHECKED_CAST") main { (f as (String) -> Unit)(why) } }
        }
    // It can be back within half a second, so this looks at the page itself, which is quicker than asking for
    // all that's on the screen.
    fun shows(v: android.view.View, t: String): Boolean {
        if (v is android.widget.TextView) return v.isShown && v.text.contains(t)
        val g = v as? android.view.ViewGroup ?: return false
        return (0 until g.childCount).any { shows(g.getChildAt(it), t) }
    }
    fun says(t: String): Boolean = main {
        android.view.inspector.WindowInspector.getGlobalWindowViews().any { shows(it, t) }
    }
    hang(null)
    check("its camera hangs: it says so", until(7000) { says("Waiting for the camera") })
    shot("61-scan-waiting")
    check(
        "then it starts again by itself",
        until(12000) { live() == null } && has("Open LinkWand on the PC", 5000),
        live(),
    )
    hang("The camera didn't start")
    check("the camera fails: it says so", has("The camera didn't start", 3000))
    shot("62-scan-failed")
    tap("Try again")
    check("Try again starts it", until(12000) { live() == null } && has("Point at the code", 3000), live())
    tap("Close")
    check(
        "closing it closes the camera",
        until(6000) {
            Regex("Active Camera Clients:\\s*\\[\\s*\\]").containsMatchIn(sh("dumpsys media.camera"))
        },
    )
    shot("63-scan-closed")
}
