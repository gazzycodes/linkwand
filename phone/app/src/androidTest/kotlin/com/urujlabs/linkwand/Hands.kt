package com.urujlabs.linkwand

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
import org.json.*

/**
 * What the tests use the app with: eyes for what is on screen, fingers, a look into the PC side, and [check], which
 * writes down how it went.
 */
abstract class Hands : Instrumentation() {
    lateinit var ui: UiAutomation
    var bad = 0
    var good = 0
    var only = ""
    val pkg = "com.urujlabs.linkwand"
    val home = "/tmp/pc/home"
    val shots by lazy {
        File(targetContext.getExternalFilesDir(null), "shots").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    fun say(s: String) {
        android.util.Log.i("E2E", s)
        sendStatus(0, Bundle().apply { putString("stream", s + "\n") })
    }

    fun sh(c: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(c)).use { it.readBytes().decodeToString() }

    fun check(what: String, ok: Boolean, more: Any? = null) {
        if (ok) good++ else bad++
        say("  ${if (ok) "ok   " else "FAIL "} $what${more?.let { "  ($it)" } ?: ""}")
        if (!ok) shot("fail-" + what.filter { it.isLetterOrDigit() || it == ' ' }.replace(' ', '-').take(50))
    }

    fun step(n: String, f: () -> Unit) {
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

    fun until(ms: Long = 9000, f: () -> Boolean): Boolean {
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

    fun shot(n: String) {
        try {
            SystemClock.sleep(450)
            val b = ui.takeScreenshot() ?: return
            File(shots, "$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
        } catch (_: Exception) {}
    }

    // ---- the PC side ----
    fun post(path: String, vararg kv: Pair<String, Any?>): Any? {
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
    fun looked() {
        SystemClock.sleep(5800)
        log(true)
        SystemClock.sleep(1500)
        val end = SystemClock.uptimeMillis() + 20000
        while (SystemClock.uptimeMillis() < end && Regex("\"near\":").findAll(log()).count() < 2) SystemClock.sleep(300)
        SystemClock.sleep(1200)
        say("        the light asked " + Regex("\"near\":").findAll(log()).count() + " times since")
    }

    fun pc(w: String, vararg kv: Pair<String, Any?>) = post("/do", "do" to w, *kv)

    fun fake(t: String, vararg kv: Pair<String, Any?>) = post("/fake", "t" to t, *kv)

    fun log(clear: Boolean = false) = (fake("log", "clear" to clear) as JSONArray).toString()

    fun state() = pc("state") as JSONObject

    fun linked() = state().getJSONArray("phones").let { it.length() > 0 && it.getJSONObject(0).getBoolean("on") }

    fun ask(vararg kv: Pair<String, Any?>) = pc("ask", "q" to JSONObject(mapOf(*kv))) as JSONObject

    // ---- eyes and fingers ----
    fun nodes(): List<AccessibilityNodeInfo> {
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

    fun texts() =
        nodes().mapNotNull { it.text?.toString() ?: it.contentDescription?.toString() }.filter { it.isNotBlank() }

    fun find(vararg t: String): AccessibilityNodeInfo? =
        nodes().let { all ->
            t.firstNotNullOfOrNull { x ->
                all.firstOrNull {
                    it.isVisibleToUser &&
                        (it.text?.toString().equals(x, true) || it.contentDescription?.toString().equals(x, true))
                }
            }
        }

    fun sees(vararg t: String, ms: Long = 9000) = until(ms) { find(*t) != null }

    fun has(t: String, ms: Long = 9000) = until(ms) { texts().any { t in it } }

    fun ev(t0: Long, a: Int, pts: List<PointF>, at: Long = SystemClock.uptimeMillis()) {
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
    fun bundle(t0: Long, l: List<Pair<Long, PointF>>) {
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

    fun touch(x: Float, y: Float, ms: Long = 50) {
        val t = SystemClock.uptimeMillis()
        ev(t, 0, listOf(PointF(x, y)))
        SystemClock.sleep(ms)
        /* A slow machine must not turn a tap into a long press. */ ev(t, 1, listOf(PointF(x, y)), t + ms)
    }

    /** Several fingers going the same way. */
    fun slide(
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

    fun box(n: AccessibilityNodeInfo) = Rect().also { n.getBoundsInScreen(it) }

    fun tap(vararg t: String, ms: Long = 9000) {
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
    fun reach(t: String) {
        val d = targetContext.resources.displayMetrics
        repeat(6) {
            if (find(t) != null) return
            slide(1, d.widthPixels * .5f, d.heightPixels * .75f, 0f, -d.heightPixels * .3f, hold = 0)
            SystemClock.sleep(700)
        }
    }

    fun back() {
        sh("input keyevent 4")
        SystemClock.sleep(500)
    }

    fun shade() {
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
    fun inShade(words: String): Rect? {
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
    fun away(id: Int, words: String, tries: Int = 4): Pair<Boolean, Boolean> {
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

    fun open(page: String = "") {
        targetContext.startActivity(
            Intent()
                .setClassName(pkg, "$pkg.ui.MainActivity")
                .setAction("open.$page")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("page", page)
        )
        SystemClock.sleep(900)
    }

    val board
        get() = targetContext.getSystemService(ClipboardManager::class.java)

    fun <T> main(f: () -> T): T {
        var r: Result<T>? = null
        runOnMainSync { r = runCatching(f) }
        return r!!.getOrThrow()
    }

    fun ticks() =
        File("/proc/self/stat").readText().substringAfterLast(')').trim().split(' ').let {
            it[11].toLong() + it[12].toLong()
        }

    fun frames() =
        Regex("Total frames rendered: (\\d+)").findAll(sh("dumpsys gfxinfo $pkg")).sumOf { it.groupValues[1].toLong() }

    fun rows(u: Uri, where: String, vararg a: String): List<Pair<String, Long>> =
        targetContext.contentResolver.query(u, arrayOf("_display_name", "_size", "_id"), where, a, "_id DESC")!!.use { c
            ->
            List(c.count) {
                c.moveToPosition(it)
                c.getString(0) to c.getLong(1)
            }
        }

    val downloads
        get() = MediaStore.Downloads.EXTERNAL_CONTENT_URI

    fun hash(s: java.io.InputStream) =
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

    // ---- the camera view on the screen ----
    fun cams(v: android.view.View): android.view.TextureView? =
        (v as? android.view.TextureView)
            ?: (v as? android.view.ViewGroup)?.let { g ->
                (0 until g.childCount).firstNotNullOfOrNull { cams(g.getChildAt(it)) }
            }

    fun cameraView() = main {
        android.view.inspector.WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull { cams(it) }
    }

    fun stamp() = cameraView().let { c -> main { c?.surfaceTexture?.timestamp ?: 0L } }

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
            cameraView()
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
}
