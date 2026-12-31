package com.urujlabs.linkwand

import android.view.MotionEvent
import com.urujlabs.linkwand.link.obj
import com.urujlabs.linkwand.ui.*
import java.io.File
import org.junit.*
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/** Pairing, being away, sending and receiving. */
class LinkScreensTest : Screens() {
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

    /**
     * Once the PC is paired and there, the page with the scanner has nothing left to do and goes, whatever happened.
     */
    @Test
    fun scannerLeaves() {
        val a = Rig.open()
        fun code() = com.urujlabs.linkwand.link.Offer.parse(Rig.state().getJSONObject("pairing").getString("link"))!!
        fun sayYes() {
            Rig.yes("the PC asks", Rig.until { Rig.state().optJSONObject("pairing")?.isNull("asking") == false })
            Rig.ui("answer", "yes" to true)
            Rig.yes("connected", Rig.until { Rig.s.link.now != null })
        }
        fun gone() = Rig.until(3000) { a.now !is PairPage }
        Rig.ui("pair", "on" to true)
        a.open(PairPage(a, code()))
        sayYes()
        Rig.yes("the scanner goes once the PC is paired", gone())

        // The link in another camera app, tapped twice: two questions, and two times yes.
        while (a.now !is HomePage) a.back()
        Rig.ui("pair", "on" to true)
        val link = Rig.state().getJSONObject("pairing").getString("link")
        repeat(2) {
            android.app
                .Instrumentation()
                .callActivityOnNewIntent(
                    a,
                    android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(link)),
                )
        }
        repeat(2) {
            val d = org.robolectric.shadows.ShadowDialog.getShownDialogs().last { it.isShowing }
            Rig.find(d.window!!.decorView, "Pair").performClick()
            Rig.idle(300)
        }
        sayYes()
        Rig.yes("also when its link came twice", gone(), a.now)
        while (a.now !is HomePage) {
            a.back()
            Rig.yes("and none waits below", a.now !is PairPage)
        }

        // The news of it got lost, as when the line breaks right after the PC's yes.
        Rig.ui("pair", "on" to true)
        val o = code()
        val p = PairPage(a, o)
        a.open(p)
        val pc = Rig.s.pcs().first()
        Rig.s.link.stopPairing()
        Rig.s.save(listOf(pc.copy(since = System.currentTimeMillis())))
        Rig.s.event(com.urujlabs.linkwand.link.Event.Changed)
        Rig.yes("also when only the link itself comes up", gone())
        Rig.ui("pair", "on" to false)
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
}
