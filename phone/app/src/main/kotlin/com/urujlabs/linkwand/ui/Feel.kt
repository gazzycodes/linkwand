package com.urujlabs.linkwand.ui

import android.graphics.*
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.*
import com.urujlabs.linkwand.core.Magnet

fun View.tapFeel() {
    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
}

/** Something new is held: a light tick. It is held firmly: a clear one. It was taken: one that says so. */
fun View.magnetFeel(f: Magnet.Feel) {
    performHapticFeedback(
        when (f) {
            Magnet.Feel.NEW -> HapticFeedbackConstants.CLOCK_TICK
            Magnet.Feel.FIRM -> HapticFeedbackConstants.CONTEXT_CLICK
            else -> return
        }
    )
}

fun View.takenFeel() {
    performHapticFeedback(
        if (android.os.Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM
        else HapticFeedbackConstants.LONG_PRESS
    )
}
