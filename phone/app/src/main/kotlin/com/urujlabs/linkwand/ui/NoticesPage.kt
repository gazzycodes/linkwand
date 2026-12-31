package com.urujlabs.linkwand.ui

import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Build
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ListView
import com.urujlabs.linkwand.app.*
import com.urujlabs.linkwand.link.Event
import java.util.concurrent.Executors

/** What of this phone's notifications the PC gets. Everything here is decided on the phone. */
class NoticesPage(a: MainActivity) : Page(a) {
    private val n = s.notices
    private val body = col(a)
    private var shown = ""
    override val view: View =
        page(
            top("Notifications on the PC", a.square("circle-help", "Guide") { a.open(GuidePage(a, "Notifications")) }),
            body,
        )

    private fun key() =
        "${n.allowed} ${n.on} ${s.link.now?.name} ${s.link.now?.settings?.opt("notices")} ${s.link.now?.paused} " +
            "${s.store.on("notices.only")} ${n.changed}"

    override fun show() = fill()

    override fun on(e: Event) {
        if (e is Event.Changed && key() != shown) fill()
    }

    /** One line on how things stand, and what would change it. */
    private fun standing(): Triple<String, String, String> {
        val l = s.link.now
        return when {
            !n.allowed -> Triple("lock", "Android hasn't let LinkWand in yet", "Until then nothing leaves this phone.")
            !n.on -> Triple("bell-off", "Switched off", "Notifications stay on this phone.")
            l == null -> Triple("wifi-off", "Your PC isn't here right now", "They show up there as soon as it is.")
            !l.settings.has("notices") ->
                Triple(
                    "triangle-alert",
                    "The PC needs the new version",
                    "Update LinkWand on ${l.name}, then they show up there.",
                )
            l.paused -> Triple("pause", "Paused on the PC", "Nothing is sent until it goes on.")
            !l.allows("notices") ->
                Triple("bell-off", "Switched off on ${l.name}", "Its Settings have a switch for them.")
            else -> Triple("check", "On, and ${l.name} is here", "What comes in now shows up there too.")
        }
    }

    private fun fill() {
        shown = key()
        body.removeAllViews()
        fun add(v: View, t: Int = 0) = body.addView(v, lp(MATCH_PARENT, t = a.dp(t)))
        val (i, t, w) = standing()
        val good = i == "check"
        add(
            a.group(
                Line(
                    a,
                    i,
                    t,
                    w,
                    if (good) look.a else if (look.light) 0xFF8F5A00.toInt() else Look.WARN,
                    if (!n.allowed) Btn(a, "Allow", kind = Kind.MAIN) { a.open(SetupPage(a, Need.NOTICES)) } else null,
                )
            ),
            6,
        )
        add(a.section("What goes to the PC"))
        add(
            a.group(
                a.toggle("Show notifications on the PC", "With their pictures, buttons and a place to answer", n.on) {
                    n.set("notices", it)
                    body.post { fill() }
                },
                a.toggle(
                    "Silent ones too",
                    "They only join the list there and never pop up",
                    s.store.on("notices.silent"),
                ) {
                    n.set("notices.silent", it)
                },
                a.toggle(
                    "Sign-in codes too",
                    "With a button on the PC that copies the code. Off: the PC only hears that one came.",
                    s.store.on("notices.codes"),
                ) {
                    n.set("notices.codes", it)
                },
            )
        )
        add(a.section("Which apps"))
        add(
            Pick(
                a,
                listOf(Triple("all", "", "All but some"), Triple("only", "", "Only some")),
                if (s.store.on("notices.only")) "only" else "all",
            ) {
                n.set("notices.only", it == "only")
                body.post { fill() }
            }
        )
        add(
            a.group(
                Line(
                    a,
                    "layout-grid".takeIf { x -> x in com.urujlabs.linkwand.core.IconData.PATHS } ?: "layers",
                    "Choose apps",
                    summary(),
                    tail = IconView(a, "chevron-right", 18f, look.dim),
                ) {
                    a.open(AppsPage(a))
                }
            ),
            10,
        )
        add(
            a.label(
                    "Music, calls, downloads and what only says that an app is running stay on the phone. While " +
                        "your phone is on Do not disturb, the PC stays quiet too. Nothing is saved, on neither side.",
                    14f,
                    look.dim,
                )
                .apply { setPadding(a.dp(4), a.dp(16), a.dp(4), 0) }
        )
        if (Build.VERSION.SDK_INT >= 35)
            add(
                a.label(
                        "From this Android version on, the phone itself hides most sign-in codes from other " +
                            "apps. The PC then says that something came, and you read it here.",
                        14f,
                        look.dim,
                    )
                    .apply { setPadding(a.dp(4), a.dp(10), a.dp(4), 0) }
            )
    }

    private fun summary(): String {
        val only = s.store.on("notices.only")
        val on = n.chosen { !it.off }
        val off = n.chosen { it.off }
        return if (only) (if (on == 0) "None yet" else if (on == 1) "1 app may" else "$on apps may")
        else if (off == 0) "All of them may" else if (off == 1) "All but 1" else "All but $off"
    }
}

/**
 * Every app on this phone, the ones that showed something lately first. A switch for each, and finer choices behind the
 * button.
 */
class AppsPage(a: MainActivity) : Page(a) {
    private class One(val id: String, val name: String)

    private val n = s.notices
    private val find = a.field("Find an app")
    private var all = emptyList<Any>()
    private var list = emptyList<Any>()
    private val pics = HashMap<String, Drawable?>()
    private val aside = Executors.newSingleThreadExecutor { Thread(it, "app pictures").apply { isDaemon = true } }
    private val rows =
        object : BaseAdapter() {
            override fun getCount() = list.size

