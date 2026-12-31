package com.urujlabs.linkwand

import android.Manifest
import android.view.MotionEvent
import android.view.View
import com.urujlabs.linkwand.link.obj
import com.urujlabs.linkwand.ui.*
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(manifest = Config.NONE, sdk = [35], qualifiers = "w393dp-h873dp-440dpi")
class ScreensTest {
    private fun shot(a: MainActivity, n: String) = Rig.shoot(a.window.decorView, n)

    private fun tap(a: MainActivity, t: String) {
        Rig.find(a.window.decorView, t).performClick()
        Rig.idle(300)
    }

    @Before fun fresh() = Rig.fresh()

    @Test
    fun first() {
        val a = Rig.open()
        shot(a, "10-first")
        tap(a, "Guide")
        shot(a, "11-guide")
        a.back()
        tap(a, "Settings")
        shot(a, "12-settings-first")
        a.back()
        a.open(PairPage(a))
        shot(a, "13-pair")
    }

    @Test
    fun together() {
        val a = Rig.open()
        Rig.pair()
        val s = Rig.s
        Rig.fake("front", "app" to obj("app" to "Browser", "exe" to "chrome.exe", "title" to "Example"))
        Rig.fake(
            "media",
            "media" to
                obj("title" to "Night drive", "artist" to "Some band", "playing" to true, "vol" to 40, "mute" to false),
        )
        a.open(HomePage(a))
        Rig.yes("front app heard", Rig.until { s.front != null && s.media != null })
        shot(a, "20-home")
        val c = ControlPage(a, "pad")
        a.open(c)
        shot(a, "21-pad")
        Rig.log(true)
        val pad = Rig.all(c.view).first { it is PadView }
        val t = android.os.SystemClock.uptimeMillis()
        fun ev(k: Int, x: Float, y: Float, d: Long) = pad.dispatchTouchEvent(MotionEvent.obtain(t, t + d, k, x, y, 0))
        ev(0, 400f, 400f, 0)
        for (i in 1..20) ev(2, 400f + i * 12, 400f + i * 6, i * 8L)
        shotPad(pad)
        ev(1, 640f, 520f, 170)
        Rig.yes("sliding moves the pointer", Rig.until { Rig.log().any { "Move" in it.toString() } })
        ev(0, 300f, 300f, 600)
        ev(1, 301f, 300f, 660)
        Rig.yes("a tap clicks", Rig.until { Rig.log().any { "Button" in it.toString() } }, Rig.log().takeLast(3))
        tap(a, "Type")
        shot(a, "22-typing")
        val f = Rig.all(c.view).first { it is android.widget.EditText } as android.widget.EditText
        Rig.log(true)
        f.append("Hey")
        f.text.delete(f.text.length - 1, f.text.length)
        Rig.yes("typing arrives", Rig.until { Rig.log().toString().let { "Hey" in it && "Key" in it } }, Rig.log())
        tap(a, "Ctrl")
        shot(a, "23-ctrl")
        Rig.log(true)
        f.append("a")
        Rig.yes("Ctrl and a letter is a shortcut", Rig.until { Rig.log().size >= 3 }, Rig.log())
        a.back()
        tap(a, "Remote")
        shot(a, "24-remote")
        tap(a, "Next")
        Rig.idle(200)
        a.back()
        a.open(BrowsePage(a))
        Rig.until {
            false.also { Thread.sleep(300) }
            Rig.all(a.window.decorView).any { (it as? android.widget.TextView)?.text == "Desktop" }
        }
        shot(a, "25-files")
        a.back()
        a.open(SettingsPage(a))
        shot(a, "30-settings")
        Rig.shoot(
            (a.now!!.view as android.view.ViewGroup).getChildAt(1).let { (it as android.view.ViewGroup).getChildAt(0) },
            "31-settings-all",
            h = 0,
        )
        a.back()
        a.open(MovesPage(a))
        shot(a, "32-moves")
        a.back()
        a.open(ButtonsPage(a, "chrome.exe", "Browser", com.urujlabs.linkwand.core.Sets.forApp("chrome.exe", "")))
        shot(a, "33-buttons")
    }

    /**
     * The Remote with a sensor for turning: a tap that knocks the phone, two taps, and dragging both ways. What was
     * held is always let go.
     */
    @Test
    fun remote() {
        val sm = Rig.app.getSystemService(android.hardware.SensorManager::class.java)
        val sh = org.robolectric.Shadows.shadowOf(sm)
        val gyro = org.robolectric.shadows.ShadowSensor.newInstance(android.hardware.Sensor.TYPE_GYROSCOPE)
        sh.addSensor(gyro)
        val a = Rig.open()
        Rig.pair()
        Fx.level = "off" /* While something is drawn, the pretend clock here runs ahead. */
        val c = ControlPage(a, "remote")
        a.open(c)
        Rig.idle(300)
        shot(a, "70-remote")
        val orb = Rig.all(c.view).first { it is Orb }
        val click = Rig.find(c.view, "Click")
        var ns = 1_000_000_000L
        val now = { android.os.SystemClock.uptimeMillis() }
        var t0 = 0L
        fun ev(v: View, k: Int) {
            if (k == 0) t0 = now()
            v.dispatchTouchEvent(MotionEvent.obtain(t0, now(), k, 40f, 40f, 0))
        }
        fun turn(rad: Float, ms: Int) {
            repeat(ms / 8) {
                ns += 8_000_000
                val e =
                    org.robolectric.shadows.SensorEventBuilder.newBuilder()
                        .setSensor(gyro)
                        .setTimestamp(ns)
                        .setValues(floatArrayOf(rad, 0f, 0f))
                        .build()
                sh.sendSensorEventToListeners(e)
                Rig.idle(8)
            }
        }
        fun knock(ms: Int) {
            repeat(ms / 16) { i ->
                turn(if (i % 2 == 0) 1.1f else -1.1f, 8)
                Rig.idle(8)
            }
        }
        fun said(f: () -> Unit): String {
            Rig.log(true)
            f()
            Rig.idle(700)
            Thread.sleep(250)
            return Rig.log()
                .mapNotNull { it.optString("input").takeIf { x -> x.isNotEmpty() } }
                .map {
                    when {
                        "Move" in it -> "move"
                        "true" in it -> "down"
                        else -> "up"
                    }
                }
                .fold(ArrayList<String>()) { l, x ->
                    if (l.lastOrNull() != x || x != "move") l.add(x)
                    l
                }
                .joinToString(" ")
        }
        said {
            ev(orb, 0)
            knock(120)
            ev(orb, 1)
        }
            .let { Rig.yes("a tap that knocks the phone clicks and moves nothing", it == "down up", it) }
        said {
            repeat(2) {
                ev(orb, 0)
                knock(110)
                ev(orb, 1)
                Rig.idle(110)
            }
        }
            .let { Rig.yes("two taps are two clicks on one spot", it == "down up down up", it) }
        said {
            ev(orb, 0)
            turn(.9f, 900)
            ev(orb, 1)
        }
            .let { Rig.yes("holding it only moves", it == "move", it) }
        said {
            ev(orb, 0)
            knock(90)
            ev(orb, 1)
            Rig.idle(120)
            ev(orb, 0)
            turn(.9f, 700)
            Rig.idle(400)
            shot(a, "71-remote-holding")
            Rig.yes(
                "it says that it holds",
                click.let { Rig.all(it).any { x -> (x as? android.widget.TextView)?.text == "Holding" } },
            )
            ev(orb, 1)
        }
            .let { Rig.yes("tap, then hold and turn, drags", it == "down move up", it) }
        said {
            ev(click, 0)
            turn(.9f, 700)
            ev(click, 1)
        }
            .let { Rig.yes("holding Click and turning drags", it == "down move up", it) }
        said {
            repeat(2) {
                ev(click, 0)
                knock(110)
                ev(click, 1)
                Rig.idle(100)
            }
        }
            .let { Rig.yes("two taps on Click", it == "down up down up", it) }
        Rig.yes("Click is Click again", Rig.all(click).any { (it as? android.widget.TextView)?.text == "Click" })
        said {
            ev(click, 0)
            turn(.9f, 500)
            a.onWindowFocusChanged(false)
        }
            .let { Rig.yes("a call that comes in lets go", it == "down move up", it) }
        ev(click, 3)
        said {
            ev(orb, 0)
            knock(80)
            ev(orb, 1)
            Rig.idle(100)
            ev(orb, 0)
            turn(.9f, 500)
            tap(a, "Pad")
        }
            .let { Rig.yes("another tab lets go", it == "down move up", it) }
        tap(a, "Remote")
        said {
            ev(click, 0)
            turn(.9f, 400)
            a.back()
        }
            .let { Rig.yes("leaving the page lets go", it == "down move up", it) }
    }

    /**
     * The Remote on a phone without that sensor: the finger leads the pointer. And what the page says when Windows
     * shields a program, or when it switched by itself.
     */
    @Test
    fun remoteFinger() {
        val a = Rig.open()
        Rig.pair()
        Fx.level = "off" /* While something is drawn, the pretend clock here runs ahead. */
        val c = ControlPage(a, "remote")
        a.open(c)
        Rig.idle(300)
        val orb = Rig.all(c.view).first { it is Orb }
        val click = Rig.find(c.view, "Click")
        var t0 = 0L
        fun ev(v: View, k: Int, x: Float = 100f) {
            val n = android.os.SystemClock.uptimeMillis()
            if (k == 0) t0 = n
            v.dispatchTouchEvent(MotionEvent.obtain(t0, n, k, x, 100f, 0))
        }
        fun slide(v: View) {
            for (i in 1..25) {
                ev(v, 2, 100f + i * 9)
                Rig.idle(12)
            }
        }
        fun said(f: () -> Unit): String {
            Rig.log(true)
            f()
            Rig.idle(700)
            Thread.sleep(250)
            return Rig.log()
                .mapNotNull { it.optString("input").takeIf { x -> x.isNotEmpty() } }
                .map {
                    when {
                        "Move" in it -> "move"
                        "true" in it -> "down"
                        else -> "up"
                    }
                }
                .fold(ArrayList<String>()) { l, x ->
                    if (l.lastOrNull() != x || x != "move") l.add(x)
                    l
                }
                .joinToString(" ")
        }
        said {
            ev(orb, 0)
            slide(orb)
            ev(orb, 1)
        }
            .let { Rig.yes("sliding moves", it == "move", it) }
        said {
            ev(orb, 0)
            Rig.idle(60)
            ev(orb, 1)
            Rig.idle(100)
            ev(orb, 0)
            slide(orb)
            ev(orb, 1)
        }
            .let { Rig.yes("tap, then slide, drags", it == "down move up", it) }
        said {
            ev(click, 0)
            slide(click)
            ev(click, 1)
        }
            .let { Rig.yes("sliding from Click drags too", it == "down move up", it) }
        said {
            repeat(2) {
                ev(orb, 0)
                Rig.idle(70)
                ev(orb, 1)
                Rig.idle(90)
            }
        }
            .let { Rig.yes("two taps", it == "down up down up", it) }
    }

