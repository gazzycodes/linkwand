package com.urujlabs.linkwand

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.urujlabs.linkwand.app.Need
import com.urujlabs.linkwand.core.Sets
import com.urujlabs.linkwand.link.obj
import com.urujlabs.linkwand.ui.*
import org.json.JSONArray
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Goes through every screen of the app in many sizes and looks for what a person would stumble over: something cut off,
 * words that end in dots or break in the middle, buttons on top of each other, out of reach or too small for a finger.
 * One find fails the build.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(manifest = Config.NONE, sdk = [35])
class FitTest {
    @Before fun fresh() = Rig.fresh()

    private val found = LinkedHashSet<String>()
    private var seen = 0

    @Test @Config(qualifiers = "w393dp-h873dp-440dpi") fun usual() = walk("a1")

    @Test @Config(qualifiers = "w432dp-h960dp-400dpi", fontScale = 1.15f) fun tall() = walk("a2")

    @Test @Config(qualifiers = "w360dp-h640dp-320dpi", fontScale = 1.3f) fun letters() = walk("a3")

    @Test @Config(qualifiers = "w320dp-h533dp-240dpi") fun tiny() = walk("a4")

    @Test @Config(qualifiers = "w360dp-h780dp-440dpi", fontScale = 2f) fun huge() = walk("a5")

    @Test @Config(qualifiers = "w320dp-h693dp-440dpi", fontScale = 1.5f) fun zoomed() = walk("a6")

    @Test @Config(qualifiers = "w873dp-h393dp-land-440dpi") fun side() = walk("b1")

    @Test @Config(qualifiers = "w640dp-h360dp-land-320dpi", fontScale = 1.3f) fun sideSmall() = walk("b2")

    @Test @Config(qualifiers = "w393dp-h400dp-440dpi") fun split() = walk("b3")

    @Test @Config(qualifiers = "w430dp-h393dp-land-440dpi") fun splitSide() = walk("b4")

    @Test @Config(qualifiers = "w673dp-h841dp-420dpi") fun fold() = walk("c1")

    @Test @Config(qualifiers = "w800dp-h1280dp-320dpi", fontScale = 1.15f) fun tablet() = walk("c2")

    @Test @Config(qualifiers = "w1280dp-h800dp-land-320dpi") fun tabletSide() = walk("c3")

