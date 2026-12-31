package com.urujlabs.linkwand.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A part of the camera's picture, from 0 to 1. It may reach beyond the picture. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val wide
        get() = right - left

    val high
        get() = bottom - top

    fun with(o: Box) = Box(min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom))

    /** Part of the way to another one. */
    fun toward(o: Box, k: Float) =
        Box(
            left + (o.left - left) * k,
            top + (o.top - top) * k,
            right + (o.right - right) * k,
            bottom + (o.bottom - bottom) * k,
        )

    fun near(o: Box) = listOf(left - o.left, top - o.top, right - o.right, bottom - o.bottom).all { abs(it) < 0.0015f }

    companion object {
        val ALL = Box(0f, 0f, 1f, 1f)
    }
}

/** What others see of the camera's picture, drawn over the preview on the phone. */
object Outline {
    /**
     * The PC names the part by its middle and half its width and height in the upright picture. The preview shows the
     * front camera as a mirror does, and it lies turned on a screen that doesn't turn along with the phone.
     */
    fun onScreen(at: FloatArray, front: Boolean, turns: Int): Box {
        val (x, y, w, h) = at.toList()
        var box = if (front) Box(1 - x - w, y - h, 1 - x + w, y + h) else Box(x - w, y - h, x + w, y + h)
        repeat(((turns % 4) + 4) % 4) { box = Box(1 - box.bottom, box.left, 1 - box.top, box.right) }
        return box
    }

    /** How large the picture is drawn, and where its upper left corner is, so that it and the outline both fit. */
    fun fit(wide: Float, high: Float, box: Box, intoWide: Float, intoHigh: Float): Triple<Float, Float, Float> {
        val all = Box.ALL.with(box)
        val k = min(intoWide / (all.wide * wide), intoHigh / (all.high * high))
        return Triple(
            k,
            (intoWide - all.wide * wide * k) / 2 - all.left * wide * k,
            (intoHigh - all.high * high * k) / 2 - all.top * high * k,
        )
    }
}

/** Which of the camera's picture sizes to film in. */
object Sizes {
    private fun like(s: Pair<Int, Int>, w: Int, h: Int) = abs(s.first * h - s.second * w) <= 32 * h

    /**
     * Lying on its side the phone films wide, as calls show it. Standing upright it films 4:3 where the sensor has that
     * shape: that is wider than an upright 16:9, so shoulders fit, and it is less work for the phone.
     */
    fun order(all: List<Pair<Int, Int>>, lines: Int, upright: Boolean, sensor: Float): List<Pair<Int, Int>> {
        val fit =
            all.filter { it.second <= lines && it.first >= 640 && it.first > it.second }
                .sortedByDescending { it.first * it.second }
        val wide = fit.filter { like(it, 16, 9) }
        val broad =
            all.filter { like(it, 4, 3) && it.first in 960..1920 }
                .sortedWith(compareBy({ abs(it.second - lines) }, { -it.second }))
        return (if (upright && sensor < 1.5f) broad else emptyList()) + wide + fit
    }
}