    /** What the page says when Windows shields a program, what was refused, and how it all goes away again. */
    /** A folder window of Android's, played by a folder on this computer. */
    class Disk : android.content.ContentProvider() {
        companion object {
            lateinit var root: File
            const val WHO = "com.android.externalstorage.documents"

            fun tree(n: String): android.net.Uri =
                android.provider.DocumentsContract.buildTreeDocumentUri(WHO, "primary:$n")
        }

        private fun at(u: android.net.Uri) =
            File(root, android.provider.DocumentsContract.getDocumentId(u).substringAfter(':'))

        override fun onCreate() = true

        override fun getType(u: android.net.Uri): String? = null

        override fun insert(u: android.net.Uri, v: android.content.ContentValues?): android.net.Uri? = null

        override fun delete(u: android.net.Uri, s: String?, a: Array<out String>?) = 0

        override fun update(u: android.net.Uri, v: android.content.ContentValues?, s: String?, a: Array<out String>?) =
            0

        override fun openFile(u: android.net.Uri, m: String): android.os.ParcelFileDescriptor =
            android.os.ParcelFileDescriptor.open(at(u), android.os.ParcelFileDescriptor.MODE_READ_ONLY)

        override fun query(
            u: android.net.Uri,
            p: Array<out String>?,
            s: String?,
            a: Array<out String>?,
            o: String?,
        ): android.database.Cursor {
            val f = at(u)
            val l = if (u.path!!.endsWith("/children")) f.listFiles()!!.toList() else listOf(f)
            val c = android.database.MatrixCursor(p ?: arrayOf("_display_name", "_size"))
            for (x in l) c.addRow(
                c.columnNames.map { k ->
                    when (k) {
                        "document_id" -> "primary:" + x.relativeTo(root).path
                        "_display_name" -> x.name
                        "mime_type" ->
                            if (x.isDirectory) "vnd.android.document/directory" else "application/octet-stream"
                        "_size" -> x.length()
                        "last_modified" -> x.lastModified()
                        "flags" -> 8
                        else -> null
                    }
                }
            )
            return c
        }
    }

    /** Whole folders from the phone, and things dragged onto LinkWand from another app. */
    @Test
    fun givingFolders() {
        val a = Rig.open()
        Rig.pair()
        val s = Rig.s
        Disk.root = kotlin.io.path.createTempDirectory().toFile()
        org.robolectric.Robolectric.buildContentProvider(Disk::class.java).create(Disk.WHO)
        val box = File(Disk.root, "Trips/Summer")
        File(box, "day 1/none").mkdirs()
        val names = listOf("LICENSE", "naïve 日本 🙂.txt", "a & b (1).tar.gz")
        for (n in names) File(box, "day 1/$n").writeText(n)
        File(box, "empty").mkdirs()
        File(box, "pic.jpg").writeText("p")
        fun got(m: com.urujlabs.linkwand.link.Move?): File {
            Rig.yes("it's on its way", m != null)
            Rig.yes("and there", Rig.until(20000) { m!!.state == "done" }, m!!.err)
            return File(Rig.state().getJSONArray("moves").getJSONObject(0).getJSONArray("got").getString(0))
        }
        var m: com.urujlabs.linkwand.link.Move? = null
        s.sendFolder(Disk.tree("Trips/Summer")) { m = it }
        Rig.until { m != null }
        var f = got(m)
        while (f.name != "Summer") f = f.parentFile!!
        val all = f.walkTopDown().filter { it != f }.map { it.relativeTo(f).path }.toSortedSet()
        Rig.yes(
            "the whole folder, as it was",
            all == box.walkTopDown().filter { it != box }.map { it.relativeTo(box).path }.toSortedSet(),
            all,
        )
        Rig.yes("nothing stayed behind", m!!.p.note.isEmpty(), m!!.p.note)
        // From another app, side by side with this one.
        fun drag(what: Int, d: android.content.ClipData?): Boolean {
            val o =
                android.view.DragEvent::class
                    .java
                    .declaredMethods
                    .filter { it.name == "obtain" && it.parameterCount > 3 }
                    .maxByOrNull { it.parameterCount }!!
                    .apply { isAccessible = true }
            var ints = 0
            val e =
                o.invoke(
                    null,
                    *o.parameterTypes
                        .map { t ->
                            when (t) {
                                Int::class.java -> if (ints++ == 0) what else 0
                                Float::class.java -> 100f
                                Boolean::class.java -> false
                                android.content.ClipDescription::class.java -> d?.description
                                android.content.ClipData::class.java ->
                                    if (what == android.view.DragEvent.ACTION_DROP) d else null
                                else -> null
                            }
                        }
                        .toTypedArray(),
                ) as android.view.DragEvent
            return a.window.decorView.dispatchDragEvent(e).also { Rig.idle(250) }
        }
        fun over() = Rig.all(a.window.decorView).firstOrNull { it is Drop.Over }?.contentDescription?.toString()
        val file =
            android.content.ClipData(
                "photo",
                arrayOf("image/jpeg"),
                android.content.ClipData.Item(
                    android.provider.DocumentsContract.buildDocumentUri(Disk.WHO, "primary:Trips/Summer/pic.jpg")
                ),
            )
        Rig.yes("something comes: taken", drag(android.view.DragEvent.ACTION_DRAG_STARTED, file))
        Rig.yes("and said where it goes", over() == "Drop to send to ${s.link.now!!.name}", over())
        drag(android.view.DragEvent.ACTION_DRAG_ENTERED, file)
        shot(a, "80-drop")
        val n = s.link.moves.size
        drag(android.view.DragEvent.ACTION_DROP, file)
        Rig.yes("the page is free again", over() == null)
        Rig.yes("one more on its way", Rig.until { s.link.moves.size > n })
        Rig.yes("a dropped photo arrives", got(s.link.moves.first()).readText() == "p")
        val b = BrowsePage(a)
        a.open(b)
        Rig.until { Rig.all(b.view).any { (it as? android.widget.TextView)?.text == "Desktop" } }
        Rig.all(b.view).first { it is com.urujlabs.linkwand.ui.Line && it.name.text == "Desktop" }.performClick()
        Rig.yes("a folder of the PC's is open", Rig.until { b.open != null })
        drag(android.view.DragEvent.ACTION_DRAG_STARTED, file)
        Rig.yes("then it goes right in there", over()?.startsWith("Drop to send into Desktop on") == true, over())
        shot(a, "81-drop-into")
        drag(android.view.DragEvent.ACTION_DROP, file)
        Rig.until { s.link.moves.size > n + 1 }
        Rig.yes("and lies in it", got(s.link.moves.first()).parentFile!!.name == "Desktop")
        a.back()
        val t = android.content.ClipData.newPlainText("", "words from elsewhere")
        drag(android.view.DragEvent.ACTION_DRAG_STARTED, t)
        Rig.yes("words: said as such", over()?.startsWith("Drop to copy") == true, over())
        Rig.log(true)
        drag(android.view.DragEvent.ACTION_DROP, t)
        Rig.yes("they are on the PC's clipboard", Rig.until { "words from elsewhere" in Rig.log().toString() })
        drag(android.view.DragEvent.ACTION_DRAG_STARTED, file)
        drag(android.view.DragEvent.ACTION_DRAG_ENDED, null)
        Rig.yes("let go elsewhere: gone", over() == null)
    }

