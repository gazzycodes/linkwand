package com.urujlabs.linkwand

import android.content.*
import android.graphics.*
import android.os.*
import java.io.File
import org.json.*

// The phone's notifications on the PC, and the app's own.

fun Hands.notifications() {
    val test = "$pkg.test"
    fun send(what: String, vararg kv: Pair<String, Any>) {
        val f = File(targetContext.getExternalFilesDir(null), "send.sh")
        /* Words with spaces only get through a file. */ f.writeText(
            "am broadcast --include-stopped-packages -n $test/$pkg.Poster --es do $what " +
                kv.joinToString(" ") { (k, v) -> if (v is Int) "--ei $k $v" else "--es $k '$v'" }
        )
        sh("sh ${f.path}")
    }
    fun list() =
        (pc("notices") as JSONObject)
            .getJSONArray("list")
            .let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .filter { it.optString("app") == test /* Android has news of its own now and then. */ }
    fun one(t: String) = list().firstOrNull { it.optString("text") == t || it.optString("title") == t }
    fun pops() =
        (fake("log") as JSONArray)
            .let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .filter { it.has("pop") }
    fun there(id: Int) =
        Regex("\\|$test\\|$id\\|").containsMatchIn(sh("dumpsys notification --noredact").substringBefore("mArchive"))
    fun may() = state().getJSONArray("phones").getJSONObject(0).optJSONObject("may")?.optString("notices")
    fun bound() =
        sh("dumpsys notification")
            .substringAfter("Live notification listeners")
            .substringBefore("Snoozed")
            .contains("$pkg.app.Ears")
    if (Build.VERSION.SDK_INT >= 33) sh("pm grant $test android.permission.POST_NOTIFICATIONS")
    send("nothing")
    open()
    sh("input keyevent 3")
    send("plain", "id" to 90, "text" to "before it was allowed")
    SystemClock.sleep(1500)
    check("not allowed: the PC gets nothing", may() == "no" && list().isEmpty(), may())
    log(true)
    var t = SystemClock.uptimeMillis()
    sh("cmd notification allow_listener $pkg/$pkg.app.Ears")
    check("allowed: the PC hears it", until(15000) { may() == "yes" }, "${SystemClock.uptimeMillis() - t} ms")
    check(
        "what was there already is listed",
        until(15000) { one("before it was allowed") != null },
        "${SystemClock.uptimeMillis() - t} ms",
    )
    check("and doesn't pop up", pops().isEmpty())
    val apart =
        (1..5)
            .map {
                val a = System.currentTimeMillis()
                val b = fake("now")
                val c = System.currentTimeMillis()
                Pair(c - a, b.toString().filter { it.isDigit() }.take(13).toLong() - (a + c) / 2)
            }
            .minBy { it.first }
            .second
    val times = ArrayList<Long>()
    for (k in 1..5) {
        log(true)
        send("chat", "id" to 1, "text" to "message $k")
        if (until { pops().isNotEmpty() }) {
            val at =
                sh("dumpsys notification --noredact").substringAfter("|$test|1|").let {
                    Regex("mUpdateTimeMs=(\\d+)").find(it)?.groupValues?.get(1)?.toLong()
                }
            times += (pops().first().optLong("us") / 1000) - (at ?: 0) - apart
        }
        SystemClock.sleep(2200)
    }
    check("messages pop up on the PC", times.size == 5, "after $times ms")
    val m = one("message 5")!!
    check(
        "with their app, sender, box and buttons",
        m.optString("name") == "Test chat" &&
            m.optString("title") == "Somebody" &&
            m.getJSONObject("reply").getJSONArray("quick").length() == 2 &&
            m.getJSONArray("acts").getJSONObject(0).getString("n") == "Mark as read" &&
            m.getJSONArray("lines").length() == 5 &&
            m.getBoolean("face"),
        m.toString().take(700),
    )
    val n = m.getLong("n")
    check("the sender's picture", (pc("notices:face", "n" to n) as JSONObject).getString("data").length > 200)
    check("the app's own picture", (pc("notices:icon", "n" to n) as JSONObject).getString("data").length > 200)
    // Answers.
    log(true)
    t = SystemClock.uptimeMillis()
    pc("notices:reply", "n" to n, "text" to "typed on the PC ü 🌊 & \"so\"")
    check(
        "an answer arrives in the app",
        until {
            one("message 5") == null &&
                list().any { l ->
                    l.getJSONArray("lines").let { a ->
                        a.length() > 0 &&
                            a.getJSONObject(a.length() - 1).let {
                                it.optBoolean("me") && it.optString("text") == "typed on the PC ü 🌊 & \"so\""
                            }
                    }
                }
        },
        "${SystemClock.uptimeMillis() - t} ms, " + list().firstOrNull()?.optJSONArray("lines"),
    )
    SystemClock.sleep(1500)
    check("one's own answer doesn't pop up", pops().isEmpty())
    send("chat", "id" to 1, "text" to "and then")
    check("the next message does", until { pops().isNotEmpty() })
    SystemClock.sleep(1200)
    pc("notices:act", "n" to n, "k" to one("and then")!!.getJSONArray("acts").getJSONObject(0).getString("k"))
    check(
        "Mark as read works, and it goes on both",
        until { list().none { it.optLong("n") == n } && !there(1) },
    )
    // Clearing, both ways.
    send("plain", "id" to 2, "text" to "clear me here")
    until { one("clear me here") != null }
    check("it's on the phone", there(2))
    t = SystemClock.uptimeMillis()
    pc("notices:clear", "n" to one("clear me here")!!.getLong("n"))
    check("cleared on the PC, gone on the phone", until { !there(2) }, "${SystemClock.uptimeMillis() - t} ms")
    send("plain", "id" to 3, "text" to "clear me there")
    until { one("clear me there") != null }
    send("cancel", "id" to 3)
    check("cleared on the phone, gone on the PC", until { one("clear me there") == null })
    // What stays on the phone, and what comes without a pop-up.
    log(true)
    send("ongoing", "id" to 10, "text" to "goes on")
    send("progress", "id" to 11, "text" to "loading")
    send("local", "id" to 12, "text" to "only here")
    send("min", "id" to 13, "text" to "hardly")
    send("soft", "id" to 14, "text" to "softly")
    check("a silent one is listed", until { one("softly") != null })
    SystemClock.sleep(1200)
    check(
        "without a pop-up, and what only goes on stays here",
        pops().isEmpty() &&
            listOf("goes on", "loading", "only here", "hardly").all { one(it) == null } &&
            list().none { it.optString("app").startsWith(pkg) && it.optString("app") == pkg },
        list().map { it.optString("text") },
    )
    send("group", "id" to 20, "text" to "part")
    check("a group comes as its parts", until { listOf("part 0", "part 1", "part 2").all { one(it) != null } })
    SystemClock.sleep(1500)
    check(
        "without a line of its own",
        one("The group's own line") == null,
        list().map { it.optString("title") + ": " + it.optString("text") },
    )
    send("picture", "id" to 30, "text" to "a picture")
    until { one("a picture") != null }
    check(
        "a picture comes along",
        one("a picture")!!.optBoolean("pic") &&
            (pc("notices:pic", "n" to one("a picture")!!.getLong("n")) as JSONObject).getString("data").length > 1000,
    )
    // An app that names a file of LinkWand's as its picture gets nobody to open it.
    for ((k, u) in
        listOf(
                "file:///data/data/$pkg/shared_prefs/linkwand.xml",
                "content://$pkg.files/x",
                "content://$pkg.bridge/x",
            )
            .withIndex()) {
        send("sly", "id" to 40 + k, "text" to "sly $k", "uri" to u)
        until { one("sly $k") != null }
        val r = runCatching { pc("notices:pic", "n" to one("sly $k")!!.getLong("n")).toString() }
        check(
            "a picture that names ${u.take(24)} isn't opened",
            r.isFailure || "err" in r.getOrThrow()!!,
            r.toString().take(200),
        )
    }
    // Codes. From 15 on Android keeps them from other apps.
    log(true)
    send("plain", "id" to 50, "who" to "Shop", "text" to "Your verification code is 554433")
    check(
        "a code comes",
        until { list().any { it.optString("code") == "554433" || it.optString("hidden") == "android" } },
        list().firstOrNull()?.let {
            "hidden: ${it.optString("hidden")}, code: ${it.optString("code")}, title: ${it.optString("title")}"
        },
    )
    until { pops().isNotEmpty() }
    say("        its pop-up: ${pops().firstOrNull()}")
    // After a gap: what came in between is told, what went is gone.
    send("plain", "id" to 60, "text" to "gone in the gap")
    until { one("gone in the gap") != null }
    sh("svc wifi disable")
    /* Some machines have no other way to the PC's side then, so no answer counts as well. */ check(
        "the link breaks",
        until(20000) { runCatching { !linked() }.getOrDefault(true) },
    )
    send("chat", "id" to 61, "text" to "said in the gap")
    send("cancel", "id" to 60)
    runCatching { log(true) }
    sh("svc wifi enable")
    check("back again", until(60000) { linked() })
    check(
        "what was said in the gap is told",
        until(15000) {
            one("said in the gap") != null &&
                pops().any { "said in the gap" in it.toString() || "new from your phone" in it.toString() }
        },
        pops().map { it.optString("title") },
    )
    check("and what went is gone", one("gone in the gap") == null)
    // Many at once: what does it cost?
    send("nothing")
    check("all cleared on the phone, all gone on the PC", until { list().isEmpty() }, list().size)
    log(true)
    val c0 = ticks()
    send("many", "id" to 70, "count" to 200, "text" to "flood")
    SystemClock.sleep(9000)
    say(
        "        200 at once: ${(ticks() - c0) * 10} ms of processor in all, ${pops().size} pop-ups, " +
            "${list().size} listed"
    )
    check("a flood stays small", (ticks() - c0) * 10 < 4000 && pops().size <= 6 && list().size in 1..20)
    send("nothing")
    until { list().isEmpty() }
    // From the PC one app can be kept away. On the phone it comes back.
    send("plain", "id" to 80, "text" to "keep away")
    until { one("keep away") != null }
    pc("notices:mute", "n" to one("keep away")!!.getLong("n"))
    check("kept away from the PC, it goes", until { list().isEmpty() })
    send("plain", "id" to 81, "text" to "still away")
    SystemClock.sleep(1500)
    check("and nothing more of it comes", list().isEmpty())
    SystemClock.sleep(9000)
    /* Its own banner lies over the top of the screen for a while. */ open()
    for (k in 0..3) {
        if (sees("Settings", ms = 3000)) break
        back()
    } /* It opens where it was left. */
    tap("Settings")
    check("Settings open", sees("What this phone allows"))
    reach("Show, answer and clear them there")
    reach("Open")
    tap("Open")
    shot("47-notices")
    reach("Choose apps")
    tap("Choose apps")
    check("the list of apps", sees("Which apps", ms = 15000))
    until { find("Stays on the phone") != null }
    shot("48-apps")
    tap("Test chat")
    check("one tap brings it back", until { one("still away") != null })
    back()
    back()
    back()
    sh("input keyevent 3")
    // Nobody wants them: Android stops waking LinkWand for them.
    check("while a PC wants them LinkWand listens", bound())
    pc("set", "key" to "notices", "value" to false)
    check("switched off on the PC, it stops listening", until(15000) { !bound() })
    check("and the PC has none", list().isEmpty())
    pc("set", "key" to "notices", "value" to true)
    check("switched on again, they are back", until(20000) { one("still away") != null })
    send("nothing")
    until { list().isEmpty() }
    log(true)
}

