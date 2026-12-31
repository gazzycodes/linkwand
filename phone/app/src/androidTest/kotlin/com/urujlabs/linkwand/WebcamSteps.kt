package com.urujlabs.linkwand

import android.app.UiAutomation
import android.content.*
import android.graphics.*
import android.os.*
import android.view.MotionEvent
import org.json.*

// The phone as a webcam: seen by programs on the PC, held, zoomed, spoken into, closed and opened again.

fun Hands.cam() = pc("cam:state") as JSONObject

fun Hands.flows(ms: Long = 15000) = until(ms) { cam().let { !it.isNull("live") && it.optBoolean("flows") } }

fun Hands.scene(name: String) = until { cam().getString("scene") == name }

/** Stop in the notification. The camera, the PC and the notification each have to agree. */
fun Hands.stopFromShade(which: String) {
    val notes = targetContext.getSystemService(android.app.NotificationManager::class.java)
    var stop: android.app.Notification.Action? = null
    until {
        stop =
            notes.activeNotifications.firstNotNullOfOrNull { n ->
                n.notification.actions?.firstOrNull { it.title == "Stop the camera" }
            }
        stop != null
    }
    stop?.actionIntent?.send()
    val off = cameraOff()
    val gone = until { cam().isNull("live") }
    check(
        "Stop in the notification ends it$which",
        stop != null && off && gone,
        "button ${stop != null}, camera off $off, PC knows $gone",
    )
    check("and the notification goes$which", until { "Your camera is" !in posted() })
}

/** Who looks at the camera on the PC, and what has been shown there so far. */
fun Hands.look(vararg who: String) =
    pc("cam:show", "v" to JSONObject(mapOf("watch" to JSONArray(who.toList())))) as JSONObject

fun Hands.cameraOff(ms: Long = 9000) =
    until(ms) { Regex("Active Camera Clients:\\s*\\[\\s*\\]").containsMatchIn(sh("dumpsys media.camera")) }

fun Hands.posted() = sh("dumpsys notification --noredact").substringBefore("mArchive")

fun Hands.shown() = look("Meetings").getInt("count")

/** Pictures a second from this phone, once things have settled. */
fun Hands.rate(seconds: Int): Double {
    SystemClock.sleep(seconds * 1000L)
    return cam().getJSONObject("numbers").getDouble("rate")
}

fun Hands.webcam() {
    // The PC side of the other runs has none. The runs that are about the webcam ask for it by name.
    val there =
        try {
            !cam().isNull("book")
        } catch (_: IllegalStateException) {
            false
        }
    if (!there)
        return if ("Webcam" in only) check("this PC side has a webcam", false)
        else say("        not tried here: this PC side has no webcam")
    if (Build.VERSION.SDK_INT >= 33) ui.grantRuntimePermission(pkg, "android.permission.POST_NOTIFICATIONS")
    sh("input keyevent 3")
    look("Meetings")
    check("the phone says who wants a camera", until(15000) { "Meetings wants a camera" in posted() })
    check("and its camera is off", cameraOff(1000))
    look()
    check("the word goes away when nobody wants it", until { "Meetings wants a camera" !in posted() })

    open()
    tap("Webcam")
    check("the page says what to do", sees("Go live") && sees("Pick LinkWand Webcam"))
    shot("70-webcam")
    look("Meetings")
    tap("Go live")
    if (sees("While using the app", "Allow only while using the app", "Allow", ms = 6000)) {
        shot("71-webcam-ask")
        tap("While using the app", "Allow only while using the app", "Allow")
    }
    clock()
    check("the picture reaches the PC", flows(25000), cam().opt("problem"))
    check("it says who can see you", has("Meetings can see you"))
    tap("Got it")
    SystemClock.sleep(3000)
    shot("72-webcam-live")
    check("the preview outlines what others see", has("Others see the bright part"))
    check("Android shows that the camera is live", "Your camera is live" in posted())
    if (Build.VERSION.SDK_INT >= 34) {
        val nm = targetContext.getSystemService(android.app.NotificationManager::class.java)
        fun live() = nm.activeNotifications.any { it.id == 11 }
        val (seen, gone) = away(11, "Your camera is live")
        check("its notification is in the shade", seen)
        check("swiped away", gone)
        check("and back by itself, because the camera goes on", until(5000) { live() })
        sh("cmd statusbar collapse")
        SystemClock.sleep(900)
    }
    check(
        "as a service of the camera kind",
        "linkwand/.webcam.WebcamService" in sh("dumpsys activity services $pkg"),
    )
    val before = ticks()
    val count = shown()
    val rate = rate(10)
    check(
        "pictures keep coming",
        rate > 3,
        "$rate a second, this app used ${(ticks() - before) * 10} ms of processor in 10 s, ${cam().opt("numbers")}",
    )
    check("programs get them", shown() - count > 30, "${(shown() - count) / 10.0} a second")
    say("        the phone says: ${cam().opt("about")}")

    webcamButtons()
    microphone()
    webcamAway()
    webcamEnds()
    webcamOpened()
}

