package com.urujlabs.linkwand

import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.*
import android.graphics.*
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import java.net.Socket
import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import org.json.*

/**
 * Uses the app the way a person does, on a real Android: reads what is on screen, touches it with fingers, and looks at
 * what arrived on the other side. The PC side runs on the machine around the emulator, without Windows (fake_pc).
 */
class E2e : Instrumentation() {
    private lateinit var ui: UiAutomation
    private var bad = 0
    private var good = 0
    private var only = ""
    private val pkg = "com.urujlabs.linkwand"
    private val home = "/tmp/pc/home"
    private val shots by lazy {
        File(targetContext.getExternalFilesDir(null), "shots").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        only = b?.getString("only") ?: ""
        start()
    }

    private fun say(s: String) {
        android.util.Log.i("E2E", s)
        sendStatus(0, Bundle().apply { putString("stream", s + "\n") })
    }

    private fun sh(c: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(c)).use { it.readBytes().decodeToString() }

    private fun check(what: String, ok: Boolean, more: Any? = null) {
        if (ok) good++ else bad++
        say("  ${if (ok) "ok   " else "FAIL "} $what${more?.let { "  ($it)" } ?: ""}")
        if (!ok) shot("fail-" + what.filter { it.isLetterOrDigit() || it == ' ' }.replace(' ', '-').take(50))
    }

    private fun step(n: String, f: () -> Unit) {
        if (only.isNotEmpty() && only.split(',').none { it in n } && n != "Pairing") return
        say("- $n")
        try {
            f()
        } catch (t: Throwable) {
            bad++
            say("  FAIL  $n broke: $t\n" + t.stackTrace.take(6).joinToString("\n") { "        at $it" })
            shot("broke-" + n.replace(' ', '-'))
            try {
                say("        on screen: " + texts().joinToString(" | ").take(600))
            } catch (_: Throwable) {}
        }
    }

