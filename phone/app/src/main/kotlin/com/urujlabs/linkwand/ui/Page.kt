package com.urujlabs.linkwand.ui

import android.graphics.Color
import android.os.Build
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
