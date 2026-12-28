package com.uruj.sidekick

import android.Manifest
import android.view.MotionEvent
import android.view.View
import com.uruj.sidekick.ui.*
import com.uruj.sidekick.link.obj
import org.json.JSONArray
import org.junit.*
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class) @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(manifest = Config.NONE, sdk = [35], qualifiers = "w393dp-h873dp-440dpi")
class ScreensTest {
    private fun shot(a: MainActivity, n: String) = Rig.shoot(a.window.decorView, n)
    private fun tap(a: MainActivity, t: String) { Rig.find(a.window.decorView, t).performClick(); Rig.idle(300) }

    @Before fun fresh() = Rig.fresh()

    @Test fun first() { val a = Rig.open(); shot(a, "10-first"); tap(a, "Guide"); shot(a, "11-guide"); a.back(); tap(a, "Settings"); shot(a, "12-settings-first"); a.back(); a.open(PairPage(a)); shot(a, "13-pair") }

    @Test fun together() {
        val a = Rig.open(); Rig.pair(); val s = Rig.s; Rig.fake("front", "app" to obj("app" to "Browser", "exe" to "chrome.exe", "title" to "Example")); Rig.fake("media", "media" to obj("title" to "Night drive", "artist" to "Some band", "playing" to true, "vol" to 40, "mute" to false))
        a.open(HomePage(a)); Rig.yes("front app heard", Rig.until { s.front != null && s.media != null }); shot(a, "20-home")
        val c = ControlPage(a, "pad"); a.open(c); shot(a, "21-pad"); Rig.log(true)
        val pad = Rig.all(c.view).first { it is PadView }; val t = android.os.SystemClock.uptimeMillis(); fun ev(k: Int, x: Float, y: Float, d: Long) = pad.dispatchTouchEvent(MotionEvent.obtain(t, t + d, k, x, y, 0))
        ev(0, 400f, 400f, 0); for (i in 1..20) ev(2, 400f + i * 12, 400f + i * 6, i * 8L); shotPad(pad); ev(1, 640f, 520f, 170); Rig.yes("sliding moves the pointer", Rig.until { Rig.log().any { "Move" in it.toString() } })
        ev(0, 300f, 300f, 600); ev(1, 301f, 300f, 660); Rig.yes("a tap clicks", Rig.until { Rig.log().any { "Button" in it.toString() } }, Rig.log().takeLast(3))
        tap(a, "Type"); shot(a, "22-typing"); val f = Rig.all(c.view).first { it is android.widget.EditText } as android.widget.EditText; Rig.log(true); f.append("Hey"); f.text.delete(f.text.length - 1, f.text.length); Rig.yes("typing arrives", Rig.until { Rig.log().toString().let { "Hey" in it && "Key" in it } }, Rig.log())
        tap(a, "Ctrl"); shot(a, "23-ctrl"); Rig.log(true); f.append("a"); Rig.yes("Ctrl and a letter is a shortcut", Rig.until { Rig.log().size >= 3 }, Rig.log()); a.back()
        tap(a, "Remote"); shot(a, "24-remote"); tap(a, "Next"); Rig.idle(200); a.back()
        a.open(BrowsePage(a)); Rig.until { false.also { Thread.sleep(300) }; Rig.all(a.window.decorView).any { (it as? android.widget.TextView)?.text == "Desktop" } }; shot(a, "25-files"); a.back()
        a.open(SettingsPage(a)); shot(a, "30-settings"); Rig.shoot((a.now!!.view as android.view.ViewGroup).getChildAt(1).let { (it as android.view.ViewGroup).getChildAt(0) }, "31-settings-all", h = 0); a.back(); a.open(MovesPage(a)); shot(a, "32-moves"); a.back(); a.open(ButtonsPage(a, "chrome.exe", "Browser", com.uruj.sidekick.core.Sets.forApp("chrome.exe", ""))); shot(a, "33-buttons")
    }
    /** The clipboard's switches: on the first screen, in Settings and on the PC they always say the same. */
    @Test fun switches() {
        val a = Rig.open(); Rig.pair(); val s = Rig.s; a.back(); a.now!!.show(); Rig.idle(300); val clip = Rig.app.getSystemService(android.content.ClipboardManager::class.java); fun there() = Rig.state().getJSONObject("settings").let { it.getBoolean("clip_in") to it.getBoolean("clip_out") }
        // The pretend Android stamps copies with a clock of its own, so the real time is put there by hand.
        fun copied(t: String) { clip.setPrimaryClip(android.content.ClipData.newPlainText("x", t)); val d = clip.primaryClipDescription!!; android.content.ClipDescription::class.java.getDeclaredMethod("setTimestamp", Long::class.javaPrimitiveType).apply { isAccessible = true }.invoke(d, System.currentTimeMillis()); check(clip.primaryClipDescription!!.timestamp > 1_700_000_000_000L) }
        shot(a, "60-ways-both"); tap(a, "To PC"); Rig.yes("one tap switches it off on the PC", Rig.until { there() == (false to true) }); shot(a, "61-ways-from")
        copied("while off"); Thread.sleep(5); Rig.log(true); Rig.yes("opening the app sends nothing", s.sendClip(false) == com.uruj.sidekick.app.Sidekick.Copied.OFF)
        Rig.yes("the keyboard's copy stays here", !s.sendText("from the keyboard", false)); Rig.yes("a tap on Copy to PC still sends one", s.sendClip(true) == com.uruj.sidekick.app.Sidekick.Copied.ONCE && Rig.until { Rig.log().any { it.optString("clip") == "while off" } })
        copied("still off"); Thread.sleep(5); Rig.log(true); tap(a, "To PC"); Rig.until { there() == (true to true) }; Rig.yes("switched on again, what was copied before stays here", s.sendClip(false) == com.uruj.sidekick.app.Sidekick.Copied.SAME); Thread.sleep(300); Rig.idle(300); Rig.yes("nothing went out", Rig.log().none { it.has("clip") })
        Thread.sleep(20); copied("fresh"); Rig.yes("what is copied after it goes", s.sendClip(false) == com.uruj.sidekick.app.Sidekick.Copied.SENT); Rig.yes("and the keyboard's copy too", s.sendText("from the keyboard", false) && Rig.until { Rig.log().any { it.optString("clip") == "from the keyboard" } })
        Rig.ui("set", "key" to "clip_out", "value" to false); Rig.yes("switched on the PC, seen here", Rig.until { !s.share().toPhone }); shot(a, "62-ways-to"); Rig.fake("text", "text" to "secret"); Thread.sleep(300); Rig.idle(200); Rig.yes("nothing comes", clip.primaryClip?.getItemAt(0)?.text != "secret"); tap(a, "To PC"); Rig.until { there() == (false to false) }; shot(a, "63-ways-off")
        a.open(SettingsPage(a)); shot(a, "64-ways-settings"); val v = (a.now!!.view as android.view.ViewGroup).getChildAt(1).let { (it as android.view.ViewGroup).getChildAt(0) }; Rig.shoot(v, "65-ways-settings-all", h = 0); tap(a, "Copies on the PC come here"); Rig.yes("Settings turns the same switch", Rig.until { there() == (false to true) }); Rig.ui("set", "key" to "clip_in", "value" to true); Rig.yes("and follows the PC", Rig.until { (Rig.find(a.window.decorView, "Copies here go to the PC") as android.view.ViewGroup).let { l -> (0 until l.childCount).map { l.getChildAt(it) }.filterIsInstance<Toggle>().single().on } })
        val kept = com.uruj.sidekick.app.Store(Rig.app).pcs().first().share; Rig.yes("written down for the next start", kept == s.share()); val n = com.uruj.sidekick.app.Notes.steady(s); Rig.yes("the notification has them", n.actions.map { it.title.toString() } == listOf("Send copy", "To PC: on", "From PC: on"), n.actions.map { it.title }.toString() + n.extras.getCharSequence("android.text"))
    }
    /** What the version before the switches wrote down: a PC without them, and one switch for copies from the PC. */
    @Test fun older() { val st = com.uruj.sidekick.app.Store(Rig.app); for (on in listOf(true, false)) { st.p.edit().putString("pcs", "[{\"id\":\"ab\",\"name\":\"Old\",\"find\":\"AAAA\",\"since\":5}]").putBoolean("clip.in", on).commit(); val h = com.uruj.sidekick.app.Store(Rig.app).pcs().single().share; Rig.yes("copies from the PC stay ${if (on) "on" else "off"} after the update", h.toPc && h.toPhone == on && h.phoneAt == 0L) }; st.p.edit().clear().commit() }
    @Test fun grabbing() {
        val a = Rig.open(); Rig.pair()
        val aim = ControlPage(a, "pad"); a.open(aim); tap(a, "Grab"); Rig.idle(); tap(a, "Picture"); Rig.idle(); Thread.sleep(900); shot(a, "26-picture"); val v = Rig.all(aim.view).first { it is AimView }; val at = MotionEvent.obtain(0, 0, 0, v.width * .2f, v.height * .44f, 0); v.dispatchTouchEvent(at); v.dispatchTouchEvent(MotionEvent.obtain(0, 60, 1, at.x, at.y, 0)); Rig.idle(); Thread.sleep(900); shot(a, "27-grabbed"); Rig.yes("the file under the finger", Rig.all(a.window.decorView).any { (it as? android.widget.TextView)?.text?.contains("Report.pdf") == true }); a.back()
        live(a, "aurora")
    }
    /** The card after a grab: the link under the aim, the whole page one tap away, the words, the picture, and never more than three things to do. */
    @Test fun links() { val a = Rig.open(); Rig.pair(); val aim = ControlPage(a, "pad"); a.open(aim); tap(a, "Grab"); Rig.idle(); tap(a, "Picture"); Rig.idle(); Thread.sleep(900); Rig.idle(); val v = Rig.all(aim.view).first { it is AimView }
        fun at(x: Float, y: Float) { val e = MotionEvent.obtain(0, 0, 0, v.width * x, v.height * y, 0); v.dispatchTouchEvent(e); v.dispatchTouchEvent(MotionEvent.obtain(0, 60, 1, e.x, e.y, 0)); Rig.idle(); Thread.sleep(700); Rig.idle() }
        fun texts() = Rig.all(a.window.decorView).filter { it.isShown }.mapNotNull { (it as? android.widget.TextView)?.text?.toString() }
        fun has(t: String) = texts().any { it.contains(t) }
        val board = a.getSystemService(android.content.ClipboardManager::class.java); fun copied() = board.primaryClip?.getItemAt(0)?.text?.toString()
        at(.65f, .44f); shot(a, "28-link"); Rig.yes("the link is offered first", has("https://example.com/more"), texts()); Rig.yes("three things to do", texts().count { it in listOf("Open here", "Text", "Picture", "Get") } == 3, texts()); Rig.all(a.window.decorView).first { it.contentDescription == "Copy link" }.performClick(); Rig.yes("its address is copied", copied() == "https://example.com/more", copied())
        tap(a, "Whole page"); Rig.idle(); shot(a, "29-page"); Rig.yes("the page is one tap away", texts().contains("https://example.com/"), texts()); tap(a, "Open here"); val sent = org.robolectric.Shadows.shadowOf(Rig.app).nextStartedActivity; Rig.yes("only a tap opens it", sent?.dataString == "https://example.com/", sent)
        tap(a, "Text"); Rig.until { org.robolectric.shadows.ShadowDialog.getLatestDialog()?.isShowing == true }; Rig.idle(300); val d = org.robolectric.shadows.ShadowDialog.getLatestDialog(); val dv = d.window!!.decorView; Rig.yes("the words can be picked", Rig.all(dv).any { it.tag == "words" && (it as android.widget.TextView).isTextSelectable && it.text.contains("555 0100") }); Rig.shoot(dv, "30-words"); Rig.all(dv).first { it.isClickable && Rig.all(it).any { x -> (x as? android.widget.TextView)?.text?.toString() == "Copy all" } }.performClick(); Rig.yes("all of them are copied", copied()?.endsWith("Third line") == true, copied())
        a.back(); Rig.yes("back puts the card away first", !has("Open here")); at(.65f, .5f); shot(a, "31-shut"); Rig.yes("a private window says so and offers neither words nor picture", has("doesn't let anyone") && texts().none { it == "Text" || it == "Picture" }, texts()) }
    /** Every part of the guide can be drawn. */
    @Test fun guide() { val a = Rig.open(); Rig.pair(); a.back(); for (t in listOf("Clipboard", "Files", "Control", "Grab", "Connected", "Look", "Private", "Help")) { a.open(GuidePage(a, t)); Rig.idle(200); Rig.shoot(Rig.all(a.now!!.view).first { it is android.widget.ScrollView }.let { (it as android.view.ViewGroup).getChildAt(0) }, "69-guide-" + t.lowercase(), h = 0); Rig.yes("the guide on $t", Rig.all(a.window.decorView).any { (it as? android.widget.TextView)?.text?.toString() == t }); a.back() } }
    /** Files chosen on a small phone with large letters: every button is there, and whole. */
    @Test @Config(qualifiers = "w360dp-h640dp-320dpi", fontScale = 1.3f) fun picking() { val a = Rig.open(); Rig.pair(); a.open(BrowsePage(a)); java.io.File(Rig.state().getString("usual")).parentFile!!.let { d -> for ((n, k) in listOf("Report.pdf" to 180_000_000L, "Another.txt" to 5L)) java.io.RandomAccessFile(d.resolve("Documents/$n"), "rw").use { it.setLength(k) } }; for (n in listOf("Documents", "Report.pdf")) { for (k in 1..12) { shot(a, "52-small-$n"); if (Rig.all(a.window.decorView).any { (it as? android.widget.TextView)?.text?.toString() == n }) break; Thread.sleep(150) }; Rig.all(a.window.decorView).last { it.isClickable && it !is android.widget.ListView && Rig.all(it).any { x -> (x as? android.widget.TextView)?.text?.toString() == n } }.performClick(); Rig.idle(300) }; shot(a, "52-small-chosen"); val w = a.resources.displayMetrics.widthPixels
        for (n in listOf("All", "Choose none", "Save in a folder of your choice", "Get")) Rig.yes("in reach: $n", Rig.all(a.window.decorView).any { v -> v.isShown && (v.contentDescription == n || (v as? android.widget.TextView)?.text?.toString() == n) && IntArray(2).also { v.getLocationInWindow(it) }.let { it[0] >= 0 && it[0] + v.width <= w && v.width > 0 } }) }
    /** A small phone with large letters, and one on its side. */
    @Test @Config(qualifiers = "w360dp-h640dp-320dpi", fontScale = 1.3f) fun small() { val a = Rig.open(); Rig.pair(); Rig.fake("media", "media" to obj("title" to "A rather long name of a song that goes on", "artist" to "Some band", "playing" to true, "vol" to 40)); a.back(); shot(a, "50-small-home"); for (m in listOf("pad", "remote")) { val c = ControlPage(a, m); a.open(c); shot(a, "51-small-$m"); a.back() } }
    @Test @Config(qualifiers = "w873dp-h393dp-land-440dpi") fun side() { val a = Rig.open(); Rig.pair(); shot(a, "55-side-home"); for (m in listOf("pad", "remote", "aim")) { val c = ControlPage(a, m); a.open(c); Thread.sleep(400); shot(a, "56-side-$m"); a.back() } }
    /** The setup after pairing: one question at a time, each can be skipped, and what is on never shows up. */
    @Test fun setup() {
        // This stand-in for Android allows some things from the start.
        org.robolectric.Shadows.shadowOf(Rig.app.getSystemService(android.app.AppOpsManager::class.java)).setMode("android:manage_external_storage", android.os.Process.myUid(), Rig.app.packageName, android.app.AppOpsManager.MODE_ERRORED); org.robolectric.Shadows.shadowOf(Rig.app.packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY, true); org.robolectric.Shadows.shadowOf(Rig.app.getSystemService(android.app.NotificationManager::class.java)).setNotificationsEnabled(false)
        val a = Rig.open(); Rig.pair(); a.back(); val s = Rig.s; shot(a, "60-home-missing"); fun has(t: String) = Rig.all(a.window.decorView).any { (it as? android.widget.TextView)?.text?.contains(t) == true }
        Rig.yes("the first screen says what is off", has("things are still off")); tap(a, "Set up"); for (n in listOf("Photos and videos", "All files", "Notifications", "Camera", "Stay awake for your PC")) { Rig.yes("asks: $n", has(n), Rig.all(a.window.decorView).mapNotNull { (it as? android.widget.TextView)?.text }.take(4)); shot(a, "61-ask-" + n.substringBefore(' ').lowercase()); tap(a, "Not now") }
        Rig.yes("ends with what is on and off", has("Ready to use")); shot(a, "62-end"); tap(a, "Done"); Rig.yes("skipped things aren't asked again", !has("still off")); a.open(SettingsPage(a)); shot(a, "63-settings-off"); Rig.yes("Settings still show them", has("The PC can't show your photos") && has("Allow")); a.back()
        Rig.yes("the PC knows", Rig.until { Rig.state().getJSONArray("phones").getJSONObject(0).optJSONObject("may")?.optString("photos") == "no" }, Rig.state().getJSONArray("phones")); val r = Rig.ui("ask", "q" to obj("t" to "please", "what" to "photos")) as org.json.JSONObject
        Rig.yes("asked from the PC, it comes up here", r.optString("how") == "shown" && Rig.until { a.now is SetupPage && has("asks for this") }, r); shot(a, "64-asked"); org.robolectric.Shadows.shadowOf(Rig.app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO); s.news(); Rig.yes("allowed: the PC hears it at once", Rig.until { Rig.state().getJSONArray("phones").getJSONObject(0).optJSONObject("may")?.optString("photos") == "yes" })
        a.now!!.show(); Rig.idle(200); shot(a, "65-thanks"); a.back(); a.open(GuidePage(a)); shot(a, "66-guide"); tap(a, "Connected"); Rig.idle(600); shot(a, "67-guide-connected"); Rig.shoot(Rig.all(a.now!!.view).first { it is android.widget.ScrollView }.let { (it as android.view.ViewGroup).getChildAt(0) }, "68-guide-all", h = 0)
    }
    /** Brands with a switch of their own: words for everyone, and a page only where the phone has one. */
    @Test fun brands() {
        org.robolectric.shadows.ShadowBuild.setManufacturer("Xiaomi"); org.robolectric.shadows.ShadowBuild.setBrand("Redmi"); val a = Rig.open(); Rig.pair(); a.back(); val b = Rig.s.allow.brand; Rig.yes("the brand is known", b?.name?.startsWith("Xiaomi") == true, b?.name); Rig.yes("no page of its own here, so none is offered", b?.page(a) == null)
        a.open(SetupPage(a, com.uruj.sidekick.app.Need.BRAND)); shot(a, "70-brand"); a.back(); val pm = org.robolectric.Shadows.shadowOf(a.packageManager); val c = android.content.ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
        pm.addActivityIfNotPresent(c); val i = pm.addActivityIfNotPresent(c); i.exported = false; pm.addOrUpdateActivity(i); Rig.yes("a page that lets nobody in isn't offered", b!!.page(a) == null); i.exported = true; i.permission = "maker.ONLY"; pm.addOrUpdateActivity(i); Rig.yes("nor one behind the maker's own permission", b.page(a) == null); i.permission = null; pm.addOrUpdateActivity(i); Rig.yes("an open one is", b.page(a)?.component == c)
        for ((m, n) in listOf("samsung" to "Samsung", "OPPO" to "OPPO", "realme" to "OPPO", "OnePlus" to "OPPO", "vivo" to "vivo", "HONOR" to "Huawei", "TECNO" to "Tecno")) Rig.yes("known: $m", com.uruj.sidekick.app.Brand.of(m, "")?.name?.startsWith(n) == true); for (m in listOf("motorola", "Google", "Nothing", "HMD Global")) Rig.yes("no extra step: $m", com.uruj.sidekick.app.Brand.of(m, m) == null)
        a.open(SettingsPage(a)); shot(a, "71-settings-brand"); a.back(); a.open(GuidePage(a, "Connected")); Rig.idle(300); shot(a, "72-guide-brand"); org.robolectric.shadows.ShadowBuild.reset()
    }
    /** The setup, Settings and the guide where room is short, and in daylight colors. */
    private fun again(n: String, theme: String = "aurora") { val a = Rig.open(); Rig.s.store.set("theme", theme); a.repaint(); Rig.pair(); a.back(); org.robolectric.shadows.ShadowBuild.setBrand("Redmi"); for (k in listOf(com.uruj.sidekick.app.Need.BACK, com.uruj.sidekick.app.Need.BRAND, com.uruj.sidekick.app.Need.PHOTOS)) { a.open(SetupPage(a, k)); shot(a, "$n-setup-${k.name.lowercase()}"); a.back() }; a.open(SettingsPage(a)); shot(a, "$n-settings"); a.back(); a.open(GuidePage(a)); shot(a, "$n-guide"); a.back(); org.robolectric.shadows.ShadowBuild.reset() }
    /** Tuning: the pad stays beside the sliders, and every change counts at once. */
    private fun tuned(n: String) { org.robolectric.Shadows.shadowOf(Rig.app.getSystemService(android.hardware.SensorManager::class.java)).addSensor(org.robolectric.shadows.ShadowSensor.newInstance(android.hardware.Sensor.TYPE_GYROSCOPE)); val a = Rig.open(); Rig.pair(); a.back(); for (m in listOf("pad", "remote")) { val c = ControlPage(a, m); a.open(c); tap(a, "Tune"); Rig.idle(200); shot(a, "$n-$m"); tap(a, "Quick"); Rig.idle(60); shot(a, "$n-$m-quick"); Rig.yes("$n $m: a name sets it", Rig.s.store.num(if (m == "pad") "speed" else "tilt") > 1.3f); tap(a, "Reset"); Rig.yes("$n $m: reset", Rig.s.store.num("speed") == 1f && Rig.s.store.num("tilt") == 1f); tap(a, "Done"); Rig.idle(100); Rig.yes("$n $m: the usual page is back", Rig.all(c.view).any { it is android.widget.TextView && it.isShown && it.text.toString().startsWith("Click") }); a.back() } }
    @Test fun tuning() = tuned("90"); @Test @Config(qualifiers = "w360dp-h640dp-320dpi", fontScale = 1.3f) fun smallTuning() = tuned("91-small"); @Test @Config(qualifiers = "w873dp-h393dp-land-440dpi") fun sideTuning() = tuned("92-side")
    @Test @Config(qualifiers = "w360dp-h640dp-320dpi", fontScale = 1.3f) fun smallSetup() = again("80-small")
    @Test @Config(qualifiers = "w873dp-h393dp-land-440dpi") fun sideSetup() = again("81-side")
    @Test fun daySetup() { again("82-day", "paper"); Rig.s.store.set("theme", "aurora") }
    @Test fun looks() { for (t in listOf("ember", "moss", "ink", "paper")) { val a = Rig.open(); Rig.s.store.set("theme", t); a.repaint(); if (Rig.s.link.now == null) Rig.pair(); a.back(); shot(a, "40-$t-home"); val c = ControlPage(a, "remote"); a.open(c); shot(a, "41-$t-remote"); a.back(); a.finish() }; Rig.s.store.set("theme", "aurora") }

