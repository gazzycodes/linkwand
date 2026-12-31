package com.urujlabs.linkwand.ui

import android.annotation.SuppressLint
import android.graphics.*
import android.hardware.camera2.*
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Range
import android.util.Size
import android.view.Surface
import android.view.TextureView
import com.urujlabs.linkwand.core.Warp
import kotlin.math.abs
import kotlin.math.max

/**
 * The back camera: a live picture on screen, and the brightness of each frame for whoever wants to read it. It runs
 * only between [open] and [close]. The app holds the screen in its natural direction while it's open, so only the
 * sensor's own turn matters.
 */
@SuppressLint("ViewConstructor")
class Cam(
    private val a: MainActivity,
    private val fail: (String) -> Unit,
    private val frame: (y: ByteArray, w: Int, h: Int, stride: Int) -> Unit,
) : TextureView(a), TextureView.SurfaceTextureListener {
    /**
     * One thread for the camera, for as long as the app lives. So closing and opening always happen in the order they
     * were asked for.
     */
    private val h
        get() = hand

    private companion object {
        val hand by lazy { Handler(HandlerThread("cam").apply { start() }.looper) }
    }

    private var dev: CameraDevice? = null
    private var ses: CameraCaptureSession? = null
    private var req: CaptureRequest.Builder? = null
    private var reader: ImageReader? = null

    /** Whether the camera should run. Losing the surface for a moment doesn't change that, only [close] does. */
    @Volatile private var want = false
    /** Counts the starts, so that a late answer to an earlier one is told apart. */
    private var turnNo = 0
    private var opening = false
    @Volatile private var last = 0L
    /** How long no picture has come, in milliseconds. */
    val quiet
        get() = if (want) SystemClock.uptimeMillis() - last else 0

    private var turn = 90
    private var size = Size(1280, 960)
    private var maxZoom = 1f
    private var full = Rect()
    private var buf = ByteArray(0)
    var zoom = 1f
        set(v) {
            val z = v.coerceIn(1f, max(1f, maxZoom))
            if (abs(z - field) < .01f) return
            field = z
            h.post { push() }
        }

    val most
        get() = maxZoom

    /** From the frame's own pixels to this view. */
    @Volatile
    var toView: Warp? = null
        private set

    init {
        surfaceTextureListener = this
    }

    fun open() {
        if (want) return
        want = true
        last = SystemClock.uptimeMillis()
        h.post { start() }
    }

    fun close() {
        want = false
        h.post { stop() }
    }

    /** Once more from the beginning, when no pictures come. */
    fun again() {
        h.post {
            stop()
            start()
        }
    }

    fun why() = "want $want opening $opening dev ${dev != null} ses ${ses != null} no $turnNo last ${SystemClock.uptimeMillis() - last} on ${isAvailable} shown $isShown hw $isHardwareAccelerated ${width}x$height hand ${hand.looper.thread.stackTrace.take(9)}"

    private fun stop() {
        android.util.Log.w("linkwandcam", "stop dev=${dev != null}")
        turnNo++
        opening = false
        req = null
        try {
            ses?.close()
        } catch (_: Exception) {}
        try {
            dev?.close()
        } catch (_: Exception) {}
        try {
            reader?.close()
        } catch (_: Exception) {}
        ses = null
        dev = null
        reader = null
        android.util.Log.w("linkwandcam", "stopped")
    }

    override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, he: Int) {
        android.util.Log.w("linkwandcam", "available $s")
        fit()
        h.post { start() }
    }

    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, he: Int) = fit()

    // The camera lets go of it first. It starts by itself on the next one, unless it was closed on purpose.
    override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean {
        android.util.Log.w("linkwandcam", "destroyed $s")
        h.post {
            stop()
            s.release()
        }
        return false
    }

    override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}

    @SuppressLint("MissingPermission")
    private fun start() {
        val on = surfaceTexture
        android.util.Log.w("linkwandcam", "start want=$want dev=${dev != null} opening=$opening on=$on")
        if (!want || dev != null || opening || on == null) return
        val no = ++turnNo
        opening = true
        val late = { no != turnNo || !want }
        val m = a.getSystemService(CameraManager::class.java)
        try {
            val id =
                m.cameraIdList.firstOrNull {
                    m.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) ==
                        CameraCharacteristics.LENS_FACING_BACK
                } ?: m.cameraIdList.firstOrNull() ?: return post { fail("This phone has no camera") }.let {}
            val c = m.getCameraCharacteristics(id)
            turn = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            full = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: Rect()
            val map: StreamConfigurationMap = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
            maxZoom =
                (if (Build.VERSION.SDK_INT >= 30) c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.upper
                else null) ?: c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
            // The same shape for both, so one map fits the picture and the frames.
            val both =
                map.getOutputSizes(SurfaceTexture::class.java)
                    .toSet()
                    .intersect(map.getOutputSizes(ImageFormat.YUV_420_888).toSet())
            size =
                both
                    .filter { it.width * 3 == it.height * 4 && it.width in 960..1700 }
                    .minByOrNull { abs(it.width - 1280) }
                    ?: both.filter { it.width in 640..1920 }.minByOrNull { abs(it.width - 1280) }
                    ?: both.first()
            post { fit() }
            on.setDefaultBufferSize(size.width, size.height)
            reader =
                ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2).apply {
                    setOnImageAvailableListener(
                        { r ->
                            try {
                                r.acquireLatestImage()?.use { i ->
                                    val p = i.planes[0]
                                    val b = p.buffer
                                    val n = b.remaining()
                                    if (buf.size < n) buf = ByteArray(n)
                                    b.get(buf, 0, n)
                                    if (want) {
                                        last = SystemClock.uptimeMillis()
                                        frame(buf, i.width, i.height, p.rowStride)
                                    }
                                }
                            } catch (_: IllegalStateException) {}
                        },
                        h,
                    )
                }
            m.openCamera(
                id,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(d: CameraDevice) {
                        if (late()) {
                            d.close()
                            return
                        }
                        opening = false
                        dev = d
                        android.util.Log.w("linkwandcam", "opened")
                        session(d, c, on, late)
                    }

                    override fun onDisconnected(d: CameraDevice) {
                        d.close()
                        if (late()) return
                        stop()
                        post { fail("Another app took the camera") }
                    }

                    override fun onError(d: CameraDevice, e: Int) {
                        d.close()
                        if (late()) return
                        stop()
                        post { fail("The camera didn't start") }
                    }
                },
                h,
            )
        } catch (e: Exception) {
            stop()
            if (want && isAvailable) post { fail("The camera didn't start") }
        }
    }

    @Suppress("DEPRECATION")
    private fun session(d: CameraDevice, c: CameraCharacteristics, on: SurfaceTexture, late: () -> Boolean) {
        val s = Surface(on)
        val r = reader!!.surface
        try {
            d.createCaptureSession(
                listOf(s, r),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(q: CameraCaptureSession) {
                        if (late()) return
                        ses = q
                        req =
                            d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                addTarget(s)
                                addTarget(r)
                                if (
                                    c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                                        ?.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO) == true
                                )
                                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                                c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                                    ?.filter { it.upper <= 30 }
                                    ?.maxByOrNull { it.upper * 100 - it.lower }
                                    ?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it as Range<Int>) }
                                // A monitor outshines the room. A little darker keeps the markers crisp.
                                val k = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
                                val e = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
                                if (k != null && e != null && e.lower < 0)
                                    set(
                                        CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                                        e.clamp((-.7f / k.toFloat()).toInt()),
                                    )
                            }
                        push()
                    }

                    override fun onConfigureFailed(q: CameraCaptureSession) {
                        if (!late()) post { fail("The camera didn't start") }
                    }
                },
                h,
            )
        } catch (e: Exception) {
            if (!late() && isAvailable) post { fail("The camera didn't start") }
        }
    }

    private fun push() {
        val r = req ?: return
        if (Build.VERSION.SDK_INT >= 30) r.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
        else {
            val w = (full.width() / zoom / 2).toInt()
            val q = (full.height() / zoom / 2).toInt()
            r.set(
                CaptureRequest.SCALER_CROP_REGION,
                Rect(full.centerX() - w, full.centerY() - q, full.centerX() + w, full.centerY() + q),
            )
        }
        try {
            ses?.setRepeatingRequest(r.build(), null, h)
        } catch (_: Exception) {}
    }

    /** Fills the view without stretching, and works out where each pixel of a frame ends up. */
    private fun fit() {
        if (width == 0 || height == 0) return
        val side = turn % 180 != 0
        val uw = (if (side) size.height else size.width).toDouble()
        val uh = (if (side) size.width else size.height).toDouble()
        val k = max(width / uw, height / uh)
        val ox = (width - uw * k) / 2
        val oy = (height - uh * k) / 2
        setTransform(
            Matrix().apply {
                setScale((uw * k / width).toFloat(), (uh * k / height).toFloat(), width / 2f, height / 2f)
            }
        )
        val w = size.width.toDouble()
        val q = size.height.toDouble()
        val up =
            when (turn) {
                90 -> Warp.plain(0.0, -1.0, q, 1.0, 0.0, 0.0)
                270 -> Warp.plain(0.0, 1.0, 0.0, -1.0, 0.0, w)
                180 -> Warp.plain(-1.0, 0.0, w, 0.0, -1.0, q)
                else -> Warp.plain(1.0, 0.0, 0.0, 0.0, 1.0, 0.0)
            }
        toView = up.then(Warp.plain(k, 0.0, ox, 0.0, k, oy))
    }
}
