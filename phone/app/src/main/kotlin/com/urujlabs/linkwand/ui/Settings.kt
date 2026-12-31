package com.urujlabs.linkwand.ui

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.net.Uri
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import com.urujlabs.linkwand.app.Folders
import com.urujlabs.linkwand.app.Tiles
import com.urujlabs.linkwand.core.*
import com.urujlabs.linkwand.link.*
import java.net.NetworkInterface

fun MainActivity.field(hint: String, text: String = "", one: Boolean = true) =
    EditText(this).apply {
        this.hint = hint
        setText(text)
        setTextColor(look.text)
        setHintTextColor(look.dim)
        textSize = 16f
        background = shape(look.low, dp(13).toFloat(), look.line, dp(1))
        pad(14, 12)
        minimumHeight = dp(50)
        if (one) {
            isSingleLine = true
        } else {
            minLines = 2
            maxLines = 6
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
    }

private fun version(c: Context) =
    try {
        c.packageManager.getPackageInfo(c.packageName, 0).versionName
    } catch (_: Exception) {
        ""
    }

class SettingsPage(a: MainActivity) : Page(a) {
    private val body = col(a)
    override val view: View = page(top("Settings", a.square("circle-help", "Guide") { a.open(GuidePage(a)) }), body)

    private fun sw(k: String, t: String, d: String = "", then: (Boolean) -> Unit = {}) =
        a.toggle(t, d, s.store.on(k)) {
            s.store.set(k, it)
            then(it)
        }

    override fun show() = fill()

    /**
     * The two folders, each with a way to another one and back. Without a choice everything goes where it always went.
     */
    private val spots = col(a)

    private fun places() {
        val f = s.things.folders
        spots.removeAllViews()
        val own = f.chosen(Folders.FILES)
        val pic = f.chosen(Folders.PHOTOS)
        fun one(k: String, i: String, n: String, u: Uri?, usual: String) =
            Line(
                a,
                i,
                n,
                u?.let { f.name(it) } ?: usual,
                tail =
                    Btn(a, "Change") {
                        a.folder(u) { x ->
                            if (!f.works(x)) a.toast("LinkWand can't save in that folder. Choose another one")
                            else {
                                f.choose(k, x)
                                places()
                            }
                        }
                    },
            )
        fun back(k: String, to: String) =
            Line(a, "arrow-left-right", "Back to the usual place", to) {
                f.choose(k, null)
                places()
            }
        spots.addView(
            a.group(
                one(
                    Folders.PHOTOS,
                    "image",
                    "Photos and videos",
                    pic,
                    if (s.store.on("photos.here")) "Your gallery, in the album LinkWand" else "With the files",
                ),
                pic?.let { back(Folders.PHOTOS, if (s.store.on("photos.here")) "Your gallery" else "With the files") },
                if (pic == null)
                    a.toggle(
                        "Photos from the PC go to the gallery",
                        "Off: they go where the files go",
                        s.store.on("photos.here"),
                    ) {
                        s.store.set("photos.here", it)
                        spots.post { places() }
                    }
                else null,
                one(Folders.FILES, "folder", "Everything else", own, "Download, LinkWand"),
                own?.let { back(Folders.FILES, "Download, LinkWand") },
            ),
            lp(MATCH_PARENT),
        )
        // A look at the folders takes Android a moment, so it is done aside.
        s.link.later {
            for (u in listOfNotNull(own, pic).distinct()) if (!f.works(u))
                spots.post {
                    if (f.chosen(Folders.FILES) == u || f.chosen(Folders.PHOTOS) == u)
                        a.toast(
                            "The folder ${f.name(u)} isn't there right now. Until it is, things go to the usual place"
                        )
                }
        }
    }

    /**
     * What this page shows about the link. The clipboard's switches move by themselves, so they don't need everything
     * drawn anew.
     */
    private fun key() = s.pcs().joinToString { "${it.id}${it.name}${s.link.session(it.id) != null}" } + s.mine?.id

    private var shown = ""
    private var toPc: Line? = null
    private var fromPc: Line? = null

    override fun on(e: Event) {
        if (e is Event.Changed)
            s.share().let {
                toPc?.turned(it.toPc)
                fromPc?.turned(it.toPhone)
            }
        if (e is Event.Changed && !typing && key() != shown) {
            val y = scroll()
            fill()
            body.post { (body.parent as View).scrollY = y }
        }
    }

    private val typing
        get() = body.findFocus() is EditText

    private fun scroll() = (body.parent as? View)?.scrollY ?: 0

    private fun fill() {
        body.removeAllViews()
        shown = key()
        places()
        fun add(v: View) = body.addView(v, lp(MATCH_PARENT))
        val c = a
        add(c.section("Your PC"))
        val pcs = s.pcs()
        add(
            c.group(
                *(pcs.map { p ->
                        val on = s.link.session(p.id)
                        Line(
                            c,
                            "monitor",
                            p.name,
                            if (on != null) "Connected" else "Not here right now",
                            if (on != null) look.a else look.dim,
                            Btn(c, "Unpair", kind = Kind.BAD) {
                                a.ask(
                                    "Unpair ${p.name}?",
                                    "This phone and that PC forget each other. To use them together again, scan " +
                                        "a new code.",
                                    "Unpair",
                                    true,
                                ) {
                                    s.link.later { s.link.unpair(p.id) }
                                }
                            },
                        )
                    } +
                        Line(
                            c,
                            "plus",
                            if (pcs.isEmpty()) "Pair a PC" else "Pair another PC",
                            "Scan the code it shows",
                        ) {
                            a.open(PairPage(a))
                        })
                    .toTypedArray()
            )
        )
        // High up, so what is still off is seen at once.
        add(c.section("What this phone allows"))
        add(
            a.standings(s.allow.all) {
                s.allow.tidy()
                val y = scroll()
                fill()
                body.post { (body.parent as View).scrollY = y }
            }
        )
        add(c.section("Notifications on the PC"))
        add(
            c.group(
                Line(
                    c,
                    "message-square",
                    "Show, answer and clear them there",
                    if (!s.notices.allowed) "Android hasn't let LinkWand in yet"
                    else if (!s.notices.on) "Off" else "On. You choose which apps, and what they show.",
                    tail = Btn(c, "Open") { a.open(NoticesPage(a)) },
                )
            )
        )
        add(c.section("Look"))
        add(
            Grid(c, 92, 6, 9).apply {
                val all = Look.ALL + if (Build.VERSION.SDK_INT >= 31) listOf(Look.yours(c)) else emptyList()
                all.forEach { l -> addView(swatch(l)) }
            }
        )
        add(c.label("Light effects", 16f).apply { setPadding(c.dp(4), c.dp(16), 0, c.dp(8)) })
        add(
            Pick(
                c,
                listOf(Triple("full", "", "Full"), Triple("calm", "", "Calm"), Triple("off", "", "Off")),
                s.store.word("fx"),
            ) {
                s.store.set("fx", it)
                Fx.level = it
            }
        )
        add(
            c.label("They only move while you touch, so a still screen costs no battery.", 13f, look.dim).apply {
                setPadding(c.dp(4), c.dp(8), 0, 0)
            }
        )
        add(c.section("How it feels"))
        add(
            c.group(
                Line(
                    c,
                    "touchpad",
                    "How the trackpad feels",
                    feel(Knob.PAD),
                    tail = Btn(c, "Tune") { a.open(ControlPage(a, "pad", true)) },
                ),
                Line(
                    c,
                    "tv",
                    "How tilting feels",
                    feel(Knob.REMOTE),
                    tail = Btn(c, "Tune") { a.open(ControlPage(a, "remote", true)) },
                ),
                Line(
                    c,
                    "scan-line",
                    "How Point to grab feels",
                    feel(Knob.GRAB),
                    tail = Btn(c, "Tune") { a.open(ControlPage(a, "aim", true)) },
                ),
                sw("haptic", "Feel the taps"),
                sw("awake", "Keep the screen on while controlling"),
            )
        )
        add(c.section("Gestures"))
        add(
            c.group(
                sw("auto", "Follow how I hold the phone", "Flat is the trackpad, leaning back is the remote"),
                sw("auto.aim", "Holding it up opens the camera", "For Point to grab, on the control screen only"),
                sw("tap", "Tap to click", "Off: use the buttons under the trackpad"),
                sw("three", "Three finger swipes"),
                sw("pinch", "Pinch to zoom"),
            )
        )
        val h = s.share()
        toPc =
            if (s.mine == null) null
            else
                a.toggle(
                    "Copies here go to the PC",
                    "By your keyboard, or when you open LinkWand. A tap on Copy to PC always works.",
                    h.toPc,
                ) {
                    s.turn(toPc = it)
                }
        fromPc =
            if (s.mine == null) null
            else
                a.toggle("Copies on the PC come here", "The PC has the same two switches", h.toPhone) {
                    s.turn(toPhone = it)
                }
        add(c.section("Clipboard"))
        add(
            c.group(
                toPc,
                fromPc,
                Line(
                    c,
                    "",
                    "Switches in Quick Settings",
                    "One pull down, one tap",
                    tail =
                        Btn(c, "Add") {
                            if (Build.VERSION.SDK_INT >= 33) Tiles.add(a)
                            else
                                a.sheet { close ->
                                    addView(c.label("Add them by hand", 20f, look.text, true))
                                    addView(
                                        c.label(
                                            "Pull down from the top twice, tap the pencil, and drag Clip to PC " +
                                                "and Clip from PC up to the others.",
                                            15f,
                                            look.dim,
                                        ),
                                        lp(MATCH_PARENT, t = c.dp(10)),
                                    )
                                    addView(
                                        Btn(c, "Got it", kind = Kind.MAIN) { close() },
                                        lp(MATCH_PARENT, t = c.dp(18)),
                                    )
                                }
                        },
                ),
                sw("clip.pics", "Pictures too"),
                sw(
                    "clip.open",
                    "Send what I copied when I open LinkWand",
                    "Android shows a short notice when an app reads the clipboard",
                ),
                sw(
                    "bridge",
                    "Let my keyboard send copies",
                    "Works with the Keyboard app by the same maker. No other app gets in.",
                ),
            )
        )
        add(c.section("In the background"))
        add(
            c.group(
                sw(
                    "stay",
                    "Stay connected",
                    "So copies and files arrive while the app is closed. Off, they arrive only while it is open.",
                ) {
                    if (it) s.start() else c.stopService(Intent(c, com.urujlabs.linkwand.app.LinkService::class.java))
                },
                sw("boot", "Start with the phone"),
                Line(
                    c,
                    "bell-ring",
                    "The connection notification",
                    "To hide it, tap Open and switch Connection off.",
                    tail =
                        Btn(c, "Open") { com.urujlabs.linkwand.app.Notes.page(c).let { i -> c.visit(listOf(i)) {} } },
                ),
            )
        )
        add(c.section("Where things from the PC go"))
        add(spots)
        add(c.section("If the two don't find each other"))
        add(c.group(Line(c, "wifi", address(), "This phone's address. Type it on the PC under Settings.")))
        add(
            c.label(
                    "LinkWand ${version(c)} by URUJ Labs. Icons by Lucide.",
                    13f,
                    look.dim,
                )
                .apply {
                    gravity = Gravity.CENTER
                    setPadding(0, c.dp(22), 0, 0)
                }
        )
    }

    private fun feel(l: List<Knob>) =
        Feel.now(l) { s.store.num(it.key) }.let { if (it == null) "Your own mix" else "${it.title}. ${it.why(l)}." }

    private fun address(): String {
        val ip =
            try {
                NetworkInterface.getNetworkInterfaces()
                    .toList()
                    .filter { it.isUp && !it.isLoopback }
                    .sortedBy { !it.name.startsWith("wlan") }
                    .flatMap { it.inetAddresses.toList() }
                    .firstOrNull { it is java.net.Inet4Address && it.isSiteLocalAddress }
                    ?.hostAddress
            } catch (_: Exception) {
                null
            }
        return if (ip == null) "Not on a Wi-Fi" else "$ip:${s.link.at.takeIf { it > 0 } ?: 47111}"
    }

    private fun swatch(l: Look) =
        col(a) {
            background = context.touch(look.card, context.dp(16).toFloat(), if (look.id == l.id) look.a else look.line)
            setPadding(dp(7), dp(7), dp(7), dp(9))
            isClickable = true
            isFocusable = true
            isSelected = look.id == l.id
            contentDescription = "Theme ${l.name}"
            addView(
                object : View(context) {
                    val p = Paint(Paint.ANTI_ALIAS_FLAG)

                    override fun onDraw(c: Canvas) {
                        val r = dp(11).toFloat()
                        p.color = l.bg
                        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
                        p.shader =
                            RadialGradient(
                                width * .72f,
                                height * .34f,
                                width * .62f,
                                intArrayOf(l.a, l.b, 0),
                                floatArrayOf(0f, .42f, 1f),
                                Shader.TileMode.CLAMP,
                            )
                        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
                        p.shader = null
                    }
                },
                lp(MATCH_PARENT, dp(50)),
            )
            addView(
                context.label(l.name, 13f, if (look.id == l.id) look.a else look.text, true, 1).apply {
                    gravity = Gravity.CENTER
                },
                lp(MATCH_PARENT, t = dp(7)),
            )
            setOnClickListener {
                tapFeel()
                s.store.set("theme", l.id)
                a.repaint()
            }
        }
}

/** The user's own buttons for one app on the PC, or for all of them. */
class ButtonsPage(a: MainActivity, private val app: String, private val called: String, private val start: List<Act>) :
    Page(a) {
    private var list = (s.store.acts(app) ?: start).toMutableList()
    private val body = col(a)
    override val view: View = page(top("Buttons for $called", Btn(a, "Add", "plus", Kind.MAIN) { edit(null) }), body)

    override fun show() = fill()

    private fun save() {
        s.store.acts(app, list)
        fill()
    }

    private fun fill() {
        body.removeAllViews()
        body.addView(
            row(a) {
                addView(a.label("Tap one to change it.", 15f, look.dim), lp(0, WRAP_CONTENT, 1f))
                if (s.store.acts(app) != null)
                    addView(
                        Btn(a, "Back to the usual ones", "rotate-ccw", tall = 42) {
                            s.store.acts(app, null)
                            list = start.toMutableList()
                            fill()
                        }
                    )
            },
            lp(MATCH_PARENT, b = a.dp(10)),
        )
        if (list.isNotEmpty())
            body.addView(
                a.group(
                    *list
                        .mapIndexed { i, x ->
                            Line(
                                a,
                                x.icon.ifEmpty { if (x.text.isEmpty()) "command" else "keyboard" },
                                x.name,
                                if (x.text.isEmpty()) x.keys.replace("+", " + ") else "Types: ${x.text}",
                                tail =
                                    row(a) {
                                        if (i > 0)
                                            addView(
                                                a.square("arrow-up", "Move ${x.name} up", 48) {
                                                    list.add(i - 1, list.removeAt(i))
                                                    save()
                                                }
                                            )
                                    },
                            ) {
                                edit(i)
                            }
                        }
                        .toTypedArray()
                )
            )
    }

    private fun edit(i: Int?) {
        val old = i?.let { list[it] }
        val name = a.field("Name", old?.name ?: "")
        val keys = a.field("For example Ctrl+Shift+T", old?.keys ?: "")
        val text = a.field("Text to type", old?.text ?: "", false)
        var kind = if (old?.text.isNullOrEmpty()) "keys" else "text"
        val held = col(a)
        fun paint() {
            held.removeAllViews()
            if (kind == "keys") {
                held.addView(keys, lp(MATCH_PARENT))
                held.addView(
                    Flow(a, 7).apply {
                        for (k in
                            listOf(
                                "Ctrl",
                                "Alt",
                                "Shift",
                                "Win",
                                "Enter",
                                "Tab",
                                "Esc",
                                "Left",
                                "Right",
                                "Up",
                                "Down",
                                "F5",
                                "F11",
                            )) addView(
                            Btn(a, k, tall = 40) {
                                val t = keys.text.toString().trim()
                                keys.setText(if (t.isEmpty() || t.endsWith("+")) t + k else "$t+$k")
                                keys.setSelection(keys.text.length)
                            }
                        )
                    },
                    lp(MATCH_PARENT, t = a.dp(10)),
                )
            } else held.addView(text, lp(MATCH_PARENT))
        }
        a.sheet { close ->
            addView(a.label(if (old == null) "New button" else "Change button", 20f, look.text, true))
            addView(name, lp(MATCH_PARENT, t = a.dp(14)))
            addView(
                Pick(
                    a,
                    listOf(Triple("keys", "command", "Press keys"), Triple("text", "keyboard", "Type text")),
                    kind,
                ) {
                    kind = it
                    paint()
                },
                lp(MATCH_PARENT, t = a.dp(10)),
            )
            addView(held, lp(MATCH_PARENT, t = a.dp(10)))
            paint()
            addView(
                row(a) {
                    if (i != null)
                        addView(
                            a.square("trash-2", "Remove") {
                                close()
                                list.removeAt(i)
                                save()
                            },
                            lp(WRAP_CONTENT, r = a.dp(8)),
                        )
                    addView(Btn(a, "Cancel") { close() }, lp(0, WRAP_CONTENT, 1f))
                    addView(
                        Btn(a, "Save", kind = Kind.MAIN) {
                            val x =
                                if (kind == "keys")
                                    Act(name.text.toString().trim(), keys.text.toString().trim(), "", old?.icon ?: "")
                                else Act(name.text.toString().trim(), "", text.text.toString(), old?.icon ?: "")
                            when {
                                x.name.isEmpty() -> name.error = "Give it a name"
                                kind == "keys" && Vk.parse(x.keys) == null ->
                                    keys.error = "Keys joined with +, like Ctrl+S"
                                kind == "text" && x.text.isEmpty() -> text.error = "What should it type?"
                                else -> {
                                    close()
                                    if (i == null) list.add(0, x) else list[i] = x
                                    save()
                                }
                            }
                        },
                        lp(0, WRAP_CONTENT, 1f, l = a.dp(8)),
                    )
                },
                lp(MATCH_PARENT, t = a.dp(18)),
            )
        }
    }
}
