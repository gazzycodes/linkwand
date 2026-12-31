package com.urujlabs.linkwand.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.*
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.urujlabs.linkwand.app.*
import com.urujlabs.linkwand.link.*

const val HOME_URL = "https://github.com/gazzycodes/linkwand"

/** Four big things, two quick ones, and what happened lately. Settings and the guide are always at the top. */
class HomePage(a: MainActivity) : Page(a) {
    private val pic = LinkView(a)
    private val body = col(a)
    private val status = a.label("", 14f, look.dim, false, 4)
    private val name = a.label("", 20f, look.text, true, 1).foreign()
    private val dot = View(a)
    private val mark =
        android.widget.ImageView(a).apply {
            setImageResource(
                if (look.light) com.urujlabs.linkwand.R.drawable.ic_linkwand_mark_on_light
                else com.urujlabs.linkwand.R.drawable.ic_linkwand_mark_on_dark
            )
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    private val lately = col(a)
    private val offer = col(a)
    private val todo = col(a)
    private val old = col(a)
    private var shape0 = ""
    private val send =
        Btn(a, "Send files", "send") {
            a.pick { u -> s.send(u) { m -> if (m == null) a.toast("That couldn't be read") else pic.burst(true) } }
        }
    private val ways =
        Ways(a) { out, on ->
            if (out) s.turn(toPc = on) else s.turn(toPhone = on)
            if (on && s.link.now != null) pic.burst(out, 9)
        }
    private val webcam =
        a.group(
            Line(
                a,
                "video",
                "Webcam",
                "This phone as your PC's camera",
                tail = IconView(a, "chevron-right", 18f, look.dim),
            ) {
                a.open(WebcamPage(a))
            }
        )
    private val whole =
        Btn(a, "Send a folder", "folder-up") {
            a.folder { u ->
                s.sendFolder(u) { m -> if (m == null) a.toast("That couldn't be read") else pic.burst(true) }
            }
        }
    private val copy =
        Btn(a, "Copy to PC", "clipboard-copy") {
            val r = s.sendClip(true)
            if (r == LinkWand.Copied.SENT || r == LinkWand.Copied.ONCE) pic.burst(true)
            ClipActivity.say(a, r)
        }
    override val view: View =
        col(a) {
            addView(
                row(a) {
                    setPadding(a.dp(18), a.dp(10), a.dp(12), a.dp(6))
                    addView(
                        col(a) {
                            addView(
                                row(a) {
                                    addView(mark, lp(a.dp(28), a.dp(28), r = a.dp(10)))
                                    addView(dot, lp(a.dp(10), a.dp(10), r = a.dp(9)))
                                    addView(name, lp(0, WRAP_CONTENT, 1f))
                                }
                            )
                            addView(status, lp(MATCH_PARENT, t = a.dp(4)))
                        },
                        lp(0, WRAP_CONTENT, 1f),
                    )
                    addView(a.square("circle-help", "Guide") { a.open(GuidePage(a)) })
                    addView(a.square("settings", "Settings") { a.open(SettingsPage(a)) }, lp(WRAP_CONTENT, l = a.dp(8)))
                }
            )
            addView(
                ScrollView(a).apply {
                    isVerticalScrollBarEnabled = false
                    isFillViewport = true
                    body.setPadding(a.dp(16), 0, a.dp(16), a.dp(24))
                    addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                },
                lp(MATCH_PARENT, 0, 1f),
            )
        }

    private fun build() {
        val k = "${s.pcs().isEmpty()}${a.resources.configuration.screenWidthDp}"
        if (k == shape0) return
        shape0 = k
        body.removeAllViews()
        if (s.pcs().isEmpty()) {
            body.addView(pic, lp(MATCH_PARENT, a.dp(150)))
            body.addView(
                a.label("Your phone and your PC, working as one", 25f, look.text, true).apply {
                    gravity = Gravity.CENTER
                },
                lp(MATCH_PARENT, t = a.dp(6)),
            )
            body.addView(
                a.label(
                        "A shared clipboard, files both ways, and your phone as mouse, keyboard and remote.",
                        16f,
                        look.dim,
                    )
                    .apply { gravity = Gravity.CENTER },
                lp(MATCH_PARENT, t = a.dp(10)),
            )
            body.addView(
                Btn(a, "Scan the code on your PC", "scan-line", Kind.MAIN, 58) { a.open(PairPage(a)) },
                lp(MATCH_PARENT, t = a.dp(24)),
            )
            body.addView(old, lp(MATCH_PARENT))
            body.addView(a.section("First time?"))
            body.addView(
                a.group(
                    Line(
                        a,
                        "monitor",
                        "Get LinkWand for Windows",
                        "Open it on the PC and it shows the code",
                        tail =
                            Btn(a, "Share link", "") {
                                a.startActivity(
                                    Intent.createChooser(
                                        Intent(Intent.ACTION_SEND)
                                            .setType("text/plain")
                                            .putExtra(Intent.EXTRA_TEXT, HOME_URL),
                                        null,
                                    )
                                )
                            },
                    ),
                    Line(a, "wifi", "Same Wi-Fi", "Phone and PC have to be on the same network"),
                    Line(a, "shield-check", "Private", "Encrypted, no account, nothing leaves your network"),
                )
            )
            return
        }
        body.addView(pic, lp(MATCH_PARENT, a.dp(128)))
        // High up, so nobody has to scroll to find out what is still off.
        body.addView(todo, lp(MATCH_PARENT, b = a.dp(6)))
        body.addView(old, lp(MATCH_PARENT, b = a.dp(6)))
        val big =
            listOf(
                Tile(a, "touchpad", "Trackpad", "Mouse and keys") { a.open(ControlPage(a, "pad")) },
                Tile(a, "tv", "Lean back", "Tilt, media, volume") { a.open(ControlPage(a, "remote")) },
                Tile(a, "scan-line", "Point to grab", "Take what you see") { a.open(ControlPage(a, "aim")) },
                Tile(a, "folder", "PC files", "Browse and search") { a.open(BrowsePage(a)) },
            )
        val per =
            if (a.resources.configuration.let { it.screenWidthDp / it.fontScale.coerceAtLeast(1f) } >= 640) 4 else 2
        big.chunked(per).forEachIndexed { i, r ->
            body.addView(
                row(a) {
                    r.forEachIndexed { j, t -> addView(t, lp(0, MATCH_PARENT, 1f, l = if (j > 0) a.dp(10) else 0)) }
                },
                lp(MATCH_PARENT, t = if (i > 0) a.dp(10) else a.dp(4)),
            )
        }
        body.addView(webcam, lp(MATCH_PARENT, t = a.dp(10)))
        (ways.parent as? LinearLayout)?.removeView(ways)
        body.addView(ways, lp(MATCH_PARENT, t = a.dp(10)))
        body.addView(offer, lp(MATCH_PARENT)) // what was copied belongs to the clipboard above it
        listOf(send, whole, copy)
            .onEach {
                (it.parent as? LinearLayout)?.removeView(it)
                it.minimumHeight = a.dp(52)
            }
            .chunked(if (per == 4) 3 else 2)
            .forEach { r ->
                body.addView(
                    row(a) {
                        r.forEachIndexed { i, b -> addView(b, lp(0, MATCH_PARENT, 1f, l = if (i > 0) a.dp(10) else 0)) }
                    },
                    lp(MATCH_PARENT, t = a.dp(10)),
                )
            }
        // The first time, three things worth trying. One tap and they are gone for good; the guide keeps them.
        if (!s.store.on("seen")) {
            val box = col(a)
            box.addView(
                row(a) {
                    addView(a.section("Try these first"), lp(0, WRAP_CONTENT, 1f))
                    addView(
                        Btn(a, "Got it", tall = 40) {
                            s.store.set("seen", true)
                            body.removeView(box)
                        },
                        lp(WRAP_CONTENT, t = a.dp(12), b = a.dp(6)),
                    )
                }
            )
            box.addView(
                a.group(
                    Line(
                        a,
                        "clipboard-copy",
                        "Copy something on the PC",
                        "Then paste it here. It's already on this phone.",
                    ),
                    Line(
                        a,
                        "send",
                        "Share a photo to LinkWand",
                        "From your gallery. It lands on the PC, in Downloads.",
                    ),
                    Line(a, "scan-line", "Point at a window", "Open Point to grab, aim at the monitor, tap."),
                )
            )
            body.addView(box, lp(MATCH_PARENT))
        }
        body.addView(
            row(a) {
                addView(a.section("Lately"), lp(0, WRAP_CONTENT, 1f))
                addView(
                    Btn(a, "All", "", tall = 40) { a.open(MovesPage(a)) },
                    lp(WRAP_CONTENT, t = a.dp(12), b = a.dp(6)),
                )
            }
        )
        body.addView(lately, lp(MATCH_PARENT))
    }

    /** What is still off, once: gone after "Not now", and back only when something new is missing. */
    private fun missing() {
        val l = if (s.pcs().isEmpty()) emptyList() else s.allow.open()
        val k = l.joinToString { it.key }
        if (todo.tag == k) return
        todo.tag = k
        todo.removeAllViews()
        if (l.isEmpty()) return
        todo.addView(
            col(a) {
                background = shape(look.card, a.dp(18).toFloat(), Look.mix(look.line, look.a, .5f), a.dp(1))
                pad(14, 13)
                addView(
                    a.label(
                        if (l.size == 1) "One thing is still off" else "${l.size} things are still off",
                        16f,
                        look.text,
                        true,
                    )
                )
                addView(
                    a.label(
                        l.joinToString(", ") {
                                if (it == Need.BRAND) "an extra step for this phone"
                                else it.title.replaceFirstChar { c -> c.lowercase() }
                            }
                            .replaceFirstChar { it.uppercase() } + ".",
                        14f,
                        look.dim,
                    ),
                    lp(MATCH_PARENT, t = a.dp(4)),
                )
                addView(
                    row(a) {
                        addView(
                            Btn(a, "Not now", tall = 46) {
                                l.forEach { s.allow.skip(it) }
                                missing()
                            },
                            lp(0, WRAP_CONTENT, 1f),
                        )
                        addView(
                            Btn(a, "Set up", "", Kind.MAIN, 46) { a.open(SetupPage(a)) },
                            lp(0, WRAP_CONTENT, 1f, l = a.dp(8)),
                        )
                    },
                    lp(MATCH_PARENT, t = a.dp(12)),
                )
            },
            lp(MATCH_PARENT, t = a.dp(12)),
        )
    }

    /**
     * This app's old self may still be on the phone. First it has to be clear that this one needs pairing, and then
     * that the other one can go.
     */
    private fun before() {
        fun here(p: String) =
            try {
                a.packageManager.getPackageInfo(p, 0)
                true
            } catch (_: Exception) {
                false
            }
        val paired = s.pcs().isNotEmpty()
        val k =
            if (!here(LinkWand.BEFORE_ID) || paired && s.store.on("old.kept")) ""
            else "$paired ${Bridge.KEYBOARDS.keys.any(::here)}"
        if (old.tag == k) return
        old.tag = k
        old.removeAllViews()
        if (k.isEmpty()) return
        old.addView(
            col(a) {
                background = shape(look.card, a.dp(18).toFloat(), Look.mix(look.line, look.a, .5f), a.dp(1))
                pad(14, 13)
                addView(
                    a.label(
                        if (paired) "Sidekick can go now" else "Pair LinkWand before you remove Sidekick",
                        16f,
                        look.text,
                        true,
                    )
                )
                addView(
                    a.label(
                        if (paired)
                            "LinkWand does all of it. Two of them on one phone only get in each other's way. On " +
                                "the next page, tap Uninstall."
                        else if (k.endsWith("true"))
                            "LinkWand is its new name and needs the code once. Until then, copies from your " +
                                "keyboard don't reach the PC."
                        else "LinkWand is its new name and needs the code once.",
                        14f,
                        look.dim,
                    ),
                    lp(MATCH_PARENT, t = a.dp(4)),
                )
                if (paired)
                    addView(
                        row(a) {
                            addView(
                                Btn(a, "Keep it", tall = 46) {
                                    s.store.set("old.kept", true)
                                    before()
                                },
                                lp(0, WRAP_CONTENT, 1f),
                            )
                            addView(
                                Btn(a, "Remove it", "", Kind.MAIN, 46) {
                                    a.startActivity(
                                        Intent(
                                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.parse("package:${LinkWand.BEFORE_ID}"),
                                        )
                                    )
                                },
                                lp(0, WRAP_CONTENT, 1f, l = a.dp(8)),
                            )
                        },
                        lp(MATCH_PARENT, t = a.dp(12)),
                    )
            },
            lp(MATCH_PARENT, t = a.dp(12)),
        )
    }

    private fun fill() {
        build()
        missing()
        before()
        val l = s.link.now
        val pcs = s.pcs()
        pic.on = l != null
        pic.pcName = l?.name ?: pcs.firstOrNull()?.name ?: ""
        s.share().let { ways.show(it.toPc, it.toPhone) }
        name.text = l?.name ?: pcs.firstOrNull()?.name ?: "LinkWand"
        dot.visibility = if (pcs.isEmpty()) View.GONE else View.VISIBLE
        mark.visibility = if (pcs.isEmpty()) View.VISIBLE else View.GONE
        dot.background = shape(if (l == null) look.dim else if (l.paused) Look.WARN else Look.OK, 99f)
        status.text =
            when {
                pcs.isEmpty() -> "Not paired yet"
                l == null -> "Looking for it on your Wi-Fi"
                l.paused -> "Paused on the PC"
                else -> "Connected"
            }
        val o = s.offer
        val k = o?.optString("offer") ?: ""
        if (offer.tag != k) {
            offer.tag = k
            offer.removeAllViews()
            if (o != null) {
                val n = o.optInt("count")
                val f = o.optJSONArray("files")?.optJSONObject(0)?.optString("n") ?: "Files"
                offer.addView(
                    a.group(
                        Line(
                                a,
                                "copy",
                                if (n > 1) "$f and ${n - 1} more" else f,
                                "Copied on your PC",
                                tail =
                                    Btn(a, "Get", "download", Kind.MAIN) {
                                        a.takeOffer()
                                        fill()
                                    },
                            )
                            .outside()
                    ),
                    lp(MATCH_PARENT, t = a.dp(12)),
                )
            }
        }
        (webcam.getChildAt(0) as? Line)?.sub(
            if (s.webcam.on) "The camera is on. Tap to see it." else "This phone as your PC's camera"
        )
        Moves.fill(a, lately, s.link.moves.take(3), "Files you send and get show up here.")
    }

    override fun show() {
        fill()
        if (s.link.now != null) pic.burst(false, 10)
        view.removeCallbacks(beat)
        view.post(beat)
        if (s.pcs().isNotEmpty() && s.link.now == null) s.listenHard(true)
        view.removeCallbacks(clock)
        view.postDelayed(clock, 30_000)
    }

    /** "Just now" doesn't stay true. */
    private val clock =
        object : Runnable {
            override fun run() {
                fill()
                view.postDelayed(this, 30_000)
            }
        }

    override fun hide() {
        view.removeCallbacks(beat)
        view.removeCallbacks(clock)
        s.listenHard(false)
    }

    private val beat =
        object : Runnable {
            override fun run() {
                if (s.link.moves.any { it.state == "go" }) {
                    fill()
                    s.link.moves.firstOrNull { it.state == "go" }?.let { pic.burst(it.out, 4) }
                    view.postDelayed(this, 400)
                }
            }
        }

    override fun on(e: Event) {
        if (e is Event.Changed || e is Event.Clip || e is Event.Arrived || e is Event.Unpaired) {
            if (s.link.now != null) s.listenHard(false)
            fill()
            if (e is Event.Arrived || e is Event.Clip && (s.share().toPhone || e.msg.json.optBoolean("asked")))
                pic.burst(false)
            view.removeCallbacks(beat)
            view.post(beat)
        }
    }
}

@SuppressLint("ViewConstructor")
class Tile(c: MainActivity, icon: String, title: String, sub: String, click: () -> Unit) : FrameLayout(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val i = icon

    init {
        background = c.touch(look.card, c.dp(22).toFloat(), look.line)
        clipToOutline = true
        isClickable = true
        isFocusable = true
        contentDescription = "$title. $sub"
        setOnClickListener {
            tapFeel()
            click()
        }
        setWillNotDraw(false)
        setPadding(c.dp(16), c.dp(16), c.dp(12), c.dp(14))
        addView(IconView(c, icon, 28f, look.a), LayoutParams(c.dp(28), c.dp(28)))
        minimumHeight = c.dp(122)
        addView(
            col(c) {
                addView(c.label(title, 17f, look.text, true, 3).whole())
                addView(c.label(sub, 13f, look.dim, false, 3).whole(), lp(MATCH_PARENT, t = c.dp(3)))
            },
            LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { topMargin = c.dp(40) },
        )
        addView(
            IconView(c, "chevron-right", 18f, look.dim),
            LayoutParams(c.dp(18), c.dp(18), Gravity.END or Gravity.TOP),
        )
    }

    /** The icon again, large and faint, like a watermark of light. */
    override fun onDraw(c: Canvas) {
        val d = context.dp
        p.shader =
            RadialGradient(
                width.toFloat(),
                0f,
                width * .9f,
                Look.fade(look.b, if (look.light) .12f else .26f),
                0,
                Shader.TileMode.CLAMP,
            )
        p.style = Paint.Style.FILL
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 22 * d, 22 * d, p)
        p.shader = null
        p.color = Look.fade(look.a, .09f)
        Icons.draw(c, i, width - 30 * d, height * .44f, 96 * d, p, 1.4f)
    }
}

