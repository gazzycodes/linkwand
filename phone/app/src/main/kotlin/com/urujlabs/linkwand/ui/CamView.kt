package com.urujlabs.linkwand.ui

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.util.Size
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import com.urujlabs.linkwand.core.Box
import com.urujlabs.linkwand.core.Outline
import com.urujlabs.linkwand.webcam.Webcam

/**
 * All that the camera sees, without stretching, whichever way the screen is turned. What others see of it is outlined.
 */
@SuppressLint("ViewConstructor")
class CamView(private val a: MainActivity, private val w: Webcam) : FrameLayout(a), TextureView.SurfaceTextureListener {
    private val picture = TextureView(a)
    private val lines = OutlineView(a)
    private var surface: Surface? = null
    private var size = Size(0, 0)
    private var on = false

    /** Where the outline is going, and where it is on its way there. */
    private var goal: Box? = null
    private var now: Box? = null

    init {
        picture.surfaceTextureListener = this
        addView(picture, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(lines, LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    /** Whether the line around what others see can be seen. */
    val outlined
        get() = goal != null

    fun show(yes: Boolean) {
        on = yes
        give()
    }

    private fun give() {
        val t = picture.surfaceTexture
        if (on && t != null) {
            size = w.shape()
            t.setDefaultBufferSize(size.width, size.height)
            if (surface == null) surface = Surface(t)
            w.show(surface, size)
            fit()
        } else {
            w.show(null)
        }
    }

    override fun onSurfaceTextureAvailable(t: SurfaceTexture, wide: Int, high: Int) = give()

    override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, wide: Int, high: Int) = fit()

    override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}

    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean {
        w.show(null)
        surface = null
        return true
    }

    @Suppress("DEPRECATION") private fun turns() = a.windowManager.defaultDisplay.rotation

    /** News: the phone was turned, films in another size, or others see another part. */
    fun fresh() {
        if (on && size != w.shape()) give()
        val g = w.glass ?: return
        size = w.shape()
        goal = w.outline?.let { Outline.onScreen(it, g.front, -(w.stand.turned + turns())) }
        if (now == null || goal == null) now = goal
        move()
    }

    /** Glides to where it should be, and draws nothing while it's there. */
    private fun move() {
        removeCallbacks(step)
        val to = goal
        val from = now
        if (to != null && from != null && !from.near(to)) {
            now = from.toward(to, 0.34f)
            postOnAnimation(step)
        } else {
            now = to
        }
        fit()
    }

    private val step = Runnable { move() }

    fun fit() {
        val g = w.glass ?: return
        if (width == 0 || height == 0 || size.width == 0) return
        val side = g.sensor % 180 != 0
        val cw = (if (side) size.height else size.width).toFloat()
        val ch = (if (side) size.width else size.height).toFloat()
        val (rw, rh) = if (turns() % 2 == 1) ch to cw else cw to ch
        val (k, left, top) = Outline.fit(rw, rh, now ?: Box.ALL, width.toFloat(), height.toFloat())
        picture.setTransform(
            Matrix().apply {
                postScale(cw / width, ch / height, width / 2f, height / 2f)
                postRotate(-90f * turns(), width / 2f, height / 2f)
                postScale(k, k, width / 2f, height / 2f)
                postTranslate(left + rw * k / 2 - width / 2f, top + rh * k / 2 - height / 2f)
            }
        )
        val whole = RectF(left, top, left + rw * k, top + rh * k)
        lines.show(
            whole,
            now?.let {
                RectF(
                    left + it.left * rw * k,
                    top + it.top * rh * k,
                    left + it.right * rw * k,
                    top + it.bottom * rh * k,
                )
            },
        )
        at.set(whole)
    }

    private val at = RectF()

    /** Where in the camera's picture a touched place is, from 0 to 1, or null beside it. */
    fun place(x: Float, y: Float): Pair<Float, Float>? =
        if (at.isEmpty || !at.contains(x, y)) null else (x - at.left) / at.width() to (y - at.top) / at.height()
}

/** Darkens what others don't see of the camera's picture, and draws a line around what they do. */
private class OutlineView(a: MainActivity) : View(a) {
    private var whole = RectF()
    private var part: RectF? = null
    private val dark = Paint().apply { color = 0x99000000.toInt() }
    private val beside = Paint().apply { color = 0x26FFFFFF }
    private val line =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = a.dp * 2f
            color = 0xF2FFFFFF.toInt()
        }
    private val round = a.dp * 8f
    private val inset = a.dp * 1f

    fun show(whole: RectF, part: RectF?) {
        if (whole == this.whole && part == this.part) return
        this.whole = whole
        this.part = part
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val p = part ?: return
        c.save()
        c.clipOutRect(p)
        c.drawRect(whole, dark)
        c.restore()
        // Beside a narrow picture others see more of the room, or the chosen background.
        c.save()
        c.clipOutRect(whole)
        c.drawRect(p, beside)
        c.restore()
        c.drawRoundRect(p.left + inset, p.top + inset, p.right - inset, p.bottom - inset, round, round, line)
    }
}
