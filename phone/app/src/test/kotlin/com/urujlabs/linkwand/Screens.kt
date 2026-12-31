package com.urujlabs.linkwand

import android.view.View
import com.urujlabs.linkwand.link.obj
import com.urujlabs.linkwand.ui.*
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws screens of the real app, with the PC side running next to it where a test needs one. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(manifest = Config.NONE, sdk = [35], qualifiers = "w393dp-h873dp-440dpi")
abstract class Screens {
    protected fun shot(a: MainActivity, n: String) = Rig.shoot(a.window.decorView, n)

    protected fun tap(a: MainActivity, t: String) {
        Rig.find(a.window.decorView, t).performClick()
        Rig.idle(300)
    }

    @Before fun fresh() = Rig.fresh()

    /** Puts the webcam into a state by hand. The real camera and video chip are tried on real Androids. */
    protected fun webcam(phase: String, more: org.json.JSONObject = obj()) {
        val w = Rig.s.webcam
        fun put(name: String, v: Any?) = w.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(w, v)
        val looks = JSONArray()
        for ((id, name) in
            listOf(
                "plain" to "Just you",
                "soft" to "Soft blur",
                "studio" to "Studio",
                "aurora" to "Aurora",
                "noir" to "Noir",
            )) looks.put(obj("id" to id, "name" to name))
        val now =
            obj(
                "scene" to "face",
                "look" to "soft",
                "looks" to looks,
                "lines" to 1080,
                "tilt" to true,
                "cover" to true,
                "watching" to JSONArray(listOf("Zoom")),
                "mic" to obj("on" to false, "to" to "CABLE Output (VB-Audio Virtual Cable)"),
            )
        for (k in more.keys()) now.put(k, more.get(k))
        put("phase", com.urujlabs.linkwand.webcam.Webcam.Phase.valueOf(phase))
        put("pc", now)
        // Upright, near and with nothing else set: that shows a little more than the picture is wide.
        put("listens", more.optJSONObject("mic")?.optBoolean("on") == true)
        put("heard", more.optJSONObject("mic")?.optBoolean("on") == true)
        put("outline", if (phase == "LIVE") floatArrayOf(0.5f, 0.47f, 0.8f, 0.34f) else null)
        put("trouble", if (phase == "WAITING") "Waiting for your PC" else "")
        java.io.File("/tmp/webcam-look.jpg").takeIf { it.exists() }?.let { put("result", it.readBytes()) }
    }

    protected fun shotPad(v: View) {
        Rig.idle(60)
    }
}