    private fun walk(n: String) {
        val a = Rig.open()
        val s = Rig.s
        look(a, n, "first")
        val old = listOf(com.urujlabs.linkwand.app.LinkWand.BEFORE_ID, "com.uruj.keyboard")
        old.forEach { Rig.app(it, true) }
        a.open(HomePage(a))
        look(a, n, "first-old")
        a.back()
        a.open(PairPage(a))
        look(a, n, "pair")
        a.back()
        Rig.pair()
        a.back()
        a.open(HomePage(a))
        look(a, n, "home-old")
        a.back()
        old.forEach { Rig.app(it, false) }
        Rig.fake("front", "app" to obj("app" to "Browser", "exe" to "chrome.exe", "title" to "Example"))
        Rig.fake(
            "media",
            "media" to
                obj(
                    "title" to "A rather long name of a song that goes on and on",
                    "artist" to "Some band",
                    "playing" to true,
                    "vol" to 40,
                    "mute" to false,
                ),
        )
        Rig.until { s.front != null && s.media != null }
        a.open(HomePage(a))
        look(a, n, "home")
        s.store.set("seen", true)
        a.back()
        a.open(SetupPage(a))
        look(a, n, "setup")
        a.back()
        for (k in Need.entries) {
            a.open(SetupPage(a, k))
            look(a, n, "setup-${k.name.lowercase()}")
            a.back()
        }
        val c = ControlPage(a, "pad")
        a.open(c)
        look(a, n, "pad")
        tap(a, "More")
        sheet(a, n, "pad-more")
        tap(a, "Tune")
        look(a, n, "pad-tune")
        a.back()
        c.keys(true)
        look(a, n, "typing")
        look(a, n, "typing-keyboard", if (a.wide) 175 else 260)
        c.keys(false)
        for ((k, f) in
            listOf(
                "shield" to
                    obj(
                        "app" to "Task Manager",
                        "exe" to "taskmgr",
                        "title" to "",
                        "above" to true,
                        "over" to "Task Manager",
                        "refused" to 0,
                    ),
                "ahead" to
                    obj(
                        "app" to "Task Manager",
                        "exe" to "taskmgr",
                        "title" to "",
                        "above" to true,
                        "over" to "",
                        "refused" to 0,
                    ),
                "front" to obj("app" to "Browser", "exe" to "chrome.exe", "title" to "Example"),
            )) {
            Rig.fake("front", "app" to f)
            Rig.until {
                s.front?.optString("over") == f.optString("over") && s.front?.optString("app") == f.optString("app")
            }
            Rig.idle(100)
            if (k != "front") look(a, n, "pad-$k")
        }
        tap(a, "Remote")
        look(a, n, "remote")
        tap(a, "Tune")
        look(a, n, "remote-tune")
        a.back()
        a.back()
        val g = ControlPage(a, "aim")
        a.open(g)
        look(a, n, "aim")
        tap(a, "Tune")
        look(a, n, "aim-tune")
        a.back()
        if (Rig.all(g.view).any { (it as? TextView)?.text == "Picture" && it.isShown }) {
            tap(a, "Picture")
            Thread.sleep(500)
        }
        look(a, n, "aim-picture")
        tap(a, "Tune")
        look(a, n, "aim-picture-tune")
        a.back()
        a.back()
        a.open(BrowsePage(a))
        Rig.until { Rig.all(a.window.decorView).any { (it as? TextView)?.text == "Desktop" } }
        look(a, n, "files")
        a.back()
        a.open(MovesPage(a))
        look(a, n, "moves")
        a.back()
        a.open(SettingsPage(a))
        look(a, n, "settings")
        a.back()
        a.open(GuidePage(a))
        look(a, n, "guide")
        a.back()
        a.open(NoticesPage(a))
        look(a, n, "notices-ask")
        a.back()
        Rig.hears(true)
        listOf("Chat", "An app with a name that somebody made really very long", "Bank", "Mail", "Shop", "Weather")
            .forEachIndexed { i, x -> Rig.launch("app.x$i", x) }
        s.store.set("notices.seen", "app.x0 app.x1 app.gone")
        s.notices.rule("app.x1", com.urujlabs.linkwand.app.Rule(bare = true, calm = true))
        s.notices.rule("app.x2", com.urujlabs.linkwand.app.Rule(off = true))
        a.open(NoticesPage(a))
        look(a, n, "notices")
        tap(a, "Only some")
        look(a, n, "notices-only")
        tap(a, "All but some")
        tap(a, "Choose apps")
        Rig.until { Rig.all(a.window.decorView).any { (it as? TextView)?.text == "Chat" } }
        look(a, n, "notices-apps")
        tap(a, "More choices for An app with a name that somebody made really very long")
        sheet(a, n, "notices-choices")
        (Rig.all(a.now!!.view).first { it is EditText } as EditText).setText("nothing like it")
        look(a, n, "notices-find")
        a.back()
        a.back()
        s.notices.set("notices", false)
        a.open(NoticesPage(a))
        look(a, n, "notices-off")
        a.back()
        s.notices.set("notices", true)
        Rig.hears(false)
        a.open(ButtonsPage(a, "chrome.exe", "Browser", Sets.forApp("chrome.exe", "")))
        look(a, n, "buttons")
        tap(a, "Add")
        sheet(a, n, "buttons-add")
        a.back()
        webcam("LIVE")
        a.open(WebcamPage(a))
        look(a, n, "webcam-live")
        a.back()
        webcam("OFF")
        a.open(WebcamPage(a))
        look(a, n, "webcam-off")
        a.back()
        found.forEach { println("  FAIL  $it") }
        println("  ok    $seen things looked at in $n")
        if (found.isNotEmpty()) throw AssertionError("${found.size} things don't fit in $n")
    }

