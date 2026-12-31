package com.urujlabs.linkwand.ui

import android.content.ClipDescription
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.view.DragEvent
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import com.urujlabs.linkwand.core.*

/** Things dragged onto LinkWand from another app, side by side with it: files go to the PC, and so do words. */
class Drop(private val a: MainActivity, private val frame: FrameLayout) : View.OnDragListener {
    private var over: Over? = null

    /** The folder on the PC that is open right now, when things may be put there. */
    private val here: String?
        get() = (a.now as? BrowsePage)?.open

    override fun onDrag(v: View, e: DragEvent): Boolean {
        when (e.action) {
            DragEvent.ACTION_DRAG_STARTED -> {
                if (e.localState != null || e.clipDescription == null || a.s.pcs().isEmpty()) return false
                show(e.clipDescription)
            }
            DragEvent.ACTION_DRAG_ENTERED -> {
                over?.lit = true
                frame.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            DragEvent.ACTION_DRAG_EXITED -> over?.lit = false
            DragEvent.ACTION_DROP -> {
                gone()
                take(e)
                return true
            }
            DragEvent.ACTION_DRAG_ENDED -> gone()
        }
        return true
    }

    private fun show(d: ClipDescription) {
        gone()
        val words =
            (0 until d.mimeTypeCount).all {
                d.getMimeType(it).startsWith("text/") && d.getMimeType(it) != ClipDescription.MIMETYPE_TEXT_URILIST
            } && d.label?.toString()?.contains('.') != true
        val pc = a.s.link.now?.name ?: a.s.pcs().first().name
        val f = here?.trimEnd('\\', '/')?.substringAfterLast('\\')?.substringAfterLast('/')
        over =
            Over(
                    a,
                    if (words) "Drop to copy it to your PC" else "Drop to send",
                    if (words) pc else if (f.isNullOrEmpty()) "to $pc" else "into $f on $pc",
                )
                .also {
                    frame.addView(it, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                    if (Fx.level != "off") {
                        it.alpha = 0f
                        it.animate().alpha(1f).setDuration(140).start()
                    }
                }
    }

    private fun gone() {
        over?.let { frame.removeView(it) }
        over = null
    }

    private fun take(e: DragEvent) {
        val d = e.clipData ?: return
        val items = (0 until d.itemCount).map { d.getItemAt(it) }
        val files = items.mapNotNull { it.uri }.filter { it.scheme == "content" || it.scheme == "file" }
        if (files.isNotEmpty()) {
            if (d.description.hasMimeType("vnd.android.document/directory"))
                return a.toast(
                    "Android gives only single files this way. For a folder, tap Send a folder on the first page"
                )
            // Reading them is allowed for as long as this screen lives, which is what sending needs.
            a.requestDragAndDropPermissions(e)
            val to = here
            a.s.send(files, to = to) { m ->
                a.toast(
                    if (m == null) "That couldn't be read"
                    else if (a.s.link.now == null) "It goes over when your PC is back"
                    else "Sending ${if (files.size == 1) "it" else "${files.size} files"}"
                )
                (a.now as? BrowsePage)?.came(m)
            }
        } else {
            val t = items.mapNotNull { it.uri?.toString() ?: it.text?.toString() }.joinToString("\n")
            if (t.isNotBlank())
                a.toast(
                    if (a.s.sendText(t, true)) "Copied to your PC. Paste it there" else "Your PC isn't here right now"
                )
        }
        frame.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    /** What lies over the page while something hangs in the air. */
    class Over(a: MainActivity, what: String, where: String) : FrameLayout(a) {
        private val p =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = a.dp(2).toFloat()
                pathEffect = DashPathEffect(floatArrayOf(a.dp(12).toFloat(), a.dp(8).toFloat()), 0f)
            }
        private val m = a.dp(14).toFloat()
        private val r = a.dp(26).toFloat()
        private val words: View
        var lit = false
            set(v) {
                if (v != field) {
                    field = v
                    words
                        .animate()
                        .scaleX(if (v) 1.06f else 1f)
                        .scaleY(if (v) 1.06f else 1f)
                        .setDuration(if (Fx.level == "off") 0 else 160)
                        .start()
                    invalidate()
                }
            }

        init {
            setBackgroundColor(Look.fade(look.bg, .9f))
            isClickable = false
            setWillNotDraw(false)
            words =
                col(a) {
                    gravity = Gravity.CENTER
                    addView(IconView(a, "send", 40f, look.a), lp(MATCH_PARENT))
                    addView(
                        a.label(what, 22f, look.text, true).apply { gravity = Gravity.CENTER },
                        lp(MATCH_PARENT, t = a.dp(14)),
                    )
                    addView(
                        a.label(where, 15f, look.dim, false, 2).foreign().apply { gravity = Gravity.CENTER },
                        lp(MATCH_PARENT, t = a.dp(6)),
                    )
                }
            addView(
                words,
                LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER).apply { setMargins(a.dp(36), 0, a.dp(36), 0) },
            )
            contentDescription = "$what $where"
        }

        override fun onDraw(c: Canvas) {
            p.color = if (lit) look.a else look.dim
            c.drawRoundRect(m, m, width - m, height - m, r, r, p)
        }
    }
}