    /**
     * The phone's notifications on their way to the PC and what comes back, with the app's own listener and Android's
     * played by Robolectric.
     */
    @Test
    fun notices() {
        val a = Rig.open()
        Rig.pair()
        val s = Rig.s
        Rig.hears(true)
        val c = Rig.app
        Rig.launch("app.chat", "Chat")
        val ears = Robolectric.buildService(com.urujlabs.linkwand.app.Ears::class.java).create().get()
        val sh = org.robolectric.Shadows.shadowOf(ears)
        ears.onListenerConnected()
        s.news()
        s.notices.look()
        fun list() =
            (Rig.ui("notices") as JSONObject).getJSONArray("list").let { l ->
                (0 until l.length()).map { l.getJSONObject(it) }
            }
        fun one(t: String) = list().firstOrNull { it.optString("text") == t }
        fun pops() = Rig.log().filter { it.has("pop") }.map { it.optString("text") }
        fun base(title: String?, text: CharSequence?) =
            android.app.Notification.Builder(c, "x")
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle(title)
                .setContentText(text)
        fun sbn(id: Int, n: android.app.Notification, app: String = "app.chat") =
            android.service.notification.StatusBarNotification(
                app,
                app,
                id,
                null,
                10_077,
                0,
                0,
                n,
                android.os.Process.myUserHandle(),
                System.currentTimeMillis(),
            )
        fun post(id: Int, n: android.app.Notification, app: String = "app.chat"): String {
            n.extras.remove("android.appInfo") /* Android puts the real app there. */
            val x = sbn(id, n, app)
            ears.cancelNotification(x.key)
            sh.addActiveNotification(x)
            ears.onNotificationPosted(x, null)
            return x.key
        }
        Rig.yes(
            "the PC knows it may",
            Rig.until {
                Rig.state().getJSONArray("phones").getJSONObject(0).optJSONObject("may")?.optString("notices") == "yes"
            },
        )
        Rig.log(true)
        var pressed = 0
        c.registerReceiver(
            object : android.content.BroadcastReceiver() {
                override fun onReceive(x: android.content.Context, i: android.content.Intent) {
                    if (i.action == "app.read") pressed++
                    else
                        said =
                            android.app.RemoteInput.getResultsFromIntent(i)?.getCharSequence("w")?.toString()
                                ?: "nothing"
                }
            },
            android.content.IntentFilter("app.answer").apply { addAction("app.read") },
            android.content.Context.RECEIVER_EXPORTED,
        )
        fun to(what: String) =
            android.app.PendingIntent.getBroadcast(
                c,
                1,
                android.content.Intent(what),
                android.app.PendingIntent.FLAG_MUTABLE,
            )
        val me = android.app.Person.Builder().setName("Me").build()
        val who = android.app.Person.Builder().setName("Somebody").build()
        fun chat(vararg m: Pair<String, android.app.Person?>) =
            base(null, null)
                .setStyle(
                    android.app.Notification.MessagingStyle(me).also { st ->
                        m.forEach { (t, p) -> st.addMessage(t, 5, p) }
                    }
                )
                .addAction(
                    android.app.Notification.Action.Builder(null, "Reply", to("app.answer"))
                        .addRemoteInput(android.app.RemoteInput.Builder("w").setLabel("Message").build())
                        .build()
                )
                .addAction(android.app.Notification.Action.Builder(null, "Mark as read", to("app.read")).build())
                .build()
        val k = post(1, chat("hello" to who))
        Rig.yes("a message is there", Rig.until { one("hello") != null }, list())
        one("hello")!!.let {
            Rig.yes(
                "with its app, sender, box and button",
                it.optString("name") == "Chat" &&
                    it.optString("title") == "Somebody" &&
                    it.optJSONObject("reply")?.optString("label") == "Reply" &&
                    it.getJSONArray("acts").toString().contains("Mark as read"),
                it,
            )
        }
        Rig.yes("and popped up", Rig.until { "hello" in pops() })
        val n = one("hello")!!.getLong("n")
        Rig.ui("notices:reply", "n" to n, "text" to "right back")
        Rig.yes("the answer reaches the app", Rig.until { said == "right back" }, said)
        Rig.ui("notices:act", "n" to n, "k" to one("hello")!!.getJSONArray("acts").getJSONObject(0).getString("k"))
        Rig.yes("and a press on its button", Rig.until { pressed == 1 })
        Rig.log(true)
        post(1, chat("hello" to who, "right back" to null))
        Rig.yes(
            "one's own answer is told as such",
            Rig.until { list().first().optJSONArray("lines").toString().contains("\"me\":true") },
            list(),
        )
        Thread.sleep(400)
        Rig.yes("and doesn't pop up", pops().isEmpty(), pops())
        // What stays here.
        post(2, base("Player", "a song").setOngoing(true).build())
        post(3, base("Loading", "file").setProgress(10, 2, false).build())
        post(4, base("Own", "own").build(), c.packageName)
        post(5, base(null, null).build())
        post(6, base("Local", "local").setLocalOnly(true).build())
        post(7, base("Call", "call").setCategory("call").build())
        post(8, base("Fine", "after them").build())
        Rig.until { one("after them") != null }
        Rig.yes(
            "only the plain one came",
            list().map { it.optString("text") }.toSet() == setOf("right back", "after them"),
            list().map { it.optString("text") },
        )
        // Long, odd and broken ones.
        post(9, base("Long", "z".repeat(100_000)).build())
        post(10, base("Odd\u0000\u0007", "a\u0001b").build())
        post(
            11,
            base("Broken", "still fine").build().apply {
                extras.putParcelableArray("android.messages", arrayOf(android.os.Bundle(), android.content.Intent()))
                extras.putString("android.progressMax", "x")
            },
        )
        Rig.yes(
            "odd ones are cleaned, broken ones don't stop the rest",
            Rig.until {
                one("ab") != null &&
                    one("still fine") != null &&
                    list().any { it.optString("text").length in 1000..4000 }
            },
            list().map { it.optString("text").take(20) },
        )
        // Rules.
        post(12, base("Shop", "Your code is 554433").build())
        Rig.yes("a code is found", Rig.until { list().any { it.optString("code") == "554433" } })
        s.notices.set("notices.codes", false)
        Rig.yes(
            "with codes off the PC only hears that one came",
            Rig.until { list().none { "554433" in it.toString() } && list().any { it.optString("hidden") == "code" } },
            list(),
        )
        s.notices.set("notices.codes", true)
        s.notices.rule("app.chat", com.urujlabs.linkwand.app.Rule(bare = true))
        Rig.yes(
            "without its words",
            Rig.until {
                list().isNotEmpty() &&
                    list().all {
                        it.optString("text").isEmpty() &&
                            it.optString("title").isEmpty() &&
                            it.optJSONArray("lines")!!.length() == 0 &&
                            it.isNull("reply")
                    }
            },
            list(),
        )
        Rig.yes("an answer to that isn't taken blindly", runCatching { Rig.ui("notices:pic", "n" to n) }.isFailure)
        s.notices.rule("app.chat", com.urujlabs.linkwand.app.Rule(off = true))
        Rig.yes("off: gone", Rig.until { list().isEmpty() })
        post(13, base("Off", "off").build())
        Thread.sleep(400)
        Rig.yes("and nothing new", list().isEmpty())
        s.notices.rule("app.chat", com.urujlabs.linkwand.app.Rule(calm = true))
        Rig.log(true)
        post(14, base("Calm", "calm").build())
        Rig.yes("no pop-up: listed", Rig.until { one("calm") != null })
        Thread.sleep(500)
        Rig.yes("but quiet", pops().isEmpty(), pops())
        s.notices.rule("app.chat", com.urujlabs.linkwand.app.Rule())
        s.notices.set("notices.only", true)
        s.notices.rule("app.chat", com.urujlabs.linkwand.app.Rule())
        post(15, base("Other", "other app").build(), "app.other")
        Thread.sleep(500)
        Rig.yes("only chosen apps", one("other app") == null && one("calm") != null)
        s.notices.set("notices.only", false)
        Rig.yes("and all of them again", Rig.until { one("other app") != null })
        // A line can be dead for a while before the phone notices. What comes in that time still pops up once the PC is
        // back, and what the PC already has doesn't.
        post(16, base("Before", "before the gap").build())
        Rig.yes("one before the gap", Rig.until { one("before the gap") != null && "before the gap" in pops() }, pops())
        Thread.sleep(300)
        Rig.log(true)
        s.link.now!!.let { l ->
            l.javaClass
                .getDeclaredField("heardAt")
                .apply { isAccessible = true }
                .setLong(l, System.currentTimeMillis() - 5000)
            sh.addActiveNotification(sbn(17, base("Gap", "said in the gap").build()))
            Thread.sleep(200)
            l.close()
        }
        Rig.yes(
            "what came in the gap pops up when the PC is back",
            Rig.until(30_000) { "said in the gap" in pops() },
            pops(),
        )
        Thread.sleep(400)
        Rig.yes("and the one from before doesn't again", "before the gap" !in pops(), pops())
        // Another PC's word, a made-up one, and one it was never told about.
        for ((t, q) in
            listOf(
                "reply" to arrayOf<Pair<String, Any?>>("id" to "made up", "text" to "x"),
                "act" to arrayOf<Pair<String, Any?>>("id" to "made up", "k" to "a0"),
                "pic" to arrayOf<Pair<String, Any?>>("id" to "made up"),
                "icon" to arrayOf<Pair<String, Any?>>("app" to "com.android.settings"),
                "mute" to arrayOf<Pair<String, Any?>>("app" to "com.android.settings"),
                "nonsense" to arrayOf<Pair<String, Any?>>(),
            )) Rig.yes(
            "$t about something it wasn't told: no",
            runCatching { Rig.ui("ask", "q" to obj("t" to "notice:$t", *q)) }.isFailure,
        )
        // Gone, both ways.
        ears.cancelNotification(k)
        ears.onNotificationRemoved(sbn(1, base("x", "x").build()))
        Rig.yes("gone here, gone there", Rig.until { list().none { it.optLong("n") == n } })
        val left = list().size
        Rig.ui("notices:clear", "n" to one("other app")!!.getLong("n"))
        Rig.yes("cleared there", Rig.until { list().size == left - 1 })
        Rig.hears(false)
        s.news()
        s.notices.look()
        Rig.yes("taken back in Android: the PC has none", Rig.until { list().isEmpty() })
        println("  ok    all of it")
    }

    private var said = ""

    @Test
    fun shielded() {
        val a = Rig.open()
        Rig.pair()
        val s = Rig.s
        fun front(over: String, above: Boolean, n: Int, app: String = "Task Manager") {
            Rig.fake(
                "front",
                "app" to
                    obj(
                        "app" to app,
                        "exe" to "x.exe",
                        "title" to "",
                        "above" to above,
                        "over" to over,
                        "refused" to n,
                    ),
            )
            Rig.yes(
                "the phone heard",
                Rig.until {
                    s.front?.optString("over") == over &&
                        s.front?.optInt("refused") == n &&
                        s.front?.optString("app") == app
                },
            )
            Rig.idle(200)
        }
        for (m in listOf("pad", "remote", "aim")) {
            val c = ControlPage(a, m)
            a.open(c)
            front("", false, 3, "Editor")
            fun has(t: String) =
                Rig.all(c.view).any { (it as? android.widget.TextView)?.text?.contains(t) == true && it.isShown }
            Rig.yes("$m: nothing said", !has("protected") && !has("protects"))
            front("Task Manager", true, 3)
            Rig.yes(
                "$m: it says who and what to do",
                has("Task Manager is protected by Windows. Move off it to go on."),
            )
            shot(a, "72-shield-$m")
            front("Task Manager", true, 4)
            Rig.yes("$m: a refused click is said", has("Task Manager didn't get that"))
            shot(a, "73-refused-$m")
            Rig.idle(3000)
            Rig.yes("$m: and then the way out again", has("Move off it"))
            front("", true, 4)
            Rig.yes("$m: only in front", has("is in front and protected"))
            front("", false, 4, "Editor")
            Rig.yes("$m: gone at once", !has("protect"))
            a.back()
        }
    }

