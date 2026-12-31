package com.urujlabs.linkwand.webcam

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.hardware.camera2.CameraCharacteristics.*
import android.hardware.camera2.params.MeteringRectangle
import android.media.MediaCodec
import android.os.Build
import android.os.Handler
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import com.urujlabs.linkwand.core.Sizes
import com.urujlabs.linkwand.link.obj
import kotlin.math.abs
import kotlin.math.atan
import org.json.JSONArray
import org.json.JSONObject

/** One of the phone's cameras, and what it can do. */
class Glass(m: CameraManager, val id: String) {
    val about: CameraCharacteristics = m.getCameraCharacteristics(id)
    val front = about.get(LENS_FACING) == LENS_FACING_FRONT
    val sensor = about.get(SENSOR_ORIENTATION) ?: 90
    val torch = about.get(FLASH_INFO_AVAILABLE) == true

    /** Whether it can focus at all. Many front cameras are sharp everywhere and can't. */
    val focuses = about.get(CONTROL_AF_AVAILABLE_MODES)?.any { it != CameraMetadata.CONTROL_AF_MODE_OFF } == true
    val area: Rect = about.get(SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: Rect()

    /** How wide it sees, in degrees. */
    val wide: Double = run {
        val focal = about.get(LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull()?.toDouble() ?: 4.0
        val across = about.get(SENSOR_INFO_PHYSICAL_SIZE)?.width?.toDouble() ?: 5.6
        Math.toDegrees(2 * atan(across / (2 * focal)))
    }
    private val ratios: Range<Float>? = if (Build.VERSION.SDK_INT >= 30) about.get(CONTROL_ZOOM_RATIO_RANGE) else null
    val least = ratios?.lower ?: 1f

    /** More than this only makes the pixels larger. */
    val most = minOf(ratios?.upper ?: about.get(SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f, 10f)
    var name = ""

    /** The size to film in: the best one for how the phone stands that the video chip can keep up with. */
    fun size(lines: Int, upright: Boolean): Size {
        val map = about.get(SCALER_STREAM_CONFIGURATION_MAP)!!
        val both =
            map.getOutputSizes(MediaCodec::class.java)
                .toSet()
                .intersect(map.getOutputSizes(SurfaceTexture::class.java).toSet())
        val sensor = if (area.height() > 0) area.width().toFloat() / area.height() else 4f / 3
        val order =
            Sizes.order(both.map { it.width to it.height }, lines, upright, sensor).map { Size(it.first, it.second) }
        return order.firstOrNull { Encoder.can(it, 30) }
            ?: order.lastOrNull()
            ?: both.minByOrNull { abs(it.width - 1280) }
            ?: Size(1280, 720)
    }

    /** Thirty pictures a second, or a little less in the dark, where slower means brighter. */
    fun pace(): Range<Int>? {
        val all = about.get(CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: return null
        val thirty = all.filter { it.upper == 30 }
        return thirty.filter { it.lower in 20..24 }.minByOrNull { it.lower }
            ?: thirty.filter { it.lower >= 15 }.minByOrNull { it.lower }
            ?: thirty.maxByOrNull { it.lower }
            ?: all.filter { it.upper <= 30 }.maxByOrNull { it.upper }
    }

    companion object {
        fun all(c: Context): List<Glass> {
            val m = c.getSystemService(CameraManager::class.java)
            val glasses =
                try {
                    m.cameraIdList.mapNotNull { usable(m, it) }
                } catch (_: Exception) {
                    emptyList()
                }
            for (front in listOf(false, true)) name(
                glasses.filter { it.front == front },
                if (front) "Front" else "Back",
            )
            return glasses.sortedBy { it.front }
        }

        private fun usable(m: CameraManager, id: String): Glass? =
            try {
                val can = m.getCameraCharacteristics(id).get(REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
                Glass(m, id).takeIf { REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE in can }
            } catch (_: Exception) {
                null
            }

        /** The first is the usual one. The others are named by how wide they see compared to it. */
        private fun name(glasses: List<Glass>, side: String) {
            val usual = glasses.firstOrNull() ?: return
            usual.name = side
            for ((i, g) in glasses.withIndex().drop(1)) {
                val kind =
                    if (g.wide > usual.wide * 1.15) "wide" else if (g.wide < usual.wide * 0.85) "close" else "${i + 1}"
                g.name = "$side $kind"
            }
        }
    }
}

/**
 * The camera itself. It draws on the screen, on the encoder, on both or on neither, and only while [open]. Everything
 * here runs on one thread, the handler's.
 */
class Lens(private val c: Context, private val h: Handler, private val broke: (String) -> Unit) {
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var opening = false
    var glass: Glass? = null
        private set

    private var screen: Surface? = null
    private var video: Surface? = null
    private var filming = true
    var zoom = 1f
        private set

    var torch = false
        private set

    var locked = false
        private set

    /** The camera itself says that its light stands still. */
    @Volatile
    var holds = false
        private set

    /** What is asked of the camera right now. After a new start it first has to find the light it should keep. */
    private var holding = false
    private var spot: MeteringRectangle? = null

    /** Counts the openings, so that late news from an earlier one is told apart. */
    private var turn = 0
    private var revived = -REVIVES

    /** Uses this camera, and draws on these. Null means not there. */
    @SuppressLint("MissingPermission")
    fun open(g: Glass, screen: Surface?, video: Surface?) {
        val same = glass?.id == g.id
        this.screen = screen
        this.video = video
        if (same && device != null) return join()
        // On its way already. It joins with these surfaces once it is there. Asking twice would take it from ourselves.
        if (same && opening) return
        close()
        if (!same) {
            zoom = 1f.coerceIn(g.least, g.most)
            torch = false
            locked = false
            spot = null
        }
        glass = g
        opening = true
        val mine = ++turn
        try {
            c.getSystemService(CameraManager::class.java)
                .openCamera(
                    g.id,
                    object : CameraDevice.StateCallback() {
                        override fun onOpened(d: CameraDevice) {
                            if (mine == turn && opening) {
                                opening = false
                                device = d
                                join()
                            } else d.close()
                        }

                        override fun onDisconnected(d: CameraDevice) = lost(d, mine, "Another app took the camera")

                        override fun onError(d: CameraDevice, e: Int) =
                            when (e) {
                                ERROR_CAMERA_DISABLED -> lost(d, mine, "The phone doesn't allow the camera right now")
                                ERROR_CAMERA_DEVICE,
                                ERROR_CAMERA_SERVICE -> stuck(d, mine)
                                else -> lost(d, mine, "The camera stopped working")
                            }
                    },
                    h,
                )
        } catch (_: SecurityException) {
            close()
            broke("LinkWand may not use the camera")
        } catch (_: Exception) {
            close()
            broke("The camera didn't start")
        }
    }

    private fun lost(d: CameraDevice, whose: Int, why: String) {
        d.close()
        if (whose != turn) return
        close()
        broke(why)
    }

    /**
     * The camera itself gave up, which some do when what they draw on changes. Opened anew it mostly works, so that's
     * tried once.
     */
    private fun stuck(d: CameraDevice, whose: Int) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (whose != turn || now - revived < REVIVES) return lost(d, whose, "The camera stopped working")
        Log.w("linkwand", "camera ${d.id} gave up, and is opened anew")
        revived = now
        close()
        val mine = turn
        h.postDelayed({ if (mine == turn) glass?.let { open(it, screen, video) } }, 500)
    }

    /** Joins the camera with where it draws. */
    @Suppress("DEPRECATION")
    private fun join() {
        val d = device ?: return
        val to = drawn()
        session = null
        if (to.isEmpty()) return
        try {
            d.createCaptureSession(
                to,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        Log.i("linkwand", "camera ${d.id} draws on ${to.size}")
                        if (device === d && to == drawn()) {
                            session = s
                            settle()
                        }
                    }

                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        if (device === d && to == drawn()) broke("The camera didn't start")
                    }
                },
                h,
            )
        } catch (_: Exception) {
            // A surface went away in this very moment. Whoever took it calls again.
        }
    }

    private fun drawn() = listOfNotNull(screen, video).filter { it.isValid }

    /** While nobody looks the video chip gets nothing, which saves most of the battery. */
    fun film(on: Boolean) {
        if (filming != on) {
            filming = on
            push()
        }
    }

    fun zoom(z: Float) {
        val g = glass ?: return
        zoom = z.coerceIn(g.least, g.most)
        push()
    }

    fun torch(on: Boolean) {
        torch = on && glass?.torch == true
        if (locked) settle() else push()
    }

    fun lock(on: Boolean) {
        locked = on
        hold(on)
    }

    private fun hold(on: Boolean) {
        holding = on
        push(if (on) CameraMetadata.CONTROL_AF_TRIGGER_START else CameraMetadata.CONTROL_AF_TRIGGER_CANCEL)
    }

    /** Something changed that light and focus depend on. They find their place, and then stay there again. */
    private fun settle() {
        val here = session
        holding = false
        push(if (locked) CameraMetadata.CONTROL_AF_TRIGGER_CANCEL else null)
        if (locked) h.postDelayed({ if (locked && !holding && session === here) hold(true) }, SETTLES)
    }

    /** Focus and light follow this place, from 0 to 1 in the sensor's own directions. */
    fun look(x: Float, y: Float) {
        val a = glass?.area ?: return
        val w = a.width() / 6
        val q = a.height() / 6
        val left = (a.width() * x - w / 2).toInt().coerceIn(0, a.width() - w)
        val top = (a.height() * y - q / 2).toInt().coerceIn(0, a.height() - q)
        spot = MeteringRectangle(left, top, w, q, MeteringRectangle.METERING_WEIGHT_MAX - 1)
        locked = false
        hold(false)
    }

    private fun push(focus: Int? = null) {
        val d = device ?: return
        val s = session ?: return
        val g = glass ?: return
        val to = listOfNotNull(screen, video.takeIf { filming }).filter { it.isValid }
        try {
            if (to.isEmpty()) return s.stopRepeating()
            val r = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
            to.forEach { r.addTarget(it) }
            wish(r, g)
            if (focus != null) {
                r.set(CaptureRequest.CONTROL_AF_TRIGGER, focus)
                s.capture(r.build(), null, h)
                r.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE)
            }
            s.setRepeatingRequest(r.build(), Losses(), h)
        } catch (_: Exception) {
            // The camera or a surface is going away. Closing or joining again follows.
        }
    }

