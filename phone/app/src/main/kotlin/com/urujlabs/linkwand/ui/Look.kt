package com.urujlabs.linkwand.ui

import android.content.Context
import android.graphics.*
import android.os.Build
import android.widget.*
import com.urujlabs.linkwand.app.Store

/** Colors. The PC window has the same themes. */
class Look(
    val id: String,
    val name: String,
    val bg: Int,
    val low: Int,
    val card: Int,
    val high: Int,
    val line: Int,
    val text: Int,
    val dim: Int,
    val a: Int,
    val b: Int,
    val on: Int,
    val light: Boolean = false,
) {
    companion object {
        private fun l(id: String, n: String, vararg c: Long, light: Boolean = false) =
            c.map { it.toInt() or (0xFF shl 24) }
                .let { Look(id, n, it[0], it[1], it[2], it[3], it[4], it[5], it[6], it[7], it[8], it[9], light) }

        val ALL =
            listOf(
                l(
                    "moss",
                    "Moss",
                    0x070d0a,
                    0x0b1410,
                    0x101d17,
                    0x172a21,
                    0x2b4d3c,
                    0xecfff5,
                    0xa6ccb8,
                    0x7dffb0,
                    0x2fb7c9,
                    0x04170c,
                ),
                l(
                    "aurora",
                    "Aurora",
                    0x070a13,
                    0x0c1120,
                    0x111828,
                    0x182136,
                    0x2b3a5c,
                    0xeef3ff,
                    0xa6b6d6,
                    0x35e0ff,
                    0x9a6bff,
                    0x04121a,
                ),
                l(
                    "ember",
                    "Ember",
                    0x120a0a,
                    0x1a0f10,
                    0x221516,
                    0x301d1e,
                    0x543232,
                    0xfff2ec,
                    0xdab6ab,
                    0xffb057,
                    0xff4f7b,
                    0x200a04,
                ),
                l(
                    "ink",
                    "Ink",
                    0x000000,
                    0x060606,
                    0x0e0e0f,
                    0x1a1a1c,
                    0x3a3a3e,
                    0xffffff,
                    0xbdbdc2,
                    0xffffff,
                    0x8d8d96,
                    0x000000,
                ),
                l(
                    "paper",
                    "Paper",
                    0xf3f5fa,
                    0xffffff,
                    0xffffff,
                    0xe6ebf6,
                    0xbcc7dc,
                    0x101828,
                    0x42506b,
                    0x0a63e0,
                    0x7a3ff2,
                    0xffffff,
                    light = true,
                ),
            )
        @Volatile var now: Look = ALL[0]

        fun use(s: Store, c: Context) {
            val id = s.word("theme")
            now =
                if (id == "yours" && Build.VERSION.SDK_INT >= 31) yours(c)
                else ALL.firstOrNull { it.id == id } ?: ALL[0]
        }

        /** Colors from the wallpaper, on Android 12 and newer. */
        fun yours(c: Context): Look {
            val r = c.resources
            fun g(n: String) = r.getColor(r.getIdentifier(n, "color", "android"), null)
            val a = g("system_accent1_200")
            val b = g("system_accent3_300")
            return Look(
                "yours",
                "Yours",
                mix(g("system_neutral1_900"), Color.BLACK, .45f),
                mix(g("system_neutral1_900"), Color.BLACK, .25f),
                g("system_neutral1_900"),
                g("system_neutral1_800"),
                g("system_neutral2_700"),
                g("system_neutral1_50"),
                g("system_neutral2_200"),
                a,
                b,
                g("system_accent1_900"),
            )
        }

        fun mix(a: Int, b: Int, f: Float) =
            Color.rgb(
                (Color.red(a) * (1 - f) + Color.red(b) * f).toInt(),
                (Color.green(a) * (1 - f) + Color.green(b) * f).toInt(),
                (Color.blue(a) * (1 - f) + Color.blue(b) * f).toInt(),
            )

        fun fade(c: Int, f: Float) = c and 0xffffff or ((Color.alpha(c) * f).toInt().coerceIn(0, 255) shl 24)

        const val BAD = 0xFFFF7A8A.toInt()
        const val OK = 0xFF4BE3A4.toInt()
        const val WARN = 0xFFFFBE5C.toInt()
    }
}

val look
    get() = Look.now
