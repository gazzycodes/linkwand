package com.urujlabs.linkwand

import android.content.*
import android.graphics.*
import android.net.Uri
import android.os.*
import org.json.*

// Copies in both directions.

fun Hands.clipboard() {
    fake("text", "text" to "from the PC 🌊")
    check(
        "PC to phone",
        until { main { board.primaryClip?.getItemAt(0)?.text?.toString() } == "from the PC 🌊" },
    )
    log(true)
    main { board.setPrimaryClip(ClipData.newPlainText("x", "copied here ü")) }
    tap("Copy to PC")
    check("phone to PC, with the button", until { "copied here ü" in log() })
    log(true)
    main { board.setPrimaryClip(ClipData.newPlainText("x", "from another app")) }
    sh("input keyevent 3")
    SystemClock.sleep(1200)
    sh("cmd statusbar expand-settings")
    SystemClock.sleep(800)
    sh("cmd statusbar add-tile $pkg/.app.ClipTile")
    SystemClock.sleep(1500)
    check(
        "and with the button in Quick Settings",
        (1..4).any {
            sh("cmd statusbar click-tile $pkg/.app.ClipTile")
            until(4000) { "from another app" in log() }
        },
    )
    shot("05-tile")
    sh("cmd statusbar collapse")
    SystemClock.sleep(700)
    fun put(t: String) {
        log(true)
        main { board.setPrimaryClip(ClipData.newPlainText("x", t)) }
        sh("input keyevent 3")
        SystemClock.sleep(1200)
    }
    put("not by itself")
    sh("am start -n $pkg/.app.ClipActivity")
    check("nothing goes without one of the app's own buttons", !until(5000) { "not by itself" in log() })
    open()
    val sent =
        targetContext
            .getSystemService(android.app.NotificationManager::class.java)
            .activeNotifications
            .firstNotNullOfOrNull { n -> n.notification.actions?.firstOrNull { it.title == "Send copy" } }
    if (sent == null) say("        no notification on this Android without permission")
    else {
        put("from the notification")
        shade()
        inShade("Connected to")
        if (find("Send copy") != null) tap("Send copy")
        else {
            sh("cmd statusbar collapse")
            sent.actionIntent.send()
        }
        check("and with the button in the notification", until { "from the notification" in log() })
        sh("cmd statusbar collapse")
        SystemClock.sleep(700)
    }
    shortcut { put("from the shortcut") }
    log(true)
    targetContext.startActivity(
        Intent(Intent.ACTION_PROCESS_TEXT)
            .setClassName(pkg, "$pkg.app.SendActivity")
            .setType("text/plain")
            .putExtra(Intent.EXTRA_PROCESS_TEXT, "a selected word")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
    check("and from selected text", until { "a selected word" in log() })
    log(true)
    targetContext.startActivity(
        Intent(Intent.ACTION_SEND)
            .setClassName(pkg, "$pkg.app.SendActivity")
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "https://example.com/a")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
    check("a shared link opens on the PC", until { "\"open\"" in log() })
    val t = ArrayList<Long>()
    open()
    repeat(10) { i ->
        val s = System.nanoTime()
        fake("text", "text" to "speed $i")
        if (until(3000) { main { board.primaryClip?.getItemAt(0)?.text?.toString() } == "speed $i" })
            t += (System.nanoTime() - s) / 1_000_000
    }
    check("copies are here fast", t.size == 10, "middle ${t.sorted().getOrNull(5)} ms with looking")
    fake("text", "text" to "same")
    SystemClock.sleep(600)
    log(true)
    sh("input keyevent 3")
    SystemClock.sleep(900)
    open()
    SystemClock.sleep(1200)
    check("what came from the PC isn't sent back", "same" !in log())
}

fun Hands.sharedByAnotherApp() {
    // The test's own package is another app here: it hands over its files and is gone, long before the last one
    // is read.
    fun share(vararg n: String): JSONObject {
        val had = state().getJSONArray("moves").optJSONObject(0)?.optString("id")
        sh("input keyevent 3")
        SystemClock.sleep(900)
        sh("am start -n $pkg.test/$pkg.other.Shares --es names ${n.joinToString(",")}")
        fun m() = state().getJSONArray("moves").optJSONObject(0) ?: JSONObject()
        until(15000) { m().optString("id").let { it.isNotEmpty() && it != had } }
        until(90000) { m().optString("state") !in listOf("go", "wait") }
        return m()
    }
    share("20-a.bin", "20-b.bin", "20-c.bin").let {
        check(
            "three files from it all arrive",
            it.optString("state") == "done" && it.optInt("files") == 3 && it.optString("note").isEmpty(),
            "${it.optString("state")}, ${it.optInt("files")} files, " + "${it.optString("note")}${it.optString("err")}",
        )
    }
    share("stream-9-d.bin").let {
        check(
            "one that comes as a stream too",
            it.optString("state") == "done" && it.optLong("total") == 9L shl 20,
            "${it.optString("state")}, ${it.optLong("total")} bytes, ${it.optString("err")}",
        )
    }
    share("stream-400-e.bin").let {
        check(
            "also a very large one",
            it.optString("state") == "done" && it.optLong("total") == 400L shl 20,
            "${it.optString("state")}, ${it.optLong("total")} bytes, ${it.optString("err")}",
        )
    }
}

fun Hands.veryLongCopies() {
    // Only the app on the screen may look at what is copied.
    open()
    for (n in listOf(300_000, 600_000, 1_000_000)) {
        fake("text", "text" to "long ".repeat(n / 5))
        SystemClock.sleep(4000)
        val t = main { board.primaryClip?.getItemAt(0)?.text?.length }
        say("        $n letters copied on the PC: the phone has $t")
    }
    check("the app goes on after them", linked())
    fake("text", "text" to "short again")
    check(
        "and takes the next one",
        until { main { board.primaryClip?.getItemAt(0)?.text?.toString() } == "short again" },
    )
}

fun Hands.switchingTheClipboard() {
    fun pcHas(a: Boolean, b: Boolean) = until {
        state().getJSONObject("settings").let {
            it.getBoolean("clip_in") == a && it.getBoolean("clip_out") == b
        }
    }
    fun copy(t: String) = main { board.setPrimaryClip(ClipData.newPlainText("x", t)) }
    fun away() {
        sh("input keyevent 3")
        SystemClock.sleep(900)
    }
    fun sent(t: String, ms: Long = 5000) = until(ms) { t in log() }
    fun here() = main { board.primaryClip?.getItemAt(0)?.text?.toString() }
    open()
    check("both ways are on", has("Both ways"))
    shot("09-ways")
    tap("To PC")
    check(
        "one tap on the first screen turns copies to the PC off, there too",
        pcHas(false, true) && has("Only from the PC"),
    )
    shot("09-ways-from")
    copy("copied while off")
    log(true)
    away()
    open()
    check("opening the app sends nothing", !sent("copied while off", 2500))
    tap("Copy to PC")
    check("a tap on Copy to PC still sends one", sent("copied while off"))
    copy("still off")
    log(true)
    away()
    open()
    tap("To PC")
    check("on again", pcHas(true, true))
    away()
    open()
    check("what was copied while off stays here", !sent("still off", 2500))
    away()
    copy("copied after")
    open()
    check("what is copied after it goes", sent("copied after"))
    pc("set", "key" to "clip_out", "value" to false)
    check("turned on the PC, the phone shows it", has("Only to the PC"))
    fake("text", "text" to "stays on the PC")
    SystemClock.sleep(1500)
    check("and nothing comes", here() == "copied after", here())
    pc("set", "key" to "clip_out", "value" to true)
    SystemClock.sleep(1500)
    check("not later either", here() == "copied after", here())
    fake("text", "text" to "comes again")
    check("the next copy does", until { here() == "comes again" })
    away()
    // The system can lose one of two buttons that are added at once, so each has to be there before the next.
    for (t in listOf("ToPcTile", "FromPcTile")) check(
        "$t can be added",
        (1..3).any {
            sh("cmd statusbar add-tile $pkg/.app.$t")
            until(5000) { ".app.$t" in sh("settings get secure sysui_qs_tiles") }
        },
        sh("settings get secure sysui_qs_tiles").trim(),
    )
    sh("cmd statusbar expand-settings")
    SystemClock.sleep(2500)
    shot("09-tiles")
    fun tiles() =
        texts().filter { "Clip to PC" in it || "Clip from PC" in it || it == "On" || it == "Off" }.joinToString(" | ")
    say("        new buttons: " + tiles())
    // A press can take many seconds on a slow machine. Pressing again before the first one has arrived would
    // switch twice, so it waits long, and looks whether it stays.
    fun tile(t: String, f: () -> Boolean) =
        (1..2).any { n ->
            val s = SystemClock.uptimeMillis()
            sh("cmd statusbar click-tile $pkg/.app.$t")
            val ok = until(20000, f)
            say("        $t, press $n: " + if (ok) "${SystemClock.uptimeMillis() - s} ms" else "nothing in 20 seconds")
            ok && !until(1500) { !f() }
        }
    fun one(k: String) = state().getJSONObject("settings").getBoolean(k)
    check("Quick Settings turns copies to the PC off", tile("ToPcTile") { !one("clip_in") })
    check("and copies from it", tile("FromPcTile") { !one("clip_out") })
    SystemClock.sleep(800)
    shot("09-tiles-off")
    say("        turned off: " + tiles())
    check("and on again", tile("ToPcTile") { one("clip_in") } && tile("FromPcTile") { one("clip_out") })
    sh("cmd statusbar collapse")
    SystemClock.sleep(600)
    val notes = targetContext.getSystemService(android.app.NotificationManager::class.java)
    fun note() = notes.activeNotifications.firstOrNull { it.id == 1 }?.notification
    fun press(t: String) = note()?.actions?.firstOrNull { it.title.toString() == t }?.actionIntent?.send() != null
    if (note() == null) say("        no notification on this Android without permission")
    else {
        check(
            "the notification has both switches",
            until {
                note()!!.actions.map { it.title.toString() } == listOf("Send copy", "To PC: on", "From PC: on")
            },
            note()!!.actions.map { it.title },
        )
        check(
            "and turns them",
            press("From PC: on") &&
                pcHas(true, false) &&
                until { note()!!.actions.any { it.title.toString() == "From PC: off" } },
        )
        press("From PC: off")
        check("both ways", pcHas(true, true))
    }
    // The door for the keyboard is closed to everyone else, this app included.
    check(
        "no other app gets in where the keyboard does",
        try {
            targetContext.contentResolver.call(
                Uri.parse("content://$pkg.bridge"),
                "copied",
                null,
                Bundle().apply { putString("text", "x") },
            )
            false
        } catch (_: SecurityException) {
            true
        },
    )
}

/** Holds the app's icon among all apps, as people do, and picks "Copy to PC" there. */
fun Hands.shortcut(copy: () -> Unit) {
    val d = targetContext.resources.displayMetrics
    copy()
    slide(1, d.widthPixels * .5f, d.heightPixels * .8f, 0f, -d.heightPixels * .6f, steps = 12)
    SystemClock.sleep(1500)
    repeat(4) {
        if (find("LinkWand") == null) {
            slide(1, d.widthPixels * .5f, d.heightPixels * .7f, 0f, -d.heightPixels * .35f)
            SystemClock.sleep(900)
        }
    }
    val i =
        find("LinkWand")
            ?: return say(
                "        this phone's home screen shows no list of apps: " + texts().joinToString(" | ").take(300)
            )
    val r = box(i)
    touch(r.exactCenterX(), r.exactCenterY(), 1200)
    shot("05-shortcut")
    check("the icon's menu is there", sees("Copy to PC", ms = 4000))
    tap("Copy to PC")
    check("and with the shortcut on the icon", until { "from the shortcut" in log() })
}