object Moves {
    fun words(m: Move) =
        when (m.state) {
            "go" -> {
                val r = m.rate()
                val left = if (r > 1000) (m.p.total - m.p.done) / r else 0
                "${bytes(m.p.done)} of ${bytes(m.p.total)}" +
                    (if (r > 0) ", ${bytes(r)}/s" else "") +
                    if (left > 2) ", ${if (left < 90) "$left s" else "${left / 60 + 1} min"} left" else ""
            }
            "wait" -> "Waiting for the PC, goes on by itself"
            "done" ->
                "${if (m.out) "Sent" else "Arrived"} ${ago(m.at)}, " +
                    "${bytes(m.p.total)}${if (m.p.note.isEmpty()) "" else ". ${m.p.note}"}"
            "failed" -> m.err.ifEmpty { "Didn't work" }
            else -> "Stopped"
        }

    fun fill(a: MainActivity, box: LinearLayout, l: List<Move>, empty: String) {
        val k = l.joinToString { it.id + it.state } + "."
        if (box.tag != k) {
            box.tag = k
            box.removeAllViews()
            if (l.isEmpty())
                box.addView(
                    a.group(
                        a.label(empty, 15f, look.dim).apply {
                            pad(16, 20)
                            gravity = Gravity.CENTER
                        }
                    )
                )
            else
                box.addView(
                    a.group(
                        *l.map { m ->
                                val got = m.got.firstOrNull()
                                Line(
                                        a,
                                        if (m.state == "failed") "triangle-alert"
                                        else if (m.out) "arrow-up-right" else "arrow-down-left",
                                        m.title,
                                        "",
                                        if (m.state == "failed") Look.BAD else if (m.out) look.a else look.b,
                                        if (m.state == "go" || m.state == "wait") Btn(a, "Stop") { a.s.link.cancel(m) }
                                        else if (m.again) Btn(a, "Try again") { m.redo?.invoke() }
                                        else if (m.state == "done" && !m.out && got != null)
                                            Btn(a, "Open") { open(a, got) }
                                        else null,
                                    )
                                    .outside()
                                    .apply { tag = m }
                            }
                            .toTypedArray()
                    )
                )
        }
        val g = box.getChildAt(0) as? LinearLayout ?: return
        for (i in 0 until g.childCount) (g.getChildAt(i) as? Line)?.let { v ->
            val m = v.tag as? Move ?: return@let
            v.sub(words(m))
            v.bar.visibility = if (m.state == "go") View.VISIBLE else View.GONE
            v.bar.f = if (m.p.total > 0) m.p.done.toFloat() / m.p.total else 0f
        }
    }

