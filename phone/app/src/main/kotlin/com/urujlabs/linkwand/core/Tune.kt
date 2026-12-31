package com.urujlabs.linkwand.core

import kotlin.math.abs

/** One thing about how the pointer feels: its key in the settings, its words, and the range that makes sense. */
enum class Knob(
    val key: String,
    val title: String,
    val why: String,
    val lo: Float,
    val hi: Float,
    val usual: Float,
    val less: String,
    val more: String,
) {
    SPEED("speed", "Pointer speed", "How far the pointer goes when your finger slides.", .4f, 2.4f, 1f, "Slow", "Fast"),
    BOOST(
        "boost",
        "Extra reach when you flick",
        "A quick flick goes further than a slow slide of the same length. All the way down, only the distance " +
            "counts, like some gamers want it.",
        0f,
        2f,
        1f,
        "Off",
        "Far",
    ),
    STEADY(
        "steady",
        "Calm a shaky finger",
        "Small trembling is smoothed out. A lot of it makes the pointer follow a moment later.",
        0f,
        1f,
        0f,
        "Off",
        "Very calm",
    ),
    TAP(
        "tap.ms",
        "How long a tap may take",
        "Go up if your taps are missed. Go down if the pad clicks when you only rest a finger.",
        120f,
        400f,
        220f,
        "Short",
        "Long",
    ),
    SCROLL("scroll", "Scroll speed", "How far a page moves when two fingers slide.", .4f, 2.4f, 1f, "Slow", "Fast"),
    TILT("tilt", "Tilt speed", "How far the pointer goes when you turn the phone.", .4f, 2.4f, 1f, "Slow", "Fast"),
    STILL(
        "still",
        "Ignore small movements",
        "Turning less than this moves nothing. Go up if the pointer creeps while you hold still.",
        0f,
        .1f,
        Tilt.STILL,
        "None",
        "Many",
    ),
    CALM(
        "calm",
        "Calm a shaky hand",
        "Trembling is smoothed out. A lot of it makes the pointer follow a moment later.",
        0f,
        1f,
        0f,
        "Off",
        "Very calm",
    ),
    PULL(
        "aim.pull",
        "Magnetic pull",
        "The light holds on to the link, file or window nearest to your aim and stays there while your hand " +
            "shakes. All the way down, only what is exactly under the aim counts.",
        0f,
        1f,
        .5f,
        "Off",
        "Strong",
    ),
    SHAKE(
        "aim.calm",
        "Calm a shaky hand",
        "Trembling is smoothed out. A lot of it makes the light follow a moment later.",
        0f,
        1f,
        .4f,
        "Off",
        "Very calm",
    );

    companion object {
        val PAD = listOf(SPEED, BOOST, STEADY, SCROLL, TAP)
        val REMOTE = listOf(TILT, STILL, CALM)
        val GRAB = listOf(PULL, SHAKE)
    }
}

/**
 * Settings that fit together, for people who would rather pick a name than move sliders. What they don't mention goes
 * to the usual.
 */
enum class Feel(
    val title: String,
    val why: String,
    val pad: Map<Knob, Float>,
    val remote: Map<Knob, Float>,
    private val grab: Map<Knob, Float>,
    private val aim: String,
) {
    USUAL("Usual", "Right for most people", emptyMap(), emptyMap(), emptyMap(), "Right for most people"),
    EXACT(
        "Exact",
        "Slower, for small buttons and drawing",
        mapOf(Knob.SPEED to .65f, Knob.BOOST to .6f, Knob.STEADY to .2f, Knob.SCROLL to .7f),
        mapOf(Knob.TILT to .6f, Knob.CALM to .3f),
        mapOf(Knob.PULL to .2f),
        "A light pull, for picking among things close together",
    ),
    QUICK(
        "Quick",
        "Far with little movement, for big screens",
        mapOf(Knob.SPEED to 1.4f, Knob.BOOST to 1.4f, Knob.SCROLL to 1.5f),
        mapOf(Knob.TILT to 1.6f, Knob.STILL to .025f),
        mapOf(Knob.PULL to .75f, Knob.SHAKE to .15f),
        "Takes hold from further away and follows at once",
    ),
    CALM(
        "Calm",
        "For hands that shake",
        mapOf(Knob.SPEED to .8f, Knob.BOOST to .8f, Knob.STEADY to .7f, Knob.TAP to 320f),
        mapOf(Knob.TILT to .8f, Knob.STILL to .05f, Knob.CALM to .7f),
        mapOf(Knob.PULL to .85f, Knob.SHAKE to .8f),
        "For hands that shake",
    );

    fun of(k: Knob) = pad[k] ?: remote[k] ?: grab[k] ?: k.usual

    fun why(l: List<Knob>) = if (Knob.PULL in l) aim else why

    companion object {
        /** The one whose values these are, or null when someone has moved a slider. */
        fun now(l: List<Knob>, at: (Knob) -> Float) = entries.firstOrNull { f ->
            l.all { abs(at(it) - f.of(it)) < (it.hi - it.lo) * .006f }
        }
    }
}
