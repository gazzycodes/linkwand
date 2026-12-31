package com.urujlabs.linkwand.ui

import android.graphics.*
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.urujlabs.linkwand.app.*
import com.urujlabs.linkwand.link.Event

/** What a line in Settings says about one of these. */
fun MainActivity.standing(n: Need): String =
    when (s.allow.state(n)) {
        Is.ON -> if (n == Need.BRAND) "Done, as you said" else "Allowed"
        Is.SOME -> "Only the photos you picked"
        Is.OFF -> if (n == Need.BRAND) "${s.allow.brand?.name} have a switch of their own" else n.off
    }

/** One line per thing the phone may allow, each with its own button while it is off. */
fun MainActivity.standings(list: List<Need>, then: () -> Unit) =
    group(
        *list
            .map { n ->
                val st = s.allow.state(n)
                val on = st == Is.ON
                Line(
                        this,
                        n.icon,
                        if (n == Need.BRAND) "Extra step for this phone" else n.title,
                        standing(n),
                        if (on) look.a else if (look.light) 0xFF8F5A00.toInt() else Look.WARN,
                        if (on) IconView(this, "check", 20f, if (look.light) 0xFF0A7A4B.toInt() else Look.OK)
                        else
                            Btn(
                                this,
                                when {
                                    n == Need.BRAND -> "Show"
                                    st == Is.SOME -> "Change"
                                    else -> "Allow"
                                },
                            ) {
                                allow(n, then)
                            },
                    )
                    .apply { tag = "need:${n.key}" }
            }
            .toTypedArray()
    )

/**
 * Goes through what LinkWand needs, one thing at a time, each with its reason and a way to skip it. What is allowed
 * already never shows up. [only] is for one thing the PC, or a page of this app, asked for.
 */
class SetupPage(a: MainActivity, val only: Need? = null) : Page(a) {
    private val todo: List<Need> = if (only != null) listOf(only) else s.allow.open()
    private var at = 0
    private val steps = Steps(a, todo.size)
    private val box = col(a) { gravity = Gravity.CENTER_HORIZONTAL }

    /**
     * With the phone on its side there is little height: a small picture, and the buttons beside each other. They
     * always stay in view.
     */
    private val low = a.resources.configuration.screenHeightDp < 480
    private val foot =
        LinearLayout(a).apply {
            orientation = if (low) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setPadding(a.dp(22), a.dp(10), a.dp(22), a.dp(if (low) 10 else 16))
        }

    private fun button(b: Btn) {
        val first = foot.childCount == 0
        if (low) {
            b.minimumHeight = a.dp(52)
            b.setPadding(b.paddingLeft, 0, b.paddingRight, 0)
        }
        foot.addView(
            b,
            if (low) lp(0, a.dp(52), 1f, l = if (first) 0 else a.dp(10))
            else lp(MATCH_PARENT, t = if (first) 0 else a.dp(10)),
        )
    }

    private val later =
        Btn(a, "Skip all") {
            todo.drop(at).forEach { s.allow.skip(it) }
            at = todo.size
            paint()
        }
    override val view: View =
        col(a) {
            addView(
                row(a) {
                    setPadding(a.dp(20), a.dp(10), a.dp(12), a.dp(6))
                    addView(steps, lp(0, a.dp(8), 1f, r = a.dp(16)))
                    addView(later)
                },
                lp(MATCH_PARENT),
            )
            addView(
                ScrollView(a).apply {
                    isFillViewport = true
                    isVerticalScrollBarEnabled = false
                    addView(
                        box.apply { setPadding(a.dp(22), a.dp(10), a.dp(22), a.dp(22)) },
                        FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
                    )
                },
                lp(MATCH_PARENT, 0, 1f),
            )
            addView(foot, lp(MATCH_PARENT))
            if (todo.size < 2) {
                steps.visibility = View.INVISIBLE
                later.visibility = View.GONE
            }
        }

    override fun show() {
        pass()
        paint()
    }

    override fun back(): Boolean {
        if (at < todo.size) {
            todo.drop(at).forEach { s.allow.skip(it) }
        }
        return false
    }

    override fun on(e: Event) {}

