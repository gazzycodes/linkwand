package com.urujlabs.linkwand

import android.content.*
import android.graphics.*
import android.os.*
import org.json.*

// Settings, and the icon on the home screen.

fun Hands.settings() {
    open()
    tap("Settings")
    check("settings open", sees("What this phone allows"))
    shot("50-settings")
    reach("Ember")
    tap("Ember")
    SystemClock.sleep(900)
    shot("51-ember")
    reach("Aurora")
    tap("Aurora")
    SystemClock.sleep(700)
    reach("Calm")
    tap("Off")
    SystemClock.sleep(400)
    back()
    SystemClock.sleep(500)
    shot("52-no-effects")
    tap("Settings")
    reach("Calm")
    tap("Full")
    back()
    tap("Guide")
    shot("53-guide")
    back()
}

fun Hands.ownIcon() {
    // Where people find it: in Android's own list of all apps, under its new name.
    sh("input keyevent 3")
    SystemClock.sleep(1500)
    val m = targetContext.resources.displayMetrics
    val there =
        until(20000) {
            if (find("LinkWand") == null) {
                sh(
                    "input swipe ${m.widthPixels / 2} ${m.heightPixels * 85 / 100} ${m.widthPixels / 2} " +
                        "${m.heightPixels / 5} 250"
                )
                SystemClock.sleep(1800)
            }
            find("LinkWand") != null
        }
    check("it stands in the list of apps", there, texts().takeLast(12))
    shot("70-icon")
    find("LinkWand")?.let { n -> touch(box(n).exactCenterX(), box(n).exactCenterY()) }
    check("a tap there opens it", there && sees("Copy to PC", ms = 12000), texts().takeLast(6))
}
