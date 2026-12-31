package com.urujlabs.linkwand

import android.Manifest
import com.urujlabs.linkwand.link.obj
import com.urujlabs.linkwand.ui.*
import org.json.JSONObject
import org.junit.*
import org.robolectric.Robolectric

/** Settings, the guide, the notifications, and moving between pages. */
class PageScreensTest : Screens() {
    private var said = ""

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
}
