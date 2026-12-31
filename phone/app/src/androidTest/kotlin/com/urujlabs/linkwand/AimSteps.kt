package com.urujlabs.linkwand

import android.app.UiAutomation
import android.content.*
import android.graphics.*
import android.os.*
import org.json.*

// Point to grab, and how it is tuned.

fun Hands.pointToGrab() {
    open("aim")
    if (sees("While using the app", "Allow only while using the app", "Allow", ms = 5000))
        tap("While using the app", "Allow only while using the app", "Allow")
    SystemClock.sleep(6000)
    shot("30-camera")
    say("        on screen: " + texts().joinToString("|").take(300))
    check("the PC puts up its markers", "\"aim\":true" in log())
    check("the camera finds the pretend monitor", has("Aim at something", 12000))
    shot("30-found")
    log(true)
    SystemClock.sleep(6000)
    val asks = Regex("\"near\":").findAll(log()).count()
    check("a phone held still asks the PC seldom", asks in 1..6, "$asks times in 6 s")
    say("        aimed at: " + Regex("\"near\":\\{[^}]*\\}").findAll(log()).lastOrNull()?.value)
    // A finger on the camera's picture, on a part of the monitor where links are packed.
    targetContext.resources.displayMetrics.let { touch(it.widthPixels * .565f, it.heightPixels * .533f) }
    check(
        "a finger that covers several links: that place comes closer",
        has("Tap the one you want", 6000),
        texts().takeLast(6),
    )
    SystemClock.sleep(800)
    shot("30-closer")
    back()
    check("back leads to the camera again", has("Aim at something", 12000))
    // Aimed right between two links nobody can tell which one is meant. Then the picture stands still, comes
    // closer, and a finger picks.
    fake("there", "there" to "fork")
    looked()
    log(true)
    tap("Grab the middle")
    check(
        "between two links the picture stands still instead of taking one",
        has("Tap the one you want", 6000) && "\"grab\":" !in log(),
        texts().takeLast(6),
    )
    SystemClock.sleep(1500)
    shot("30-pause")
    check("everything seen there is looked up", "\"all\":true" in log())
    targetContext.resources.displayMetrics.let {
        touch(it.widthPixels * .5f, it.heightPixels * .515f - 10 * it.density)
    }
    SystemClock.sleep(1500)
    shot("30-picked")
    check(
        "a finger takes the one it touches",
        texts().any { it.startsWith("The upper one") || it.startsWith("The lower one") },
        texts().takeLast(8),
    )
    tap("Close")
    check("closed, the camera goes on", has("Aim at something", 12000))
    fake("there", "there" to "picture")
    looked()
    log(true)
    tap("Grab the middle")
    check(
        "on a picture nobody knows a link of, it asks too, and never passes the page off as it",
        has("Tap the one you want", 6000) && "\"grab\":" !in log(),
        texts().takeLast(6),
    )
    targetContext.resources.displayMetrics.let { touch(it.widthPixels * .5f, it.heightPixels * .515f) }
    check(
        "touched there, it says so instead of giving the page",
        has("Tap its title instead", 6000) && "\"grab\":" !in log(),
        texts().takeLast(6),
    )
    back()
    has("Aim at something", 12000)
    fake("there", "there" to "moved")
    looked()
    tap("Grab the middle")
    check(
        "when the page moved in between, it asks and takes neither",
        has("Tap the one you want", 6000) && texts().none { "The one" in it && "you want" !in it },
        texts().takeLast(6),
    )
    back()
    fake("there", "there" to "")
    check("back to the camera", has("Aim at something", 12000))
    SystemClock.sleep(2500)
    // The card with the newest picture follows a finger up over the camera. It has to be seen there, not only
    // be there.
    find("Throw it at the PC")?.let { n ->
        val b = box(n)
        val up = (220 * targetContext.resources.displayMetrics.density).toInt()
        val x = b.left - b.width() * 1.2f
        val y = b.exactCenterY()
        val t = SystemClock.uptimeMillis()
        fun look(dy: Int) =
            ui.takeScreenshot().let { s ->
                val c = s.copy(Bitmap.Config.ARGB_8888, false)
                (0 until b.height() step 3).flatMap { j ->
                    (0 until b.width() step 3).map { i -> c.getPixel(b.left + i, b.top + j - dy) }
                }
            }
        val rest = look(0)
        ev(t, 0, listOf(PointF(x, y)))
        for (i in 1..22) {
            ev(t, 2, listOf(PointF(x, y - up * i / 22f)))
            SystemClock.sleep(16)
        }
        SystemClock.sleep(500)
        val there = look(up)
        shot("30-throwing")
        val same =
            rest.zip(there).count { (p, q) ->
                (0..16 step 8).all { Math.abs((p shr it and 255) - (q shr it and 255)) < 40 }
            } * 100 / rest.size
        for (i in 21 downTo 0) {
            ev(t, 2, listOf(PointF(x, y - up * i / 22f)))
            SystemClock.sleep(8)
        }
        ev(t, 1, listOf(PointF(x, y)))
        check("swiped up, the picture's card is seen flying over the camera", same > 80, "$same% as it was")
        SystemClock.sleep(700)
    } ?: check("there is a card to throw", false, texts().takeLast(8))
    // What the magnet costs: the same camera screen with it and without it, twice each.
    val kept = targetContext.getSharedPreferences("linkwand", 0)
    fun cost(pull: Float): Long {
        back()
        kept.edit().putFloat("aim.pull", pull).commit()
        open("aim")
        has("Aim at something", 12000)
        SystemClock.sleep(1500)
        val c = ticks()
        SystemClock.sleep(8000)
        return ticks() - c
    }
    val off = cost(0f)
    val on = cost(.5f)
    val off2 = cost(0f)
    val on2 = cost(.5f)
    kept.edit().remove("aim.pull").commit()
    check(
        "the magnet costs hardly any processor",
        on + on2 <= (off + off2) * 1.2 + 20,
        "${(on + on2) * 10} ms with it, ${(off + off2) * 10} ms without, in 16 s of aiming",
    )
    has("Aim at something", 12000)
    log(true)
    tap("Grab the middle")
    check("Grab takes what is under the cross", until { "\"grab\"" in log() }, log().take(200))
    SystemClock.sleep(1500)
    shot("30-grabbed")
    if (sees("Close", ms = 1500)) tap("Close")
    tap("Picture")
    SystemClock.sleep(1500)
    shot("31-picture")
    val w = targetContext.resources.displayMetrics
    log(true)
    touch(w.widthPixels * .3f, w.heightPixels * .47f)
    check("a tap in the picture grabs", until { "grab" in log() })
    SystemClock.sleep(1200)
    shot("32-grabbed")
    back()
    back()
    SystemClock.sleep(800)
    sh("input keyevent 3")
    check(
        "the camera is off again",
        until { Regex("Active Camera Clients:\\s*\\[\\s*\\]").containsMatchIn(sh("dumpsys media.camera")) },
        Regex("Active Camera Clients:[\\s\\S]{0,120}").find(sh("dumpsys media.camera"))?.value,
    )
}

