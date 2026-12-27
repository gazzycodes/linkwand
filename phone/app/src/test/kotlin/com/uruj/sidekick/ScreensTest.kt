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
    @Test fun grabbing() {
        val a = Rig.open(); Rig.pair()
        val aim = ControlPage(a, "pad"); a.open(aim); tap(a, "Grab"); Rig.idle(); Thread.sleep(700); shot(a, "26-picture"); val v = Rig.all(aim.view).first { it is AimView }; val at = MotionEvent.obtain(0, 0, 0, v.width * .2f, v.height * .43f, 0); v.dispatchTouchEvent(at); v.dispatchTouchEvent(MotionEvent.obtain(0, 60, 1, at.x, at.y, 0)); Rig.idle(); Thread.sleep(900); shot(a, "27-grabbed"); a.back()
        live(a, "aurora")
    }
    /** A small phone with large letters, and one on its side. */
    @Test @Config(qualifiers = "w360dp-h640dp-320dpi", fontScale = 1.3f) fun small() { val a = Rig.open(); Rig.pair(); Rig.fake("media", "media" to obj("title" to "A rather long name of a song that goes on", "artist" to "Some band", "playing" to true, "vol" to 40)); a.back(); shot(a, "50-small-home"); for (m in listOf("pad", "remote")) { val c = ControlPage(a, m); a.open(c); shot(a, "51-small-$m"); a.back() } }
    @Test @Config(qualifiers = "w873dp-h393dp-land-440dpi") fun side() { val a = Rig.open(); Rig.pair(); shot(a, "55-side-home"); for (m in listOf("pad", "remote", "aim")) { val c = ControlPage(a, m); a.open(c); Thread.sleep(400); shot(a, "56-side-$m"); a.back() } }
    @Test fun looks() { for (t in listOf("ember", "moss", "ink", "day")) { val a = Rig.open(); Rig.s.store.set("theme", t); a.repaint(); if (Rig.s.link.now == null) Rig.pair(); a.back(); shot(a, "40-$t-home"); val c = ControlPage(a, "remote"); a.open(c); shot(a, "41-$t-remote"); a.back(); a.finish() }; Rig.s.store.set("theme", "aurora") }

    /** What the camera screen draws, with a made-up monitor behind it, seen from the side. */
    private fun live(a: MainActivity, n: String) { val o = AimView(a, object : AimView.Out { override fun tap(m: Int, x: Double, y: Double) {}; override fun zoom(k: Float) {} }); o.monitors(JSONArray("[{\"n\":0,\"w\":1920,\"h\":1080}]")); o.windows(JSONArray("[{\"m\":0,\"x\":100,\"y\":80,\"w\":900,\"h\":700,\"app\":\"Reader\"},{\"m\":0,\"x\":1040,\"y\":60,\"w\":800,\"h\":900,\"app\":\"Browser\"}]"))
        (a.window.decorView as android.view.ViewGroup).addView(o); o.setBackgroundColor(0xFF1B2030.toInt()); o.found(0, com.uruj.sidekick.core.Warp.fit(doubleArrayOf(0.0, 0.0, 1920.0, 0.0, 1920.0, 1080.0, 0.0, 1080.0), doubleArrayOf(60.0, 700.0, 1010.0, 760.0, 1000.0, 1330.0, 70.0, 1300.0))!!); Rig.shoot(o, "28-live-$n"); (o.parent as android.view.ViewGroup).removeView(o) }
    private fun shotPad(v: View) { Rig.idle(60) }
}