    /** The clipboard's switches: on the first screen, in Settings and on the PC they always say the same. */
    @Test
    fun switches() {
        val a = Rig.open()
        Rig.pair()
        val s = Rig.s
        a.back()
        a.now!!.show()
        Rig.idle(300)
        val clip = Rig.app.getSystemService(android.content.ClipboardManager::class.java)
        fun there() =
            Rig.state().getJSONObject("settings").let { it.getBoolean("clip_in") to it.getBoolean("clip_out") }
        // The pretend Android stamps copies with a clock of its own, so the real time is put there by hand.
        fun copied(t: String) {
            clip.setPrimaryClip(android.content.ClipData.newPlainText("x", t))
            val d = clip.primaryClipDescription!!
            android.content.ClipDescription::class
                .java
                .getDeclaredMethod("setTimestamp", Long::class.javaPrimitiveType)
                .apply { isAccessible = true }
                .invoke(d, System.currentTimeMillis())
            check(clip.primaryClipDescription!!.timestamp > 1_700_000_000_000L)
        }
        shot(a, "60-ways-both")
        tap(a, "To PC")
        Rig.yes("one tap switches it off on the PC", Rig.until { there() == (false to true) })
        shot(a, "61-ways-from")
        copied("while off")
        Thread.sleep(5)
        Rig.log(true)
        Rig.yes("opening the app sends nothing", s.sendClip(false) == com.urujlabs.linkwand.app.LinkWand.Copied.OFF)
        Rig.yes("the keyboard's copy stays here", !s.sendText("from the keyboard", false))
        Rig.yes(
            "a tap on Copy to PC still sends one",
            s.sendClip(true) == com.urujlabs.linkwand.app.LinkWand.Copied.ONCE &&
                Rig.until { Rig.log().any { it.optString("clip") == "while off" } },
        )
        copied("still off")
        Thread.sleep(5)
        Rig.log(true)
        tap(a, "To PC")
        Rig.until { there() == (true to true) }
        Rig.yes(
            "switched on again, what was copied before stays here",
            s.sendClip(false) == com.urujlabs.linkwand.app.LinkWand.Copied.SAME,
        )
        Thread.sleep(300)
        Rig.idle(300)
        Rig.yes("nothing went out", Rig.log().none { it.has("clip") })
        Thread.sleep(20)
        copied("fresh")
        Rig.yes("what is copied after it goes", s.sendClip(false) == com.urujlabs.linkwand.app.LinkWand.Copied.SENT)
        Rig.yes(
            "and the keyboard's copy too",
            s.sendText("from the keyboard", false) &&
                Rig.until { Rig.log().any { it.optString("clip") == "from the keyboard" } },
        )
        Rig.ui("set", "key" to "clip_out", "value" to false)
        Rig.yes("switched on the PC, seen here", Rig.until { !s.share().toPhone })
        shot(a, "62-ways-to")
        Rig.fake("text", "text" to "secret")
        Thread.sleep(300)
        Rig.idle(200)
        Rig.yes("nothing comes", clip.primaryClip?.getItemAt(0)?.text != "secret")
        tap(a, "To PC")
        Rig.until { there() == (false to false) }
        shot(a, "63-ways-off")
        a.open(SettingsPage(a))
        shot(a, "64-ways-settings")
        val v =
            (a.now!!.view as android.view.ViewGroup).getChildAt(1).let { (it as android.view.ViewGroup).getChildAt(0) }
        Rig.shoot(v, "65-ways-settings-all", h = 0)
        tap(a, "Copies on the PC come here")
        Rig.yes("Settings turns the same switch", Rig.until { there() == (false to true) })
        Rig.ui("set", "key" to "clip_in", "value" to true)
        Rig.yes(
            "and follows the PC",
            Rig.until {
                (Rig.find(a.window.decorView, "Copies here go to the PC") as android.view.ViewGroup).let { l ->
                    (0 until l.childCount).map { l.getChildAt(it) }.filterIsInstance<Toggle>().single().on
                }
            },
        )
        val kept = com.urujlabs.linkwand.app.Store(Rig.app).pcs().first().share
        Rig.yes("written down for the next start", kept == s.share())
        val n = com.urujlabs.linkwand.app.Notes.steady(s)
        Rig.yes(
            "the notification has them",
            n.actions.map { it.title.toString() } == listOf("Send copy", "To PC: on", "From PC: on"),
            n.actions.map { it.title }.toString() + n.extras.getCharSequence("android.text"),
        )
    }

    /** What the version before the switches wrote down: a PC without them, and one switch for copies from the PC. */
    @Test
    fun older() {
        val st = com.urujlabs.linkwand.app.Store(Rig.app)
        for (on in listOf(true, false)) {
            st.p
                .edit()
                .putString("pcs", "[{\"id\":\"ab\",\"name\":\"Old\",\"find\":\"AAAA\",\"since\":5}]")
                .putBoolean("clip.in", on)
                .commit()
            val h = com.urujlabs.linkwand.app.Store(Rig.app).pcs().single().share
            Rig.yes(
                "copies from the PC stay ${if (on) "on" else "off"} after the update",
                h.toPc && h.toPhone == on && h.phoneAt == 0L,
            )
        }
        st.p.edit().clear().commit()
    }

    @Test
    fun grabbing() {
        val a = Rig.open()
        Rig.pair()
        val aim = ControlPage(a, "pad")
        a.open(aim)
        tap(a, "Grab")
        Rig.idle()
        tap(a, "Picture")
        val v = Rig.all(aim.view).first { it is AimView }
        val has = AimView::class.java.getDeclaredField("bmp").apply { isAccessible = true }
        Rig.until { has.get(v) != null }
        Rig.idle()
        Thread.sleep(900)
        shot(a, "26-picture")
        val at = MotionEvent.obtain(0, 0, 0, v.width * .2f, v.height * .44f, 0)
        v.dispatchTouchEvent(at)
        v.dispatchTouchEvent(MotionEvent.obtain(0, 60, 1, at.x, at.y, 0))
        val there = Rig.until {
            Rig.all(a.window.decorView).any { (it as? android.widget.TextView)?.text?.contains("Report.pdf") == true }
        }
        Rig.idle()
        Thread.sleep(900)
        shot(a, "27-grabbed")
        Rig.yes("the file under the finger", there)
        a.back()
        live(a, "moss")
    }

    /** The card at the bottom follows the finger up over the picture, whole, and flies off when let go. */
    @Test
    fun throwing() {
        val a = Rig.open(Manifest.permission.CAMERA)
        Rig.pair()
        val aim = ControlPage(a, "pad")
        a.open(aim)
        tap(a, "Grab")
        Rig.idle(500)
        val h = Rig.all(aim.view).first { it is HandCard } as HandCard
        h.load(
            android.graphics.Bitmap.createBitmap(200, 200, android.graphics.Bitmap.Config.ARGB_8888).apply {
                eraseColor(0xFFFF8800.toInt())
            },
            "Photo",
            "Swipe it up",
        )
        shot(a, "38-rest")
        fun drawn(): android.graphics.Bitmap {
            val v = a.window.decorView
            return android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
                .also { v.draw(android.graphics.Canvas(it)) }
        }
        fun orange(b: android.graphics.Bitmap) =
            (0 until b.height step 6).flatMap { y ->
                (0 until b.width step 6).filter { x -> b.getPixel(x, y) == 0xFFFF8800.toInt() }.map { y }
            }
        val was = orange(drawn())
        val d = a.resources.displayMetrics.density
        val t = android.os.SystemClock.uptimeMillis()
        fun ev(k: Int, y: Float, ms: Long) {
            val e = MotionEvent.obtain(t, t + ms, k, h.width / 2f, h.height / 2f, 0)
            e.offsetLocation(0f, y - h.translationY)
            h.onTouchEvent(MotionEvent.obtain(t, t + ms, k, h.width / 2f, 2000 + y, 0))
        }
        ev(0, 0f, 0)
        for (i in 1..10) ev(2, -24 * d * i, 20L * i)
        val now = orange(drawn())
        shot(a, "38-thrown")
        Rig.yes(
            "it can be seen whole on its way up",
            was.size > 20 && now.size > was.size * .9 && Math.abs(now.average() - was.average() + 240 * d) < 12 * d,
            "${was.size} points at ${was.average().toInt()}, then ${now.size} at ${now.average().toInt()}",
        )
        ev(3, -240 * d, 300)
        Rig.idle(400)
        Rig.yes("not let go to send, it goes back", h.translationY == 0f, h.translationY)
    }

