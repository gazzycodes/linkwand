package com.urujlabs.linkwand.ui

import android.content.Intent
import android.graphics.*
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout
import com.urujlabs.linkwand.app.*
import com.urujlabs.linkwand.link.*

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
