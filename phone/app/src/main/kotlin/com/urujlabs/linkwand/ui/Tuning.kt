package com.urujlabs.linkwand.ui

import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ScrollView
import com.urujlabs.linkwand.core.*

/**
 * How the pointer feels, changed right where it is used: the trackpad or the round pad stays live beside it, and every
 * change counts at once. Names for those who don't care about the details, sliders for those who do.
 */
class Tuning(
    private val a: MainActivity,
    private val knobs: List<Knob>,
    private val changed: () -> Unit,
    private val done: () -> Unit,
) {
    private val s = a.s
    private val names = Flow(a, 8)
    private val list = col(a)
    private val about = a.label("", 14f, look.dim)
    private val back =
        Btn(a, "Reset", "rotate-ccw", tall = 44) {
            use(Feel.USUAL)
            if (Knob.SCROLL in knobs) s.store.set("natural", true)
            fill()
        }
    val view: View =
        col(a) {
            addView(
                row(a) {
                    addView(
                        a.label("Tune", 18f, look.text, true).apply { isAccessibilityHeading = true },
                        lp(0, WRAP_CONTENT, 1f),
                    )
                    addView(back)
                    addView(Btn(a, "Done", kind = Kind.MAIN, tall = 44) { done() }, lp(WRAP_CONTENT, l = a.dp(8)))
                },
                lp(MATCH_PARENT),
            )
            addView(
                ScrollView(a).apply {
                    addView(
                        col(a) {
                            addView(names, lp(MATCH_PARENT, t = a.dp(8)))
                            addView(about, lp(MATCH_PARENT, l = a.dp(4), t = a.dp(8)))
                            addView(list, lp(MATCH_PARENT, t = a.dp(10), b = a.dp(12)))
                        }
                    )
                },
                lp(MATCH_PARENT, 0, 1f),
            )
        }

    init {
        fill()
    }

    private fun use(f: Feel) {
        for (k in knobs) s.store.set(k.key, f.of(k))
        changed()
    }

    fun fill() {
        list.removeAllViews()
        list.addView(
            a.group(
                *(knobs.map { k ->
                        a.knob(k, s.store.num(k.key)) { v ->
                            s.store.set(k.key, v)
                            changed()
                            paint()
                        }
                    } +
                        if (Knob.SCROLL in knobs)
                            listOf(
                                a.toggle(
                                    "Scroll like a phone",
                                    "The page follows your fingers. Off: like a mouse wheel.",
                                    s.store.on("natural"),
                                ) {
                                    s.store.set("natural", it)
                                    changed()
                                    paint()
                                }
                            )
                        else emptyList())
                    .toTypedArray()
            )
        )
        paint()
    }

    private fun paint() {
        val now = Feel.now(knobs) { s.store.num(it.key) }
        names.removeAllViews()
        for (f in Feel.entries) names.addView(
            Btn(a, f.title, tall = 44) {
                    a.window.decorView.tapFeel()
                    use(f)
                    fill()
                }
                .apply {
                    val on = f == now
                    background = a.touch(if (on) look.a else look.high, a.dp(14).toFloat(), if (on) 0 else look.line)
                    text.setTextColor(if (on) look.on else look.text)
                    isSelected = on
                    contentDescription = "${f.title}: ${f.why(knobs)}"
                }
        )
        about.text = now?.why(knobs) ?: "Your own mix"
        back.isEnabled = now != Feel.USUAL || (Knob.SCROLL in knobs && !s.store.on("natural"))
        back.alpha = if (back.isEnabled) 1f else .45f
    }
}

/** A slider with its reason in plain words and a word at each end. */
fun MainActivity.knob(k: Knob, v: Float, set: (Float) -> Unit) =
    slider(k.title, v, k.lo, k.hi, k.why, k.less to k.more, set)
