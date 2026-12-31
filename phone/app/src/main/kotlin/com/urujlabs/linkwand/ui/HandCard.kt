package com.urujlabs.linkwand.ui

import android.annotation.SuppressLint
import android.graphics.*
import android.hardware.*
import android.net.Uri
import android.text.*
import android.view.*
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import com.urujlabs.linkwand.app.*
import com.urujlabs.linkwand.core.*
import com.urujlabs.linkwand.link.*
import kotlin.math.*

/** What waits in the hand: swipe it up, or use its button. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class HandCard(a: MainActivity, private val go: (Uri?) -> Unit) : LinearLayout(a) {
    var ref: Uri? = null
    private val pic =
        ImageView(a).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = shape(look.high, a.dp(11).toFloat())
            clipToOutline = true
        }
    private val t = a.label("", 15f, look.text, true, 2).foreign()
    private val d = a.label("", 13f, look.dim, false, 2)
    private var y0 = 0f
    private var t0 = 0L

    init {
        gravity = Gravity.CENTER_VERTICAL
        background = a.touch(look.card, a.dp(18).toFloat(), look.line)
        pad(9, 8)
        isClickable = true
        isFocusable = true
        addView(pic, lp(a.dp(48), a.dp(48), r = a.dp(10)))
        addView(
            col(a) {
                addView(t)
                addView(d, lp(MATCH_PARENT, t = a.dp(3)))
            },
            lp(0, WRAP_CONTENT, 1f),
        )
        addView(a.square("send", "Throw it at the PC", 48) { go(ref) })
    }

    fun load(b: Bitmap?, name: String, say: String) {
        pic.setImageBitmap(b)
        t.text = name
        d.text = say
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == 0) {
            y0 = e.rawY
            t0 = e.eventTime
        }
        return e.actionMasked == 2 && y0 - e.rawY > dp(12)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            0 -> {
                y0 = e.rawY
                t0 = e.eventTime
            }
            2 -> {
                val u = min(0f, e.rawY - y0)
                if (u < -dp(8)) {
                    parent.requestDisallowInterceptTouchEvent(true)
                    isPressed = false
                    cancelLongPress()
                    translationY = u
                }
            }
            1,
            3 -> {
                val u = e.rawY - y0
                val v = u / max(1, e.eventTime - t0)
                if (e.actionMasked == 1 && (u < -dp(90) || u < -dp(40) && v < -.5f * context.dp)) {
                    animate()
                        .translationY(-dp(620).toFloat())
                        .scaleX(.25f)
                        .scaleY(.25f)
                        .alpha(0f)
                        .setDuration(260)
                        .withEndAction {
                            translationY = dp(90).toFloat()
                            scaleX = 1f
                            scaleY = 1f
                            animate().translationY(0f).alpha(1f).setDuration(200).start()
                        }
                        .start()
                    go(ref)
                    return true
                }
                if (translationY != 0f) {
                    animate().translationY(0f).setDuration(160).start()
                    return true
                }
            }
        }
        return super.onTouchEvent(e)
    }
}
