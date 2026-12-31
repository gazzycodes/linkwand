package com.urujlabs.linkwand.core

import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow

/** Mouse and keyboard events, packed the way `pc/core/src/input.rs` unpacks them. */
class Pack {
    private val o = ByteArrayOutputStream()

    private fun two(v: Int) {
        o.write(v shr 8)
        o.write(v)
    }

    fun move(x: Int, y: Int) = apply {
        o.write(1)
        two(x.coerceIn(-32768, 32767))
        two(y.coerceIn(-32768, 32767))
    }

    fun button(b: Int, down: Boolean) = apply {
        o.write(2)
        o.write(b)
        o.write(if (down) 1 else 0)
    }

    fun click(b: Int = 0) = button(b, true).button(b, false)

    fun wheel(v: Int, h: Int = 0) = apply {
        o.write(3)
        two(v.coerceIn(-32768, 32767))
        two(h.coerceIn(-32768, 32767))
    }

    fun key(vk: Int, down: Boolean) = apply {
        o.write(4)
        two(vk)
        o.write(if (down) 1 else 0)
    }

    /** Presses keys together, like Ctrl and C, and lets go in the opposite order. */
    fun chord(keys: List<Int>) = apply {
        keys.forEach { key(it, true) }
        keys.asReversed().forEach { key(it, false) }
    }

    fun text(t: String) = apply {
        var i = 0
        while (i < t.length) {
            var e = minOf(t.length, i + 4000)
            if (e < t.length && t[e - 1].isHighSurrogate()) e--
            val b = t.substring(i, e).toByteArray()
            o.write(5)
            two(b.size)
            o.write(b)
            i = e
        }
    }

    /** A place on a monitor, each side from 0 to 1. */
    fun place(m: Int, x: Double, y: Double) = apply {
        o.write(6)
        o.write(m)
        two((x * 65536).toInt().coerceIn(0, 65535))
        two((y * 65536).toInt().coerceIn(0, 65535))
    }

    fun bytes(): ByteArray = o.toByteArray()

    val empty
        get() = o.size() == 0
}

/**
 * Turns finger movement into pointer movement: slow is precise, fast crosses the whole screen. Works in dp, so it feels
 * the same on every phone.
 */
class Pointer(var speed: Float = 1f, var boost: Float = 1f, var steady: Float = 0f) {
    private var rx = 0f
    private var ry = 0f
    private var hx = 0f
    private var hy = 0f

    /** [dx], [dy] in dp over [ms]. Answers eighths of a pixel, and keeps what rounding leaves over for next time. */
    fun move(dx: Float, dy: Float, ms: Float): Pair<Int, Int> {
        val v = hypot(dx, dy) / ms.coerceIn(1f, 40f)
        val g = gain(v, boost) * speed * 8
        hx += dx * g
        hy += dy * g
        // Steadying hands on only a part at a time: a small part while slow, where trembling shows, and all of it while
        // fast. Nothing gets lost, it only comes a moment later.
        val late = steady * 90f / (1f + 64f * v * v)
        val k = if (late < .5f) 1f else 1f - exp(-ms.coerceIn(1f, 40f) / late)
        val sx = hx * k
        val sy = hy * k
        hx -= sx
        hy -= sy
        rx += sx
        ry += sy
        val x = rx.toInt()
        val y = ry.toInt()
        rx -= x
        ry -= y
        return x to y
    }

    /** Something was held back, so it wants to be called again with no movement. */
    val waiting
        get() = hypot(hx, hy) > 3f

    fun reset() {
        rx = 0f
        ry = 0f
        hx = 0f
        hy = 0f
    }

    companion object {
        /**
         * How far the pointer goes for each dp. [boost] is how much more a quick flick gets: 0 is the same at any
         * speed, 1 is what suits most.
         */
        fun gain(v: Float, boost: Float = 1f): Float {
            val c = (v / (v + 1.15f)).pow(1.5f)
            return if (boost >= 1f) 1.1f + 7f * boost * c else FLAT * (1 - boost) + (1.1f + 7f * c) * boost
        }

        const val FLAT = 2.4f
    }
}

/** Scrolling that glides on after the finger leaves, and stops the moment it touches again. */
class Glide {
    private var v = 0f
    private var rest = 0f
    var moving = false
        private set

    fun start(perMs: Float) {
        v = perMs
        moving = abs(v) > 0.12f
    }

    fun stop() {
        moving = false
        v = 0f
        rest = 0f
    }

    /** Wheel units for the next [ms]. */
    fun step(ms: Float): Int {
        if (!moving) return 0
        rest += v * ms
        v *= 0.9965f.pow(ms)
        if (abs(v) < 0.03f) moving = false
        val n = rest.toInt()
        rest -= n
        return n
    }
}