            override fun getItem(i: Int) = list[i]

            override fun getItemId(i: Int) = i.toLong()

            override fun isEnabled(i: Int) = false

            override fun areAllItemsEnabled() = false

            override fun getView(i: Int, old: View?, g: ViewGroup?): View =
                when (val x = list[i]) {
                    is One ->
                        FrameLayout(a).apply {
                            setPadding(0, 0, 0, a.dp(8))
                            addView(row(x), FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                        }
                    else -> a.section(x.toString())
                }
        }
    private val box =
        ListView(a).apply {
            divider = null
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(a.dp(16), a.dp(4), a.dp(16), a.dp(24))
            setSelector(android.R.color.transparent)
            adapter = rows
            itemsCanFocus = true
        }
    override val view: View =
        col(a) {
            addView(top("Which apps"), lp(MATCH_PARENT))
            addView(find, lp(MATCH_PARENT, l = a.dp(16), r = a.dp(16), b = a.dp(6)))
            addView(box, lp(MATCH_PARENT, 0, 1f))
        }

    init {
        find.addTextChangedListener(
            object : TextWatcher {
                override fun afterTextChanged(e: Editable) = pick()

                override fun beforeTextChanged(t: CharSequence, x: Int, y: Int, z: Int) {}

                override fun onTextChanged(t: CharSequence, x: Int, y: Int, z: Int) {}
            }
        )
    }

    override fun show() {
        aside.execute {
            val l = read()
            view.post {
                all = l
                pick()
            }
        }
    }

    override fun back(): Boolean {
        if (find.text.isNotEmpty()) {
            find.setText("")
            return true
        }
        return false
    }

    /** Reading a few hundred names takes a moment, so it is done aside. */
    private fun read(): List<Any> {
        val m = a.packageManager
        val seen = n.seen.map { One(it, n.label(it)) }
        val had = seen.map { it.id }.toSet()
        val rest =
            m.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.packageName }
                .distinct()
                .filter { it !in had && it != a.packageName }
                .map { One(it, n.label(it)) }
                .sortedBy { it.name.lowercase() }
        return (if (seen.isEmpty()) emptyList() else listOf<Any>("Showed something lately") + seen) +
            (if (rest.isEmpty()) emptyList()
            else listOf<Any>(if (seen.isEmpty()) "Apps on this phone" else "All other apps") + rest)
    }

    private fun pick() {
        val w = find.text.toString().trim()
        list =
            if (w.isEmpty()) all
            else all.filter { it is One && it.name.contains(w, true) }.ifEmpty { listOf("No app is called that") }
        rows.notifyDataSetChanged()
    }

    private fun words(r: Rule) =
        when {
            r.off -> "Stays on the phone"
            r.bare && r.calm -> "Without its words, no pop-up"
            r.bare -> "Without its words"
            r.calm -> "In the list, no pop-up"
            else -> "Shown on the PC"
        }

    private fun row(x: One): View {
        val r = n.rule(x.id)
        val k = Toggle(a, !r.off)
        lateinit var l: Line
        val more = a.square("sliders-horizontal", "More choices for ${x.name}") { choices(x) }
        l =
            Line(
                    a,
                    "layers",
                    x.name,
                    words(r),
                    tail =
                        row(a) {
                            addView(k, lp(WRAP_CONTENT, r = a.dp(10)))
                            addView(more)
                        },
                ) {
                    k.on = !k.on
                    l.tapFeel()
                    n.rule(x.id, n.rule(x.id).copy(off = !k.on))
                    l.sub(words(n.rule(x.id)))
                }
                .outside(2)
        l.background = a.touch(look.card, a.dp(18).toFloat(), look.line)
        l.tag = "app:${x.id}"
        l.accessibilityDelegate =
            object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(
                    h: View,
                    i: android.view.accessibility.AccessibilityNodeInfo,
                ) {
                    super.onInitializeAccessibilityNodeInfo(h, i)
                    i.className = android.widget.Switch::class.java.name
                    i.isCheckable = true
                    i.isChecked = k.on
                }
            }
        if (x.id in pics) pics[x.id]?.let { paint(l, it) }
        else
            aside.execute {
                val d =
                    try {
                        a.packageManager.getApplicationIcon(x.id.substringBefore('#'))
                    } catch (_: Exception) {
                        null
                    }
                view.post {
                    pics[x.id] = d
                    d?.let { paint(l, it) }
                }
            }
        return l
    }

    private fun paint(l: Line, d: Drawable) {
        l.pic.setImageDrawable(d)
        l.badge.visibility = View.INVISIBLE
    }

    private fun choices(x: One) = a.sheet { close ->
        var r = n.rule(x.id)
        fun put(q: Rule) {
            r = q
            n.rule(x.id, q)
            rows.notifyDataSetChanged()
        }
        addView(a.label(x.name, 20f, look.text, true, 2).foreign())
        addView(
            a.group(
                a.toggle("Show on the PC", "", !r.off) { put(r.copy(off = !it)) },
                a.toggle("Keep its words here", "The PC says that ${x.name} has something new, but not what", r.bare) {
                    put(r.copy(bare = it))
                },
                a.toggle("No pop-ups", "It only joins the list on the PC", r.calm) { put(r.copy(calm = it)) },
            ),
            lp(MATCH_PARENT, t = a.dp(14)),
        )
        addView(Btn(a, "Done", kind = Kind.MAIN) { close() }, lp(MATCH_PARENT, t = a.dp(16)))
    }
}