fun Hands.tuningTheAim() {
    fun off() =
        until(6000) {
            Regex("Active Camera Clients:\\s*\\[\\s*\\]").containsMatchIn(sh("dumpsys media.camera"))
        }
    fun slide(name: String, to: Float) {
        nodes()
            .first { it.className == "android.widget.SeekBar" && it.contentDescription == name }
            .let { box(it) }
            .let { b -> touch(b.left + b.width() * to, b.exactCenterY()) }
        SystemClock.sleep(150)
    }
    ui.grantRuntimePermission(pkg, "android.permission.CAMERA")
    open("aim")
    check("the camera shows the monitor", has("Aim at something", 15000) && live() == null, live())
    val first = cameraView()!!.surfaceTexture
    val bad = ArrayList<String>()
    for (k in 1..10) {
        tap("Tune")
        if (!sees("Magnetic pull")) bad += "$k no sliders"
        live()?.let { bad += "$k open: $it" }
        if (k == 1) shot("33-tune-aim")
        slide("Magnetic pull", if (k % 2 == 0) .9f else .2f)
        slide("Calm a shaky hand", if (k % 2 == 0) .1f else .8f)
        live()?.let { bad += "$k tuned: $it" }
        tap("Done")
        live()?.let { bad += "$k done: $it" }
        if (k == 1) shot("33-tune-done")
        ui.setRotation(UiAutomation.ROTATION_FREEZE_90)
        SystemClock.sleep(900)
        live()?.let { bad += "$k sideways: $it" }
        ui.setRotation(UiAutomation.ROTATION_FREEZE_0)
        SystemClock.sleep(900)
        live()?.let { bad += "$k upright: $it" }
    }
    check(
        "ten times Tune, both sliders, Done, sideways and back: the camera runs on",
        bad.isEmpty(),
        bad.take(6),
    )
    check("without losing its picture for a moment", cameraView()?.surfaceTexture === first)
    check("and finds the monitor", has("Aim at something", 12000))
    tap("Tune")
    tap("Reset")
    tap("Done")
    // Whatever takes the surface away, the camera comes back by itself.
    cameraView()!!.let { c ->
        main {
            val g = c.parent as android.view.ViewGroup
            g.removeView(c)
            g.addView(c, 0)
        }
    }
    val same = cameraView()
    check(
        "a lost surface: it comes back by itself",
        until(8000) { live() == null } && has("Aim at something", 12000),
        live() + " " + (same as? com.urujlabs.linkwand.ui.Cam)?.why() + " main " +
            android.os.Looper.getMainLooper().thread.stackTrace.take(6),
    )
    // No pictures, as when the camera hangs.
    cameraView()!!.let { c ->
        c.javaClass
            .getDeclaredMethod("stop")
            .apply { isAccessible = true }
            .let { m ->
                val h =
                    c.javaClass.getDeclaredMethod("getH").apply { isAccessible = true }.invoke(c) as android.os.Handler
                h.post { m.invoke(c) }
            }
    }
    check("no pictures: it says so", has("Waiting for the camera", 5000))
    check("and Grab can't be pressed", find("Grab the middle")?.isEnabled == false && find("Window: ") == null)
    shot("34-waiting")
    check(
        "then it starts again by itself",
        until(12000) { live() == null } && has("Aim at something", 12000) && find("Grab the middle")?.isEnabled == true,
        live(),
    )
    tap("Picture")
    check("Picture closes the camera", off())
    tap("Camera")
    check("and Camera opens it", until(8000) { live() == null }, live())
    tap("Pad")
    check("another tab closes it", off())
    tap("Grab")
    check("back on Grab it runs", until(8000) { live() == null }, live())
    repeat(6) {
        tap("Picture")
        tap("Camera")
    }
    check(
        "quickly back and forth, it still runs",
        until(8000) { live() == null } && has("Aim at something", 12000),
        live(),
    )
    sh("input keyevent 3")
    check("leaving the app closes it", off())
    ui.setRotation(UiAutomation.ROTATION_UNFREEZE)
}
