package com.urujlabs.linkwand.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.*
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.urujlabs.linkwand.app.*
import com.urujlabs.linkwand.link.*

/** One screen of the app. */
abstract class Page(val a: MainActivity) {
    val s
        get() = a.s

    val c
        get() = a

    abstract val view: View

    open fun show() {}

    open fun hide() {}

    open fun on(e: Event) {}

    /** True when the page dealt with "back" itself. */
    open fun back() = false

    open val dark
        get() = false

    /** A title with a way back, and what belongs beside it. */
    protected fun top(title: String, vararg tail: View) =
        row(c) {
            setPadding(dp(6), dp(6), dp(12), dp(6))
            addView(
                c.square("arrow-left", "Back") { a.back() }
                    .apply { background = c.touch(Color.TRANSPARENT, dp(14).toFloat()) }
            )
            addView(
                c.label(title, 20f, look.text, true, 3).whole().apply {
                    if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
                },
                lp(0, WRAP_CONTENT, 1f, l = dp(4)),
            )
            tail.forEach { addView(it, lp(WRAP_CONTENT, l = dp(8))) }
        }

    protected fun page(head: View, body: LinearLayout) =
        col(c) {
            addView(head, lp(MATCH_PARENT))
            addView(
                ScrollView(c).apply {
                    isFillViewport = true
                    clipToPadding = false
                    isVerticalScrollBarEnabled = false
                    body.setPadding(dp(16), dp(4), dp(16), dp(24))
                    addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                },
                lp(MATCH_PARENT, 0, 1f),
            )
        }
}

class MainActivity : Activity() {
    lateinit var s: LinkWand
    private val stack = ArrayList<Page>()
    private lateinit var frame: FrameLayout
    private var bars = 0
    val now: Page?
        get() = stack.lastOrNull()