    private fun tap(a: MainActivity, t: String) {
        Rig.find(a.window.decorView, t).performClick()
        Rig.idle(300)
    }

    private fun look(a: MainActivity, n: String, what: String, keyboard: Int = 0) {
        Rig.shoot(a.window.decorView, "$n-$what", h = a.resources.displayMetrics.heightPixels - a.dp(keyboard))
        audit(a.window.decorView as ViewGroup, "$n $what")
    }

    private fun sheet(a: MainActivity, n: String, what: String) {
        val d = org.robolectric.shadows.ShadowDialog.getLatestDialog() ?: throw AssertionError("no sheet: $what")
        val v = d.window!!.decorView
        Rig.shoot(v, "$n-$what", w = minOf(a.resources.displayMetrics.widthPixels, a.dp(560)), h = -1)
        audit(v as ViewGroup, "$n $what")
        d.dismiss()
        Rig.idle(100)
    }

    private fun webcam(phase: String) {
        val w = Rig.s.webcam
        fun put(name: String, v: Any?) = w.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(w, v)
        val looks = JSONArray()
        for (t in
            listOf(
                "Just you",
                "Soft blur",
                "Studio",
                "Aurora",
                "Noir",
                "Broadcast",
                "Golden hour",
                "Neon frame",
                "Comic",
                "Night shift",
            )) looks.put(obj("id" to t, "name" to t))
        put(
            "pc",
            obj(
                "scene" to "face",
                "look" to "Broadcast",
                "looks" to looks,
                "lines" to 1080,
                "tilt" to true,
                "cover" to true,
                "watching" to JSONArray(listOf("Zoom")),
            ),
        )
        put("phase", com.urujlabs.linkwand.webcam.Webcam.Phase.valueOf(phase))
        put("trouble", "")
    }

    // ---- looking ----
    private fun words(v: View): String =
        (v.contentDescription
                ?: (v as? TextView)?.text
                ?: Rig.all(v).filterIsInstance<TextView>().firstOrNull { it.text.isNotEmpty() }?.text
                ?: v.javaClass.simpleName)
            .toString()
            .replace('\n', ' ')
            .take(40)

