package com.urujlabs.linkwand

import android.app.Activity
import android.os.Build
import android.os.Bundle

/**
 * Uses the app the way a person does, on a real Android: reads what is on screen, touches it with fingers, and looks at
 * what arrived on the other side. The PC side runs on the machine around the emulator, without Windows (fake_pc).
 *
 * The steps build on each other, from pairing to parting, so they keep this order. `only` runs those whose name has the
 * given word in it.
 */
class E2e : Hands() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        only = b?.getString("only") ?: ""
        start()
    }

    override fun onStart() {
        ui = getUiAutomation()
        ui.serviceInfo =
            ui.serviceInfo.apply {
                flags =
                    flags or
                        android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                        android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
        say("Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT})")
        try {
            all()
        } catch (t: Throwable) {
            bad++
            say("  FAIL  $t")
        }
        say("$good passed, $bad failed")
        if (bad == 0) say("ALL GOOD")
        finish(if (bad == 0) Activity.RESULT_OK else 1, Bundle())
    }

    private fun all() {
        step("Pairing") { pairing() }
        step("Clipboard") { clipboard() }
        step("Shared by another app") { sharedByAnotherApp() }
        step("Very long copies") { veryLongCopies() }
        step("Switching the clipboard") { switchingTheClipboard() }
        step("Files") { files() }
        step("Folders") { folders() }
        step("Whole folders") { wholeFolders() }
        step("Control") { control() }
        step("Setting off") { settingOff() }
        step("Tuning") { tuning() }
        step("Browsing") { browsing() }
        step("Albums") { albums() }
        step("Point to grab") { pointToGrab() }
        step("Tuning the aim") { tuningTheAim() }
        step("Webcam") { webcam() }
        step("Ring") { ring() }
        step("Notifications on the PC") { notifications() }
        step("Swiping the notification away") { swipingAway() }
        step("Asleep") { asleep() }
        step("Losing Wi-Fi") { losingWifi() }
        step("Resting") { resting() }
        step("Settings") { settings() }
        step("Own icon") { ownIcon() }
        step("Unpairing") { unpairing() }
        step("Scanner") { scanner() }
    }
}