    /** Skips over what has been allowed in the meantime, for example in the phone's settings. */
    private fun pass() {
        while (at < todo.size && s.allow.state(todo[at]) == Is.ON) at++
    }

    private fun next(skip: Boolean) {
        if (at < todo.size) {
            if (skip) s.allow.skip(todo[at])
            at++
        }
        pass()
        paint(true)
    }

    private fun asked(n: Need) {
        if (todo.getOrNull(at) != n) return paint()
        if (s.allow.state(n) == Is.OFF) next(true)
        else {
            s.allow.tidy()
            view.tapFeel()
            next(false)
        }
    }

    private fun paint(move: Boolean = false) {
        box.removeAllViews()
        foot.removeAllViews()
        steps.at = at
        if (at >= todo.size) end() else ask(todo[at])
        if (move && Fx.level != "off") {
            box.alpha = 0f
            box.translationX = a.dp(24).toFloat()
            box.animate().alpha(1f).translationX(0f).setDuration(200).start()
        }
        box.requestLayout()
    }

    private fun ask(n: Need) {
        val brand = s.allow.brand
        box.addView(
            Halo(a, n.icon),
            lp(a.dp(if (low) 84 else 132), a.dp(if (low) 84 else 132), t = a.dp(if (low) 0 else 18)),
        )
        s.link.now
            ?.takeIf { only != null }
            ?.let { pc ->
                box.addView(
                    a.label("${pc.name} asks for this", 14f, look.a, true).apply { gravity = Gravity.CENTER },
                    lp(MATCH_PARENT, t = a.dp(8)),
                )
            }
        box.addView(
            a.label(n.title, 25f, look.text, true).apply {
                gravity = Gravity.CENTER
                if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
            },
            lp(MATCH_PARENT, t = a.dp(12)),
        )
        box.addView(
            a.label(
                    if (n == Need.BRAND)
                        "${brand?.name} phones close apps by themselves, on top of what Android does. Switch " +
                            "that off for LinkWand, or copies and files may stop arriving after a while."
                    else n.why,
                    16f,
                    look.dim,
                )
                .apply { gravity = Gravity.CENTER },
            lp(MATCH_PARENT, t = a.dp(12)),
        )
        if (n == Need.PHOTOS && Build.VERSION.SDK_INT >= 34)
            box.addView(
                a.label(
                        "Choose Allow all to see everything. With only some photos, the PC shows just those.",
                        14f,
                        look.dim,
                    )
                    .apply { gravity = Gravity.CENTER },
                lp(MATCH_PARENT, t = a.dp(10)),
            )
        if (n == Need.FILES)
            box.addView(
                a.label("On the next page, switch it on for LinkWand and come back.", 14f, look.dim).apply {
                    gravity = Gravity.CENTER
                },
                lp(MATCH_PARENT, t = a.dp(10)),
            )
        if (n == Need.BRAND && brand != null)
            box.addView(
                a.steps(brand.steps).apply {
                    background = shape(look.card, a.dp(18).toFloat(), look.line, a.dp(1))
                    pad(16, 16)
                },
                lp(MATCH_PARENT, t = a.dp(18)),
            )
        // How to get past Android's own guard for apps that came as a file. Shown before it's needed, because its
        // message doesn't say.
        if (n == Need.NOTICES)
            box.addView(
                if (s.allow.shielded)
                    a.steps(
                            listOf(
                                "Tap Allow and switch LinkWand on.",
                                "If Android says \"Restricted setting\" or \"App was denied access\", close that " +
                                    "and come back here.",
                                "Tap App info below, then the three dots at the top, then Allow restricted settings.",
                                "Come back and tap Allow once more.",
                            )
                        )
                        .apply {
                            background = shape(look.card, a.dp(18).toFloat(), look.line, a.dp(1))
                            pad(16, 16)
                        }
                else
                    a.label("On the next page, switch it on for LinkWand and come back.", 14f, look.dim).apply {
                        gravity = Gravity.CENTER
                    },
                lp(MATCH_PARENT, t = a.dp(if (s.allow.shielded) 18 else 10)),
            )
        val own = brand?.page(a) != null
        if (n == Need.BRAND) {
            button(
                Btn(a, "Open settings", "external-link", if (own) Kind.MAIN else Kind.PLAIN, 56) {
                    if (!a.visit(s.allow.pages(n)) { paint() }) a.toast("This phone has no page for that")
                }
            )
            button(
                Btn(a, "I've done it", "check", if (own) Kind.PLAIN else Kind.MAIN, 52) {
                    s.store.set("brand.done", true)
                    next(false)
                }
            )
        } else
            button(
                Btn(a, "Allow", "check", Kind.MAIN, 56) {
                    a.allow(n) {
                        if (n == Need.NOTICES && s.allow.shielded && s.allow.state(n) == Is.OFF) paint() else asked(n)
                    }
                }
            )
        if (n == Need.NOTICES && s.allow.shielded)
            button(Btn(a, "App info", "external-link", tall = 52) { a.visit(listOf(s.allow.own)) { paint() } })
        button(Btn(a, "Not now", tall = 52) { next(true) })
        box.addView(
            a.label("You can change this any time in LinkWand's Settings.", 13f, look.dim).apply {
                gravity = Gravity.CENTER
            },
            lp(MATCH_PARENT, t = a.dp(14)),
        )
    }

