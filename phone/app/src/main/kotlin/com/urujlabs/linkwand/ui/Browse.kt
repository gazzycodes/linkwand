package com.urujlabs.linkwand.ui

import android.graphics.*
import android.view.*
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.*
import com.urujlabs.linkwand.link.*
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/** The PC's folders on the phone. */
class BrowsePage(a: MainActivity) : Page(a) {
    private class Entry(
        val name: String,
        val path: String,
        val dir: Boolean,
        val size: Long,
        val time: Long,
        val kind: String = "",
        val note: String = "",
    )

    private var path: String? = null
    private val trail = ArrayList<Pair<String?, Int>>()
    private var all = listOf<Entry>()
    private val chosen = LinkedHashMap<String, Entry>()
    private var turn = 0
    private var found = false
    private val title = a.label("PC files", 20f, look.text, true, 1).foreign()
    private val where =
        a.label("", 13f, look.dim, false, 1).foreign().apply { ellipsize = android.text.TextUtils.TruncateAt.START }
    private val find =
        a.field("Search this PC").apply {
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_FULLSCREEN
            setOnEditorActionListener { _, _, _ ->
                a.hideKeys(this)
                search(text.toString().trim())
                true
            }
        }
    private val add = a.square("plus", "Add here") { addHere() }
    private val bar =
        row(a) {
            visibility = View.GONE
            background = shape(look.high, 0f)
            pad(14, 9)
        }
    private val note =
        a.label("", 15f, look.dim).apply {
            gravity = Gravity.CENTER
            pad(28, 40)
        }
    // Its threads end by themselves once there is nothing to look up. A page that was left would keep them for good
    // otherwise.
    private val pool =
        ThreadPoolExecutor(3, 3, 5, TimeUnit.SECONDS, LinkedBlockingQueue()).apply { allowCoreThreadTimeOut(true) }
    private val pics =
        object : android.util.LruCache<String, Bitmap>(24 shl 20) {
            override fun sizeOf(k: String, v: Bitmap) = v.byteCount
        }
    private val ad =
        object : BaseAdapter() {
            override fun getCount() = all.size

            override fun getItem(i: Int) = all[i]

            override fun getItemId(i: Int) = i.toLong()