    private val ear: (Event) -> Unit = { e ->
        if (!isDestroyed) {
            if (e is Event.Unpaired) toast("${e.pc.name} unpaired this phone")
            if (e is Event.Please) Need.of(e.what)?.let { wanted(it) } else now?.on(e)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        s = LinkWand.of(this)
        Look.use(s.store, this)
        Fx.level = s.store.word("fx")
        frame = FrameLayout(this).apply { setBackgroundColor(look.bg) }
        setContentView(frame)
        frame.setOnDragListener(Drop(this, frame))
        edges()
        s.hear(ear)
        s.start()
        open(HomePage(this))
        arrive(intent, b != null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        intent = i
        arrive(i)
    }

    /**
     * [again]: Android brings the app back with what it was once opened with. What was asked for then has long been
     * done.
     */
    private fun arrive(i: Intent, again: Boolean = false) {
        val own = i.component?.className == INSIDE
        if (again && (own || i.data != null)) return
        val u = i.data
        if (i.action == Intent.ACTION_VIEW && u?.scheme == "linkwand") {
            val o = Offer.parse(u.toString())
            i.data = null
            if (o == null) toast("That code is broken. Scan the one on your PC.")
            else
                ask(
                    "Pair with ${o.name.ifEmpty { "this PC" }}?",
                    "It will be able to see the photos and files you allow, and share its clipboard with you. " +
                        "Only go on if this is your own PC and its screen shows the code.",
                    "Pair",
                ) {
                    open(PairPage(this, o))
                }
            return
        }
        when (i.getStringExtra("page")) {
            "control" -> go(ControlPage(this, "pad"))
            "aim" -> go(ControlPage(this, "aim"))
            "moves" -> go(MovesPage(this))
            "notices" -> go(NoticesPage(this))
            "webcam" -> go(WebcamPage(this))
            "webcam.live" -> go(WebcamPage(this, own))
            "offer" -> {
                if (own) takeOffer()
                go(MovesPage(this))
            }
            else ->
                i.getStringExtra("page")
                    ?.takeIf { own }
                    ?.removePrefix("allow:")
                    ?.let { Need.of(it) }
                    ?.let { if (s.allow.state(it) != Is.ON) wanted(it) }
        }
        i.removeExtra("page")
    }

    companion object {
        private const val INSIDE = "com.urujlabs.linkwand.ui.Inside"

        /** Opens a page from this app's own notifications and buttons. */
        fun to(c: Context, page: String) =
            Intent().setClassName(c, INSIDE).putExtra("page", page).setAction("open.$page")
    }

    /** The PC asked for something. If the app wasn't open, it waits until now. */
    private fun wanted(n: Need) {
        s.wished()
        Notes.answered(this)
        (now as? SetupPage)?.let {
            if (it.only == n) return
            stack.remove(it)
            it.hide()
        }
        if (s.pcs().isNotEmpty()) open(SetupPage(this, n))
    }

    private fun go(p: Page) {
        if (s.pcs().isEmpty()) return
        while (stack.size > 1) stack.removeAt(stack.size - 1).hide()
        open(p)
    }

    fun takeOffer() {
        val o = s.offer ?: return
        s.offer = null
        val pc = s.link.now?.pc?.id ?: return toast("Your PC isn't here right now")
        val n = o.optInt("count")
        val f = o.optJSONArray("files")?.optJSONObject(0)?.optString("n") ?: "Files"
        s.link.get(pc, obj("offer" to o.optString("offer")), if (n > 1) "$f and ${n - 1} more" else f)
    }

    fun open(p: Page) {
        val old = now
        old?.hide()
        stack.add(p)
        swap(p, old, 1)
    }

    fun replace(p: Page) {
        val old = now
        old?.hide()
        if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
        stack.add(p)
        swap(p, old, 1)
    }

    fun back() {
        currentFocus?.let { hideKeys(it) }
        if (now?.back() == true) return
        if (stack.size <= 1) {
            moveTaskToBack(true)
            return
        }
        val old = stack.removeAt(stack.size - 1)
        old.hide()
        swap(now!!, old, -1)
    }

    @Deprecated("") override fun onBackPressed() = back()

    private fun swap(p: Page, old: Page?, dir: Int) {
        val v = p.view
        (v.parent as? ViewGroup)?.removeView(v)
        frame.removeAllViews()
        frame.addView(v, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        p.show()
        v.requestApplyInsets()
        if (old != null && Fx.level != "off") {
            v.alpha = 0f
            v.translationX = dp(28f * dir).toFloat()
            v.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(190)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.8f))
                .start()
        } else {
            v.alpha = 1f
            v.translationX = 0f
        }
    }

    /** After a change of colors everything is drawn anew. */
    fun repaint() {
        Look.use(s.store, this)
        Fx.level = s.store.word("fx")
        frame.setBackgroundColor(look.bg)
        edges()
        now?.hide()
        while (stack.isNotEmpty()) stack.removeAt(0)
        stack.add(HomePage(this))
        val p = SettingsPage(this)
        stack.add(p)
        swap(p, null, 1)
    }

    private fun edges() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.setSystemBarsAppearance(if (look.light) 24 else 0, 24)
        } else
            @Suppress("DEPRECATION")
            {
                window.decorView.systemUiVisibility = 0x700 or if (look.light) 0x2010 else 0
            }
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        frame.setOnApplyWindowInsetsListener { v, i ->
            if (Build.VERSION.SDK_INT >= 30) {
                val x =
                    i.getInsets(
                        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
                    )
                v.setPadding(x.left, x.top, x.right, x.bottom)
                WindowInsets.CONSUMED
            } else
                @Suppress("DEPRECATION")
                {
                    v.setPadding(
                        i.systemWindowInsetLeft,
                        i.systemWindowInsetTop,
                        i.systemWindowInsetRight,
                        i.systemWindowInsetBottom,
                    )
                    i.consumeSystemWindowInsets()
                }
        }
    }

    override fun onStart() {
        super.onStart()
        s.allow.tidy()
        s.shown(true)
        now?.show()
        s.wished()?.let { wanted(it) }
    }

    override fun onResume() {
        super.onResume()
        val f = later
        if (f != null && left) {
            later = null
            left = false
            f()
        }
    }

    override fun onPause() {
        super.onPause()
        (now as? ControlPage)?.drop()
        if (later != null) left = true
    }

    override fun onStop() {
        super.onStop()
        now?.hide()
        s.hidden()
    }

    override fun onDestroy() {
        s.deaf(ear)
        super.onDestroy()
    }

    override fun onConfigurationChanged(n: android.content.res.Configuration) {
        super.onConfigurationChanged(n)
        (now as? ControlPage)?.turned()
        (now as? WebcamPage)?.turned()
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        (now as? WebcamPage)?.touch(e)
        (now as? ControlPage)?.touched()
        return super.dispatchTouchEvent(e)
    }

    override fun onWindowFocusChanged(f: Boolean) {
        super.onWindowFocusChanged(f)
        if (!f) (now as? ControlPage)?.drop()
        if (f && s.store.on("clip.open") && s.link.now != null)
            frame.postDelayed(
                {
                    if (hasWindowFocus() && s.sendClip(false) == LinkWand.Copied.SENT)
                        toast("What you copied is on ${s.link.now?.name}")
                },
                250,
            )
    }

    // ---- asking Android ----
    private var after: (() -> Unit)? = null
    private var picked: ((List<Uri>) -> Unit)? = null

    fun has(vararg p: String) = p.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** [then] runs whatever the answer was. */
    fun permit(vararg p: String, then: () -> Unit) {
        if (has(*p)) return then()
        after = then
        requestPermissions(p, 1)
    }

    override fun onRequestPermissionsResult(c: Int, p: Array<String>, r: IntArray) {
        super.onRequestPermissionsResult(c, p, r)
        val f = after
        after = null
        s.news()
        f?.invoke()
    }

    /** What to do when the user is back from a page of Android's. */
    private var later: (() -> Unit)? = null
    private var left = false

    /** Opens the first of these pages that this phone really has. */
    fun visit(pages: List<Intent>, back: () -> Unit): Boolean {
        for (i in pages) try {
            later = {
                s.news()
                back()
            }
            left = false
            startActivity(i)
            return true
        } catch (_: Exception) {}
        later = null
        return false
    }

    /** What this Android calls it on its own page of permissions. */
    private fun permissionName(n: Need) =
        when {
            n == Need.CAMERA -> "Camera"
            n == Need.MIC -> "Microphone"
            Build.VERSION.SDK_INT >= 33 -> "Photos and videos"
            else -> "Files and media or Storage"
        }

    /**
     * Asks Android for one thing. After a second no Android stops showing its question and answers by itself, at once;
     * then the way leads through the phone's settings, and [then] still runs when the user is back.
     */
    fun allow(n: Need, then: () -> Unit) {
        val p = s.allow.permissions(n)
        val seen = s.allow.state(n)
        if (p.isEmpty()) {
            if (n == Need.BRAND) byHand(n, s.allow.brand!!.steps, then)
            else if (!visit(s.allow.pages(n), then)) {
                toast("This phone has no page for that")
                then()
            }
            return
        }
        val t = android.os.SystemClock.elapsedRealtime()
        after = {
            if (
                s.allow.state(n) != Is.ON &&
                    s.allow.state(n) == seen &&
                    android.os.SystemClock.elapsedRealtime() - t < 700
            )
                byHand(
                    n,
                    if (n == Need.NOTES) listOf("Switch notifications on for LinkWand.")
                    else
                        listOf(
                            "Open Permissions.",
                            "Tap ${permissionName(n)} and choose Allow.",
                        ),
                    then,
                )
            else then()
        }
        requestPermissions(p, 1)
    }

    /** For what only the phone's own settings can switch: first the steps in words, then the page. */
    fun byHand(n: Need, steps: List<String>, then: () -> Unit) {
        var gone = false
        val own = n != Need.BRAND || s.allow.brand?.page(this) != null
        sheet { close ->
            addView(
                label(if (n == Need.BRAND) s.allow.brand!!.name else "Android no longer asks", 20f, look.text, true)
            )
            addView(
                label(
                    if (n == Need.BRAND) "These phones have a switch of their own for apps in the background:"
                    else "After two times no, only the phone's settings can allow it:",
                    15f,
                    look.dim,
                ),
                lp(MATCH_PARENT, t = dp(8)),
            )
            addView(steps(steps), lp(MATCH_PARENT, t = dp(12)))
            if (n == Need.BRAND)
                addView(
                    label(
                        if (own)
                            "Menus differ between versions. If the page that opens looks different, search the " +
                                "phone's settings."
                        else "Menus differ between versions, so search the phone's settings if a name isn't there.",
                        13f,
                        look.dim,
                    ),
                    lp(MATCH_PARENT, t = dp(12)),
                )
            addView(
                Btn(
                    context,
                    if (n == Need.BRAND && !own) "Open LinkWand's page in Settings" else "Open settings",
                    "external-link",
                    Kind.MAIN,
                ) {
                    gone = true
                    close()
                    if (!visit(s.allow.pages(n), then)) then()
                },
                lp(MATCH_PARENT, t = dp(18)),
            )
            addView(
                Btn(context, if (n == Need.BRAND) "I've done it" else "Not now") {
                    gone = true
                    if (n == Need.BRAND) s.store.set("brand.done", true)
                    close()
                    then()
                },
                lp(MATCH_PARENT, t = dp(8)),
            )
        }
            .setOnDismissListener { if (!gone) then() }
    }

    fun steps(l: List<String>) =
        col(this) {
            l.forEachIndexed { i, t ->
                addView(
                    row(context) {
                        gravity = Gravity.TOP
                        isBaselineAligned = false
                        addView(
                            label("${i + 1}", 14f, look.a, true).apply {
                                gravity = Gravity.CENTER
                                background = shape(look.high, dp(9).toFloat())
                            },
                            lp(
                                (dp(26) * resources.configuration.fontScale.coerceAtLeast(1f)).toInt(),
                                (dp(26) * resources.configuration.fontScale.coerceAtLeast(1f)).toInt(),
                                r = dp(11),
                            ),
                        )
                        addView(label(t, 15f), lp(0, WRAP_CONTENT, 1f, t = dp(3)))
                    },
                    lp(MATCH_PARENT, t = if (i > 0) dp(12) else 0),
                )
            }
        }

    fun pick(then: (List<Uri>) -> Unit) {
        picked = then
        try {
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*")
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true),
                2,
            )
        } catch (_: Exception) {
            toast("This phone has no file picker")
        }
    }

    private var spot: ((Uri) -> Unit)? = null

    /** Android's own window for choosing a folder. */
    fun folder(from: Uri? = null, then: (Uri) -> Unit) {
        spot = then
        try {
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    .putExtra(
                        Intent.EXTRA_LOCAL_ONLY,
                        true,
                    ) /* Android 10 opens an empty list and hides the phone's own storage in there otherwise. */
                    .putExtra("android.provider.extra.SHOW_ADVANCED", true)
                    .apply {
                        if (from == null && Build.VERSION.SDK_INT <= 29)
                            putExtra(
                                android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                                android.provider.DocumentsContract.buildDocumentUri(
                                    "com.android.externalstorage.documents",
                                    "primary:",
                                ),
                            )
                    }
                    .apply {
                        if (from != null)
                            putExtra(
                                android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                                android.provider.DocumentsContract.buildDocumentUriUsingTree(
                                    from,
                                    android.provider.DocumentsContract.getTreeDocumentId(from),
                                ),
                            )
                    }
                    .addFlags(
                        com.urujlabs.linkwand.app.Folders.BOTH or
                            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                    ),
                3,
            )
        } catch (_: Exception) {
            spot = null
            toast("This phone has no folder window")
        }
    }

    override fun onActivityResult(q: Int, r: Int, d: Intent?) {
        super.onActivityResult(q, r, d)
        if (q == 3) {
            val f = spot
            spot = null
            d?.data?.takeIf { r == RESULT_OK }?.let { f?.invoke(it) }
            return
        }
        if (q == 2 && r == RESULT_OK && d != null) {
            val l = d.clipData?.let { c -> (0 until c.itemCount).map { c.getItemAt(it).uri } } ?: listOfNotNull(d.data)
            picked?.invoke(l)
        }
        picked = null
    }

    // ---- small things ----
    private var toast: View? = null

    /** Our own, because Android's can't be styled and hides under the keyboard. */
    fun toast(t: String) {
        runOnUiThread {
            toast?.let { frame.removeView(it) }
            val v =
                label(t, 15f, look.text, true).apply {
                    background = shape(look.high, dp(16).toFloat(), look.a, dp(1))
                    pad(18, 13)
                    gravity = Gravity.CENTER
                    elevation = dp(8).toFloat()
                    accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                }
            toast = v
            frame.addView(
                v,
                FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                    .apply { setMargins(dp(20), 0, dp(20), dp(26)) },
            )
            v.postDelayed(
                {
                    if (toast === v) {
                        frame.removeView(v)
                        toast = null
                    }
                },
                2600,
            )
        }
    }

    fun hideKeys(v: View) =
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(v.windowToken, 0)

    fun ask(t: String, text: String, yes: String, bad: Boolean = false, then: () -> Unit) = sheet { close ->
        addView(label(t, 20f, look.text, true))
        addView(label(text, 15f, look.dim), lp(MATCH_PARENT, t = dp(10)))
        addView(
            row(context) {
                addView(Btn(context, "Cancel") { close() }, lp(0, WRAP_CONTENT, 1f))
                addView(
                    Btn(context, yes, "", if (bad) Kind.BAD else Kind.MAIN) {
                        close()
                        then()
                    },
                    lp(0, WRAP_CONTENT, 1f, l = dp(10)),
                )
            },
            lp(MATCH_PARENT, t = dp(20)),
        )
    }

    fun sheet(f: LinearLayout.(() -> Unit) -> Unit): AlertDialog {
        val d = AlertDialog.Builder(this).create()
        val body =
            col(this) {
                background = shape(look.card, dp(26).toFloat(), look.line, dp(1))
                pad(20, 22)
            }
        body.f { d.dismiss() }
        d.setView(
            ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                addView(body)
            }
        )
        d.show()
        d.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
            setGravity(Gravity.BOTTOM)
            setLayout(minOf(resources.displayMetrics.widthPixels, dp(560)), WRAP_CONTENT)
            attributes = attributes.apply { y = dp(14) }
            clearFlags(
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
            )
        }
        return d
    }
}