/**
 * Follows a text field and says what to do on the PC so that it holds the same text: how many letters to take back,
 * then what to type. Autocorrect and swiping rewrite words, and this copes with it.
 */
object Typed {
    class Step(val back: Int, val text: String)

    fun step(old: String, new: String): Step {
        var p = 0
        val m = minOf(old.length, new.length)
        while (p < m && old[p] == new[p]) p++
        // Never cut a letter made of two halves, like most emoji.
        if (p > 0 && p < maxOf(old.length, new.length) && old[p - 1].isHighSurrogate()) p--
        val gone = old.substring(p)
        return Step(gone.codePointCount(0, gone.length), new.substring(p))
    }
}

object Vk {
    const val BACK = 8
    const val TAB = 9
    const val ENTER = 13
    const val SHIFT = 16
    const val CTRL = 17
    const val ALT = 18
    const val ESC = 27
    const val SPACE = 32
    const val PGUP = 33
    const val PGDN = 34
    const val END = 35
    const val HOME = 36
    const val LEFT = 37
    const val UP = 38
    const val RIGHT = 39
    const val DOWN = 40
    const val PRINT = 44
    const val DEL = 46
    const val WIN = 91
    const val MUTE = 173
    const val VDOWN = 174
    const val VUP = 175
    const val NEXT = 176
    const val PREV = 177
    const val STOP = 178
    const val PLAY = 179
    val NAMES =
        linkedMapOf(
                "Ctrl" to CTRL,
                "Alt" to ALT,
                "Shift" to SHIFT,
                "Win" to WIN,
                "Esc" to ESC,
                "Tab" to TAB,
                "Enter" to ENTER,
                "Space" to SPACE,
                "Backspace" to BACK,
                "Delete" to DEL,
                "Insert" to 45,
                "Home" to HOME,
                "End" to END,
                "PageUp" to PGUP,
                "PageDown" to PGDN,
                "Left" to LEFT,
                "Up" to UP,
                "Right" to RIGHT,
                "Down" to DOWN,
                "PrintScreen" to PRINT,
                "Mute" to MUTE,
                "VolumeDown" to VDOWN,
                "VolumeUp" to VUP,
                "Next" to NEXT,
                "Previous" to PREV,
                "Play" to PLAY,
                "Plus" to 187,
                "Minus" to 189,
                "Comma" to 188,
                "Period" to 190,
                "Slash" to 191,
                "Backtick" to 192,
                "Semicolon" to 186,
                "Quote" to 222,
                "[" to 219,
                "]" to 221,
                "\\" to 220,
            )
            .also { m ->
                for (i in 1..24) m["F$i"] = 111 + i
                for (c in 'A'..'Z') m["$c"] = c.code
                for (c in '0'..'9') m["$c"] = c.code
            }
    private val other =
        mapOf(
            "control" to "Ctrl",
            "windows" to "Win",
            "return" to "Enter",
            "escape" to "Esc",
            "del" to "Delete",
            "ins" to "Insert",
            "pgup" to "PageUp",
            "pgdn" to "PageDown",
            "+" to "Plus",
            "-" to "Minus",
            "," to "Comma",
            "." to "Period",
            "/" to "Slash",
            "`" to "Backtick",
            ";" to "Semicolon",
            "'" to "Quote",
        )

    /** "Ctrl+Shift+T" as keys, or null when a part isn't a key. */
    fun parse(s: String): List<Int>? {
        val t = s.trim()
        if (t.isEmpty()) return null
        val parts = (if (t.endsWith("++")) t.dropLast(2).split("+") + "+" else t.split("+")).map { it.trim() }
        return parts.map { p ->
            NAMES.entries.firstOrNull { it.key.equals(p, true) }?.value
                ?: other[p.lowercase()]?.let { NAMES[it] }
                ?: return null
        }
    }

    /** The key for a letter typed while Ctrl or another such key is on. */
    fun of(c: Char): Int? =
        when {
            c in 'a'..'z' -> c.code - 32
            c in 'A'..'Z' || c in '0'..'9' -> c.code
            c == ' ' -> SPACE
            c == '\n' -> ENTER
            else -> other["$c"]?.let { NAMES[it] }
        }
}

/** A button of the user's own or from a set: keys to press, text to type, or a page to open. */
data class Act(val name: String, val keys: String = "", val text: String = "", val icon: String = "") {
    fun valid() = name.isNotBlank() && (text.isNotEmpty() || Vk.parse(keys) != null)
}

/** Buttons that fit the app in front on the PC. */
object Sets {
    private fun a(n: String, k: String, i: String = "") = Act(n, k, "", i)