/**
 * The older test phones' own back camera gives its pictures times from before the start, for some minutes, and a video
 * chip rightly leaves those out. Real phones don't do this, so it's waited out here.
 */
fun Hands.clock() {
    if (Build.VERSION.SDK_INT >= 33 || flows(6000)) return
    val began = SystemClock.uptimeMillis()
    until(720_000) {
        SystemClock.sleep(2000)
        flows(100)
    }
    say("        this test phone's camera clock was off for ${(SystemClock.uptimeMillis() - began) / 1000} s")
    if (sees("Live. Touch to wake.", ms = 1500)) touch(400f, 900f)
}

fun Hands.webcamButtons() {
    // A minute has gone by without a touch, so the screen rests about now, and then the first touch only wakes it.
    // A touch on the preview is always safe, and gives another minute.
    touch(400f, 900f)
    SystemClock.sleep(800)
    tap("Desk")
    check("Desk cuts to the desk", scene("desk"))
    tap("Away")
    check("Away shows the card", scene("away"))
    tap("Face")
    check("Face is back", scene("face"))
    val looks = cam().getJSONArray("looks")
    val second = looks.getJSONObject(1)
    reach(second.getString("name"))
    tap(second.getString("name"))
    check(
        "a look picked here is on the PC",
        until { cam().getJSONObject("book").getJSONObject("studio").getString("from") == second.getString("id") },
    )
    SystemClock.sleep(2500)
    check("and the finished picture is shown here", find("The picture others get") != null)
    shot("73-webcam-result")
    tap("Show what others see")
    reach("Hearts")
    shot("74-webcam-more")
    tap("Hearts")
    reach("Lighter")
    tap("Lighter")
    check(
        "a smaller picture when lighter",
        until(15000) { cam().getJSONObject("about").let { it.getInt("w") * it.getInt("h") <= 1280 * 960 } },
        cam().opt("about"),
    )
    check("and it goes on", rate(3) > 2)
    open("webcam")
    if (sees("Other camera", ms = 1500)) {
        tap("Other camera")
        check(
            "the other camera films too",
            until(15000) { cam().getJSONObject("about").optBoolean("front") && rate(2) > 2 },
            cam().opt("about"),
        )
        SystemClock.sleep(2500)
        shot("75-webcam-front")
        // Whatever happens here, the back camera is the one for what comes after.
        for (part in listOf(::holdLight, ::pullZoom)) try {
            part()
        } catch (e: IllegalStateException) {
            check("${part.name} got to its end", false, e.message)
        }
        tap("Desk")
        check("Desk says what it is for", has("looks down at your table"))
        tap("Use the back camera")
        check(
            "one tap has the back camera look at the desk",
            until(15000) { !cam().getJSONObject("about").optBoolean("front") && rate(2) > 2 },
            cam().opt("about"),
        )
        tap("Face")
        tap("Use the front camera again")
        check(
            "and one more the front one at the face",
            until(15000) { cam().getJSONObject("about").optBoolean("front") && rate(2) > 2 },
            cam().opt("about"),
        )
        tap("Other camera")
    }
    ui.setRotation(UiAutomation.ROTATION_FREEZE_90)
    SystemClock.sleep(2500)
    shot("76-webcam-side")
    check("sideways it still films", until(12000) { rate(2) > 2 } && sees("Stop the camera"), cam().opt("numbers"))
    ui.setRotation(UiAutomation.ROTATION_FREEZE_0)
    SystemClock.sleep(1500)
    ui.setRotation(UiAutomation.ROTATION_UNFREEZE)
}

/** What the camera itself said last about its light: "holds" or "lets". */
fun Hands.light() =
    sh("logcat -d -s linkwand:I")
        .lines()
        .lastOrNull { "its light" in it }
        ?.let { if ("holds its light" in it) "holds" else "lets" }

fun Hands.holdLight() {
    reach("Hold light and focus")
    tap("Hold light and focus")
    check(
        "the camera itself says that its light is held",
        until { light() == "holds" && cam().getJSONObject("about").optBoolean("locked") },
        light(),
    )
    SystemClock.sleep(3000)
    shot("75-webcam-held")
    check("it stays so", light() == "holds")
    sh("input keyevent 3")
    SystemClock.sleep(2500)
    open("webcam")
    // Some cameras stumble over that, and the emulator's does. It takes them five seconds to say so, and a moment
    // to come back.
    SystemClock.sleep(8000)
    check(
        "also after another app was in front",
        flows(20000) && until { light() == "holds" } && rate(2) > 1,
        "${light()}, ${rate(2)}",
    )
    reach("Hold light and focus")
    tap("Hold light and focus")
    check(
        "and one more tap lets it go",
        until(15000) { light() == "lets" } && until { !cam().getJSONObject("about").optBoolean("locked") },
        light(),
    )
}

