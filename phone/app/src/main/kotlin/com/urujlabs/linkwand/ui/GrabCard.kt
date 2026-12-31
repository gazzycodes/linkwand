package com.urujlabs.linkwand.ui

import android.graphics.*
import android.hardware.*
import android.net.Uri
import android.text.*
import android.view.*
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import com.urujlabs.linkwand.app.*
import com.urujlabs.linkwand.core.*
import com.urujlabs.linkwand.link.*
import kotlin.math.*
import org.json.JSONObject

/**
 * What one grab brought, and what can be done with it: a link or page, files, or only the window itself. Never more
 * than three things at a time: the thing, the window's words, its picture. Files start on their way at once, a page
 * waits for a tap. [held] is what the light held on to when Grab was pressed.
 */
class GrabCard(
    private val aim: AimBody,
    private val r: JSONObject,
    private val pc: Session,
    private val m: Int,
    private val held: Spot?,
) {
    private val a = aim.a
    private val s = aim.s
    private val shut = r.optBoolean("shut")
    private val items = r.getJSONArray("items").let { j -> (0 until j.length()).map { j.getJSONObject(it) } }
    private val files = items.filter { it.has("path") }
    private val webs = webs()

    val view =
        col(a) {
            background = shape(look.card, a.dp(20).toFloat(), look.a, a.dp(1))
            pad(8, 8)
        }
    private val close = a.square("x", "Close", 48) { aim.close() }
    private val picture = Btn(a, "Picture", tall = 44) { takePicture() }
    private val words =
        if (r.has("window") && !shut && r.optString("exe") != "explorer") Btn(a, "Text", tall = 44) { readWords() }
        else null

    /** Where a link or page and what can be done with it are shown, anew for each one that is picked. */
    private val web = col(a)

    init {
        when {
            webs.isNotEmpty() && (files.isEmpty() || webs.any { it.isLink && it.optInt("far") <= 3 }) -> showWebs()
            files.isNotEmpty() -> showFiles()
            else -> showWindow()
        }
    }

    private val JSONObject.isLink
        get() = optString("kind") == "link"

    private val JSONObject.isPage
        get() = optString("kind") == "page"

    /** Links and the page. What was lit is what is taken, also when the PC sees something else first by now. */
    private fun webs(): List<JSONObject> {
        val all = items.filter { it.isLink || it.isPage }
        if (held?.kind != "link" || all.any { it.optString("url") == held.url }) return all
        val lit =
            obj(
                "kind" to "link",
                "url" to held.url,
                "name" to held.name,
                "far" to 0,
                "box" to org.json.JSONArray(listOf(held.x, held.y, held.w, held.h)),
            )
        return listOf(lit) + all.filter { it.isLink }.take(2) + all.filter { it.isPage }
    }

    /** [main], the words and the picture side by side. */
    private fun three(main: View?) =
        row(a) {
            listOfNotNull(main, words, if (shut) null else picture).forEachIndexed { i, b ->
                addView(b, lp(0, WRAP_CONTENT, if (b === main) 1.3f else 1f, l = if (i > 0) a.dp(7) else 0))
            }
        }

    // ---- links and pages ----
    private fun showWebs() {
        view.addView(web, lp(MATCH_PARENT))
        pick(
            webs.firstOrNull { !held?.url.isNullOrEmpty() && it.optString("url") == held?.url }
                ?: webs[0].takeIf { it.isLink && it.optInt("far") <= 16 }
                ?: webs.last()
        )
    }

    /** Shows one of them, with the others below it. */
    private fun pick(w: JSONObject) {
        web.removeAllViews()
        val url = w.getString("url")
        aim.over.light(m, if (w.isLink) w.optJSONArray("box") else null)
        val name = w.optString("name").ifEmpty { url }
        web.addView(Line(a, if (w.isLink) "link" else "globe", name, url, tail = copyAndClose(url)).outside(2, true))
        if (webs.size > 1)
            web.addView(
                Flow(a, 7).apply { for (x in webs) addView(other(x, x === w)) },
                lp(MATCH_PARENT, l = a.dp(6), r = a.dp(6), b = a.dp(9)),
            )
        if (webs.size == 1 && !w.isLink)
            web.addView(
                a.label(
                    if (aim.picture) "No link right there. Zoom in with two fingers to hit one."
                    else "No link right there. Rest the crosshair on one until it lights up.",
                    13f,
                    look.dim,
                ),
                lp(MATCH_PARENT, l = a.dp(10), r = a.dp(10), b = a.dp(9)),
            )
        listOfNotNull(words, picture).forEach { it.leave() }
        web.addView(three(Btn(a, "Open here", kind = Kind.MAIN, tall = 44) { open(url) }), lp(MATCH_PARENT))
    }

    private fun copyAndClose(url: String) =
        row(a) {
            addView(
                a.square("copy", "Copy link", 48) {
                    copy(url)
                    a.toast("Link copied")
                }
            )
            close.leave()
            addView(close, lp(WRAP_CONTENT, l = a.dp(6)))
        }

    private fun other(x: JSONObject, on: Boolean) =
        Btn(a, if (x.isPage) "Whole page" else shortName(x), tall = 40) {
                aim.p.feel()
                pick(x)
            }
            .apply {
                background =
                    a.touch(
                        if (on) Look.fade(look.a, .22f) else look.high,
                        a.dp(12).toFloat(),
                        if (on) look.a else look.line,
                    )
                isSelected = on
                text.maxLines = 1
                text.foreign()
            }

    private fun shortName(x: JSONObject) =
        x.optString("name")
            .ifEmpty { x.getString("url").substringAfter("://") }
            .let { if (it.length > 24) it.take(23).trimEnd() + "\u2026" else it }

    private fun open(url: String) {
        try {
            a.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            a.toast("No browser on this phone")
        }
    }

    private fun View.leave() {
        (parent as? ViewGroup)?.removeView(this)
    }

    private fun copy(t: String) =
        a.getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText(LinkWand.MARK, t))

    // ---- files, or only the window ----
    private fun showFiles() {
        val one = files.size == 1
        val folder = one && files[0].optString("kind") == "folder"
        val name =
            files[0].optString("name").ifEmpty { files[0].getString("path") } +
                if (one) "" else " and ${files.size - 1} more"
        val take = {
            val paths = org.json.JSONArray(files.map { it.getString("path") })
            follow(s.link.get(pc.pc.id, obj("paths" to paths), name))
        }
        view.addView(
            Line(
                    a,
                    if (folder) "folder" else fileIcon(name, false),
                    name,
                    if (folder) "A folder on your PC" else "Coming over",
                    tail = close,
                )
                .outside()
        )
        view.addView(three(if (folder) Btn(a, "Get the folder", "download", Kind.MAIN, 44) { take() } else null))
        if (!folder) take()
    }

    private fun showWindow() {
        view.addView(
            Line(
                    a,
                    "app-window",
                    r.optString("title").ifEmpty { "Desktop" },
                    if (shut) "This app doesn't let anyone read or picture its window"
                    else if (words != null) "No file or page to take from here, but its words and its picture are yours"
                    else "No file or page to take from here, but its picture is yours",
                    tail = close,
                )
                .outside()
        )
        view.addView(three(null))
    }

    /** Shows on the card's first line how far the files are. */
    private fun follow(m: Move) {
        val line = view.getChildAt(0) as Line
        val tick =
            object : Runnable {
                override fun run() {
                    line.sub(Moves.words(m))
                    line.bar.visibility = if (m.state == "go") View.VISIBLE else View.GONE
                    line.bar.f = if (m.p.total > 0) m.p.done.toFloat() / m.p.total else 0f
                    if (m.state == "go" || m.state == "wait") line.postDelayed(this, 200)
                    else if (m.state == "done") {
                        aim.p.feel()
                        m.got.firstOrNull()?.let { u ->
                            (view.getChildAt(1) as LinearLayout).addView(
                                Btn(a, "Open", "external-link", Kind.MAIN, 44) { Moves.open(a, u) },
                                0,
                                lp(0, WRAP_CONTENT, 1.2f, r = a.dp(7)),
                            )
                        }
                    }
                }
            }
        line.post(tick)
    }

    // ---- the picture and the words ----
    private fun takePicture() {
        val part = r.optJSONObject("shot")
        val name = r.optString("title").ifEmpty { "Screen" }
        s.link.later {
            try {
                val f =
                    if (part == null) s.link.ask(pc, "shot", "window" to r.getLong("window"), "max" to 4000)
                    else s.link.ask(pc, "shot", "m" to m, "whole" to true)
                save(f.blob, name)
            } catch (e: Exception) {
                a.toast(e.message ?: "That didn't work")
            }
        }
    }

    private fun save(b: ByteArray, name: String) {
        val n = Names.clean(name).take(60) + ".jpg"
        val o =
            s.things
                .sink(JSONObject(), true)
                .open(n, b.size.toLong(), System.currentTimeMillis(), "shot/${System.nanoTime()}")
        o.add(b, b.size)
        val u = o.keep()
        a.toast("Saved to your photos")
        view.post { if (aim.alive) aim.refill() }
    }

    /** The words of the window, to copy whole or in part. They are shown here and kept nowhere. */
    private fun readWords() {
        aim.say("Reading")
        s.link.later {
            val t =
                try {
                    s.link
                        .ask(
                            pc,
                            "read",
                            "window" to r.getLong("window"),
                            "m" to m,
                            "x" to r.optDouble("ax"),
                            "y" to r.optDouble("ay"),
                            wait = 40,
                        )
                        .json
                } catch (e: Exception) {
                    aim.say("")
                    a.runOnUiThread {
                        a.toast(
                            if (e.message?.contains("doesn't know") == true) "Update LinkWand on the PC first"
                            else e.message ?: "That didn't work"
                        )
                    }
                    return@later
                }
            view.post {
                aim.say("")
                if (!aim.alive) return@post
                show(t.optString("text"), t.optString("how"))
            }
        }
    }

    private fun show(body: String, how: String) {
        a.sheet { close ->
            addView(
                a.label(
                    if (how == "selected") "What is selected" else "The words of this window",
                    20f,
                    look.text,
                    true,
                )
            )
            addView(
                a.label(
                    when (how) {
                        "seen" -> "Read off its picture, so look it over. Hold a word to copy only a part."
                        else -> "Hold a word to copy only a part."
                    },
                    14f,
                    look.dim,
                ),
                lp(MATCH_PARENT, t = a.dp(6)),
            )
            addView(
                Tall(a, a.dp(340)).apply {
                    background = shape(look.low, a.dp(14).toFloat(), look.line, a.dp(1))
                    addView(
                        a.label(body, 16f, look.text).apply {
                            setTextIsSelectable(true)
                            pad(14, 12)
                            tag = "words"
                        }
                    )
                },
                lp(MATCH_PARENT, t = a.dp(12)),
            )
            addView(
                row(a) {
                    addView(Btn(a, "Close") { close() }, lp(0, WRAP_CONTENT, 1f))
                    addView(
                        Btn(a, "Copy all", "copy", Kind.MAIN) {
                            copy(body)
                            close()
                            a.toast("Copied")
                        },
                        lp(0, WRAP_CONTENT, 1.3f, l = a.dp(8)),
                    )
                },
                lp(MATCH_PARENT, t = a.dp(14)),
            )
        }
    }
}

/** Scrolls when what it holds is taller than [most]. */
private class Tall(c: android.content.Context, private val most: Int) : ScrollView(c) {
    override fun onMeasure(w: Int, h: Int) =
        super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(most, View.MeasureSpec.AT_MOST))
}
