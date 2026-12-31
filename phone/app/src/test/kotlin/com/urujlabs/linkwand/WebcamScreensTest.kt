package com.urujlabs.linkwand

import android.Manifest
import com.urujlabs.linkwand.link.obj
import com.urujlabs.linkwand.ui.*
import org.json.JSONArray
import org.junit.*
import org.robolectric.annotation.Config

/** The Webcam page in all its states. */
class WebcamScreensTest : Screens() {
    private fun webcamPages(n: String) {
        val cameras =
            org.robolectric.Shadows.shadowOf(
                Rig.app.getSystemService(android.hardware.camera2.CameraManager::class.java)
            )
        for ((id, front) in listOf("0" to false, "1" to true)) {
            val c = org.robolectric.shadows.ShadowCameraCharacteristics.newCameraCharacteristics()
            org.robolectric.Shadows.shadowOf(c).apply {
                set(android.hardware.camera2.CameraCharacteristics.LENS_FACING, if (front) 0 else 1)
                set(android.hardware.camera2.CameraCharacteristics.SENSOR_ORIENTATION, if (front) 270 else 90)
                set(android.hardware.camera2.CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM, 8f)
                set(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE, !front)
                set(android.hardware.camera2.CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES, intArrayOf(0))
                val sizes =
                    org.robolectric.shadows.StreamConfigurationMapBuilder.newBuilder()
                        .addOutputSize(34, android.util.Size(1920, 1080))
                        .addOutputSize(34, android.util.Size(1440, 1080))
                set(android.hardware.camera2.CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP, sizes.build())
            }
            cameras.addCamera(id, c)
        }
        val a = Rig.open(Manifest.permission.CAMERA)
        Rig.pair()
        a.back()
        shot(a, "$n-home")
        tap(a, "Webcam")
        shot(a, "$n-first")
        val scroll = Rig.all(a.now!!.view).filterIsInstance<android.widget.ScrollView>().first()
        Rig.shoot(scroll.getChildAt(0), "$n-first-all", h = 0)
        tap(a, "Got it")
        for ((name, phase, more) in
            listOf(
                Triple("live", "LIVE", obj()),
                Triple("desk", "LIVE", obj("scene" to "desk")),
                Triple("mic", "LIVE", obj("mic" to obj("on" to true, "to" to "CABLE Output (VB-Audio Virtual Cable)"))),
                Triple("ready", "RESTING", obj("watching" to JSONArray())),
                Triple("waiting", "WAITING", obj()),
            )) {
            webcam(phase, more)
            a.now!!.show()
            Rig.idle(300)
            shot(a, "$n-$name")
            if (name == "live") {
                Rig.shoot(scroll.getChildAt(0), "$n-live-all", h = 0)
                tap(a, "Show what others see")
                webcam(phase, more)
                Rig.idle(1200)
                shot(a, "$n-peek")
                tap(a, "Rest the screen")
                shot(a, "$n-dark")
                Rig.find(a.window.decorView, "The camera is live. Touch to wake the screen.").performClick()
                Rig.idle(300)
            }
        }
        webcam("LIVE", obj("mic" to obj("on" to false)))
        a.now!!.show()
        Rig.idle(300)
        tap(a, "Use this phone's microphone")
        Rig.until { org.robolectric.shadows.ShadowDialog.getLatestDialog()?.isShowing == true }
        Rig.idle(300)
        val cable = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        Rig.shoot(cable.window!!.decorView, "$n-cable")
        cable.dismiss()
        webcam("OFF")
        tap(a, "How it works")
        shot(a, "$n-help")
    }

    @Test fun webcam() = webcamPages("95")

    @Test @Config(qualifiers = "w360dp-h640dp-320dpi", fontScale = 1.3f) fun smallWebcam() = webcamPages("96-small")

    @Test @Config(qualifiers = "w873dp-h393dp-land-440dpi") fun sideWebcam() = webcamPages("97-side")
}