fun Hands.bar() =
    nodes().firstOrNull {
        it.isVisibleToUser && it.className == "android.widget.SeekBar" && it.contentDescription == "Zoom"
    }

/** A finger on the zoom slider for four seconds, while the PC answers all the time. */
fun Hands.pullZoom() {
    fun zoom() = cam().getJSONObject("zoom")
    reach("Zoom")
    val r = bar()?.let(::box) ?: return check("there is a zoom slider", false)
    val inset = r.height() / 2f
    fun at(part: Float) = listOf(PointF(r.left + inset + (r.width() - 2 * inset) * part, r.exactCenterY()))
    val start = SystemClock.uptimeMillis()
    val seen = ArrayList<Double>()
    ev(start, MotionEvent.ACTION_DOWN, at(0f))
    for (step in 1..40) {
        ev(start, MotionEvent.ACTION_MOVE, at(step / 40f * .7f))
        SystemClock.sleep(100)
        if (step % 5 == 0) seen.add(zoom().getDouble("at"))
    }
    ev(start, MotionEvent.ACTION_UP, at(.7f))
    val steady = seen.zipWithNext().all { (a, b) -> b >= a }
    check(
        "a pulled zoom slider is followed all the way",
        steady && seen.last() > seen.first() + 1,
        seen.joinToString(" "),
    )
    SystemClock.sleep(1500)
    check(
        "and stays where the finger left it",
        zoom().getDouble("at") >= seen.last() && zoom().getBoolean("person"),
        zoom(),
    )
    check(
        "the front camera itself still shows everything",
        cam().getJSONObject("about").getDouble("zoom") == 1.0,
        cam().opt("about"),
    )
    shot("75-webcam-zoom")
    pc("cam:phone", "v" to JSONObject(mapOf("zoom" to 1)))
    check(
        "the slider here follows the one on the PC",
        until { bar()?.rangeInfo?.let { it.current <= it.min + 1 } == true },
        bar()?.rangeInfo?.current,
    )
}

/** How many microphones are open on this phone, whoever opened them. */
fun Hands.listening() =
    targetContext.getSystemService(android.media.AudioManager::class.java).activeRecordingConfigurations.size

fun Hands.mic() = cam().getJSONObject("mic")

fun Hands.played() =
    (pc("cam:show", "v" to JSONObject(mapOf("watch" to JSONArray(listOf("Meetings")), "heard" to true))) as JSONObject)
        .getDouble("seconds")

fun Hands.microphone() {
    open("webcam")
    check(
        "the microphone is off by itself",
        listening() == 0 && !mic().getBoolean("on") && has("Your call uses the PC's own microphone"),
    )
    tap("Use this phone's microphone")
    if (sees("While using the app", "Allow only while using the app", "Allow", ms = 6000)) {
        shot("80-webcam-mic-ask")
        tap("While using the app", "Allow only while using the app", "Allow")
    }
    check("a tap here switches it on", until(8000) { listening() == 1 && mic().getBoolean("on") }, mic())
    check("the page can't be missed", sees("Live, microphone on") && has("choose CABLE Output"))
    SystemClock.sleep(3000)
    shot("81-webcam-mic")
    check("Android says so too", "Your camera and microphone are live" in posted())
    val before = played()
    SystemClock.sleep(4000)
    val more = played() - before
    check("the PC plays it", more in 3.5..5.0, "$more s in 4 s")
    sh("input keyevent 3")
    SystemClock.sleep(3000)
    check("it goes on under other apps", listening() == 1 && mic().getBoolean("on"))
    open("webcam")
    tap("Mute the microphone")
    check("Mute closes it, not only the sound", until { listening() == 0 && !mic().getBoolean("on") })
    tap("Use this phone's microphone")
    check("on again without a question", until(8000) { listening() == 1 && mic().getBoolean("on") })
    pc("cam:mute")
    check("the PC can mute it", until { listening() == 0 } && has("Use this phone's microphone"))
    SystemClock.sleep(2500)
    check("and it stays off", listening() == 0 && flows())
    tap("Use this phone's microphone")
    until(8000) { listening() == 1 }
    sh("input keyevent 223")
    check("with the screen off nothing listens", until(9000) { listening() == 0 })
    sh("input keyevent 224")
    sh("wm dismiss-keyguard")
    check(
        "back at the phone both go on, and it says so",
        flows(20000) && until(8000) { listening() == 1 } && has("microphone on"),
    )
    tap("Stop camera and microphone")
    check("one tap stops both", cameraOff() && until { listening() == 0 })
    tap("Go live")
    check(
        "the next time it starts without the microphone",
        flows(20000) && listening() == 0 && !mic().getBoolean("on"),
    )
}