fun Hands.swipingAway() {
    val nm = targetContext.getSystemService(android.app.NotificationManager::class.java)
    fun note(id: Int) = nm.activeNotifications.firstOrNull { it.id == id }
    fun one(k: String) = state().getJSONObject("settings").getBoolean(k)
    // Files that came leave notifications of their own, enough for Android to fold them together. This one has
    // to stand beside them.
    say("        beside it: " + nm.activeNotifications.count { it.id != 1 } + " others")
    sh("input keyevent 3")
    SystemClock.sleep(1500)
    check("it is there", until { note(1) != null })
    val pc = state().getJSONArray("phones").getJSONObject(0)
    val t = note(1)!!.postTime
    val live = Build.VERSION.SDK_INT >= 34
    val (seen, gone) = away(1, "Connected to", if (live) 4 else 2)
    check("it is in the shade, beside those of the files", seen, texts().joinToString("|").take(300))
    if (live) {
        check("it can be taken away, by a finger or the way a screen reader does it", gone)
        check("and it comes back by itself", until(5000) { note(1) != null })
        check(
            "where one can see it, with the shade still open",
            until(6000) {
                nodes().any { it.isVisibleToUser && it.text?.toString()?.startsWith("Connected to") == true }
            },
        )
        shot("61-back")
        shade()
        check("and in a shade opened anew", inShade("Connected to") != null)
        shot("62-anew")
        check(
            "with both buttons for the clipboard",
            (note(1)?.notification?.actions?.size ?: 0) >= 3,
            note(1)?.notification?.actions?.size,
        )
    } else check("this Android doesn't let go of it", !gone && note(1)?.postTime == t)
    check(
        "without a sound",
        nm.getNotificationChannel("link").let {
            it.sound == null && it.importance <= android.app.NotificationManager.IMPORTANCE_LOW
        },
    )
    check(
        "the link never stopped",
        state().getJSONArray("phones").getJSONObject(0).getBoolean("on") &&
            state().getJSONArray("phones").getJSONObject(0).getString("id") == pc.getString("id"),
    )
    // The button is there only while something else can be cleared.
    sh("cmd notification post -t Other other Something_to_clear")
    shade()
    inShade("Connected to")
    val had = note(1)?.postTime
    if (find("Clear all", "Clear all notifications", "Clear all silent notifications", "Clear") == null) {
        slide(1, 500f, targetContext.resources.displayMetrics.heightPixels * .75f, 0f, -600f)
        SystemClock.sleep(900)
    }
    shot("62-clear-all")
    find("Clear all", "Clear all notifications", "Clear all silent notifications", "Clear")?.let { n ->
        touch(box(n).exactCenterX(), box(n).exactCenterY())
        SystemClock.sleep(3500)
        say("        Clear all ${if (note(1)?.postTime == had) "left it alone" else "took it, too"}")
        shot("62-cleared")
        check("after Clear all it is there too", until(5000) { note(1) != null })
    } ?: say("        no Clear all here")
    sh("cmd statusbar collapse")
    SystemClock.sleep(600)
    log(true)
    val was = one("clip_in")
    note(1)!!.notification.actions.first { it.title.toString().startsWith("To PC") }.actionIntent.send()
    check("its buttons work", until { one("clip_in") != was })
    note(1)!!.notification.actions.first { it.title.toString().startsWith("To PC") }.actionIntent.send()
    until { one("clip_in") == was }
    // Someone who switched Stay connected off doesn't want it back.
    if (Build.VERSION.SDK_INT >= 34) {
        val kept = targetContext.getSharedPreferences("linkwand", 0)
        kept.edit().putBoolean("stay", false).commit()
        val again = away(1, "Connected to")
        shot("63-second-swipe")
        if (!again.second) say("        second swipe: seen ${again.first}, " + texts().joinToString("|").take(300))
        val left = again.second
        SystemClock.sleep(3500)
        check("with Stay connected off it stays away", left && note(1) == null, left)
        kept.edit().putBoolean("stay", true).commit()
    }
    sh("cmd statusbar collapse")
    open()
    check("opening the app brings it again", until { note(1) != null })
}
