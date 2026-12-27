package com.uruj.sidekick.ui

import android.annotation.SuppressLint
import android.graphics.*
import android.hardware.camera2.*
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.util.Size
import android.view.Surface
import android.view.TextureView
import com.uruj.sidekick.core.Warp
import kotlin.math.abs
import kotlin.math.max

/**
 * The back camera: a live picture on screen, and the brightness of each frame for whoever wants to read it.
 * It runs only between [open] and [close]. The app holds the screen in its natural direction while it's open, so only the sensor's own turn matters.
 */
@SuppressLint("ViewConstructor")
class Cam(private val a: MainActivity, private val fail: (String) -> Unit, private val frame: (y: ByteArray, w: Int, h: Int, stride: Int) -> Unit) : TextureView(a), TextureView.SurfaceTextureListener {
    private var thread: HandlerThread? = null; private var h: Handler? = null; private var dev: CameraDevice? = null; private var ses: CameraCaptureSession? = null; private var req: CaptureRequest.Builder? = null; private var reader: ImageReader? = null; private var want = false
    private var turn = 90; private var size = Size(1280, 960); private var maxZoom = 1f; private var full = Rect(); private var buf = ByteArray(0)
    var zoom = 1f; set(v) { val z = v.coerceIn(1f, max(1f, maxZoom)); if (abs(z - field) < .01f) return; field = z; h?.post { push() } }
    val most get() = maxZoom
    /** From the frame's own pixels to this view. */
    @Volatile var toView: Warp? = null; private set
    init { surfaceTextureListener = this }

    fun open() { if (want) return; want = true; thread = HandlerThread("cam").apply { start() }; h = Handler(thread!!.looper); if (isAvailable) h!!.post { start() } }
    fun close() { want = false; val t = thread; val k = h; thread = null; h = null; k?.post { try { ses?.close(); dev?.close(); reader?.close() } catch (_: Exception) { }; ses = null; dev = null; reader = null; t?.quitSafely() } }
    override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, he: Int) { fit(); if (want) h?.post { start() } }
    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, he: Int) = fit()
    override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean { close(); return true }
    override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}

    @SuppressLint("MissingPermission")
    private fun start() {
        if (!want || dev != null) return; val m = a.getSystemService(CameraManager::class.java)
        try {
            val id = m.cameraIdList.firstOrNull { m.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK } ?: m.cameraIdList.firstOrNull() ?: return post { fail("This phone has no camera") }.let {}
            val c = m.getCameraCharacteristics(id); turn = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90; full = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: Rect(); val map: StreamConfigurationMap = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
            maxZoom = (if (Build.VERSION.SDK_INT >= 30) c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.upper else null) ?: c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
            // The same shape for both, so one map fits the picture and the frames.
            val both = map.getOutputSizes(SurfaceTexture::class.java).toSet().intersect(map.getOutputSizes(ImageFormat.YUV_420_888).toSet()); size = both.filter { it.width * 3 == it.height * 4 && it.width in 960..1700 }.minByOrNull { abs(it.width - 1280) } ?: both.filter { it.width in 640..1920 }.minByOrNull { abs(it.width - 1280) } ?: both.first()
            post { fit() }; surfaceTexture!!.setDefaultBufferSize(size.width, size.height)
            reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2).apply { setOnImageAvailableListener({ r -> try { r.acquireLatestImage()?.use { i -> val p = i.planes[0]; val b = p.buffer; val n = b.remaining(); if (buf.size < n) buf = ByteArray(n); b.get(buf, 0, n); if (want) frame(buf, i.width, i.height, p.rowStride) } } catch (_: IllegalStateException) { } }, h) }
            m.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) { dev = d; if (!want) { d.close(); return }; session(d, c) }
                override fun onDisconnected(d: CameraDevice) { d.close(); dev = null; if (want) post { fail("Another app took the camera") } }
                override fun onError(d: CameraDevice, e: Int) { d.close(); dev = null; if (want) post { fail("The camera didn't start") } }
            }, h)
        } catch (e: Exception) { post { fail("The camera didn't start") } }
    }

    @Suppress("DEPRECATION")
    private fun session(d: CameraDevice, c: CameraCharacteristics) { val s = Surface(surfaceTexture ?: return); val r = reader!!.surface
        d.createCaptureSession(listOf(s, r), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(q: CameraCaptureSession) { ses = q; req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(s); addTarget(r)
                if (c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO) == true) set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.filter { it.upper <= 30 }?.maxByOrNull { it.upper * 100 - it.lower }?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it as Range<Int>) }
                // A monitor outshines the room. A little darker keeps the markers crisp.
                val k = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP); val e = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE); if (k != null && e != null && e.lower < 0) set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, e.clamp((-.7f / k.toFloat()).toInt())) }; push() }
            override fun onConfigureFailed(q: CameraCaptureSession) { post { fail("The camera didn't start") } }
        }, h) }
    private fun push() { val r = req ?: return; if (Build.VERSION.SDK_INT >= 30) r.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom) else { val w = (full.width() / zoom / 2).toInt(); val q = (full.height() / zoom / 2).toInt(); r.set(CaptureRequest.SCALER_CROP_REGION, Rect(full.centerX() - w, full.centerY() - q, full.centerX() + w, full.centerY() + q)) }; try { ses?.setRepeatingRequest(r.build(), null, h) } catch (_: Exception) { } }

    /** Fills the view without stretching, and works out where each pixel of a frame ends up. */
    private fun fit() {
        if (width == 0 || height == 0) return; val side = turn % 180 != 0; val uw = (if (side) size.height else size.width).toDouble(); val uh = (if (side) size.width else size.height).toDouble(); val k = max(width / uw, height / uh); val ox = (width - uw * k) / 2; val oy = (height - uh * k) / 2
        setTransform(Matrix().apply { setScale((uw * k / width).toFloat(), (uh * k / height).toFloat(), width / 2f, height / 2f) })
        val w = size.width.toDouble(); val q = size.height.toDouble(); val up = when (turn) { 90 -> Warp.plain(0.0, -1.0, q, 1.0, 0.0, 0.0); 270 -> Warp.plain(0.0, 1.0, 0.0, -1.0, 0.0, w); 180 -> Warp.plain(-1.0, 0.0, w, 0.0, -1.0, q); else -> Warp.plain(1.0, 0.0, 0.0, 0.0, 1.0, 0.0) }
        toView = up.then(Warp.plain(k, 0.0, ox, 0.0, k, oy))
    }
}