    /**
     * The card after a grab: the link under the aim, the whole page one tap away, the words, the picture, and never
     * more than three things to do.
     */
    @Test
    fun links() {
        val a = Rig.open()
        Rig.pair()
        val aim = ControlPage(a, "pad")
        a.open(aim)
        tap(a, "Grab")
        Rig.idle()
        tap(a, "Picture")
        Rig.idle()
        Thread.sleep(900)
        Rig.idle()
        val v = Rig.all(aim.view).first { it is AimView }
        fun at(x: Float, y: Float) {
            val e = MotionEvent.obtain(0, 0, 0, v.width * x, v.height * y, 0)
            v.dispatchTouchEvent(e)
            v.dispatchTouchEvent(MotionEvent.obtain(0, 60, 1, e.x, e.y, 0))
            Rig.idle()
            Thread.sleep(700)
            Rig.idle()
        }
        fun texts() =
            Rig.all(a.window.decorView)
                .filter { it.isShown }
                .mapNotNull { (it as? android.widget.TextView)?.text?.toString() }
        fun has(t: String) = texts().any { it.contains(t) }
        val board = a.getSystemService(android.content.ClipboardManager::class.java)
        fun copied() = board.primaryClip?.getItemAt(0)?.text?.toString()
        val k = minOf(v.width / 1920.0, v.height * .72 / 1080)
        ((v.height * .86 - 1080 * k) / 2 + 100 * k).toFloat().let {
            at(((v.width - 1920 * k) / 2 + 1300 * k).toFloat() / v.width, it / v.height)
        }
        Rig.yes(
            "where no link lies, the PC's own answer counts",
            Rig.until { has("https://example.com/more") },
            texts(),
        )
        shot(a, "28-link")
        Rig.yes(
            "three things to do",
            texts().count { it in listOf("Open here", "Text", "Picture", "Get") } == 3,
            texts(),
        )
        Rig.all(a.window.decorView).first { it.contentDescription == "Copy link" }.performClick()
        Rig.yes("its address is copied", copied() == "https://example.com/more", copied())
        tap(a, "Whole page")
        Rig.idle()
        shot(a, "29-page")
        Rig.yes("the page is one tap away", texts().contains("https://example.com/"), texts())
        tap(a, "Open here")
        val sent = org.robolectric.Shadows.shadowOf(Rig.app).nextStartedActivity
        Rig.yes("only a tap opens it", sent?.dataString == "https://example.com/", sent)
        tap(a, "Text")
        Rig.until { org.robolectric.shadows.ShadowDialog.getLatestDialog()?.isShowing == true }
        Rig.idle(300)
        val d = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        val dv = d.window!!.decorView
        Rig.yes(
            "the words can be picked",
            Rig.all(dv).any {
                it.tag == "words" && (it as android.widget.TextView).isTextSelectable && it.text.contains("555 0100")
            },
        )
        Rig.shoot(dv, "30-words")
        Rig.all(dv)
            .first {
                it.isClickable &&
                    Rig.all(it).any { x -> (x as? android.widget.TextView)?.text?.toString() == "Copy all" }
            }
            .performClick()
        Rig.yes("all of them are copied", copied()?.endsWith("Third line") == true, copied())
        a.back()
        Rig.yes("back puts the card away first", !has("Open here"))
        at(.65f, .5f)
        shot(a, "31-shut")
        Rig.yes(
            "a private window says so and offers neither words nor picture",
            has("doesn't let anyone") && texts().none { it == "Text" || it == "Picture" },
            texts(),
        )
    }

    /** A finger on a monitor that looks small on the phone. */
    @Test
    fun tapping() {
        val a = Rig.open()
        Rig.pair()
        val aim = ControlPage(a, "pad")
        a.open(aim)
        tap(a, "Grab")
        Rig.idle()
        tap(a, "Picture")
        Rig.idle()
        Thread.sleep(900)
        Rig.idle()
        val v = Rig.all(aim.view).first { it is AimView }
        fun at(x: Float, y: Float) {
            val e = MotionEvent.obtain(0, 0, 0, v.width * x, v.height * y, 0)
            v.dispatchTouchEvent(e)
            v.dispatchTouchEvent(MotionEvent.obtain(0, 60, 1, e.x, e.y, 0))
            Rig.idle()
            Thread.sleep(700)
            Rig.idle()
        }
        fun texts() =
            Rig.all(a.window.decorView)
                .filter { it.isShown }
                .mapNotNull { (it as? android.widget.TextView)?.text?.toString() }
        fun has(t: String) = texts().any { it.contains(t) }
        val av = v as AimView
        val den = a.resources.displayMetrics.density
        // The whole monitor is as wide as the phone, so a finger covers three links at once.
        fun spotOf(n: Int): Pair<Float, Float> {
            val k = minOf(v.width / 1920.0, v.height * .72 / 1080)
            return ((v.width - 1920 * k) / 2 + 1300 * k).toFloat() / v.width to
                ((v.height * .86 - 1080 * k) / 2 + (206 + 36 * n) * k).toFloat() / v.height
        }
        Rig.log(true)
        spotOf(3).let { (x, y) -> at(x, y + 7 * den / 2.75f / v.height * 1.3f) }
        Rig.yes(
            "between two links nothing is taken blindly: that place comes closer",
            av.close && has("Tap the one you want") && Rig.log().none { it.has("grab") },
            texts(),
        )
        shot(a, "28-closer")
        Rig.idle(400)
        Rig.yes(
            "then everything seen there is looked up, not only what lies in the middle",
            Rig.until { Rig.log().any { it.optJSONObject("near")?.optBoolean("all") == true } },
            Rig.log().takeLast(3),
        )
        Rig.idle(300)
        at(.5f, .43f)
        var taken: org.json.JSONObject? = null
        fun right() =
            taken?.let {
                it.optDouble("x") == 1110.0 &&
                    (it.optDouble("y") - 206) % 36 == 0.0 &&
                    has("https://example.com/row" + ((it.optDouble("y") - 206) / 36).toInt())
            } == true
        // The PC's answer takes its time on a busy machine, so the card is waited for.
        Rig.until {
            taken = Rig.log().lastOrNull { it.has("grab") }?.getJSONObject("grab")
            right()
        }
        shot(a, "28-taken")
        Rig.yes(
            "then a tap takes the one that is lit",
            right() && Rig.log().count { it.has("grab") } == 1,
            "$taken ${texts()}",
        )
    }

    /** Nobody in a call loses the picture because of a grab. */
    @Test
    fun whileFilming() {
        val a = Rig.open()
        Rig.pair()
        fun texts() =
            Rig.all(a.window.decorView)
                .filter { it.isShown }
                .mapNotNull { (it as? android.widget.TextView)?.text?.toString() }
        webcam("LIVE")
        val p = ControlPage(a, "aim")
        a.open(p)
        Rig.idle()
        Thread.sleep(900)
        Rig.idle()
        Rig.yes(
            "with the webcam on, the PC's picture comes instead of the camera",
            texts().any { it == "Camera" } && texts().any { "The webcam uses the camera" in it },
            texts(),
        )
        shot(a, "45-grab-while-filming")
        tap(a, "Camera")
        Rig.idle()
        Thread.sleep(300)
        Rig.idle()
        Rig.yes("asked for the camera, it stays with the picture", texts().any { it == "Camera" }, texts())
        webcam("OFF")
        tap(a, "Camera")
        Rig.idle()
        Rig.yes(
            "with the webcam off, the camera is there again",
            texts().any { it == "Picture" } && texts().none { it == "Camera" },
            texts(),
        )
    }

    /** Every part of the guide can be drawn. */
    @Test
    fun guide() {
        val a = Rig.open()
        Rig.pair()
        a.back()
        for (t in listOf("Clipboard", "Files", "Control", "Grab", "Connected", "Look", "Private", "Help")) {
            a.open(GuidePage(a, t))
            Rig.idle(200)
            Rig.shoot(
                Rig.all(a.now!!.view)
                    .first { it is android.widget.ScrollView }
                    .let { (it as android.view.ViewGroup).getChildAt(0) },
                "69-guide-" + t.lowercase(),
                h = 0,
            )
            Rig.yes(
                "the guide on $t",
                Rig.all(a.window.decorView).any { (it as? android.widget.TextView)?.text?.toString() == t },
            )
            a.back()
        }
    }

    /** Files chosen on a small phone with large letters: every button is there, and whole. */
    @Test
    @Config(qualifiers = "w360dp-h640dp-320dpi", fontScale = 1.3f)
    fun picking() {
        val a = Rig.open()
        Rig.pair()
        a.open(BrowsePage(a))
        java.io.File(Rig.state().getString("usual")).parentFile!!.let { d ->
            for ((n, k) in listOf("Report.pdf" to 180_000_000L, "Another.txt" to 5L)) java.io
                .RandomAccessFile(d.resolve("Documents/$n"), "rw")
                .use { it.setLength(k) }
        }
        for (n in listOf("Documents", "Report.pdf")) {
            for (k in 1..12) {
                shot(a, "52-small-$n")
                if (Rig.all(a.window.decorView).any { (it as? android.widget.TextView)?.text?.toString() == n }) break
                Thread.sleep(150)
            }
            Rig.all(a.window.decorView)
                .last {
                    it.isClickable &&
                        it !is android.widget.ListView &&
                        Rig.all(it).any { x -> (x as? android.widget.TextView)?.text?.toString() == n }
                }
                .performClick()
            Rig.idle(300)
        }
        shot(a, "52-small-chosen")
        val w = a.resources.displayMetrics.widthPixels
        for (n in listOf("All", "Choose none", "Save in a folder of your choice", "Get")) Rig.yes(
            "in reach: $n",
            Rig.all(a.window.decorView).any { v ->
                v.isShown &&
                    (v.contentDescription == n || (v as? android.widget.TextView)?.text?.toString() == n) &&
                    IntArray(2)
                        .also { v.getLocationInWindow(it) }
                        .let { it[0] >= 0 && it[0] + v.width <= w && v.width > 0 }
            },
        )
    }

    /** A small phone with large letters, and one on its side. */
    @Test
    @Config(qualifiers = "w360dp-h640dp-320dpi", fontScale = 1.3f)
    fun small() {
        val a = Rig.open()
        Rig.pair()
        Rig.fake(
            "media",
            "media" to
                obj(
                    "title" to "A rather long name of a song that goes on",
                    "artist" to "Some band",
                    "playing" to true,
                    "vol" to 40,
                ),
        )
        a.back()
        shot(a, "50-small-home")
        for (m in listOf("pad", "remote")) {
            val c = ControlPage(a, m)
            a.open(c)
            shot(a, "51-small-$m")
            a.back()
        }
    }

    @Test
    @Config(qualifiers = "w873dp-h393dp-land-440dpi")
    fun side() {
        val a = Rig.open()
        Rig.pair()
        shot(a, "55-side-home")
        for (m in listOf("pad", "remote", "aim")) {
            val c = ControlPage(a, m)
            a.open(c)
            Thread.sleep(400)
            shot(a, "56-side-$m")
            a.back()
        }
    }