    // ---- the webcam ----

    /** Puts the webcam into a state by hand. The real camera and video chip are tried on real Androids. */
    private fun webcam(phase: String, more: org.json.JSONObject = obj()) {
        val w = Rig.s.webcam
        fun put(name: String, v: Any?) = w.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(w, v)
        val looks = JSONArray()
        for ((id, name) in listOf("plain" to "Just you", "soft" to "Soft blur", "studio" to "Studio", "aurora" to "Aurora", "noir" to "Noir")) looks.put(obj("id" to id, "name" to name))
        val now = obj("scene" to "face", "look" to "soft", "looks" to looks, "lines" to 1080, "tilt" to true, "cover" to true, "watching" to JSONArray(listOf("Zoom")), "mic" to obj("on" to false, "to" to "CABLE Output (VB-Audio Virtual Cable)"))
        for (k in more.keys()) now.put(k, more.get(k))
        put("phase", com.uruj.sidekick.webcam.Webcam.Phase.valueOf(phase))
        put("pc", now)
        // Upright, near and with nothing else set: that shows a little more than the picture is wide.
        put("listens", more.optJSONObject("mic")?.optBoolean("on") == true)
        put("heard", more.optJSONObject("mic")?.optBoolean("on") == true)
        put("outline", if (phase == "LIVE") floatArrayOf(0.5f, 0.47f, 0.8f, 0.34f) else null)
        put("trouble", if (phase == "WAITING") "Waiting for your PC" else "")
        java.io.File("/tmp/webcam-look.jpg").takeIf { it.exists() }?.let { put("result", it.readBytes()) }
    }

