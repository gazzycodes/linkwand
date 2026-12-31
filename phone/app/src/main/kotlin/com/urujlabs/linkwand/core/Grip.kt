package com.urujlabs.linkwand.core

import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Clicking, double clicking and dragging while the whole phone is what moves the pointer. A tap jolts the phone, so the
 * pointer stays where it is until the hand clearly turns or the finger clearly rests: two taps land on the same spot.
 * Holding Click, or a tap and then a hold on the round pad, keeps the PC's button down until the finger leaves. Knows
 * nothing about Android, so it can be tested with numbers.
 */
class Grip(private val out: Out) {
    interface Out {
        fun button(down: Boolean)

        fun feel()

        /** Something is held now, or not any more. */
        fun held(on: Boolean)
    }

    private var pad = false
    private var click = false
    private var free = false
    private var wandered = false
    private var ax = 0f
    private var ay = 0f
    private var az = 0f
    private var last = 0L
    private var t0 = 0L
    private var again = false
    private var upAt = -1L
    private var down = false
    var holding = false
        private set

    /** When [tick] should be called, or -1. */
    var wake = -1L
        private set

    /** A finger is on it, or a tap is still waiting for its second one. */
    val busy
        get() = pad || click || down

    /** The phone's turning counts: a finger holds the round pad or Click. */
    val listening
        get() = pad || click

    private fun still(t: Long) {
        free = false
        wandered = false
        ax = 0f
        ay = 0f
        az = 0f
        last = t
    }

    private fun press(on: Boolean) {
        if (on != down) {
            down = on
            out.button(on)
        }
    }

    private fun hold(on: Boolean) {
        if (on != holding) {
            holding = on
            if (on) out.feel()
            out.held(on)
        }
    }

    fun padDown(t: Long) {
        pad = true
        if (click) return
        t0 = t
        still(t)
        again = upAt >= 0
        upAt = -1
        wake = t + TAP
    }

    fun padUp(t: Long) {
        if (!pad) return
        pad = false
        if (click) return
        wake = -1
        val tap = t - t0 < TAP && !wandered
        when {
            again -> {
                again = false
                hold(false)
                press(false)
                if (tap) {
                    out.feel()
                    press(true)
                    press(false)
                }
            }
            tap -> {
                out.feel()
                press(true)
                upAt = t
                wake = t + AGAIN
            }
        }
        free = false
    }

    fun clickDown(t: Long) {
        if (down) press(false)
        upAt = -1
        again = false
        hold(false)
        click = true
        still(t)
        out.feel()
        press(true)
        wake = t + REST
    }

    fun clickUp(t: Long) {
        if (!click) return
        click = false
        hold(false)
        press(false)
        still(t)
        t0 = Long.MIN_VALUE / 2
        wake = if (pad) t + TAP else -1
    }

    /** Another button is tapped while the phone moves the pointer: that tap shouldn't move it either. */
    fun calm(t: Long) {
        if (listening && !holding) {
            still(t)
            wake = t + TAP
        }
    }

    /** The phone turned by this much, in degrees around its three axes. Answers whether the pointer follows. */
    fun moved(x: Float, y: Float, z: Float, t: Long): Boolean {
        if (!listening) return false
        if (free) return true
        // A slow drift of the arm fades again, a real turn adds up faster than that.
        val k = exp(-(t - last).coerceIn(0, 100) / FADE)
        last = t
        ax = ax * k + x
        ay = ay * k + y
        az = az * k + z
        if (sqrt(ax * ax + ay * ay + az * az) > if (click) FIRM else TURN) {
            wandered = true
            go()
        } else tick(t)
        return free
    }

    private fun go() {
        free = true
        wake = -1
        if (click || again) hold(true)
    }

    fun tick(t: Long) {
        if (wake < 0 || t < wake) return
        wake = -1
        if (listening) go()
        else if (upAt >= 0) {
            upAt = -1
            press(false)
        }
    }

    /** The finger, the screen or the PC is gone. Nothing stays pressed. */
    fun cancel() {
        pad = false
        click = false
        again = false
        upAt = -1
        wake = -1
        free = false
        hold(false)
        press(false)
    }

    companion object {
        /** A touch shorter than this is a tap. */
        const val TAP = 220L

        /** How long a second tap may take to begin. */
        const val AGAIN = 260L

        /** Holding Click without turning: from here on small movements count too. */
        const val REST = 600L

        /** Turning further than this, in degrees, is meant. */
        const val TURN = 3.2f

        /** Holding Click asks for a little more, because there it would drag something along. */
        const val FIRM = 4.2f
        private const val FADE = 240f
    }
}