    /** The app's old self is still on the phone: pairing comes first, then the old one can go. */
    @Test
    fun changingOver() {
        fun has(a: com.urujlabs.linkwand.ui.MainActivity, t: String) =
            Rig.all(a.window.decorView).any {
                (it as? android.widget.TextView)?.let { v -> v.isShown && v.text.contains(t) } == true
            }
        val old = com.urujlabs.linkwand.app.LinkWand.BEFORE_ID
        val a = Rig.open()
        Rig.yes("without the old one nothing is said of it", !has(a, "Sidekick"))
        Rig.app(old, true)
        a.open(HomePage(a))
        Rig.yes(
            "with it, pairing comes first",
            has(a, "Pair LinkWand before you remove Sidekick") && !has(a, "keyboard don't"),
        )
        a.back()
        Rig.app("com.uruj.keyboard", true)
        a.open(HomePage(a))
        Rig.yes("and that the keyboard's copies wait for it", has(a, "copies from your keyboard don't reach the PC"))
        shot(a, "15-old-first")
        a.back()
        Rig.pair()
        a.open(HomePage(a))
        Rig.yes("once paired, the old one can go", has(a, "Sidekick can go now") && !has(a, "Pair LinkWand"))
        shot(a, "15-old-home")
        tap(a, "Remove it")
        val i = org.robolectric.Shadows.shadowOf(a).nextStartedActivity
        Rig.yes(
            "its page opens, where Android removes it",
            i?.action == android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS &&
                i.data.toString() == "package:$old",
            i,
        )
        tap(a, "Keep it")
        Rig.yes("whoever keeps it isn't told again", !has(a, "Sidekick"))
        Rig.s.store.set("old.kept", false)
        a.open(HomePage(a))
        Rig.app(old, false)
        a.back()
        a.open(HomePage(a))
        Rig.yes("and once it's gone, nothing is said", !has(a, "Sidekick"))
        Rig.app("com.uruj.keyboard", false)
    }