    val ANY =
        listOf(
            a("Copy", "Ctrl+C", "copy"),
            a("Paste", "Ctrl+V", "clipboard-paste"),
            a("Undo", "Ctrl+Z", "undo-2"),
            a("Switch app", "Alt+Tab", "app-window"),
            a("Desktop", "Win+D", "monitor"),
            a("All windows", "Win+Tab", "layers"),
            a("Close", "Alt+F4", "x"),
        )
    private val WEB =
        listOf(
            a("New tab", "Ctrl+T", "plus"),
            a("Close tab", "Ctrl+W", "x"),
            a("Reopen tab", "Ctrl+Shift+T", "rotate-ccw"),
            a("Next tab", "Ctrl+Tab", "arrow-right"),
            a("Back", "Alt+Left", "arrow-left"),
            a("Reload", "F5", "refresh-cw"),
            a("Address", "Ctrl+L", "globe"),
            a("Find", "Ctrl+F", "search"),
            a("Full screen", "F11", "maximize"),
        )
    private val FILES =
        listOf(
            a("Up", "Alt+Up", "arrow-up"),
            a("Back", "Alt+Left", "arrow-left"),
            a("New folder", "Ctrl+Shift+N", "plus"),
            a("Rename", "F2", "pencil"),
            a("Copy", "Ctrl+C", "copy"),
            a("Paste", "Ctrl+V", "clipboard-paste"),
            a("Search", "Ctrl+F", "search"),
            a("New tab", "Ctrl+T", "layers"),
        )
    private val CODE =
        listOf(
            a("Save", "Ctrl+S", "save"),
            a("Go to file", "Ctrl+P", "search"),
            a("Commands", "Ctrl+Shift+P", "command"),
            a("Terminal", "Ctrl+Backtick", "app-window"),
            a("Find", "Ctrl+Shift+F", "search"),
            a("Undo", "Ctrl+Z", "undo-2"),
            a("Run", "F5", "play"),
            a("Comment", "Ctrl+Slash", "option"),
        )
    private val OFFICE =
        listOf(
            a("Save", "Ctrl+S", "save"),
            a("Undo", "Ctrl+Z", "undo-2"),
            a("Redo", "Ctrl+Y", "redo-2"),
            a("Copy", "Ctrl+C", "copy"),
            a("Paste", "Ctrl+V", "clipboard-paste"),
            a("Bold", "Ctrl+B"),
            a("Find", "Ctrl+F", "search"),
        )
    private val SLIDES =
        listOf(
            a("Next", "Right", "arrow-right"),
            a("Previous", "Left", "arrow-left"),
            a("Start", "F5", "play"),
            a("From here", "Shift+F5", "play"),
            a("Black", "B", "moon"),
            a("End", "Esc", "circle-stop"),
        )
    private val VIDEO =
        listOf(
            a("Play", "Space", "play"),
            a("Back 10 s", "Left", "arrow-left"),
            a("On 10 s", "Right", "arrow-right"),
            a("Full screen", "F", "maximize"),
            a("Quieter", "Down", "volume-1"),
            a("Louder", "Up", "volume-2"),
            a("Leave", "Esc", "x"),
        )
    private val CALL =
        listOf(
            a("Mute", "Ctrl+Shift+M", "volume-x"),
            a("Camera", "Ctrl+Shift+O", "camera"),
            a("Hand", "Ctrl+Shift+K", "hand"),
        )
    private val by =
        mapOf(
            "chrome" to WEB,
            "msedge" to WEB,
            "firefox" to WEB,
            "brave" to WEB,
            "opera" to WEB,
            "vivaldi" to WEB,
            "arc" to WEB,
            "zen" to WEB,
            "explorer" to FILES,
            "code" to CODE,
            "cursor" to CODE,
            "devenv" to CODE,
            "windsurf" to CODE,
            "idea64" to CODE,
            "studio64" to CODE,
            "winword" to OFFICE,
            "excel" to OFFICE,
            "notepad" to OFFICE,
            "onenote" to OFFICE,
            "powerpnt" to SLIDES,
            "vlc" to VIDEO,
            "mpc-hc64" to VIDEO,
            "netflix" to VIDEO,
            "ms-teams" to CALL,
            "teams" to CALL,
        )

    /** Video pages count as video, whatever browser they are in. */
    fun forApp(exe: String, title: String): List<Act> {
        val t = title.lowercase()
        val web = by[exe] === WEB
        return if (web && listOf("youtube", "netflix", "prime video", "hotstar", "twitch", "disney+").any { it in t })
            VIDEO + WEB.take(5)
        else by[exe] ?: ANY
    }
}