    private fun end() {
        later.visibility = View.GONE
        val off = s.allow.off()
        val all = if (only != null) listOf(only) else s.allow.all - Need.MIC
        val good = all.none { it in off }
        box.addView(
            Halo(a, if (good) "check" else "sparkles"),
            lp(a.dp(if (low) 84 else 116), a.dp(if (low) 84 else 116), t = a.dp(if (low) 0 else 12)),
        )
        box.addView(
            a.label(if (good) "All set" else "Ready to use", 25f, look.text, true).apply { gravity = Gravity.CENTER },
            lp(MATCH_PARENT, t = a.dp(10)),
        )
        box.addView(
            a.label(
                    if (good)
                        (if (only != null) "The PC shows it now."
                        else "Your phone and your PC can use everything LinkWand does.")
                    else "What is off can be allowed here, or later in Settings.",
                    16f,
                    look.dim,
                )
                .apply { gravity = Gravity.CENTER },
            lp(MATCH_PARENT, t = a.dp(10)),
        )
        box.addView(
            a.standings(all) {
                s.allow.tidy()
                paint()
            },
            lp(MATCH_PARENT, t = a.dp(20)),
        )
        button(Btn(a, "Done", "", Kind.MAIN, 56) { a.back() })
    }
}

/** How far along: one bar per question. */
class Steps(c: android.content.Context, private val n: Int) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    var at = 0
        set(v) {
            field = v
            contentDescription = if (v < n) "Question ${v + 1} of $n" else "All questions answered"
            invalidate()
        }

    override fun onDraw(c: Canvas) {
        if (n < 1) return
        val g = dp(6).toFloat()
        val w = (width - g * (n - 1)) / n
        val r = height / 2f
        for (i in 0 until n) {
            p.color = if (i < at) look.a else if (i == at) Look.mix(look.a, look.b, .5f) else look.high
            val x = i * (w + g)
            c.drawRoundRect(x, 0f, x + w, height.toFloat(), r, r, p)
        }
    }
}

/** The icon in a soft round light. It stands still. */
class Halo(c: android.content.Context, private val icon: String) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(c: Canvas) {
        val x = width / 2f
        val y = height / 2f
        val r = minOf(x, y)
        val d = context.dp
        p.style = Paint.Style.FILL
        p.shader =
            RadialGradient(
                x,
                y,
                r,
                intArrayOf(Look.fade(look.b, .42f), Look.fade(look.a, .16f), 0),
                floatArrayOf(0f, .62f, 1f),
                Shader.TileMode.CLAMP,
            )
        c.drawCircle(x, y, r, p)
        p.shader = null
        val q = r * .56f
        p.color = look.card
        c.drawCircle(x, y, q, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2 * d
        p.shader = LinearGradient(x - q, y - q, x + q, y + q, look.a, look.b, Shader.TileMode.CLAMP)
        c.drawCircle(x, y, q, p)
        p.shader = null
        p.style = Paint.Style.FILL
        Icons.draw(c, icon, x, y, q * 1.02f, p.apply { color = look.text }, 1.8f)
    }
}