    fun open(a: MainActivity, ref: String) {
        val u = Uri.parse(ref)
        try {
            if (u.scheme == "content")
                a.startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(u, a.contentResolver.getType(u) ?: "*/*")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                )
            else a.toast("Saved in $ref")
        } catch (_: Exception) {
            a.toast("No app on this phone opens that. It's in Download, LinkWand.")
        }
    }
}

class MovesPage(a: MainActivity) : Page(a) {
    private val box = col(a)
    override val view: View =
        page(top("Files", Btn(a, "Clear", "") { s.link.tidy() }), col(a) { addView(box, lp(MATCH_PARENT)) })

    private fun fill() =
        Moves.fill(
            a,
            box,
            s.link.moves.toList(),
            "Nothing moved yet. Share something with LinkWand from any app, or drop files on the PC's window.",
        )

    private val beat =
        object : Runnable {
            override fun run() {
                fill()
                if (s.link.moves.any { it.state == "go" }) view.postDelayed(this, 350)
            }
        }

    override fun show() {
        view.post(beat)
    }

    override fun hide() {
        view.removeCallbacks(beat)
    }

    override fun on(e: Event) {
        if (e is Event.Changed || e is Event.Arrived) {
            view.removeCallbacks(beat)
            view.post(beat)
        }
    }
}