    /** Writes down once per request when a picture doesn't get to where it is drawn. */
    private inner class Losses : CameraCaptureSession.CaptureCallback() {
        private var said = false

        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, t: TotalCaptureResult) {
            val now = t.get(CaptureResult.CONTROL_AE_STATE) == CameraMetadata.CONTROL_AE_STATE_LOCKED
            // Late news from a session that is over.
            if (s !== session || now == holds) return
            holds = now
            val time = t.get(CaptureResult.SENSOR_EXPOSURE_TIME)
            val focus = t.get(CaptureResult.CONTROL_AF_STATE)
            val what = if (now) "holds its light at $time ns, focus $focus" else "lets its light move"
            Log.i("linkwand", "camera ${glass?.id} $what")
        }

        override fun onCaptureBufferLost(s: CameraCaptureSession, r: CaptureRequest, to: Surface, n: Long) =
            say("lost picture $n for ${if (to == video) "the video chip" else "the screen"}")

        override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, f: CaptureFailure) =
            say("failed at picture ${f.frameNumber}, reason ${f.reason}")

        private fun say(what: String) {
            if (!said) Log.w("linkwand", "camera ${glass?.id} $what")
            said = true
        }
    }

    private fun wish(r: CaptureRequest.Builder, g: Glass) {
        val can = { key: CameraCharacteristics.Key<IntArray>, v: Int -> g.about.get(key)?.contains(v) == true }
        if (can(CONTROL_AF_AVAILABLE_MODES, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO))
            r.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
        g.pace()?.let { r.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
        // It stands still, so steadying would only cut off the edges.
        r.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        r.set(CaptureRequest.CONTROL_AE_LOCK, holding)
        r.set(CaptureRequest.CONTROL_AWB_LOCK, holding)
        if (g.torch)
            r.set(
                CaptureRequest.FLASH_MODE,
                if (torch) CameraMetadata.FLASH_MODE_TORCH else CameraMetadata.FLASH_MODE_OFF,
            )
        spot?.let {
            if ((g.about.get(CONTROL_MAX_REGIONS_AF) ?: 0) > 0) r.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(it))
            if ((g.about.get(CONTROL_MAX_REGIONS_AE) ?: 0) > 0) r.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(it))
        }
        if (Build.VERSION.SDK_INT >= 30) {
            r.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
        } else {
            val a = g.area
            val w = (a.width() / zoom / 2).toInt()
            val q = (a.height() / zoom / 2).toInt()
            r.set(
                CaptureRequest.SCALER_CROP_REGION,
                Rect(a.centerX() - w, a.centerY() - q, a.centerX() + w, a.centerY() + q),
            )
        }
    }

    fun close() {
        turn++
        opening = false
        try {
            session?.close()
        } catch (_: Exception) {}
        device?.let { d ->
            val began = android.os.SystemClock.elapsedRealtime()
            try {
                d.close()
            } catch (_: Exception) {}
            Log.i("linkwand", "camera ${d.id} closed in ${android.os.SystemClock.elapsedRealtime() - began} ms")
        }
        session = null
        device = null
        holds = false
    }

    fun json(all: List<Glass>): JSONObject {
        val g = glass ?: return JSONObject()
        val lenses = JSONArray(all.map { obj("id" to it.id, "name" to it.name) })
        return obj(
            "lens" to g.id,
            "front" to g.front,
            "lenses" to lenses,
            "zoom" to zoom,
            "least" to g.least,
            "most" to g.most,
            "can_torch" to g.torch,
            "torch" to torch,
            "locked" to locked,
            "focuses" to g.focuses,
        )
    }

    private companion object {
        /** So long light and focus need to find their place, in milliseconds. */
        const val SETTLES = 1200L

        /** A camera that gives up again within this time really doesn't work, in milliseconds. */
        const val REVIVES = 20_000L
    }
}