fun Hands.webcamAway() {
    // How fast these machines draw differs a lot, so the dark is compared with the light just before it.
    val light = rate(6)
    tap("Rest the screen")
    check("the screen rests", sees("Live. Touch to wake."))
    shot("77-webcam-dark")
    val before = ticks()
    val dark = rate(8)
    check(
        "and it goes on filming",
        dark > light * 0.6 && dark > 1,
        "$dark a second, $light before, ${(ticks() - before) * 10} ms of processor in 8 s",
    )
    touch(400f, 900f)
    check("a touch wakes it", sees("Stop the camera"))
    look()
    check("while nobody looks it rests", has("Ready. Pick LinkWand Webcam"))
    val quiet = ticks()
    SystemClock.sleep(8000)
    say("        resting it used ${(ticks() - quiet) * 10} ms of processor in 8 s")
    val t = SystemClock.uptimeMillis()
    look("Meetings")
    check(
        "and wakes when someone does",
        until { cam().let { it.getBoolean("flows") && !it.getBoolean("resting") } },
        "${SystemClock.uptimeMillis() - t} ms",
    )
    sh("input keyevent 3")
    SystemClock.sleep(1500)
    check("it goes on under other apps", until(12000) { rate(2) > 2 }, cam().opt("numbers"))
    open("webcam")
    for (round in 1..2) {
        sh("input keyevent 223")
        check("dark at once, round $round", cameraOff())
        sh("input keyevent 224")
        sh("wm dismiss-keyguard")
        check("and on again, round $round", until(20000) { cam().getBoolean("flows") })
    }
    sh("input keyevent 223")
    check(
        "with the screen off the camera is off",
        cameraOff(),
        sh("dumpsys power")
            .lines()
            .filter { "mWakefulness=" in it || "mLastWakeUp" in it || "mLastSleep" in it }
            .joinToString("; ") { it.trim() },
    )
    check("the PC shows the away card", scene("away"))
    sh("input keyevent 224")
    sh("wm dismiss-keyguard")
    check("back at the phone it goes on", flows(20000))
    sh("svc wifi disable")
    SystemClock.sleep(5000)
    shot("78-webcam-nowifi")
    sh("svc wifi enable")
    check("after lost Wi-Fi it goes on by itself", until(60000) { cam().getBoolean("flows") && linked() })
}

fun Hands.webcamEnds() {
    pc("cam:stop")
    check("Stop on the PC ends it here too", sees("Go live") && cameraOff())
    check("and says so", has("The camera is off"))
    shot("79-webcam-stopped")
    sh("input keyevent 3")
    SystemClock.sleep(1000)
    check(
        "nothing on the PC starts it again",
        look("Meetings").let {
            SystemClock.sleep(4000)
            cam().isNull("live")
        } && cameraOff(1000),
    )
    open("webcam")
    tap("Go live")
    check("a tap here does", flows(20000))
    sh("input keyevent 3")
    stopFromShade("")
    // Just after going live and on the way out is the worst moment for it, so once more, quicker.
    for (round in 1..3) {
        open("webcam")
        tap("Go live")
        until(20000) { !cam().isNull("live") }
        sh("input keyevent 3")
        stopFromShade(", round $round")
    }
    look()
}

/** The two ways to the page: from outside it only shows, and the button in this app's own notification goes live. */
fun Hands.webcamOpened() {
    cameraOff()
    sh("input keyevent 3")
    SystemClock.sleep(800)
    sh("am start -n $pkg/.ui.MainActivity -a open.webcam.live --es page webcam.live")
    // The page has a preview of its own, which stays on the phone. So the camera may run, but nothing may be live.
    check(
        "the page shows its button and waits",
        sees("Go live") && !until(6000) { !cam().isNull("live") } && find("Go live") != null,
    )
    sh("input keyevent 3")
    look("Meetings")
    until(15000) { "Meetings wants a camera" in posted() }
    shade()
    inShade("Meetings wants a camera")
    shot("79-webcam-wanted")
    tap("Go live")
    sh("cmd statusbar collapse")
    check("Go live in the notification goes live", flows(25000), cam().opt("problem"))
    pc("cam:stop")
    check("and stops again", until { cam().isNull("live") })
    look()
}