    private fun until(ms: Long = 9000, f: () -> Boolean): Boolean {
        val t = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() - t < ms) {
            if (
                try {
                    f()
                } catch (_: Exception) {
                    false
                }
            )
                return true
            SystemClock.sleep(50)
        }
        return false
    }

    private fun shot(n: String) {
        try {
            SystemClock.sleep(450)
            val b = ui.takeScreenshot() ?: return
            File(shots, "$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
        } catch (_: Exception) {}
    }

    // ---- the PC side ----
    private fun post(path: String, vararg kv: Pair<String, Any?>): Any? {
        val b = JSONObject(mapOf(*kv)).toString().toByteArray()
        return Socket("10.0.2.2", 47180).use { s ->
            s.soTimeout = 20000
            s.getOutputStream().apply {
                write("POST $path HTTP/1.1\r\nHost: x\r\nContent-Length: ${b.size}\r\n\r\n".toByteArray())
                write(b)
                flush()
            }
            val r = s.getInputStream().readBytes().decodeToString()
            val t = r.substringAfter("\r\n\r\n")
            check(r.startsWith("HTTP/1.1 200")) { t }
            JSONTokener(t).nextValue()
        }
    }

    /**
     * Until the page before is forgotten, which takes the app 5.4 seconds, and the light has asked what is there now
     * and has its answer. On a slow machine the camera takes its time to come back, so a fixed wait can be too short.
     */
    private fun looked() {
        SystemClock.sleep(5800)
        log(true)
        SystemClock.sleep(1500)
        val end = SystemClock.uptimeMillis() + 20000
        while (SystemClock.uptimeMillis() < end && Regex("\"near\":").findAll(log()).count() < 2) SystemClock.sleep(300)
        SystemClock.sleep(1200)
        say("        the light asked " + Regex("\"near\":").findAll(log()).count() + " times since")
    }

    private fun pc(w: String, vararg kv: Pair<String, Any?>) = post("/do", "do" to w, *kv)

    private fun fake(t: String, vararg kv: Pair<String, Any?>) = post("/fake", "t" to t, *kv)

    private fun log(clear: Boolean = false) = (fake("log", "clear" to clear) as JSONArray).toString()

    private fun state() = pc("state") as JSONObject

    private fun linked() =
        state().getJSONArray("phones").let { it.length() > 0 && it.getJSONObject(0).getBoolean("on") }

    private fun ask(vararg kv: Pair<String, Any?>) = pc("ask", "q" to JSONObject(mapOf(*kv))) as JSONObject

    // ---- eyes and fingers ----
    private fun nodes(): List<AccessibilityNodeInfo> {
        val o = ArrayList<AccessibilityNodeInfo>()
        fun go(n: AccessibilityNodeInfo?) {
            n ?: return
            n.refresh()
            o += n
            for (i in 0 until n.childCount) go(n.getChild(i))
        }
        val w = ui.windows
        if (w.isEmpty()) go(ui.rootInActiveWindow) else w.sortedByDescending { it.layer }.forEach { go(it.root) }
        return o
    }

    private fun texts() =
        nodes().mapNotNull { it.text?.toString() ?: it.contentDescription?.toString() }.filter { it.isNotBlank() }

    private fun find(vararg t: String): AccessibilityNodeInfo? =
        nodes().let { all ->
            t.firstNotNullOfOrNull { x ->
                all.firstOrNull {
                    it.isVisibleToUser &&
                        (it.text?.toString().equals(x, true) || it.contentDescription?.toString().equals(x, true))
                }
            }
        }

    private fun sees(vararg t: String, ms: Long = 9000) = until(ms) { find(*t) != null }

    private fun has(t: String, ms: Long = 9000) = until(ms) { texts().any { t in it } }

    private fun ev(t0: Long, a: Int, pts: List<PointF>, at: Long = SystemClock.uptimeMillis()) {
        val p =
            Array(pts.size) { i ->
                MotionEvent.PointerProperties().apply {
                    id = i
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                }
            }
        val c =
            Array(pts.size) { i ->
                MotionEvent.PointerCoords().apply {
                    x = pts[i].x
                    y = pts[i].y
                    pressure = 1f
                    size = 1f
                }
            }
        val e = MotionEvent.obtain(t0, at, a, pts.size, p, c, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        ui.injectInputEvent(e, true)
        e.recycle()
    }

    /** One finger, several touches in one piece: how a screen hands over what came in while the phone was busy. */
    private fun bundle(t0: Long, l: List<Pair<Long, PointF>>) {
        if (l.isEmpty()) return
        val p =
            arrayOf(
                MotionEvent.PointerProperties().apply {
                    id = 0
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                }
            )
        fun c(q: PointF) =
            arrayOf(
                MotionEvent.PointerCoords().apply {
                    x = q.x
                    y = q.y
                    pressure = 1f
                    size = 1f
                }
            )
        val e =
            MotionEvent.obtain(
                t0,
                l[0].first,
                2,
                1,
                p,
                c(l[0].second),
                0,
                0,
                1f,
                1f,
                0,
                0,
                InputDevice.SOURCE_TOUCHSCREEN,
                0,
            )
        for ((at, q) in l.drop(1)) e.addBatch(at, c(q), 0)
        ui.injectInputEvent(e, true)
        e.recycle()
    }

    private fun touch(x: Float, y: Float, ms: Long = 50) {
        val t = SystemClock.uptimeMillis()
        ev(t, 0, listOf(PointF(x, y)))
        SystemClock.sleep(ms)
        /* A slow machine must not turn a tap into a long press. */ ev(t, 1, listOf(PointF(x, y)), t + ms)
    }

    /** Several fingers going the same way. */
    private fun slide(
        n: Int,
        x: Float,
        y: Float,
        dx: Float,
        dy: Float,
        steps: Int = 20,
        gap: Float = 160f,
        hold: Long = 0,
    ) {
        val t = SystemClock.uptimeMillis()
        fun at(k: Float): List<PointF> {
            return List(n) { PointF(x + it * gap + dx * k, y + dy * k) }
        }
        val s = at(0f)
        ev(t, 0, s.take(1))
        for (i in 1 until n) ev(t, 5 or (i shl 8), s.take(i + 1))
        SystemClock.sleep(hold)
        for (i in 1..steps) {
            ev(t, 2, at(i / steps.toFloat()))
            SystemClock.sleep(8)
        }
        val e = at(1f)
        for (i in n - 1 downTo 1) ev(t, 6 or (i shl 8), e.take(i + 1))
        ev(t, 1, e.take(1))
    }

    private fun box(n: AccessibilityNodeInfo) = Rect().also { n.getBoundsInScreen(it) }

    private fun tap(vararg t: String, ms: Long = 9000) {
        var n: AccessibilityNodeInfo? = null
        if (
            !until(ms) {
                n = find(*t)
                n != null
            }
        )
            throw IllegalStateException("can't find \"${t.joinToString(" or ")}\"")
        SystemClock.sleep(250)
        n = find(*t) ?: n
        val r = box(n!!)
        touch(r.exactCenterX(), r.exactCenterY())
        SystemClock.sleep(350)
    }

    /** Scrolls down until something is on the screen. */
    private fun reach(t: String) {
        val d = targetContext.resources.displayMetrics
        repeat(6) {
            if (find(t) != null) return
            slide(1, d.widthPixels * .5f, d.heightPixels * .75f, 0f, -d.heightPixels * .3f, hold = 0)
            SystemClock.sleep(700)
        }
    }

    private fun back() {
        sh("input keyevent 4")
        SystemClock.sleep(500)
    }

    private fun shade() {
        sh("cmd statusbar collapse")
        SystemClock.sleep(700)
        for (k in 0..2) {
            sh("cmd statusbar expand-notifications")
            if (until(5000) { find("Manage", "Clear all", "No notifications", "History") != null })
                break /* A slow machine now and then drops the first one. */
        }
        SystemClock.sleep(1200)
    }

    /** A notification with these words, brought into view in the open shade. */
    private fun inShade(words: String): Rect? {
        for (k in 0..4) {
            nodes()
                .firstOrNull { it.isVisibleToUser && it.text?.toString()?.startsWith(words) == true }
                ?.let {
                    return box(it)
                }
            slide(1, 500f, targetContext.resources.displayMetrics.heightPixels * .75f, 0f, -500f)
            SystemClock.sleep(700)
        }
        return null
    }

    /**
     * Takes a notification away as people do: a drag right across, one to the left, a flick, and then the way a screen
     * reader does it. True once it is gone. [seen] says whether it was there at all.
     */
    private fun away(id: Int, words: String, tries: Int = 4): Pair<Boolean, Boolean> {
        val nm = targetContext.getSystemService(android.app.NotificationManager::class.java)
        shade()
        var seen = false
        val was = nm.activeNotifications.firstOrNull { n -> n.id == id }?.postTime ?: return false to false
        val w = targetContext.resources.displayMetrics.widthPixels.toFloat()
        val how = listOf("a drag to the right", "a drag to the left", "a flick", "the screen reader's way")
        for (k in 0 until tries) {
            val b = inShade(words) ?: return seen to false
            seen = true
            if (k == 0) shot("60-shade")
            val y = b.exactCenterY()
            when (k) {
                0 -> slide(1, w * .14f, y, w * .8f, 6f, steps = 22, gap = 0f)
                1 -> slide(1, w * .86f, y, -w * .8f, 6f, steps = 22, gap = 0f)
                2 -> slide(1, w * .25f, y, w * .7f, 4f, steps = 7, gap = 0f)
                else -> {
                    var n = nodes().firstOrNull { it.isVisibleToUser && it.text?.toString()?.startsWith(words) == true }
                    while (
                        n != null &&
                            n.actionList.none {
                                it.id == android.view.accessibility.AccessibilityNodeInfo.ACTION_DISMISS
                            }
                    ) n = n.parent
                    say(
                        "        asked for: ${n?.className}, " +
                            "${n?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_DISMISS)}"
                    )
                }
            }
            // It may be back already: a new one has a new time.
            if (until(1500) { nm.activeNotifications.firstOrNull { n -> n.id == id }?.postTime != was }) {
                say("        gone with ${how[k]}")
                return true to true
            }
            SystemClock.sleep(500)
            shot("60-not-gone-$k")
        }
        return seen to false
    }

    private fun open(page: String = "") {
        targetContext.startActivity(
            Intent()
                .setClassName(pkg, "$pkg.ui.MainActivity")
                .setAction("open.$page")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("page", page)
        )
        SystemClock.sleep(900)
    }

    private val board
        get() = targetContext.getSystemService(ClipboardManager::class.java)

    private fun <T> main(f: () -> T): T {
        var r: Result<T>? = null
        runOnMainSync { r = runCatching(f) }
        return r!!.getOrThrow()
    }

    /** Holds the app's icon among all apps, as people do, and picks "Copy to PC" there. */
    private fun shortcut(copy: () -> Unit) {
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

    private fun ticks() =
        File("/proc/self/stat").readText().substringAfterLast(')').trim().split(' ').let {
            it[11].toLong() + it[12].toLong()
        }

    private fun frames() =
        Regex("Total frames rendered: (\\d+)").findAll(sh("dumpsys gfxinfo $pkg")).sumOf { it.groupValues[1].toLong() }

    private fun rows(u: Uri, where: String, vararg a: String): List<Pair<String, Long>> =
        targetContext.contentResolver.query(u, arrayOf("_display_name", "_size", "_id"), where, a, "_id DESC")!!.use { c
            ->
            List(c.count) {
                c.moveToPosition(it)
                c.getString(0) to c.getLong(1)
            }
        }

    private val downloads
        get() = MediaStore.Downloads.EXTERNAL_CONTENT_URI

    private fun hash(s: java.io.InputStream) =
        MessageDigest.getInstance("SHA-256").let { d ->
            s.use {
                val b = ByteArray(1 shl 16)
                while (true) {
                    val n = it.read(b)
                    if (n < 0) break
                    d.update(b, 0, n)
                }
            }
            d.digest().joinToString("") { "%02x".format(it) }
        }

    override fun onStart() {
        ui = getUiAutomation()
        ui.serviceInfo =
            ui.serviceInfo.apply {
                flags =
                    flags or
                        android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                        android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
        say("Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT})")
        try {
            all()
        } catch (t: Throwable) {
            bad++
            say("  FAIL  $t")
        }
        say("$good passed, $bad failed")
        if (bad == 0) say("ALL GOOD")
        finish(if (bad == 0) Activity.RESULT_OK else 1, Bundle())
    }

    // ---- the webcam ----

    private fun cam() = pc("cam:state") as JSONObject

    private fun flows(ms: Long = 15000) = until(ms) { cam().let { !it.isNull("live") && it.optBoolean("flows") } }

    private fun scene(name: String) = until { cam().getString("scene") == name }

    /** Stop in the notification. The camera, the PC and the notification each have to agree. */
    private fun stopFromShade(which: String) {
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
    private fun look(vararg who: String) =
        pc("cam:show", "v" to JSONObject(mapOf("watch" to JSONArray(who.toList())))) as JSONObject

    private fun cameraOff(ms: Long = 9000) =
        until(ms) { Regex("Active Camera Clients:\\s*\\[\\s*\\]").containsMatchIn(sh("dumpsys media.camera")) }

    private fun posted() = sh("dumpsys notification --noredact").substringBefore("mArchive")

    private fun shown() = look("Meetings").getInt("count")

    /** Pictures a second from this phone, once things have settled. */
    private fun rate(seconds: Int): Double {
        SystemClock.sleep(seconds * 1000L)
        return cam().getJSONObject("numbers").getDouble("rate")
    }

    private fun webcam() {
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
     * The older test phones' own back camera gives its pictures times from before the start, for some minutes, and a
     * video chip rightly leaves those out. Real phones don't do this, so it's waited out here.
     */
    private fun clock() {
        if (Build.VERSION.SDK_INT >= 33 || flows(6000)) return
        val began = SystemClock.uptimeMillis()
        until(720_000) {
            SystemClock.sleep(2000)
            flows(100)
        }
        say("        this test phone's camera clock was off for ${(SystemClock.uptimeMillis() - began) / 1000} s")
        if (sees("Live. Touch to wake.", ms = 1500)) touch(400f, 900f)
    }

    private fun webcamButtons() {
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
    private fun light() =
        sh("logcat -d -s linkwand:I")
            .lines()
            .lastOrNull { "its light" in it }
            ?.let { if ("holds its light" in it) "holds" else "lets" }

    private fun holdLight() {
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

    private fun bar() =
        nodes().firstOrNull {
            it.isVisibleToUser && it.className == "android.widget.SeekBar" && it.contentDescription == "Zoom"
        }

    /** A finger on the zoom slider for four seconds, while the PC answers all the time. */
    private fun pullZoom() {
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
    private fun listening() =
        targetContext.getSystemService(android.media.AudioManager::class.java).activeRecordingConfigurations.size

    private fun mic() = cam().getJSONObject("mic")

    private fun played() =
        (pc("cam:show", "v" to JSONObject(mapOf("watch" to JSONArray(listOf("Meetings")), "heard" to true)))
                as JSONObject)
            .getDouble("seconds")

    private fun microphone() {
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

    private fun webcamAway() {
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

    private fun webcamEnds() {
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

    /**
     * The two ways to the page: from outside it only shows, and the button in this app's own notification goes live.
     */
    private fun webcamOpened() {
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

    private fun all() {
        fun cams(v: android.view.View): android.view.TextureView? =
            (v as? android.view.TextureView)
                ?: (v as? android.view.ViewGroup)?.let { g ->
                    (0 until g.childCount).firstNotNullOfOrNull { cams(g.getChildAt(it)) }
                }
        fun cam() = main {
            android.view.inspector.WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull { cams(it) }
        }
        fun stamp() = cam().let { c -> main { c?.surfaceTexture?.timestamp ?: 0L } }

        /** Pictures come, new ones all the time, and they show something. */
        fun live(): String? {
            var a = stamp()
            var fresh = 0
            repeat(8) {
                SystemClock.sleep(150)
                val b = stamp()
                if (b != a) fresh++
                a = b
            }
            val px =
                cam()
                    .let { c ->
                        main {
                            c?.getBitmap(36, 48)?.let { b ->
                                IntArray(36 * 48).also { b.getPixels(it, 0, 36, 0, 0, 36, 48) }
                            }
                        }
                    }
                    ?.map { android.graphics.Color.green(it) } ?: return "no camera view"
            val mid = px.average()
            val spread = kotlin.math.sqrt(px.sumOf { (it - mid) * (it - mid) } / px.size)
            return if (fresh >= 3 && spread > 5) null
            else "$fresh of 8 looks were new, spread ${spread.toInt()}, middle ${mid.toInt()}"
        }
        step("Pairing") {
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
        step("Clipboard") {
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
        step("Shared by another app") {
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
                    "${it.optString("state")}, ${it.optInt("files")} files, " +
                        "${it.optString("note")}${it.optString("err")}",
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
        step("Very long copies") {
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
        step("Switching the clipboard") {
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
                texts()
                    .filter { "Clip to PC" in it || "Clip from PC" in it || it == "On" || it == "Off" }
                    .joinToString(" | ")
            say("        new buttons: " + tiles())
            // A press can take many seconds on a slow machine. Pressing again before the first one has arrived would
            // switch twice, so it waits long, and looks whether it stays.
            fun tile(t: String, f: () -> Boolean) =
                (1..2).any { n ->
                    val s = SystemClock.uptimeMillis()
                    sh("cmd statusbar click-tile $pkg/.app.$t")
                    val ok = until(20000, f)
                    say(
                        "        $t, press $n: " +
                            if (ok) "${SystemClock.uptimeMillis() - s} ms" else "nothing in 20 seconds"
                    )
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
            fun press(t: String) =
                note()?.actions?.firstOrNull { it.title.toString() == t }?.actionIntent?.send() != null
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
        step("Files") {
            val big = "$home/big.bin"
            val h = File(targetContext.cacheDir, "h")
            pc("send", "paths" to JSONArray(listOf("$home/photo.png", "$home/note.txt")))
            check(
                "a photo lands in the gallery",
                until {
                    rows(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "_display_name=?", "photo.png").isNotEmpty()
                },
            )
            check("a file lands in Download", until { rows(downloads, "_display_name=?", "note.txt").isNotEmpty() })
            val t = System.nanoTime()
            pc("send", "paths" to JSONArray(listOf(big)))
            check(
                "150 MB arrive",
                until(90000) {
                    rows(downloads, "_display_name=?", "big.bin").any { it.second == 150_000_000L } &&
                        state().getJSONArray("moves").getJSONObject(0).getString("state") == "done"
                },
                "${150_000_000_000 / ((System.nanoTime() - t) / 1000) / 1000} MB/s",
            )
            targetContext.contentResolver
                .query(downloads, arrayOf("_id"), "_display_name=?", arrayOf("big.bin"), "_id DESC")!!
                .use { c ->
                    c.moveToFirst()
                    val u = ContentUris.withAppendedId(downloads, c.getLong(0))
                    check(
                        "bit for bit",
                        hash(targetContext.contentResolver.openInputStream(u)!!) ==
                            (fake("x", "hash" to big) as String),
                    )
                    targetContext.startActivity(
                        Intent(Intent.ACTION_SEND)
                            .setClassName(pkg, "$pkg.app.SendActivity")
                            .setType("*/*")
                            .putExtra(Intent.EXTRA_STREAM, u)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    )
                    check(
                        "and go back through Share",
                        until(90000) {
                            (fake("x", "hash" to "$home/Downloads/big.bin") as? String) ==
                                (fake("x", "hash" to big) as String)
                        },
                    )
                }
            open()
            shot("06-moved")
            tap("All")
            check("the list shows them", has("big.bin"))
            shot("07-moves")
            back()
            h.delete()
            log(true)
            fake("files", "paths" to JSONArray(listOf("$home/note2.txt")))
            check("files copied on the PC are offered", has("note2.txt"))
            shot("08-offer")
            tap("Get")
            check("and come over", until { rows(downloads, "_display_name=?", "note2.txt").isNotEmpty() })
        }
        step("Folders") {
            // Two folders of the person's own, picked in Android's window for that. No permission is needed for it.
            val kept = targetContext.getSharedPreferences("linkwand", 0)
            fun choose(k: String, u: Uri) {
                kept.edit().putString(k, u.toString()).apply()
            }
            val tree = { n: String ->
                android.provider.DocumentsContract.buildTreeDocumentUri(
                    "com.android.externalstorage.documents",
                    "primary:$n",
                )
            }
            val here = "/storage/emulated/0"
            sh("mkdir -p $here/Movies/Trips")
            sh("mkdir -p $here/Documents/Letters")
            fun ls(p: String) = sh("ls $here/$p").trim().split('\n').filter { it.isNotBlank() }
            fun note() = state().getJSONArray("moves").getJSONObject(0).optString("note")
            fun done() = until(30000) { state().getJSONArray("moves").getJSONObject(0).getString("state") == "done" }
            fun send(vararg n: String) {
                pc("send", "paths" to JSONArray(n.map { "$home/$it" }))
                SystemClock.sleep(400)
                done()
            }
            // Not picked by a person, so the app may not write there. It has to say so and use the usual place.
            choose("to.files", tree("Documents/Letters"))
            val had = rows(downloads, "_display_name LIKE ?", "note2%").size
            send("note2.txt")
            check(
                "a folder it can't use: the file is in the usual place",
                until { rows(downloads, "_display_name LIKE ?", "note2%").size > had },
            )
            check("and the PC hears why", "Letters" in note(), note())
            fun home() {
                open()
                repeat(3) { if (find("Trackpad") == null) back() }
            }

            /** Brings a row with all of its height onto the screen, clear of the bar at the bottom. */
            fun show(t: String) {
                val h = targetContext.resources.displayMetrics.heightPixels
                val w = targetContext.resources.displayMetrics.widthPixels
                repeat(8) {
                    val n = find(t)
                    if (n != null && box(n).bottom < h * .8f) return
                    slide(1, w * .5f, h * .7f, 0f, -h * .25f)
                    SystemClock.sleep(700)
                }
            }
            fun places() {
                home()
                tap("Settings")
                show("Everything else")
            }
            fun pick(row: String) {
                show(row)
                val r =
                    nodes().firstOrNull { it.text?.toString() == row }?.let { box(it) }
                        ?: throw IllegalStateException("no row $row")
                val b =
                    nodes()
                        .filter { it.text?.toString() == "Change" }
                        .minByOrNull { kotlin.math.abs(box(it).centerY() - r.centerY()) }!!
                touch(box(b).exactCenterX(), box(b).exactCenterY())
                SystemClock.sleep(2500)
                shot("44-android-asks-$row")
                if (
                    !until(9000) {
                        nodes().any { n ->
                            n.isEnabled &&
                                n.text?.toString()?.let {
                                    it.equals("Use this folder", true) || it.startsWith("Allow access to", true)
                                } == true
                        }
                    }
                )
                    throw IllegalStateException("no folder window: " + texts().joinToString("|").take(300))
                val u =
                    nodes().first { n ->
                        n.text?.toString()?.let {
                            it.equals("Use this folder", true) || it.startsWith("Allow access to", true)
                        } == true
                    }
                touch(box(u).exactCenterX(), box(u).exactCenterY())
                SystemClock.sleep(1500)
                if (sees("Allow", ms = 4000)) tap("Allow")
                SystemClock.sleep(900)
            }
            places()
            shot("43-places")
            choose("to.photos", tree("Movies/Trips"))
            places()
            pick("Everything else")
            show("Everything else")
            check("the folder's name is there", has("Documents, Letters"), texts().joinToString("|").take(400))
            shot("45-chosen")
            pick("Photos and videos")
            check("and the other one's", has("Movies, Trips"))
            shot("46-both")
            send("note2.txt", "photo.png")
            check(
                "a file lands in the chosen folder",
                until { "note2.txt" in ls("Documents/Letters") },
                ls("Documents/Letters"),
            )
            check("a photo in its own", until { "photo.png" in ls("Movies/Trips") }, ls("Movies/Trips"))
            check("nothing to explain now", note().isEmpty(), note())
            send("note2.txt")
            check(
                "the same name twice keeps both",
                ls("Documents/Letters").count { it.startsWith("note2") && it.endsWith(".txt") } == 2,
                ls("Documents/Letters"),
            )
            val big = "$home/big.bin"
            val t = System.nanoTime()
            send("big.bin")
            check(
                "150 MB arrive whole",
                until(60000) {
                    sh("sha256sum $here/Documents/Letters/big.bin").substringBefore(' ') ==
                        (fake("x", "hash" to big) as String)
                },
                "${150_000_000_000 / ((System.nanoTime() - t) / 1000) / 1000} MB/s",
            )
            check("no leftovers", ls("Documents/Letters").none { "linkwand-part" in it }, ls("Documents/Letters"))
            home()
            check("the list shows it", has("big.bin"))
            sh("rm -r $here/Movies/Trips")
            val shelf =
                rows(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        "relative_path LIKE ? and _display_name LIKE 'photo%'",
                        "Pictures/LinkWand/%",
                    )
                    .size
            send("photo.png")
            check("the folder is gone: said on the PC", "Trips" in note(), note())
            check(
                "and in the gallery again",
                until {
                    rows(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                            "relative_path LIKE ? and _display_name LIKE 'photo%'",
                            "Pictures/LinkWand/%",
                        )
                        .size > shelf
                },
            )
            home()
            check("and said here", has("couldn't be used"))
            shot("47-gone")
            places()
            repeat(2) {
                show("Back to the usual place")
                if (sees("Back to the usual place", ms = 1500)) tap("Back to the usual place")
            }
            check("one tap goes back to the usual", !kept.contains("to.files") && !kept.contains("to.photos"))
            check(
                "Android's permission is given back too",
                targetContext.contentResolver.persistedUriPermissions.isEmpty(),
                targetContext.contentResolver.persistedUriPermissions,
            )
            back()
            sh("rm -r $here/Documents/Letters")
        }
        step("Whole folders") {
            // A folder with folders in it, one of them empty, and names that aren't plain letters, picked in Android's
            // own window.
            val d = "/storage/emulated/0/Documents"
            sh("rm -r $d/Trip")
            sh("mkdir -p $d/Trip/deep/er $d/Trip/nothing")
            sh("cp /system/etc/hosts $d/Trip/a.txt")
            sh("cp /system/etc/hosts $d/Trip/deep/caf\u00e9-\u6771\u4eac.txt")
            sh("dd if=/dev/urandom of=$d/Trip/deep/er/film.bin bs=1048576 count=30")
            fun inside(p: String) =
                (fake("x", "inside" to p) as? JSONArray)?.let { l -> List(l.length()) { l.getString(it) } }
                    ?: emptyList()
            fun into(n: String): Boolean {
                for (k in 1..3) {
                    nodes()
                        .firstOrNull { it.isVisibleToUser && it.text?.toString() == n && box(it).top > 250 }
                        ?.let {
                            touch(box(it).exactCenterX(), box(it).exactCenterY())
                            SystemClock.sleep(1800)
                            return true
                        }
                    slide(1, 500f, targetContext.resources.displayMetrics.heightPixels * .7f, 0f, -600f)
                    SystemClock.sleep(900)
                }
                return false
            }
            fun choose(): Boolean {
                SystemClock.sleep(2500)
                /* It may still stand where it was the last time. */ if (
                    find("Files in Trip", "Files on Trip") == null
                ) {
                    shot("48-opens")
                    if (find("Documents") == null)
                        find("Show roots")?.let {
                            touch(box(it).exactCenterX(), box(it).exactCenterY())
                            SystemClock.sleep(1500)
                            val w = nodes().filter { it.isVisibleToUser && it.text != null && box(it).left < 700 }
                            shot("48-roots")
                            w.firstOrNull {
                                    val t = it.text.toString()
                                    t.equals(Build.MODEL, true) ||
                                        t.startsWith("Android SDK") ||
                                        t.startsWith("sdk_gphone") ||
                                        t.startsWith("Internal")
                                }
                                ?.let { r ->
                                    touch(box(r).exactCenterX(), box(r).exactCenterY())
                                    SystemClock.sleep(1800)
                                } ?: say("        roots: " + w.map { it.text })
                        }
                    if (!into("Documents") || !into("Trip")) {
                        say("        the folder window shows: " + texts().joinToString("|").take(500))
                        shot("48-lost")
                        return false
                    }
                }
                shot("48-picked")
                val u =
                    nodes().firstOrNull { n ->
                        n.text?.toString()?.let {
                            it.equals("Use this folder", true) || it.startsWith("Allow access to", true)
                        } == true
                    } ?: return false
                touch(box(u).exactCenterX(), box(u).exactCenterY())
                SystemClock.sleep(1500)
                if (sees("Allow", ms = 4000)) tap("Allow")
                return true
            }
            val want =
                listOf("a.txt", "deep/", "deep/caf\u00e9-\u6771\u4eac.txt", "deep/er/", "deep/er/film.bin", "nothing/")
                    .sorted()
            val film = sh("sha256sum $d/Trip/deep/er/film.bin").substringBefore(' ')
            open()
            repeat(3) { if (!sees("Send a folder", ms = 7000)) back() }
            shot("48-home")
            tap("Send a folder")
            check("Android's window for folders", choose())
            val to = "$home/Downloads/Trip"
            check(
                "the whole folder is on the PC, the empty one too",
                until(60000) { inside(to) == want && fake("x", "hash" to "$to/deep/er/film.bin") == film },
                inside(to),
            )
            tap("All")
            check("the list says so, by the folder's name", has("Trip"), texts().joinToString("|").take(300))
            shot("48-sent")
            back()
            // Into the folder that is open on the PC.
            open()
            tap("PC files")
            check("places", sees("Documents"))
            tap("Documents")
            check("a folder of the PC", has("Report.pdf"))
            tap("Add here")
            tap("A whole folder from this phone")
            check("the window again", choose())
            check(
                "it lands in the open folder",
                until(60000) { inside("$home/Documents/Trip") == want },
                inside("$home/Documents/Trip"),
            )
            check("and shows up there", has("Trip", 12000))
            shot("48-there")
            back()
            back()
            // Dragged onto LinkWand. Android hands over what another app drags in exactly this way.
            val name = "dropped-${SystemClock.uptimeMillis()}.txt"
            val u =
                targetContext.contentResolver.insert(
                    downloads,
                    android.content.ContentValues().apply { put("_display_name", name) },
                )!!
            targetContext.contentResolver.openOutputStream(u)!!.use { it.write("let go".toByteArray()) }
            val w = targetContext.resources.displayMetrics
            fun drag(c: ClipData, during: () -> Unit) {
                val root = main {
                    android.view.inspector.WindowInspector.getGlobalWindowViews().first { it.hasWindowFocus() }
                }
                val t = SystemClock.uptimeMillis()
                val a = PointF(w.widthPixels * .3f, w.heightPixels * .3f)
                val b = PointF(w.widthPixels * .5f, w.heightPixels * .55f)
                ev(t, 0, listOf(a), t)
                SystemClock.sleep(60)
                val on = main {
                    root.startDragAndDrop(
                        c,
                        object : android.view.View.DragShadowBuilder() {
                            override fun onProvideShadowMetrics(s: android.graphics.Point, p: android.graphics.Point) {
                                s.set(120, 120)
                                p.set(60, 60)
                            }

                            override fun onDrawShadow(g: android.graphics.Canvas) {
                                g.drawColor(0x8800FFFF.toInt())
                            }
                        },
                        null,
                        android.view.View.DRAG_FLAG_GLOBAL or android.view.View.DRAG_FLAG_GLOBAL_URI_READ,
                    )
                }
                if (!on) say("        Android didn't start the drag")
                for (k in 1..12) {
                    SystemClock.sleep(40)
                    ev(t, 2, listOf(PointF(a.x + (b.x - a.x) * k / 12, a.y + (b.y - a.y) * k / 12)))
                }
                SystemClock.sleep(500)
                during()
                ev(t, 1, listOf(b))
                SystemClock.sleep(900)
            }
            open()
            repeat(3) { if (!sees("Send a folder", ms = 7000)) back() }
            drag(ClipData.newUri(targetContext.contentResolver, name, u)) {
                check(
                    "while something hangs over it, it says where it goes",
                    has("Drop to send", 4000),
                    texts().joinToString("|").take(200),
                )
                shot("49-over")
            }
            check(
                "let go: it is on the PC",
                until(20000) { "$name" in inside("$home/Downloads") },
                inside("$home/Downloads"),
            )
            check("and the page is itself again", !has("Drop to send", 300))
            open()
            tap("PC files")
            tap("Documents")
            check("the folder again", has("Report.pdf"))
            drag(ClipData.newUri(targetContext.contentResolver, name, u)) {
                check("over an open folder it names that one", has("into Documents", 4000))
                shot("49-into")
            }
            check("and it lands there", until(20000) { name in inside("$home/Documents") }, inside("$home/Documents"))
            back()
            back()
            open()
            log(true)
            drag(ClipData.newPlainText("words", "words let go over it")) {
                check("words: it says that they are copied", has("Drop to copy it to your PC", 4000))
            }
            check("and they are on the PC", until { "words let go over it" in log() }, log().take(200))
            sh("rm -r $d/Trip")
            targetContext.contentResolver.delete(u, null, null)
        }
        step("Control") {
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
                val d =
                    sent
                        .mapNotNull { s -> got.firstOrNull { it >= s - best / 2 - 1000 }?.let { (it - s) / 1000 } }
                        .sorted()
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
                    Regex("Text\\(\\\\\"(.*?)\\\\\"\\)").findAll(log()).joinToString("") { it.groupValues[1] } ==
                        "hello"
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
        step("Setting off") {
            open("control")
            check("the trackpad opens", sees("Tune"))
            val d = targetContext.resources.displayMetrics
            val u = d.density
            val x0 = d.widthPixels * .4f
            val y0 = d.heightPixels * .4f

            /**
             * Down, a short rest, then this many dp a second for so long, in this direction: what the PC gets, in
             * pixels along the way.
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
             * A touch every 8 ms, like a screen. [busy] is a while in which the phone hears nothing and then gets all
             * of it at once.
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
        step("Tuning") {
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
        step("Browsing") {
            for (p in
                if (Build.VERSION.SDK_INT >= 33) listOf("READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO")
                else listOf("READ_EXTERNAL_STORAGE")) ui.grantRuntimePermission(pkg, "android.permission.$p")
            open()
            tap("PC files")
            check("places", sees("Documents"))
            shot("20-files")
            tap("Documents")
            check("a folder", has("Report.pdf"))
            shot("21-folder")
            tap("Report.pdf")
            SystemClock.sleep(600)
            shot("22-file")
            back()
            back()
            back()
            val p = ask("t" to "photos")
            check(
                "the PC sees the phone's photos",
                p.optJSONArray("items")?.length()?.let { it > 0 } == true,
                p.toString().take(160),
            )
            val id = p.getJSONArray("items").getJSONObject(0)
            val th = ask("t" to "thumb", "id" to id.opt("id"), "ref" to id.opt("ref"), "size" to 200)
            check("and their previews", th.optString("data").length > 200, th.toString().take(80))
            val pl = ask("t" to "places")
            say("        places: " + pl.toString().take(300))
        }
        step("Albums") {
            for (p in
                if (Build.VERSION.SDK_INT >= 33) listOf("READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO")
                else listOf("READ_EXTERNAL_STORAGE")) ui.grantRuntimePermission(pkg, "android.permission.$p")
            val r = targetContext.contentResolver
            val table = MediaStore.Images.Media.getContentUri("external_primary")

            /** A photo with the date inside that a camera writes. */
            fun photo(dir: String, n: String, day: String?, side: Int = 40) {
                val f = File(targetContext.cacheDir, n)
                Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
                    .apply { eraseColor(n.hashCode() or (255 shl 24)) }
                    .let { b -> f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 100, it) } }
                if (day != null)
                    android.media.ExifInterface(f.path).apply {
                        setAttribute("DateTimeOriginal", day)
                        setAttribute("DateTime", day)
                        setAttribute("OffsetTimeOriginal", "+00:00")
                        setAttribute("OffsetTime", "+00:00")
                        saveAttributes()
                    }
                val u =
                    r.insert(
                        table,
                        android.content.ContentValues().apply {
                            put("_display_name", n)
                            put("mime_type", "image/jpeg")
                            put("relative_path", dir)
                            put("is_pending", 1)
                        },
                    )!!
                r.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
                r.update(u, android.content.ContentValues().apply { put("is_pending", 0) }, null, null)
                f.delete()
            }
            photo("DCIM/Camera", "march.jpg", "2024:03:05 10:00:00")
            photo("DCIM/Camera", "june.jpg", "2025:06:20 10:00:00", 900)
            photo("Pictures/Holiday", "older.jpg", "2023:01:02 10:00:00")
            photo("Pictures/Screenshots", "Screenshot_1.jpg", null)
            SystemClock.sleep(1200)
            fun names(vararg kv: Pair<String, Any?>) =
                ask("t" to "photos", "count" to 400, *kv).getJSONArray("items").let { l ->
                    (0 until l.length()).map { l.getJSONObject(it).getString("n") }
                }
            val al = ask("t" to "albums")
            val list = al.getJSONArray("albums").let { l -> (0 until l.length()).map { l.getJSONObject(it) } }
            fun album(n: String) = list.firstOrNull { it.getString("n") == n }
            say(
                "        " +
                    list.joinToString { it.getString("n") + " " + it.getInt("count") } +
                    ", " +
                    listOf("all", "photos", "videos", "shots").joinToString { it + " " + al.optInt(it) }
            )
            check(
                "the camera's album is first, the others follow",
                list.first().getString("n") == "Camera" &&
                    album("Holiday")?.getInt("count") == 1 &&
                    album("Screenshots") != null,
                list.map { it.getString("n") },
            )
            check(
                "an album holds only its own",
                names("album" to album("Holiday")!!.getString("id")) == listOf("older.jpg"),
                names("album" to album("Holiday")!!.getString("id")),
            )
            check(
                "its cover can be shown",
                ask("t" to "thumb", "id" to album("Holiday")!!.getString("cover"), "size" to 200)
                    .optString("data")
                    .length > 200,
            )
            val taken = names()
            check(
                "by the day they were taken",
                taken.indexOf("june.jpg") < taken.indexOf("march.jpg") &&
                    taken.indexOf("march.jpg") < taken.indexOf("older.jpg"),
                taken.take(12),
            )
            check(
                "the oldest first",
                names("old" to true).let {
                    it.indexOf("older.jpg") < it.indexOf("march.jpg") && it == taken.reversed()
                },
                names("old" to true).take(12),
            )
            val added = names("by" to "added")
            check(
                "by when they came here",
                added.indexOf("Screenshot_1.jpg") < added.indexOf("older.jpg") &&
                    added.indexOf("older.jpg") < added.indexOf("june.jpg") &&
                    added.indexOf("june.jpg") < added.indexOf("march.jpg"),
                added.take(12),
            )
            check(
                "by size",
                ask("t" to "photos", "by" to "size", "count" to 400).getJSONArray("items").let { l ->
                    (1 until l.length()).all {
                        l.getJSONObject(it - 1).getLong("s") >= l.getJSONObject(it).getLong("s")
                    }
                },
            )
            check(
                "only screenshots",
                names("kind" to "shots").let { "Screenshot_1.jpg" in it && "march.jpg" !in it },
                names("kind" to "shots"),
            )
            check(
                "only videos",
                names("kind" to "videos").none { it.endsWith(".jpg") },
                names("kind" to "videos").take(5),
            )
            val m = ask("t" to "months").getJSONArray("months").toString()
            check("the months are known", "[2025,6,1]" in m && "[2024,3,1]" in m && "[2023,1,1]" in m, m)
            // A phone with twenty thousand photos.
            val t0 = SystemClock.uptimeMillis()
            for (k in 0 until 40) r.bulkInsert(
                table,
                Array(500) { i ->
                    android.content.ContentValues().apply {
                        put("_display_name", "many-${k * 500 + i}.jpg")
                        put("mime_type", "image/jpeg")
                        put("relative_path", "Pictures/Many")
                        put("date_modified", 1_500_000_000L + (k * 500L + i) * 9000)
                    }
                },
            )
            say("        20,000 rows in ${SystemClock.uptimeMillis() - t0} ms")
            val alone =
                (1..5).map {
                    val t = SystemClock.uptimeMillis()
                    state()
                    SystemClock.uptimeMillis() - t
                }
            say("        a question alone takes $alone ms here")
            fun time(n: String, most: Long, f: () -> JSONObject): JSONObject {
                val l = LongArray(3)
                var o = JSONObject()
                for (i in l.indices) {
                    val t = SystemClock.uptimeMillis()
                    o = f()
                    l[i] = SystemClock.uptimeMillis() - t
                }
                l.sort()
                check("with 20,000 photos: $n", l[1] < most, "${l.toList()} ms")
                return o
            }
            val first = time("the first page", 1500) { ask("t" to "photos", "count" to 120) }
            check("it knows how many", first.optInt("total") >= 20000, first.optInt("total"))
            time("a page far down", 1500) { ask("t" to "photos", "from" to 18000, "count" to 120) }
            time("the albums", 2500) { ask("t" to "albums") }
            time("the months", 2500) { ask("t" to "months") }
            time("choosing them all, a quarter at a time", 2500) { ask("t" to "ids", "from" to 5000) }
            // Only tidying up. Android stumbles over thousands of rows without files, which no real phone has.
            for (n in listOf("Pictures/Holiday/", "DCIM/Camera/", "Pictures/Many/")) try {
                r.delete(table, "relative_path=?", arrayOf(n))
            } catch (e: RuntimeException) {
                say("        tidying up: ${e.message}")
            }
            try {
                r.delete(table, "_display_name=?", arrayOf("Screenshot_1.jpg"))
            } catch (_: RuntimeException) {}
        }
        step("Point to grab") {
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
        step("Tuning the aim") {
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
            val first = cam()!!.surfaceTexture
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
            check("without losing its picture for a moment", cam()?.surfaceTexture === first)
            check("and finds the monitor", has("Aim at something", 12000))
            tap("Tune")
            tap("Reset")
            tap("Done")
            // Whatever takes the surface away, the camera comes back by itself.
            cam()!!.let { c ->
                main {
                    val g = c.parent as android.view.ViewGroup
                    g.removeView(c)
                    g.addView(c, 0)
                }
            }
            check(
                "a lost surface: it comes back by itself",
                until(8000) { live() == null } && has("Aim at something", 12000),
                live(),
            )
            // No pictures, as when the camera hangs.
            cam()!!.let { c ->
                c.javaClass
                    .getDeclaredMethod("stop")
                    .apply { isAccessible = true }
                    .let { m ->
                        val h =
                            c.javaClass.getDeclaredMethod("getH").apply { isAccessible = true }.invoke(c)
                                as android.os.Handler
                        h.post { m.invoke(c) }
                    }
            }
            check("no pictures: it says so", has("Waiting for the camera", 5000))
            check("and Grab can't be pressed", find("Grab the middle")?.isEnabled == false && find("Window: ") == null)
            shot("34-waiting")
            check(
                "then it starts again by itself",
                until(12000) { live() == null } &&
                    has("Aim at something", 12000) &&
                    find("Grab the middle")?.isEnabled == true,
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
        step("Webcam") { webcam() }
        step("Ring") {
            pc("find_phone", "on" to true)
            check("it rings", until { "Here I am" in sh("dumpsys notification --noredact") })
            pc("find_phone", "on" to false)
            check(
                "and stops",
                until { "Here I am" !in sh("dumpsys notification --noredact").substringBefore("mArchive") },
            )
        }
        step("Notifications on the PC") {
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
                Regex("\\|$test\\|$id\\|")
                    .containsMatchIn(sh("dumpsys notification --noredact").substringBefore("mArchive"))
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
                    (pc("notices:pic", "n" to one("a picture")!!.getLong("n")) as JSONObject).getString("data").length >
                        1000,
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
        step("Swiping the notification away") {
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
                if (!again.second)
                    say("        second swipe: seen ${again.first}, " + texts().joinToString("|").take(300))
                val left = again.second
                SystemClock.sleep(3500)
                check("with Stay connected off it stays away", left && note(1) == null, left)
                kept.edit().putBoolean("stay", true).commit()
            }
            sh("cmd statusbar collapse")
            open()
            check("opening the app brings it again", until { note(1) != null })
        }
        step("Asleep") {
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
        step("Losing Wi-Fi") {
            open()
            sh("svc wifi disable")
            SystemClock.sleep(4000)
            shot("40-nowifi")
            sh("svc wifi enable")
            check("it finds back by itself", until(40000) { linked() })
            check("and shows it", has("Connected", 15000))
        }
        step("Resting") {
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
        step("Settings") {
            open()
            tap("Settings")
            check("settings open", sees("What this phone allows"))
            shot("50-settings")
            reach("Ember")
            tap("Ember")
            SystemClock.sleep(900)
            shot("51-ember")
            reach("Aurora")
            tap("Aurora")
            SystemClock.sleep(700)
            reach("Calm")
            tap("Off")
            SystemClock.sleep(400)
            back()
            SystemClock.sleep(500)
            shot("52-no-effects")
            tap("Settings")
            reach("Calm")
            tap("Full")
            back()
            tap("Guide")
            shot("53-guide")
            back()
        }
        step("Own icon") {
            // Where people find it: in Android's own list of all apps, under its new name.
            sh("input keyevent 3")
            SystemClock.sleep(1500)
            val m = targetContext.resources.displayMetrics
            val there =
                until(20000) {
                    if (find("LinkWand") == null) {
                        sh(
                            "input swipe ${m.widthPixels / 2} ${m.heightPixels * 85 / 100} ${m.widthPixels / 2} " +
                                "${m.heightPixels / 5} 250"
                        )
                        SystemClock.sleep(1800)
                    }
                    find("LinkWand") != null
                }
            check("it stands in the list of apps", there, texts().takeLast(12))
            shot("70-icon")
            find("LinkWand")?.let { n -> touch(box(n).exactCenterX(), box(n).exactCenterY()) }
            check("a tap there opens it", there && sees("Copy to PC", ms = 12000), texts().takeLast(6))
        }
        step("Unpairing") {
            pc("unpair", "id" to state().getJSONArray("phones").getJSONObject(0).getString("id"))
            check("the phone forgets too", sees("Scan the code on your PC", ms = 12000))
            shot("60-unpaired")
            check(
                "the notification is gone",
                until { "Connected to" !in sh("dumpsys notification --noredact").substringBefore("mArchive") },
            )
        }
        step("Scanner") {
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
                cam()!!.let { c ->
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
    }
}