    private fun audit(root: ViewGroup, where: String) {
        val d = root.resources.displayMetrics.density
        val views = Rig.all(root).filter { shown(it, root) && it.width > 0 && it.height > 0 }
        seen += views.size
        fun rect(v: View) = Rect(0, 0, v.width, v.height).also { root.offsetDescendantRectToMyCoords(v, it) }
        for (v in views) {
            // Cut off by something around it, unless that something moves in this direction.
            if (v.isClickable || v is TextView || v is IconView) {
                val r = Rect(0, 0, v.width, v.height)
                var at: View = v
                var up = v.parent as? ViewGroup
                while (up != null) {
                    r.offset(at.left - if (at === v) 0 else 0, at.top)
                    val w = up.width
                    val h = up.height
                    val sideways = up is HorizontalScrollView
                    val down = up is ScrollView || up is AbsListView
                    val sx = up.scrollX
                    val sy = up.scrollY
                    if (!sideways && !(at.parent is Strip) && (r.left < -1 || r.right > w + 1)) {
                        found +=
                            "$where: \"${words(v)}\" is cut off at the side by " +
                                "${((maxOf(-r.left, r.right - w)) / d).toInt()} dp"
                        break
                    }
                    if (!down && (r.top < -1 || r.bottom > h + 1)) {
                        found +=
                            "$where: \"${words(v)}\" is cut off above or below by " +
                                "${((maxOf(-r.top, r.bottom - h)) / d).toInt()} dp"
                        break
                    }
                    if (sideways && up !is Strip) {
                        found += "$where: \"${words(v)}\" lies in a row that isn't one of ours"
                        break
                    }
                    if (
                        sideways || down
                    ) { // Inside something that moves only the other direction still has to fit, and what moves counts
                        // as visible.
                        r.offset(-sx, -sy)
                        if (sideways) {
                            r.left = r.left.coerceIn(0, w)
                            r.right = r.right.coerceIn(0, w)
                        }
                        if (down) {
                            r.top = r.top.coerceIn(0, h)
                            r.bottom = r.bottom.coerceIn(0, h)
                        }
                    }
                    at = up
                    if (up === root) break
                    up = up.parent as? ViewGroup
                }
            }
            if (v is Strip)
                for (b in v.buttons) {
                    val whole = v.places.any { b.left >= it - 1 && b.right <= it + v.width + 1 }
                    if (!whole) found += "$where: \"${words(b)}\" never shows whole in its row"
                }
            if (
                v is TextView &&
                    v !is EditText &&
                    v.text.isNotBlank() &&
                    v.text.toString() != MainActivity::class.java.name
            ) {
                val l = v.layout
                val own = v.getTag(FOREIGN) != true && (v.parent as? View)?.getTag(FOREIGN) != true
                if (l == null) found += "$where: \"${words(v)}\" has no room at all"
                else {
                    if (own && (0 until l.lineCount).any { l.getEllipsisCount(it) > 0 })
                        found += "$where: \"${words(v)}\" ends in dots"
                    if (
                        v.lineCount * v.lineHeight > v.height + d * 4 &&
                            l.height > v.height - v.compoundPaddingTop - v.compoundPaddingBottom + d
                    )
                        found += "$where: \"${words(v)}\" is taller than its place"
                    if (own)
                        for (i in 0 until l.lineCount - 1) {
                            val e = l.getLineEnd(i)
                            if (e in 1 until v.text.length && v.text[e - 1].isLetter() && v.text[e].isLetter())
                                found += "$where: \"${words(v)}\" breaks inside a word"
                        }
                }
            }
            if (v.isClickable && v.isEnabled && v !is AbsListView && v.javaClass.simpleName !in BIG) {
                if (v.width < 48 * d - 1.5f || v.height < 48 * d - 1.5f)
                    found += "$where: \"${words(v)}\" is only ${(v.width / d).toInt()} by ${(v.height / d).toInt()} dp"
            }
        }
        // Two things to tap must not lie on each other.
        val taps =
            views.filter { it.isClickable && it.isEnabled && it.javaClass.simpleName !in BIG }.map { it to rect(it) }
        for (i in taps.indices) for (k in i + 1 until taps.size) {
            val (v, r) = taps[i]
            val (w, q) = taps[k]
            if (
                inside(v, w) ||
                    inside(w, v) ||
                    v.parent is ViewGroup &&
                        generateSequence(v.parent) { it.parent }.any { it is Strip } !=
                            generateSequence(w.parent) { it.parent }.any { it is Strip }
            )
                continue
            val x = minOf(r.right, q.right) - maxOf(r.left, q.left)
            val y = minOf(r.bottom, q.bottom) - maxOf(r.top, q.top)
            if (x > 2 * d && y > 2 * d && visible(v, root, r) && visible(w, root, q))
                found += "$where: \"${words(v)}\" and \"${words(w)}\" lie on each other"
        }
    }

    private fun inside(v: View, g: View) = generateSequence(v.parent) { it.parent }.any { it === g }

    private fun shown(v: View, root: View): Boolean {
        var x: View? = v
        while (x != null) {
            if (x.visibility != View.VISIBLE || x.alpha == 0f) return false
            if (x === root) return true
            x = x.parent as? View
        }
        return true
    }

    /** What has been scrolled away doesn't lie on anything. */
    private fun visible(v: View, root: ViewGroup, r: Rect): Boolean {
        val g = Rect()
        return v.getGlobalVisibleRect(g) || g.isEmpty && r.top < root.height
    }

    private companion object {
        /** Whole surfaces that are touched, not tapped. */
        val BIG = setOf("PadView", "Orb", "AimView", "CamView", "Volume")
    }
}