            override fun getView(i: Int, v: View?, p: ViewGroup): View {
                val e = all[i]
                val l =
                    (v as? Line)
                        ?: Line(
                                a,
                                "file",
                                " ",
                                " ",
                                tail = a.square("ellipsis-vertical", "More", 48) {}.apply { tag = "more" },
                            )
                            .outside(sub = true)
                            .apply { background = a.touch(0, 0f) }
                l.name.text = e.name
                l.badge.set(if (e.kind.isNotEmpty()) KINDS[e.kind] ?: "folder" else fileIcon(e.name, e.dir))
                l.sub(e.note.ifEmpty { if (e.dir) "" else "${bytes(e.size)}, ${ago(e.time)}" })
                val on = e.path in chosen
                l.setBackgroundColor(0)
                l.background = a.touch(if (on) Look.fade(look.a, .2f) else 0, 0f)
                l.pic.setImageDrawable(null)
                l.setOnClickListener {
                    if (e.dir && chosen.isEmpty()) go(e.path)
                    else if (!e.dir) {
                        if (on) chosen.remove(e.path) else chosen[e.path] = e
                        l.tapFeel()
                        marks()
                    }
                }
                l.isSelected = on
                val more = l.findViewWithTag<View>("more")
                more.visibility = if (e.kind.isEmpty()) View.VISIBLE else View.INVISIBLE
                more.setOnClickListener { menu(e) }
                more.contentDescription = "More about ${e.name}"
                if (!e.dir && fileIcon(e.name, false) in listOf("image", "film", "file-text")) picture(e, l)
                l.tag = e.path
                return l
            }
        }
    private val list =
        ListView(a).apply {
            divider = null
            adapter = ad
            selector = android.graphics.drawable.ColorDrawable(0)
            clipToPadding = false
            isVerticalScrollBarEnabled = false
            setPadding(0, a.dp(4), 0, a.dp(16))
        }
    override val view: View =
        col(a) {
            addView(
                row(a) {
                    setPadding(a.dp(6), a.dp(6), a.dp(12), a.dp(4))
                    addView(
                        a.square("arrow-left", "Back") { a.back() }
                            .apply { background = a.touch(0, a.dp(14).toFloat()) }
                    )
                    addView(
                        col(a) {
                            addView(title)
                            addView(where, lp(MATCH_PARENT, t = a.dp(2)))
                        },
                        lp(0, WRAP_CONTENT, 1f, l = a.dp(4)),
                    )
                    addView(add)
                }
            )
            addView(find, lp(MATCH_PARENT, l = a.dp(14), r = a.dp(14), t = a.dp(4), b = a.dp(6)))
            addView(
                FrameLayout(a).apply {
                    addView(list, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                    addView(note, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                },
                lp(MATCH_PARENT, 0, 1f),
            )
            addView(bar, lp(MATCH_PARENT))
        }

    /** The folder that is open, when the PC lets things be put there. */
    val open: String?
        get() = path?.takeIf { !found && s.link.now?.allows("change") == true }

    fun came(m: Move?) = watch(m)

    override fun show() {
        if (all.isEmpty()) load()
        view.removeCallbacks(watch)
        view.postDelayed(watch, 2500)
    }

    override fun hide() {
        view.removeCallbacks(watch)
    }

    /**
     * While a folder is on the screen, a small question now and then: did it change on the PC? An older PC app doesn't
     * know it, and then nobody asks again.
     */
    private var stamp = 0L
    private var stampOf: String? = null
    private var plain = false
    private val watch =
        object : Runnable {
            override fun run() {
                val p = path
                val l = s.link.now
                if (plain) return
                view.postDelayed(this, 2500)
                if (p == null || l == null || busy || found || chosen.isNotEmpty()) return
                pool.execute {
                    val r = runCatching { s.link.ask(l, "stamp", "path" to p).json.getLong("at") }
                    view.post {
                        r.exceptionOrNull()?.let { if (it.message?.contains("doesn't know") == true) plain = true }
                        val t = r.getOrNull() ?: return@post
                        if (path != p || busy) return@post
                        if (stampOf == p && t != stamp) load(list.firstVisiblePosition)
                        stamp = t
                        stampOf = p
                    }
                }
            }
        }

    override fun on(e: Event) {
        if (e is Event.Changed && all.isEmpty() && s.link.now != null && !busy) load()
    }

    private var busy = false

    /** Asks the PC away from the screen and comes back with the answer, unless something newer was asked meanwhile. */
    private fun ask(t: String, vararg kv: Pair<String, Any?>, then: (Frame.Msg) -> Unit) {
        val l = s.link.now
        if (l == null) {
            all = emptyList()
            ad.notifyDataSetChanged()
            note.text = "Your PC isn't here right now. This page fills by itself when it's back."
            note.visibility = View.VISIBLE
            return
        }
        val k = ++turn
        busy = true
        pool.execute {
            val r = runCatching { s.link.ask(l, t, *kv) }
            view.post {
                if (k == turn) {
                    busy = false
                    r.fold(then) {
                        note.text = it.message
                        note.visibility = View.VISIBLE
                        all = emptyList()
                        ad.notifyDataSetChanged()
                    }
                }
            }
        }
    }

    private fun set(l: List<Entry>, empty: String) {
        all = l
        note.text = empty
        note.visibility = if (l.isEmpty()) View.VISIBLE else View.GONE
        ad.notifyDataSetChanged()
        list.setSelection(0)
        if (Fx.level == "full" && l.isNotEmpty()) {
            list.alpha = 0f
            list.animate().alpha(1f).setDuration(140).start()
        }
        marks()
    }

    private fun go(p: String?) {
        trail.add(path to list.firstVisiblePosition)
        path = p
        found = false
        find.setText("")
        load()
    }

    override fun back(): Boolean {
        if (chosen.isNotEmpty()) {
            chosen.clear()
            marks()
            return true
        }
        if (found) {
            found = false
            find.setText("")
            load()
            return true
        }
        val (p, at) = trail.removeLastOrNull() ?: return false
        path = p
        load(at)
        return true
    }

    private fun load(at: Int = 0) {
        val p = path
        note.text = "Looking"
        note.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
        if (p == null)
            ask("places") { r ->
                title.text = "PC files"
                where.text = s.link.now?.name ?: ""
                add.isEnabled = false
                set(
                    r.json.getJSONArray("places").list {
                        Entry(
                            it.getString("name"),
                            it.getString("path"),
                            true,
                            0,
                            0,
                            it.optString("kind", "folder"),
                            if (it.has("total")) "${bytes(it.getLong("free"))} free of ${bytes(it.getLong("total"))}"
                            else "",
                        )
                    },
                    "Nothing to show",
                )
            }
        else
            ask("ls", "path" to p) { r ->
                title.text = p.trimEnd('\\', '/').substringAfterLast('\\').substringAfterLast('/').ifEmpty { p }
                where.text = p
                add.isEnabled = true
                val sep = if ('\\' in p) "\\" else "/"
                set(
                    r.json.getJSONArray("items").list {
                        Entry(
                            it.getString("n"),
                            p.trimEnd('\\', '/') + sep + it.getString("n"),
                            it.getBoolean("d"),
                            it.getLong("s"),
                            it.getLong("m"),
                        )
                    },
                    "This folder is empty",
                )
                if (at > 0) list.setSelection(at)
            }
    }

    private fun <T> JSONArray.list(f: (JSONObject) -> T) = (0 until length()).map { f(getJSONObject(it)) }

    private fun search(q: String) {
        if (q.isEmpty()) {
            found = false
            return load()
        }
        found = true
        title.text = "\"$q\""
        where.text = path ?: "Your folders on the PC"
        all = emptyList()
        ad.notifyDataSetChanged()
        note.text = "Searching"
        note.visibility = View.VISIBLE
        ask("search", "text" to q, "path" to path) { r ->
            set(
                r.json.getJSONArray("items").list {
                    Entry(it.getString("n"), it.getString("p"), it.getBoolean("d"), it.getLong("s"), it.getLong("m"))
                },
                "Nothing called \"$q\" here",
            )
        }
    }

    private fun picture(e: Entry, l: Line) {
        pics.get(e.path)?.let {
            l.pic.setImageBitmap(it)
            return
        }
        val m = s.link.now ?: return
        pool.execute {
            if (l.tag != e.path) return@execute
            val b =
                runCatching {
                    s.link.ask(m, "thumb", "path" to e.path, "size" to 128).blob.let {
                        BitmapFactory.decodeByteArray(it, 0, it.size)
                    }
                }
                    .getOrNull() ?: return@execute
            pics.put(e.path, b)
            view.post { if (l.tag == e.path) l.pic.setImageBitmap(b) }
        }
    }

    private fun marks() {
        ad.notifyDataSetChanged()
        bar.visibility = if (chosen.isEmpty()) View.GONE else View.VISIBLE
        if (chosen.isEmpty()) return
        bar.removeAllViews()
        val files = all.filter { !it.dir }
        val say = a.label("${chosen.size} chosen, ${bytes(chosen.values.sumOf { it.size })}", 15f, look.text, true, 1)
        // With large letters on a small phone the words get a line of their own, so no button is squeezed.
        val c = a.resources.configuration
        val tight = c.screenWidthDp / c.fontScale < 370
        bar.orientation = if (tight) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        val b = if (tight) row(a) else bar
        if (tight) {
            bar.addView(say, lp(MATCH_PARENT, b = a.dp(8)))
            bar.addView(b, lp(MATCH_PARENT))
            b.addView(View(a), lp(0, 1, 1f))
        } else b.addView(say, lp(0, WRAP_CONTENT, 1f))
        if (files.any { it.path !in chosen })
            b.addView(
                Btn(a, "All") {
                    files.forEach { chosen[it.path] = it }
                    marks()
                },
                lp(WRAP_CONTENT, r = a.dp(8)),
            )
        b.addView(
            a.square("x", "Choose none") {
                chosen.clear()
                marks()
            }
        )
        b.addView(
            a.square("folder", "Save in a folder of your choice") {
                val l = chosen.values.toList()
                a.folder {
                    get(l, it)
                    chosen.clear()
                    marks()
                }
            },
            lp(WRAP_CONTENT, l = a.dp(8)),
        )
        b.addView(
            Btn(a, "Get", "download", Kind.MAIN) {
                get(chosen.values.toList())
                chosen.clear()
                marks()
            },
            lp(WRAP_CONTENT, l = a.dp(8)),
        )
    }

    private fun get(l: List<Entry>, to: android.net.Uri? = null) {
        val pc = s.link.now?.pc?.id ?: return a.toast("Your PC isn't here right now")
        s.link.get(
            pc,
            obj("paths" to JSONArray(l.map { it.path })).apply { if (to != null) put("tree", to.toString()) },
            l[0].name + if (l.size > 1) " and ${l.size - 1} more" else "",
        )
        a.toast("Coming over. See Lately on the first page.")
    }

    private fun menu(e: Entry) = a.sheet { close ->
        val can = s.link.now?.allows("change") == true
        addView(a.label(e.name, 18f, look.text, true))
        if (!e.dir) addView(a.label("${bytes(e.size)}, ${ago(e.time)}", 14f, look.dim), lp(MATCH_PARENT, t = a.dp(5)))
        addView(
            a.group(
                Line(a, "download", if (e.dir) "Get the whole folder" else "Get it here") {
                    close()
                    get(listOf(e))
                },
                Line(a, "folder", "Save it in…") {
                    close()
                    a.folder { get(listOf(e), it) }
                },
                if (s.link.now?.allows("control") == true)
                    Line(a, "external-link", "Open on the PC") {
                        close()
                        ask("openfile", "path" to e.path) { a.toast("Opened on the PC") }
                    }
                else null,
                if (can)
                    Line(a, "pencil", "Rename") {
                        close()
                        name("New name", e.name) { n -> ask("rename", "path" to e.path, "name" to n) { load() } }
                    }
                else null,
                if (can)
                    Line(a, "trash-2", "Move to the Recycle Bin", tint = Look.BAD) {
                        close()
                        a.ask("Move to the Recycle Bin?", e.name, "Move", true) {
                            ask("trash", "path" to e.path) { load() }
                        }
                    }
                else null,
            ),
            lp(MATCH_PARENT, t = a.dp(14)),
        )
    }

    private fun name(t: String, old: String, then: (String) -> Unit) {
        val f = a.field(t, old)
        a.sheet { close ->
            addView(a.label(t, 20f, look.text, true))
            addView(f, lp(MATCH_PARENT, t = a.dp(14)))
            addView(
                row(a) {
                    addView(Btn(a, "Cancel") { close() }, lp(0, WRAP_CONTENT, 1f))
                    addView(
                        Btn(a, "Save", kind = Kind.MAIN) {
                            val n = f.text.toString().trim()
                            if (n.isEmpty()) f.error = "It needs a name"
                            else {
                                close()
                                then(n)
                            }
                        },
                        lp(0, WRAP_CONTENT, 1f, l = a.dp(10)),
                    )
                },
                lp(MATCH_PARENT, t = a.dp(18)),
            )
        }
    }

    private fun addHere() {
        val p = path ?: return
        if (s.link.now?.allows("change") != true) return a.toast("Changing files is switched off on the PC")
        a.sheet { close ->
            addView(a.label("Add to this folder", 20f, look.text, true))
            addView(
                a.group(
                    Line(a, "upload", "Files from this phone") {
                        close()
                        a.pick { u ->
                            s.send(u, to = p) { m ->
                                a.toast(if (m == null) "That couldn't be read" else "Sending")
                                watch(m)
                            }
                        }
                    },
                    Line(a, "folder-up", "A whole folder from this phone") {
                        close()
                        a.folder { u ->
                            a.toast("Sending")
                            s.sendFolder(u, p) { m ->
                                if (m == null) a.toast("That couldn't be read")
                                watch(m)
                            }
                        }
                    },
                    Line(a, "folder", "New folder") {
                        close()
                        name("New folder", "") { n -> ask("mkdir", "path" to p, "name" to n) { load() } }
                    },
                ),
                lp(MATCH_PARENT, t = a.dp(14)),
            )
        }
    }

    private fun watch(m: Move?) {
        if (m == null) return
        if (m.state == "done") {
            if (!found) load()
        } else if (m.state == "go" || m.state == "wait") view.postDelayed({ watch(m) }, 500)
    }

    private companion object {
        val KINDS =
            mapOf(
                "desktop" to "monitor",
                "downloads" to "download",
                "documents" to "file-text",
                "pictures" to "image",
                "screenshots" to "crosshair",
                "videos" to "film",
                "music" to "music",
                "drive" to "hard-drive",
            )
    }
}