    private fun webcamPages(n: String) {
        val cameras = org.robolectric.Shadows.shadowOf(Rig.app.getSystemService(android.hardware.camera2.CameraManager::class.java))
        for ((id, front) in listOf("0" to false, "1" to true)) {
            val c = org.robolectric.shadows.ShadowCameraCharacteristics.newCameraCharacteristics()
            org.robolectric.Shadows.shadowOf(c).apply {
                set(android.hardware.camera2.CameraCharacteristics.LENS_FACING, if (front) 0 else 1)
                set(android.hardware.camera2.CameraCharacteristics.SENSOR_ORIENTATION, if (front) 270 else 90)
                set(android.hardware.camera2.CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM, 8f)
                set(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE, !front)
                set(android.hardware.camera2.CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES, intArrayOf(0))
                val sizes = org.robolectric.shadows.StreamConfigurationMapBuilder.newBuilder().addOutputSize(34, android.util.Size(1920, 1080)).addOutputSize(34, android.util.Size(1440, 1080))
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
        for ((name, phase, more) in listOf(Triple("live", "LIVE", obj()), Triple("desk", "LIVE", obj("scene" to "desk")), Triple("mic", "LIVE", obj("mic" to obj("on" to true, "to" to "CABLE Output (VB-Audio Virtual Cable)"))), Triple("ready", "RESTING", obj("watching" to JSONArray())), Triple("waiting", "WAITING", obj()))) {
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
        webcam("OFF")
        tap(a, "How it works")
        shot(a, "$n-help")
    }

    @Test fun webcam() = webcamPages("95")
    @Test @Config(qualifiers = "w360dp-h640dp-320dpi", fontScale = 1.3f) fun smallWebcam() = webcamPages("96-small")
    @Test @Config(qualifiers = "w873dp-h393dp-land-440dpi") fun sideWebcam() = webcamPages("97-side")

    /** What the camera screen draws, with a made-up monitor behind it, seen from the side. */
    private fun live(a: MainActivity, n: String) { val o = AimView(a, object : AimView.Out { override fun tap(m: Int, x: Double, y: Double) {}; override fun zoom(k: Float) {} }); o.monitors(JSONArray("[{\"n\":0,\"w\":1920,\"h\":1080}]")); o.windows(JSONArray("[{\"m\":0,\"x\":100,\"y\":80,\"w\":900,\"h\":700,\"app\":\"Reader\"},{\"m\":0,\"x\":1040,\"y\":60,\"w\":800,\"h\":900,\"app\":\"Browser\"}]"))
        (a.window.decorView as android.view.ViewGroup).addView(o); o.setBackgroundColor(0xFF1B2030.toInt()); o.found(0, com.uruj.sidekick.core.Warp.fit(doubleArrayOf(0.0, 0.0, 1920.0, 0.0, 1920.0, 1080.0, 0.0, 1080.0), doubleArrayOf(60.0, 700.0, 1010.0, 760.0, 1000.0, 1330.0, 70.0, 1300.0))!!.let { com.uruj.sidekick.core.Face.Flat(it.back()!!, it) }); Rig.shoot(o, "28-live-$n"); (o.parent as android.view.ViewGroup).removeView(o) }
    private fun shotPad(v: View) { Rig.idle(60) }
}
