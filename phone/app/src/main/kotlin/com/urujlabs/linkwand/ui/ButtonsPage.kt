package com.urujlabs.linkwand.ui

import android.graphics.*
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import com.urujlabs.linkwand.core.*
import com.urujlabs.linkwand.link.*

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