    /** The setup after pairing: one question at a time, each can be skipped, and what is on never shows up. */
    @Test
    fun setup() {
        // This stand-in for Android allows some things from the start.
        org.robolectric.Shadows.shadowOf(Rig.app.getSystemService(android.app.AppOpsManager::class.java))
            .setMode(
                "android:manage_external_storage",
                android.os.Process.myUid(),
                Rig.app.packageName,
                android.app.AppOpsManager.MODE_ERRORED,
            )
        org.robolectric.Shadows.shadowOf(Rig.app.packageManager)
            .setSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY, true)
        org.robolectric.Shadows.shadowOf(Rig.app.getSystemService(android.app.NotificationManager::class.java))
            .setNotificationsEnabled(false)
        val a = Rig.open()
        Rig.pair()
        a.back()
        val s = Rig.s
        shot(a, "60-home-missing")
        fun has(t: String) =
            Rig.all(a.window.decorView).any { (it as? android.widget.TextView)?.text?.contains(t) == true }
        Rig.yes("the first screen says what is off", has("things are still off"))
        tap(a, "Set up")
        for (n in
            listOf(
                "Photos and videos",
                "All files",
                "LinkWand's own notifications",
                "Notifications on your PC",
                "Camera",
                "Stay awake for your PC",
            )) {
            Rig.yes(
                "asks: $n",
                has(n),
                Rig.all(a.window.decorView).mapNotNull { (it as? android.widget.TextView)?.text }.take(4),
            )
            shot(a, "61-ask-" + n.substringBefore(' ').lowercase())
            tap(a, "Not now")
        }
        Rig.yes("ends with what is on and off", has("Ready to use"))
        shot(a, "62-end")
        tap(a, "Done")
        Rig.yes("skipped things aren't asked again", !has("still off"))
        a.open(SettingsPage(a))
        shot(a, "63-settings-off")
        Rig.yes("Settings still show them", has("The PC can't show your photos") && has("Allow"))
        a.back()
        Rig.yes(
            "the PC knows",
            Rig.until {
                Rig.state().getJSONArray("phones").getJSONObject(0).optJSONObject("may")?.optString("photos") == "no"
            },
            Rig.state().getJSONArray("phones"),
        )
        val r = Rig.ui("ask", "q" to obj("t" to "please", "what" to "photos")) as org.json.JSONObject
        Rig.yes(
            "asked from the PC, it comes up here",
            r.optString("how") == "shown" && Rig.until { a.now is SetupPage && has("asks for this") },
            r,
        )
        shot(a, "64-asked")
        org.robolectric.Shadows.shadowOf(Rig.app)
            .grantPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        s.news()
        Rig.yes(
            "allowed: the PC hears it at once",
            Rig.until {
                Rig.state().getJSONArray("phones").getJSONObject(0).optJSONObject("may")?.optString("photos") == "yes"
            },
        )
        a.now!!.show()
        Rig.idle(200)
        shot(a, "65-thanks")
        a.back()
        a.open(GuidePage(a))
        shot(a, "66-guide")
        tap(a, "Connected")
        Rig.idle(600)
        shot(a, "67-guide-connected")
        Rig.shoot(
            Rig.all(a.now!!.view)
                .first { it is android.widget.ScrollView }
                .let { (it as android.view.ViewGroup).getChildAt(0) },
            "68-guide-all",
            h = 0,
        )
    }

    /** Brands with a switch of their own: words for everyone, and a page only where the phone has one. */
    @Test
    fun brands() {
        org.robolectric.shadows.ShadowBuild.setManufacturer("Xiaomi")
        org.robolectric.shadows.ShadowBuild.setBrand("Redmi")
        val a = Rig.open()
        Rig.pair()
        a.back()
        val b = Rig.s.allow.brand
        Rig.yes("the brand is known", b?.name?.startsWith("Xiaomi") == true, b?.name)
        Rig.yes("no page of its own here, so none is offered", b?.page(a) == null)
        a.open(SetupPage(a, com.urujlabs.linkwand.app.Need.BRAND))
        shot(a, "70-brand")
        a.back()
        val pm = org.robolectric.Shadows.shadowOf(a.packageManager)
        val c =
            android.content.ComponentName(
                "com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity",
            )
        pm.addActivityIfNotPresent(c)
        val i = pm.addActivityIfNotPresent(c)
        i.exported = false
        pm.addOrUpdateActivity(i)
        Rig.yes("a page that lets nobody in isn't offered", b!!.page(a) == null)
        i.exported = true
        i.permission = "maker.ONLY"
        pm.addOrUpdateActivity(i)
        Rig.yes("nor one behind the maker's own permission", b.page(a) == null)
        i.permission = null
        pm.addOrUpdateActivity(i)
        Rig.yes("an open one is", b.page(a)?.component == c)
        for ((m, n) in
            listOf(
                "samsung" to "Samsung",
                "OPPO" to "OPPO",
                "realme" to "OPPO",
                "OnePlus" to "OPPO",
                "vivo" to "vivo",
                "HONOR" to "Huawei",
                "TECNO" to "Tecno",
            )) Rig.yes("known: $m", com.urujlabs.linkwand.app.Brand.of(m, "")?.name?.startsWith(n) == true)
        for (m in listOf("motorola", "Google", "Nothing", "HMD Global")) Rig.yes(
            "no extra step: $m",
            com.urujlabs.linkwand.app.Brand.of(m, m) == null,
        )
        a.open(SettingsPage(a))
        shot(a, "71-settings-brand")
        a.back()
        a.open(GuidePage(a, "Connected"))
        Rig.idle(300)
        shot(a, "72-guide-brand")
        org.robolectric.shadows.ShadowBuild.reset()
    }

    /** The setup, Settings and the guide where room is short, and in daylight colors. */
    private fun again(n: String, theme: String = "moss") {
        val a = Rig.open()
        Rig.s.store.set("theme", theme)
        a.repaint()
        Rig.pair()
        a.back()
        org.robolectric.shadows.ShadowBuild.setBrand("Redmi")
        for (k in
            listOf(
                com.urujlabs.linkwand.app.Need.BACK,
                com.urujlabs.linkwand.app.Need.BRAND,
                com.urujlabs.linkwand.app.Need.PHOTOS,
            )) {
            a.open(SetupPage(a, k))
            shot(a, "$n-setup-${k.name.lowercase()}")
            a.back()
        }
        a.open(SettingsPage(a))
        shot(a, "$n-settings")
        a.back()
        a.open(GuidePage(a))
        shot(a, "$n-guide")
        a.back()
        org.robolectric.shadows.ShadowBuild.reset()
    }

    /** Tuning: the pad stays beside the sliders, and every change counts at once. */
    private fun tuned(n: String) {
        org.robolectric.Shadows.shadowOf(Rig.app.getSystemService(android.hardware.SensorManager::class.java))
            .addSensor(org.robolectric.shadows.ShadowSensor.newInstance(android.hardware.Sensor.TYPE_GYROSCOPE))
        val a = Rig.open()
        Rig.pair()
        a.back()
        for (m in listOf("pad", "remote")) {
            val c = ControlPage(a, m)
            a.open(c)
            tap(a, "Tune")
            Rig.idle(200)
            shot(a, "$n-$m")
            tap(a, "Quick")
            Rig.idle(60)
            shot(a, "$n-$m-quick")
            Rig.yes("$n $m: a name sets it", Rig.s.store.num(if (m == "pad") "speed" else "tilt") > 1.3f)
            tap(a, "Reset")
            Rig.yes("$n $m: reset", Rig.s.store.num("speed") == 1f && Rig.s.store.num("tilt") == 1f)
            tap(a, "Done")
            Rig.idle(100)
            Rig.yes(
                "$n $m: the usual page is back",
                Rig.all(c.view).any {
                    it is android.widget.TextView && it.isShown && it.text.toString().startsWith("Click")
                },
            )
            a.back()
        }
    }

    @Test fun tuning() = tuned("90")

    @Test @Config(qualifiers = "w360dp-h640dp-320dpi", fontScale = 1.3f) fun smallTuning() = tuned("91-small")

    @Test @Config(qualifiers = "w873dp-h393dp-land-440dpi") fun sideTuning() = tuned("92-side")

    @Test @Config(qualifiers = "w360dp-h640dp-320dpi", fontScale = 1.3f) fun smallSetup() = again("80-small")

    @Test @Config(qualifiers = "w873dp-h393dp-land-440dpi") fun sideSetup() = again("81-side")

    @Test
    fun daySetup() {
        again("82-day", "paper")
        Rig.s.store.set("theme", "moss")
    }

    @Test
    fun looks() {
        for (t in listOf("ember", "aurora", "ink", "paper")) {
            val a = Rig.open()
            Rig.s.store.set("theme", t)
            a.repaint()
            if (Rig.s.link.now == null) Rig.pair()
            a.back()
            shot(a, "40-$t-home")
            val c = ControlPage(a, "remote")
            a.open(c)
            shot(a, "41-$t-remote")
            a.back()
            a.finish()
        }
        Rig.s.store.set("theme", "moss")
    }

    /** Each page can be opened by name, and a notification's button does what it says. */
    @Test
    fun openingPages() {
        Rig.open(Manifest.permission.CAMERA).finish()
        Rig.pair()
        val w = Rig.s.webcam
        fun opened(page: String, by: String): MainActivity =
            org.robolectric.Robolectric.buildActivity(
                    MainActivity::class.java,
                    android.content
                        .Intent()
                        .setClassName(Rig.app, "com.urujlabs.linkwand.ui.$by")
                        .putExtra("page", page),
                )
                .setup()
                .get()
        var began = false
        val ear = { began = began || w.on || w.trouble.isNotEmpty() /* this computer has no camera, and it says so */ }
        w.hear(ear)
        for (page in listOf("control", "aim", "moves", "webcam")) {
            val a = opened(page, "MainActivity")
            Rig.idle(300)
            Rig.yes("$page opens", a.now !is HomePage)
            Rig.yes("and nothing begins", !began)
            a.finish()
        }
        var a = opened("webcam.live", "MainActivity")
        Rig.idle(500)
        Rig.yes("the webcam's page comes, and the camera waits for a tap", a.now is WebcamPage && !began)
        a.finish()
        a = opened("webcam.live", "Inside")
        Rig.idle(500)
        Rig.yes("from our own notification it goes live", a.now is WebcamPage && began)
        w.stop()
        a.finish()
        w.deaf(ear)
    }

    /** Whatever is opened again and again during a day leaves nothing running behind. */
    @Test
    fun openedOften() {
        val a = Rig.open()
        Rig.pair()
        fun busy() =
            Thread.getAllStackTraces().keys.count {
                it.name.startsWith("pool-") || it.name.startsWith("webcam") || it.name == "cam"
            }
        fun round() {
            for (p in
                listOf(
                    { BrowsePage(a) },
                    { MovesPage(a) },
                    { SettingsPage(a) },
                    { GuidePage(a) },
                    { ControlPage(a, "pad") },
                    { WebcamPage(a) },
                )) {
                a.open(p())
                Rig.idle(60)
                Thread.sleep(40)
                Rig.idle(30)
                a.back()
            }
        }
        round()
        val was = busy()
        repeat(12) { round() }
        Rig.yes("no threads stay behind", Rig.until(12000) { busy() <= was + 1 }, "$was before, ${busy()} after")
    }

    /**
     * The link may go in any moment, also in the middle of telling the app about it: here it is gone at the second
     * look.
     */
    @Test
    fun linkGoesAnyMoment() {
        Rig.open()
        Rig.pair()
        val s = Rig.s
        s.shown(true)
        val f = s.link.javaClass.getDeclaredField("sessions").apply { isAccessible = true }
        val real = f.get(s.link) as java.util.concurrent.ConcurrentHashMap<String, com.urujlabs.linkwand.link.Session>
        var looks = 0
        val once =
            object : java.util.concurrent.ConcurrentHashMap<String, com.urujlabs.linkwand.link.Session>(real) {
                override val values: MutableCollection<com.urujlabs.linkwand.link.Session>
                    get() = if (looks++ == 0) super.values else java.util.ArrayList()
            }
        fun calm(what: String, f0: () -> Unit) {
            looks = 0
            f.set(s.link, once)
            val r = runCatching(f0)
            f.set(s.link, real)
            Rig.yes(what, r.isSuccess, r.exceptionOrNull() ?: "")
        }
        calm("news about the link") { s.event(com.urujlabs.linkwand.link.Event.Changed) }
    }

    // ---- the webcam ----

    /**
     * A line that ends while the screen is dark starts nothing new. It once went live again there, and then threw
     * itself out.
     */
    @Test
    fun darkStaysDark() {
        Rig.open(Manifest.permission.CAMERA)
        Rig.pair()
        webcam("PAUSED")
        val w = Rig.s.webcam
        val at = (w.javaClass.getDeclaredField("h").apply { isAccessible = true }.get(w) as android.os.Handler).looper
        w.ended("The link to the PC broke", false)
        org.robolectric.Shadows.shadowOf(at).idleFor(java.time.Duration.ofSeconds(3))
        Rig.yes(
            "a line that ends in the dark isn't replaced",
            w.trouble == "" && w.phase == com.urujlabs.linkwand.webcam.Webcam.Phase.PAUSED,
            "${w.phase} ${w.trouble}",
        )
        webcam("OFF")
    }

    /** Puts the webcam into a state by hand. The real camera and video chip are tried on real Androids. */
    private fun webcam(phase: String, more: org.json.JSONObject = obj()) {
        val w = Rig.s.webcam
        fun put(name: String, v: Any?) = w.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(w, v)
        val looks = JSONArray()
        for ((id, name) in
            listOf(
                "plain" to "Just you",
                "soft" to "Soft blur",
                "studio" to "Studio",
                "aurora" to "Aurora",
                "noir" to "Noir",
            )) looks.put(obj("id" to id, "name" to name))
        val now =
            obj(
                "scene" to "face",
                "look" to "soft",
                "looks" to looks,
                "lines" to 1080,
                "tilt" to true,
                "cover" to true,
                "watching" to JSONArray(listOf("Zoom")),
                "mic" to obj("on" to false, "to" to "CABLE Output (VB-Audio Virtual Cable)"),
            )
        for (k in more.keys()) now.put(k, more.get(k))
        put("phase", com.urujlabs.linkwand.webcam.Webcam.Phase.valueOf(phase))
        put("pc", now)
        // Upright, near and with nothing else set: that shows a little more than the picture is wide.
        put("listens", more.optJSONObject("mic")?.optBoolean("on") == true)
        put("heard", more.optJSONObject("mic")?.optBoolean("on") == true)
        put("outline", if (phase == "LIVE") floatArrayOf(0.5f, 0.47f, 0.8f, 0.34f) else null)
        put("trouble", if (phase == "WAITING") "Waiting for your PC" else "")
        java.io.File("/tmp/webcam-look.jpg").takeIf { it.exists() }?.let { put("result", it.readBytes()) }
    }

    private fun webcamPages(n: String) {
        val cameras =
            org.robolectric.Shadows.shadowOf(
                Rig.app.getSystemService(android.hardware.camera2.CameraManager::class.java)
            )
        for ((id, front) in listOf("0" to false, "1" to true)) {
            val c = org.robolectric.shadows.ShadowCameraCharacteristics.newCameraCharacteristics()
            org.robolectric.Shadows.shadowOf(c).apply {
                set(android.hardware.camera2.CameraCharacteristics.LENS_FACING, if (front) 0 else 1)
                set(android.hardware.camera2.CameraCharacteristics.SENSOR_ORIENTATION, if (front) 270 else 90)
                set(android.hardware.camera2.CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM, 8f)
                set(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE, !front)
                set(android.hardware.camera2.CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES, intArrayOf(0))
                val sizes =
                    org.robolectric.shadows.StreamConfigurationMapBuilder.newBuilder()
                        .addOutputSize(34, android.util.Size(1920, 1080))
                        .addOutputSize(34, android.util.Size(1440, 1080))
                set(android.hardware.camera2.CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP, sizes.build())
            }
            cameras.addCamera(id, c)
        }
        val a = Rig.open(Manifest.permission.CAMERA)
        Rig.pair()
        a.back()
        shot(a, "$n-home")
        tap(a, "Webcam")
        shot(a, "$n-first")
        val scroll = Rig.all(a.now!!.view).filterIsInstance<android.widget.ScrollView>().first()
        Rig.shoot(scroll.getChildAt(0), "$n-first-all", h = 0)
        tap(a, "Got it")
        for ((name, phase, more) in
            listOf(
                Triple("live", "LIVE", obj()),
                Triple("desk", "LIVE", obj("scene" to "desk")),
                Triple("mic", "LIVE", obj("mic" to obj("on" to true, "to" to "CABLE Output (VB-Audio Virtual Cable)"))),
                Triple("ready", "RESTING", obj("watching" to JSONArray())),
                Triple("waiting", "WAITING", obj()),
            )) {
            webcam(phase, more)
            a.now!!.show()
            Rig.idle(300)
            shot(a, "$n-$name")
            if (name == "live") {
                Rig.shoot(scroll.getChildAt(0), "$n-live-all", h = 0)
                tap(a, "Show what others see")
                webcam(phase, more)
                Rig.idle(1200)
                shot(a, "$n-peek")
                tap(a, "Rest the screen")
                shot(a, "$n-dark")
                Rig.find(a.window.decorView, "The camera is live. Touch to wake the screen.").performClick()
                Rig.idle(300)
            }
        }
        webcam("LIVE", obj("mic" to obj("on" to false)))
        a.now!!.show()
        Rig.idle(300)
        tap(a, "Use this phone's microphone")
        Rig.until { org.robolectric.shadows.ShadowDialog.getLatestDialog()?.isShowing == true }
        Rig.idle(300)
        val cable = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        Rig.shoot(cable.window!!.decorView, "$n-cable")
        cable.dismiss()
        webcam("OFF")
        tap(a, "How it works")
        shot(a, "$n-help")
    }

    @Test fun webcam() = webcamPages("95")

    @Test @Config(qualifiers = "w360dp-h640dp-320dpi", fontScale = 1.3f) fun smallWebcam() = webcamPages("96-small")

    @Test @Config(qualifiers = "w873dp-h393dp-land-440dpi") fun sideWebcam() = webcamPages("97-side")

    /** What the camera screen draws, with a made-up monitor behind it, seen from the side. */
    private fun live(a: MainActivity, n: String) {
        val o = AimView(a, Nothing)
        o.monitors(JSONArray("[{\"n\":0,\"w\":1920,\"h\":1080}]"))
        o.windows(
            JSONArray(
                "[{\"m\":0,\"x\":100,\"y\":80,\"w\":900,\"h\":700,\"app\":\"Reader\"},{\"m\":0,\"x\":1040,\"y\":60,\"w\":800,\"h\":900,\"app\":\"Browser\"}]"
            )
        )
        (a.window.decorView as android.view.ViewGroup).addView(o)
        o.setBackgroundColor(0xFF1B2030.toInt())
        o.found(
            0,
            com.urujlabs.linkwand.core.Warp.fit(
                    doubleArrayOf(0.0, 0.0, 1920.0, 0.0, 1920.0, 1080.0, 0.0, 1080.0),
                    doubleArrayOf(60.0, 700.0, 1010.0, 760.0, 1000.0, 1330.0, 70.0, 1300.0),
                )!!
                .let { com.urujlabs.linkwand.core.Face.Flat(it.back()!!, it) },
        )
        Rig.shoot(o, "28-live-$n")
        (o.parent as android.view.ViewGroup).removeView(o)
    }

    private object Nothing : AimView.Out {
        val asked = ArrayList<Triple<Double, Double, Double>>()
        val felt = ArrayList<com.urujlabs.linkwand.core.Magnet.Feel>()
        val taps = ArrayList<Triple<Double, Double, Double>>()
        var tight = false

        override fun tap(m: Int, x: Double, y: Double, unit: Double) {
            taps += Triple(x, y, unit)
        }

        override fun zoom(k: Float) {}

        override fun feel(f: com.urujlabs.linkwand.core.Magnet.Feel) {
            felt += f
        }

        override fun near(m: Int, x: Double, y: Double, unit: Double) {
            asked += Triple(x, y, unit)
        }

        override fun crowded(on: Boolean) {
            tight = on
        }
    }

    /**
     * The light on the camera's picture holds on to things while the hand shakes, and the enlarged picture makes close
     * things easy to hit.
     */
    @Test
    fun magnet() {
        val a = Rig.open()
        val o = AimView(a, Nothing)
        (a.window.decorView as android.view.ViewGroup).addView(o)
        o.setBackgroundColor(0xFF1B2030.toInt())
        Rig.shoot(o, "29-empty")
        val w = o.width
        val h = o.height
        val out = Nothing
        o.monitors(JSONArray("[{\"n\":0,\"w\":2560,\"h\":1440}]"))
        o.windows(
            JSONArray(
                "[{\"id\":7,\"m\":0,\"x\":1200,\"y\":100,\"w\":1200,\"h\":1200,\"app\":\"Browser\"},{\"id\":8,\"m\":0,\"x\":100,\"y\":80,\"w\":1000,\"h\":900,\"app\":\"Reader\"}]"
            )
        )
        // The phone looks at [x], [y] on the monitor, [k] of its own pixels for each one there.
        fun look(x: Double, y: Double, k: Double = .4) {
            o.found(
                0,
                com.urujlabs.linkwand.core.Warp.plain(k, 0.0, w / 2.0 - x * k, 0.0, k, h * .42 - y * k).let {
                    com.urujlabs.linkwand.core.Face.Flat(it.back()!!, it)
                },
            )
            Rig.idle(33)
        }
        val r = java.util.Random(2)
        fun shake(x: Double, y: Double, n: Int, px: Double) =
            repeat(n) { look(x + r.nextGaussian() * px, y + r.nextGaussian() * px) }
        shake(1800.0, 700.0, 12, 4.0)
        Rig.yes("a window is held first", o.meant()?.second?.name == "Browser", o.meant()?.second?.name)
        Rig.yes(
            "the PC is asked what lies there",
            out.asked.isNotEmpty() && kotlin.math.abs(out.asked.last().first - 1800) < 40,
            out.asked.size,
        )
        val rows =
            (0 until 12).map {
                com.urujlabs.linkwand.core.Spot(
                    "row$it",
                    "link",
                    if (it == 5) "A link with quite a long name in the middle of the page" else "Row $it",
                    1650.0,
                    600.0 + it * 22,
                    280.0,
                    17.0,
                    1660.0,
                    608.0 + it * 22,
                    "https://example.com/$it",
                )
            }
        val u = out.asked.last().third
        o.around(0, rows, JSONObject("{\"window\":7,\"kind\":\"page\",\"name\":\"Some page\"}"))
        out.felt.clear()
        shake(1800.0, 600.0 + 5 * 22 + 8, 40, 5.0)
        Rig.yes(
            "a link is held, though the hand shakes",
            o.meant()?.second?.url == "https://example.com/5",
            o.meant()?.second?.name,
        )
        Rig.yes(
            "felt twice at most: a tick, then a firm one",
            out.felt.size <= 3 && out.felt.last() == com.urujlabs.linkwand.core.Magnet.Feel.FIRM,
            out.felt,
        )
        Rig.yes("things close together offer to zoom in", out.tight)
        Rig.shoot(o, "29-held")
        out.felt.clear()
        shake(1800.0, 600.0 + 9 * 22 + 8, 40, 5.0)
        Rig.yes(
            "moving on takes the next one",
            o.meant()?.second?.url == "https://example.com/9",
            o.meant()?.second?.name,
        )
        Rig.yes("without a buzz on the way", out.felt.size <= 4, out.felt)
        shake(400.0, 400.0, 30, 5.0)
        Rig.yes("and lets go for another window", o.meant()?.second?.name == "Reader", o.meant()?.second?.name)
        Rig.yes("nothing is close together there", !out.tight)
        Rig.shoot(o, "29-window")
        o.magnet.pull = 0f
        shake(1800.0, 600.0 + 5 * 22 + 8, 20, 5.0)
        Rig.yes("switched off, only windows count", o.meant()?.second?.name == "Browser", o.meant()?.second?.name)
        o.magnet.pull = .5f
        shake(1800.0, 600.0 + 5 * 22 + 8, 20, 5.0)
        // A finger on the camera's picture, a little beside a link.
        fun touch(x: Float, y: Float) {
            o.dispatchTouchEvent(MotionEvent.obtain(0, 0, 0, x, y, 0))
            o.dispatchTouchEvent(MotionEvent.obtain(0, 60, 1, x, y, 0))
            Rig.idle(60)
        }
        out.taps.clear()
        look(1800.0, 718.0)
        touch(w / 2f - 16, h * .42f + 1)
        Rig.yes(
            "a tap says which place was meant",
            out.taps.last().let {
                kotlin.math.abs(it.first - 1760) < 2 && kotlin.math.abs(it.second - 720) < 4 && it.third > 6
            },
            out.taps.last(),
        )
        val b = android.graphics.Bitmap.createBitmap(1280, 720, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(b).apply {
            drawColor(0xFF33415A.toInt())
            val p = android.graphics.Paint().apply { color = 0xFFDDE6F5.toInt() }
            for (s in rows) drawRect(
                (s.x / 2).toFloat(),
                (s.y / 2 + 2).toFloat(),
                ((s.x + s.w) / 2).toFloat(),
                ((s.y + s.h) / 2 - 2).toFloat(),
                p,
            )
        }
        o.picture(b, JSONObject("{\"m\":0,\"w\":2560,\"h\":1440,\"windows\":[]}"))
        o.closeTo(1790.0, 718.0)
        Rig.shoot(o, "29-close")
        out.taps.clear()
        val d = a.resources.displayMetrics.density
        touch(w / 2f, h * .43f)
        Rig.yes(
            "in the enlarged picture a finger can tell things apart",
            o.close && rows[5].far(out.taps.last().first, out.taps.last().second) < 3,
            out.taps.last(),
        )
        out.taps.clear()
        touch(w / 2f, h * .43f + 26 * d)
        Rig.yes(
            "and the next one lies a finger's width below",
            rows[6].far(out.taps.last().first, out.taps.last().second) < 3,
            out.taps.last(),
        )
        (o.parent as android.view.ViewGroup).removeView(o)
    }

    @Test
    fun tuneAim() {
        val a = Rig.open()
        Rig.pair()
        val c = ControlPage(a, "aim", true)
        a.open(c)
        Rig.idle(300)
        shot(a, "29-tune")
        fun has(t: String) =
            Rig.all(a.window.decorView).any { it.isShown && (it as? android.widget.TextView)?.text?.toString() == t }
        Rig.yes("the pull can be tuned", has("Magnetic pull") && has("Calm a shaky hand"))
        Rig.yes("the usual is right for most people", has("Right for most people"))
        tap(a, "Exact")
        Rig.idle(100)
        Rig.yes(
            "a preset is kept",
            kotlin.math.abs(Rig.s.store.num("aim.pull") - .2f) < .001f,
            Rig.s.store.num("aim.pull"),
        )
        tap(a, "Reset")
        Rig.idle(100)
        Rig.yes("and back again", kotlin.math.abs(Rig.s.store.num("aim.pull") - .5f) < .001f)
        a.back()
        a.back()
        a.open(SettingsPage(a))
        Rig.idle(200)
        Rig.yes(
            "it is in Settings too",
            Rig.all(a.window.decorView).any {
                (it as? android.widget.TextView)?.text?.toString() == "How Point to grab feels"
            },
        )
    }

    private fun shotPad(v: View) {
        Rig.idle(60)
    }
}
