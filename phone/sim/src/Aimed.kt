package com.urujlabs.linkwand.sim

import com.urujlabs.linkwand.core.*
import com.urujlabs.linkwand.link.*
import java.io.File
import kotlin.math.min
import org.json.JSONArray
import org.json.JSONObject

/**
 * Point to grab where one window holds several things: tabs in Explorer, tabs and windows in a browser, files with
 * nearly the same name.
 */
class Aimed(
    val dir: File,
    val phone: Folder,
    val link: Link,
    val pc: String,
    val shots: File,
    val input: (IntArray) -> Unit,
    val text: (String) -> Unit,
) {
    private fun ask(t: String, vararg p: Pair<String, Any?>) = link.ask(link.now!!, t, *p).json

    private fun list(a: Any?) =
        (a as? JSONArray)?.let { l -> (0 until l.length()).mapNotNull { l.optJSONObject(it) } } ?: emptyList()

    private fun windows() = list(fake("windows"))

    private fun win(ms: Long = 15000, t: (String) -> Boolean): Long? {
        var w: Long? = null
        until(ms) {
            w = windows().firstOrNull { t(it.getString("title")) }?.getLong("id")
            w != null
        }
        return w
    }

    private fun box(id: Long) = windows().first { it.getLong("id") == id }

    private fun keys(vararg k: Int) {
        for (x in k) input(intArrayOf(4, 0, x, 1))
        for (x in k.reversed()) input(intArrayOf(4, 0, x, 0))
        Thread.sleep(250)
    }

    private fun put(id: Long, x: Int, y: Int, w: Int, h: Int) {
        fake("put", "id" to id, "x" to x, "y" to y, "w" to w, "h" to h)
        Thread.sleep(700)
    }

    private fun click(x: Int, y: Int) {
        fake("place", "x" to x, "y" to y)
        Thread.sleep(120)
        input(intArrayOf(2, 0, 1))
        input(intArrayOf(2, 0, 0))
        Thread.sleep(500)
    }

    private fun grab(x: Int, y: Int) = ask("grab", "m" to 0, "x" to x, "y" to y)

    private fun near(px: Int, py: Int, r: Int) =
        ask("near", "m" to 0, "x" to px, "y" to py, "r" to r).let { j ->
            if (j.getJSONArray("spots").length() == 0 && j.optString("how") != "")
                println("    nothing near $px,$py: ${j.optString("how")}")
            list(j.getJSONArray("spots")) to "${j.optInt("ms")} ms, ${j.getJSONArray("spots").length()} found"
        }

    private fun JSONObject.around(px: Int, py: Int) =
        getJSONArray("box").let { b ->
            px >= b.getInt(0) - 1 &&
                px <= b.getInt(0) + b.getInt(2) + 1 &&
                py >= b.getInt(1) - 1 &&
                py <= b.getInt(1) + b.getInt(3) + 1
        }

    private fun paths(g: JSONObject) =
        list(g.getJSONArray("items")).map { it.optString("path").ifEmpty { it.optString("url") } }

    private fun picture(n: String) = fake("screen", "path" to File(shots, "$n.png").absolutePath)

    private fun find(id: Long, name: String) = list(fake("find", "id" to id, "name" to name))

    private fun folder(n: String, vararg f: String) =
        File(dir, "tabs/$n").apply {
            mkdirs()
            for (x in f) File(this, x).writeText("$n $x")
        }

    private fun same(a: String?, b: File) = a != null && a.trimEnd('\\').equals(b.path, true)

    // Explorer
    private fun tell(id: Long) = list(fake("tabs")).firstOrNull { it.optLong("id") == id } ?: JSONObject()

    private fun count(id: Long) = tell(id).optJSONArray("holders")?.length() ?: 0

    private fun go(to: String) {
        keys(17, 76)
        Thread.sleep(300)
        keys(17, 65)
        text(to)
        Thread.sleep(400)
        keys(13)
        Thread.sleep(1500)
    }

    private fun explorer(f: File): Long? {
        val old = windows().map { it.getLong("id") }
        ProcessBuilder("cmd", "/c", "start", "", "explorer.exe", f.path).start()
        var w: Long? = null
        until(15000) {
            w =
                windows()
                    .firstOrNull { it.getLong("id") !in old && it.getString("title").contains(f.name) }
                    ?.getLong("id")
            w != null
        }
        Thread.sleep(1800)
        return w
    }

    /** An empty part of the list of files. */
    private fun empty(id: Long) =
        box(id).let { it.getInt("x") + it.getInt("w") * 75 / 100 to it.getInt("y") + it.getInt("h") * 86 / 100 }

    private fun row(id: Long, name: String): Pair<Int, Int>? {
        var p: Pair<Int, Int>? = null
        until(5000) {
            p =
                find(id, name)
                    .firstOrNull { it.getInt("kind") in listOf(50007, 50029) && it.getInt("h") > 0 }
                    ?.let { it.getInt("x") + 40 to it.getInt("y") + it.getInt("h") / 2 }
            p != null
        }
        return p
    }

    /** All that Point to grab may be asked in one folder. */
    private fun all(what: String, id: Long, f: File) {
        val (ex, ey) = empty(id)
        keys(27)
        click(ex, ey)
        val g = grab(ex, ey)
        check(
            "$what: the whole folder",
            paths(g).let { it.size == 1 && same(it[0], f) },
            "$g ${if (paths(g).firstOrNull()?.let { same(it, f) } == true) "" else tell(id)}",
        )
        val r = row(id, "same.txt") ?: row(id, "same")
        if (r == null) check("$what: a row to point at", false, tell(id))
        else {
            check(
                "$what: one file",
                paths(grab(r.first, r.second)).let { it.size == 1 && same(it[0], File(f, "same.txt")) },
                paths(grab(r.first, r.second)),
            )
            val o = near(r.first, r.second, 110)
            check(
                "$what: what the aim can hold on to: every file near it",
                o.first.firstOrNull()?.optString("name")?.startsWith("same") == true &&
                    o.first.map { it.optString("name") + it.optJSONArray("box") }.let { it.size == it.toSet().size } &&
                    o.first.all {
                        it.getJSONArray("at").let { a -> it.around(a.getInt(0), a.getInt(1)) } &&
                            it.optString("kind") == "file"
                    } &&
                    o.first.size >= min(3, f.list()!!.size),
                "${o.second} ${o.first}",
            )
            click(r.first, r.second)
            check(
                "$what: what is selected",
                paths(grab(ex, ey)).let { it.size == 1 && same(it[0], File(f, "same.txt")) },
                paths(grab(ex, ey)),
            )
            keys(17, 65)
            val n = f.list()!!.size
            check(
                "$what: all that is selected",
                paths(grab(r.first, r.second)).let { l ->
                    l.size == n && l.all { File(it).parentFile.path.equals(f.path, true) }
                },
                paths(grab(r.first, r.second)),
            )
            click(ex, ey)
        }
        val name = "thrown ${System.nanoTime()}.txt"
        val t =
            link.put(
                pc,
                listOf(Item(name, 2, 1) { "ok".byteInputStream() }),
                obj("at" to obj("m" to 0, "x" to ex, "y" to ey)),
            )
        check("$what: a thrown file lands there", until { t.state == "done" } && File(f, name).exists())
        File(f, name).delete()
        Thread.sleep(600)
    }

    private fun nothing(what: String, id: Long) {
        val (ex, ey) = empty(id)
        val g = grab(ex, ey)
        check("$what: no folder of another tab", paths(g).isEmpty(), "$g ${tell(id)}")
        val name = "thrown ${System.nanoTime()}.txt"
        val t =
            link.put(
                pc,
                listOf(Item(name, 2, 1) { "ok".byteInputStream() }),
                obj("at" to obj("m" to 0, "x" to ex, "y" to ey)),
            )
        val in3 = { listOf("alpha", "beta", "gamma").any { File(dir, "tabs/$it/$name").exists() } }
        check("$what: a thrown file goes to the usual place", until { t.state == "done" } && !in3())
    }

    fun explorer() {
        val a = folder("alpha", "same.txt", "one.txt")
        val b = folder("beta", "same.txt", "two.txt", "twin.txt", "twin.log")
        val c = folder("gamma", "same.txt", "three.txt")
        val d = folder("delta", "same.txt")
        val e = folder("epsilon", "same.txt")
        folder("alpha/Documents", "inner.txt")
        val w = explorer(a) ?: return check("Explorer opened", false, fake("windows"))
        put(w, 0, 0, 1000, 340)
        val old = count(w)
        keys(17, 84)
        Thread.sleep(1500)
        val tabbed = count(w) > old
        println("  this Windows ${if (tabbed) "has tabs in Explorer" else "has no tabs in Explorer"}: ${tell(w)}")
        if (tabbed) {
            go(b.path)
            println("  second tab open: ${tell(w)}")
            picture("20-second tab")
            all("the second tab, just opened", w, b)
            keys(17, 84)
            Thread.sleep(1500)
            println("  a new tab: ${tell(w)}")
            picture("21-new tab")
            nothing("a new tab", w)
            go("shell:MyComputerFolder")
            println("  This PC: ${tell(w)}")
            picture("22-this pc")
            nothing("a tab on This PC", w)
            go(c.path)
            all("the third tab", w, c)
            keys(17, 49)
            Thread.sleep(900)
            println("  back to the first: ${tell(w)}")
            all("back on the first tab", w, a)
            keys(17, 50)
            Thread.sleep(900)
            all("back on the second tab", w, b)
            // The mouse, as most people switch.
            find(w, "gamma")
                .firstOrNull { it.getInt("kind") == 50019 }
                .let { t ->
                    if (t == null) check("the third tab can be clicked", false, find(w, "gamma"))
                    else {
                        click(t.getInt("x") + 40, t.getInt("y") + t.getInt("h") / 2)
                        all("the third tab, clicked", w, c)
                    }
                }
        } else all("the only place in the window", w, a)
        // The tree on the left has names of its own.
        put(w, 0, 0, 1000, 690)
        if (tabbed) {
            keys(17, 49)
            Thread.sleep(900)
        }
        find(w, "Documents")
            .filter { it.getInt("kind") == 50024 && it.getInt("h") > 0 }
            .let { l ->
                if (l.isEmpty()) println("  no Documents in the tree here")
                else {
                    val p = l[0]
                    val g = grab(p.getInt("x") + p.getInt("w") / 2, p.getInt("y") + p.getInt("h") / 2)
                    check(
                        "a name in the tree is not taken for a folder of the same name",
                        paths(g).none { it.endsWith("alpha\\Documents", true) },
                        g,
                    )
                }
            }
        // Two windows, each with its own tabs.
        val w2 = explorer(d) ?: return check("a second Explorer window", false, fake("windows"))
        put(w2, 0, 345, 1000, 340)
        if (tabbed) {
            keys(17, 84)
            Thread.sleep(1500)
            go(e.path)
        }
        println("  two windows: ${tell(w)} ${tell(w2)}")
        picture("23-two windows")
        all("the second window", w2, if (tabbed) e else d)
        put(w, 0, 0, 1000, 340)
        all("the first window, with the second one open", w, a)
        if (tabbed) {
            drag(w2, "delta", w)
            picture("24-dragged")
            println("  after dragging: ${tell(w)} ${tell(w2)}")
            val moved = list(tell(w).optJSONArray("tabs")).any { same(it.optString("folder"), d) }
            check("a tab was dragged to the other window", moved, "${find(w, "delta")} ${find(w2, "delta")}")
            if (moved) {
                all("a tab dragged over from another window", w, d)
                put(w2, 0, 345, 1000, 340)
                all("the window it left", w2, e)
            }
            // Moved along the row, the order of the tabs no longer is the order they were opened in.
            put(w, 0, 0, 1000, 340)
            keys(17, 49)
            Thread.sleep(900)
            val f1 = find(w, "alpha").firstOrNull { it.getInt("kind") == 50019 }
            if (f1 != null) {
                slide(f1.getInt("x") + 40, f1.getInt("y") + 15, f1.getInt("x") + 520, f1.getInt("y") + 15)
                println("  moved along the row: ${tell(w)}")
                picture("25-moved")
                val order = listOf("alpha", "beta", "gamma").map { it to tabX(w, it) }
                check(
                    "a tab was moved along the row",
                    order[0].second > order.drop(1).filter { it.second >= 0 }.minOf { it.second },
                    order,
                )
                all("a tab moved along the row", w, a)
            }
            keys(17, 87)
            Thread.sleep(1200)
            println("  one tab closed: ${tell(w)}")
            val f = list(JSONArray(listOf(tell(w)))).first()
            val sel = find(w, f.optString("title").removeSuffix(" - File Explorer"))
            check(
                "after closing a tab, still an open one",
                paths(grab(empty(w).first, empty(w).second)).let {
                    it.size == 1 && f.optString("title").startsWith(File(it[0]).name, true)
                },
                "${paths(grab(empty(w).first, empty(w).second))} ${f.optString("title")} ${sel.size}",
            )
        }
        // Two files that look alike once Windows hides the endings.
        put(w2, 0, 0, 1000, 690)
        go(b.path)
        hidden(false)
        keys(116)
        Thread.sleep(1500)
        if (find(w2, "twin.txt").isEmpty()) println("  this Windows keeps the endings hidden")
        else
            for (n in listOf("twin.txt", "twin.log")) row(w2, n).let { r ->
                if (r == null) check("a row for $n", false)
                else
                    check(
                        "twins: $n",
                        paths(grab(r.first, r.second)).let { it.size == 1 && same(it[0], File(b, n)) },
                        paths(grab(r.first, r.second)),
                    )
            }
        hidden(true)
        keys(116)
        Thread.sleep(1500)
        val rows = find(w2, "twin").filter { it.getInt("kind") in listOf(50007, 50029) && it.getInt("h") > 0 }
        if (rows.size < 2)
            check(
                "two rows called twin",
                find(w2, "twin.txt").isNotEmpty(),
                "rows: ${rows.size}, with endings: ${find(w2, "twin.txt").size}",
            )
        else {
            val got = rows.map {
                paths(grab(it.getInt("x") + 40, it.getInt("y") + it.getInt("h") / 2)).singleOrNull() ?: ""
            }
            check(
                "twins with hidden endings: each its own file",
                got.map { File(it).name }.toSet() == setOf("twin.txt", "twin.log"),
                got,
            )
        }
        picture("26-twins")
        hidden(false)
        keys(116)
        // What a search found lies in many folders.
        go(
            "search-ms:query=inner&crumb=location:${File(dir, "tabs").path.replace("\\", "%5C").replace(":", "%3A").replace(" ", "%20")}"
        )
        Thread.sleep(3000)
        picture("27-search")
        println("  a search: ${tell(w2)}")
        row(w2, "inner.txt").let { r ->
            if (r == null) println("  the search showed no row to point at")
            else {
                check(
                    "a file a search found",
                    paths(grab(r.first, r.second)).let { it.size == 1 && same(it[0], File(a, "Documents/inner.txt")) },
                    paths(grab(r.first, r.second)),
                )
                nothing("a search", w2)
            }
        }
        for (x in listOf(w2, w)) {
            put(x, 0, 0, 1000, 340)
            keys(18, 115)
            Thread.sleep(600)
        }
    }

    private fun hidden(on: Boolean) {
        ProcessBuilder(
                "reg",
                "add",
                "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Explorer\\Advanced",
                "/v",
                "HideFileExt",
                "/t",
                "REG_DWORD",
                "/d",
                if (on) "1" else "0",
                "/f",
            )
            .redirectErrorStream(true)
            .start()
            .apply { inputStream.readBytes() }
            .waitFor()
    }

    private val mon = (fake("monitors") as JSONArray).getJSONArray(0)

    private fun to(x: Int, y: Int) {
        val a = (x * 65536L / mon.getInt(2)).toInt()
        val b = (y * 65536L / mon.getInt(3)).toInt()
        input(intArrayOf(6, 0, a shr 8, a, b shr 8, b))
    }

    private fun slide(x: Int, y: Int, tx: Int, ty: Int) {
        to(x, y)
        Thread.sleep(300)
        input(intArrayOf(2, 0, 1))
        Thread.sleep(400)
        for (k in 1..60) {
            to(x + (tx - x) * k / 60, y + (ty - y) * k / 60)
            Thread.sleep(25)
        }
        for (k in 0..5) {
            to(tx + k % 2, ty)
            Thread.sleep(120)
        }
        picture("24-while dragging")
        input(intArrayOf(2, 0, 0))
        Thread.sleep(2000)
    }

    private fun tabX(id: Long, n: String) = find(id, n).firstOrNull { it.getInt("kind") == 50019 }?.getInt("x") ?: -1

    private fun drag(from: Long, tab: String, to: Long) {
        val t = find(from, tab).firstOrNull { it.getInt("kind") == 50019 } ?: return
        val b = box(to)
        slide(
            t.getInt("x") + 40,
            t.getInt("y") + t.getInt("h") / 2,
            b.getInt("x") + b.getInt("w") * 55 / 100,
            b.getInt("y") + 22,
        )
    }

    private fun title(id: Long) = windows().firstOrNull { it.optLong("id") == id }?.getString("title").orEmpty()

    fun documents() {
        val d = folder("papers", "log.txt", "Catalog.txt")
        val other = folder("more papers", "log.txt")
        val n = ProcessBuilder("notepad.exe", File(d, "log.txt").path).start()
        val w = win { it.startsWith("log", true) } ?: return check("Notepad opened", false, fake("windows"))
        put(w, 100, 100, 700, 450)
        val at = { grab(400, 350) }
        check(
            "the document it was started with",
            paths(at()).let { it.size == 1 && same(it[0], File(d, "log.txt")) },
            at(),
        )
        // Notepad's own window for opening files can take many seconds here, and while it is up there is no file to
        // offer: least of all the one behind it.
        fun openIt(f: File, was: String) {
            keys(17, 79)
            until(15000) { windows().any { it.getString("title") == "Open" } }
            Thread.sleep(1200)
            val q = at()
            check("while a file is being chosen: none is offered", paths(q).isEmpty(), q)
            text(f.path)
            Thread.sleep(400)
            keys(13)
            check(
                "the chosen one opens",
                until(30000) {
                    windows().none { it.getString("title") == "Open" } &&
                        windows().any { it.optLong("id") == w && it.getString("title") != was }
                },
                windows().map { it.getString("title") }.take(5),
            )
            Thread.sleep(700)
        }
        openIt(File(d, "Catalog.txt"), title(w))
        val g = at()
        picture("28-another document")
        check(
            "another one opened since then, never the first",
            paths(g).none { it.endsWith("\\log.txt", true) } && g.getString("title").contains("Catalog"),
            g,
        )
        println("  what it offers: ${paths(g)}")
        openIt(File(other, "log.txt"), title(w))
        val h = at()
        check(
            "one of two files with the same name: the right one or none",
            paths(h).all { same(it, File(other, "log.txt")) } && h.getString("title").contains("log"),
            h,
        )
        println("  what it offers: ${paths(h)}")
        n.destroy()
        ProcessBuilder("taskkill", "/im", "notepad.exe", "/f").start().waitFor()
    }

    fun browser(exe: File) {
        fun open(vararg a: String) =
            ProcessBuilder(
                    exe.path,
                    "--no-first-run",
                    "--no-default-browser-check",
                    "--user-data-dir=${File(dir, "browser ${exe.nameWithoutExtension}")}",
                    *a,
                )
                .start()
        val chrome = exe.name.startsWith("chrome")
        val port = if (chrome) 47201 else 47200
        val app = if (chrome) "Google Chrome" else "Microsoft Edge"
        fun mine(t: String): Long? {
            var w: Long? = null
            until(20000) {
                w =
                    windows()
                        .firstOrNull { it.getString("app") == app && it.getString("title").startsWith(t) }
                        ?.getLong("id")
                w != null
            }
            return w
        }
        fun shows(g: JSONObject, p: String) = g.optString("app") == app && paths(g) == listOf(p)
        val srv = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", port), 0)
        srv.createContext("/") { x ->
            val b =
                ("<title>Page ${x.requestURI.path.drop(1)}</title><body><input value='wrong.example.net' " +
                        "style='width:300px'><p>${x.requestURI}</p><iframe src='/inside' " +
                        "style='position:absolute;left:0;top:200px;width:100%;height:300px'></iframe>")
                    .toByteArray()
            x.responseHeaders.add("Content-Type", "text/html")
            x.sendResponseHeaders(200, b.size.toLong())
            x.responseBody.use { it.write(b) }
        }
        srv.start()
        val u = "http://127.0.0.1:$port"
        open("$u/one", "$u/two", "$u/three")
        val w = mine("Page ") ?: return check("a browser with three tabs", false, fake("windows"))
        Thread.sleep(2500)
        put(w, 0, 0, 1000, 700)
        // When the browser before this one was closed, Windows may have handed the keyboard to a notification. A click
        // brings it here.
        click(700, 180)
        for ((k, n) in listOf("one", "two", "three").withIndex()) {
            until(8000) {
                keys(17, 49 + k)
                Thread.sleep(900)
                box(w).getString("title").startsWith("Page $n")
            }
            check(
                "the browser's tab $n",
                shows(grab(700, 600), "$u/$n") && shows(grab(300, 60), "$u/$n"),
                "${grab(700, 600)} ${paths(grab(300, 60))}",
            )
        }
        check("a page inside a page: the outer one", paths(grab(500, 450)) == listOf("$u/three"), paths(grab(500, 450)))
        keys(17, 76)
        text("half.example.org")
        Thread.sleep(500)
        picture("29-half typed")
        check(
            "a half typed address isn't taken for the page",
            paths(grab(700, 600)) == listOf("$u/three"),
            paths(grab(700, 600)),
        )
        check("nor when aiming at the bar itself", paths(grab(300, 60)) == listOf("$u/three"), paths(grab(300, 60)))
        keys(27)
        keys(27)
        open("--new-window", "$u/four")
        val w2 = mine("Page four")
        if (w2 == null) check("a second browser window", false, fake("windows"))
        else {
            Thread.sleep(1500)
            put(w, 0, 0, 500, 700)
            put(w2, 500, 0, 500, 700)
            check(
                "two browser windows: each its own page",
                paths(grab(250, 600)) == listOf("$u/three") && paths(grab(750, 600)) == listOf("$u/four"),
                "${paths(grab(250, 600))} ${paths(grab(750, 600))}",
            )
            picture("30-two browsers")
        }
        keys(17, 84)
        Thread.sleep(1500)
        check(
            "a new empty tab: no page of another tab",
            paths(grab(750, 600)).none { it.startsWith(u) },
            paths(grab(750, 600)),
        )
        srv.stop(0)
        // Whatever comes next must not find these windows.
        ProcessBuilder("taskkill", "/im", exe.name, "/f", "/t").start().waitFor()
        Thread.sleep(800)
    }

    /**
     * A page built like most are, with boxes in boxes, a head that stays, cards and links over two lines. Also in an
     * app that is built like Chrome but isn't one.
     */
    fun deep(exe: File, own: Boolean) {
        val app = if (own) File(exe.parentFile, "mailer.exe").also { exe.copyTo(it, true) } else exe
        val what = if (own) "an app built like ${exe.nameWithoutExtension}" else exe.nameWithoutExtension
        val port = 47320 + exe.name.length + if (own) 1 else 0
        fun boxed(n: Int, s: String): String =
            if (n == 0) s else "<div class=b$n><div>" + boxed(n - 1, s) + "</div></div>"
        val html =
            "<title>Deep page</title><meta charset=utf-8><style>body{margin:0;font:15px " +
                "sans-serif}header{position:sticky;top:0;background:#eef;height:50px;z-index:2}article{width:300px;height:170px;margin:10px;float:left;border:1px " +
                "solid #ccc}p{margin:6px}</style><header><nav><ul style='margin:0'><li><a " +
                "href='/home'>Home</a></li></ul></nav></header>" +
                boxed(
                    12,
                    "<main><section>" +
                        (1..400).joinToString("") {
                            "<article><div><div><h3 style='margin:6px'><a href='/story$it'>Story number " +
                                "$it</a></h3></div><p>Some words before <a href='/more$it'>a link that is long " +
                                "enough to go on over two lines of this</a> and after it.</p><div><span><a " +
                                "href='/by$it'>Writer $it</a></span> <button>Like</button></div></div></article>"
                        } +
                        "</section></main>",
                )
        val srv = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", port), 0)
        srv.createContext("/") { x ->
            val b = html.toByteArray()
            x.responseHeaders.add("Content-Type", "text/html")
            x.sendResponseHeaders(200, b.size.toLong())
            x.responseBody.use { it.write(b) }
        }
        srv.start()
        val u = "http://127.0.0.1:$port"
        ProcessBuilder(
                app.path,
                "--no-first-run",
                "--no-default-browser-check",
                "--user-data-dir=${File(dir, "deep ${app.nameWithoutExtension}")}",
                "--app=$u",
            )
            .start()
        val w =
            win(25000) { it.startsWith("Deep page") } ?: return check("$what: the page opens", false, fake("windows"))
        Thread.sleep(1500)
        put(w, 0, 0, 1000, 690)
        ask("aim", "on" to true)
        Thread.sleep(2500)
        ask("aim", "on" to false)
        fun ask3(px: Int, py: Int): Pair<List<JSONObject>, String> {
            near(px, py, 110)
            Thread.sleep(300)
            return near(px, py, 110)
        }
        val s = until(8000) { ask3(400, 200).first.isNotEmpty() }
        val one = ask3(400, 200)
        picture("34-deep ${app.nameWithoutExtension}")
        val story = one.first.firstOrNull { it.optString("name").startsWith("Story") }
        check(
            "$what: the links of a card",
            s &&
                one.first.any { "/story" in it.optString("url") } &&
                one.first.any { "/more" in it.optString("url") } &&
                one.first.map { it.optString("url") }.let { it.size == it.toSet().size },
            "${one.second} ${one.first}",
        )
        val base = ask("near", "m" to 0, "x" to 400, "y" to 200, "r" to 110).optJSONObject("base")
        check(
            "$what: and it says what a grab takes otherwise",
            base?.optString("kind") == if (own) "window" else "page",
            base,
        )
        for (l in one.first.filter { "/story" in it.optString("url") || "/more" in it.optString("url") }.take(4)) {
            val at = l.getJSONArray("at")
            val g = grab(at.getInt(0), at.getInt(1))
            check(
                "$what: a grab there takes that very link",
                list(g.getJSONArray("items")).firstOrNull { it.optString("kind") == "link" }?.optString("url") ==
                    l.optString("url"),
                "${l.optString("url")} at $at: ${g.getJSONArray("items")}",
            )
        }
        val t =
            (1..8)
                .map { k ->
                    val q = System.nanoTime()
                    near(200 + k * 80, 150 + k * 50, 110)
                    (System.nanoTime() - q) / 1_000_000
                }
                .sorted()
        check("$what: that takes little time", t[4] < 330, "$t ms")
        if (own && story != null) {
            val b = grab(700, 660 - 8)
            println("  between the cards: ${b.getJSONArray("items")}")
        }
        srv.stop(0)
        ProcessBuilder("taskkill", "/im", app.name, "/f", "/t").start().waitFor()
        Thread.sleep(800)
        if (own) app.delete()
    }

    /**
     * Thumbnails whose own link is hidden from everything that reads the page, as many video sites, shops and searches
     * do it.
     */
    fun thumbs(exe: File) {
        val name = exe.nameWithoutExtension
        val app =
            when (name) {
                "chrome" -> "Google Chrome"
                "msedge" -> "Microsoft Edge"
                else -> "Firefox"
            }
        val port = 47340 + name.length
        fun photo(n: Int): ByteArray {
            val w = 480
            val h = 270
            val i = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
            val g = i.createGraphics()
            val r = java.util.Random(n * 31L)
            g.paint =
                java.awt.GradientPaint(
                    0f,
                    0f,
                    java.awt.Color(r.nextInt(255), r.nextInt(255), r.nextInt(255)),
                    w.toFloat(),
                    h.toFloat(),
                    java.awt.Color(r.nextInt(255), r.nextInt(255), r.nextInt(255)),
                )
            g.fillRect(0, 0, w, h)
            repeat(14) {
                g.color = java.awt.Color(r.nextInt(255), r.nextInt(255), r.nextInt(255))
                g.fillOval(r.nextInt(w), r.nextInt(h), 30 + r.nextInt(120), 20 + r.nextInt(90))
            }
            g.color = java.awt.Color.BLACK
            g.fillRect(0, h * 2 / 3, w / 3, h / 3)
            if (n in 100..199 && n % 6 == 2) {
                g.color = java.awt.Color(0, 0, 0, 205)
                g.fillRect(0, 0, w, h)
            }
            if (n in 100..199 && n % 6 == 4) {
                g.color = java.awt.Color(18, 18, 18)
                g.fillRect(0, 0, w, h)
            }
            g.color = java.awt.Color.WHITE
            g.font = java.awt.Font("SansSerif", 1, 44)
            g.drawString("No $n", 170, 150)
            g.dispose()
            return java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(i, "jpg", it) }.toByteArray()
        }
        fun pic(n: Int, w: Int, h: Int) =
            "<a class=pic aria-hidden=true tabindex=-1 href='/v$n' style='width:${w}px;height:${h}px'><img " +
                "src='/p$n.jpg' width=$w height=$h alt=''><span class=time>1:0${n % 10}</span></a>"
        fun title(n: Int) = "<a class=title href='/v$n'>Clip number $n and a name that goes on</a>"
        val more = "<button class=more aria-label=More>&#8942;</button>"
        val css =
            "<meta charset=utf-8><style>body{margin:0;font:15px " +
                "sans-serif}.dark{background:#0f0f0f;color:#eee}a{text-decoration:none;color:inherit}.pic{display:block;position:relative;flex:none}.pic " +
                "img{border-radius:8px;display:block;object-fit:cover}.time{position:absolute;right:6px;bottom:6px;background:#000c;color:#fff;font-size:11px;padding:1px " +
                "4px}.row{display:flex;gap:8px;margin-bottom:8px}.more{background:none;border:0;color:inherit}.title{font-weight:bold;display:inline}small{display:block;opacity:.7}.face{width:36px;height:36px;border-radius:18px;overflow:hidden;flex:none}</style>"
        val pages =
            mapOf(
                "side" to
                    "<title>Side list</title><body class=dark><div " +
                        "style='position:absolute;left:380px;top:20px;width:420px'>" +
                        (1..6).joinToString("") {
                            "<div class=row>${pic(it, 168, 94)}<div style='flex:1'><h3 " +
                                "style='margin:0;font-size:14px'>${title(it)}</h3><small>Some " +
                                "channel</small><small>12k views</small></div>$more</div>"
                        } +
                        "</div>",
                "grid" to
                    "<title>Grid list</title><body><div " +
                        "style='position:absolute;left:20px;top:20px;display:grid;grid-template-columns:repeat(3,300px);gap:30px " +
                        "16px'>" +
                        (11..16).joinToString("") {
                            "<div>${pic(it, 300, 168)}<div style='display:flex;gap:12px;margin-top:12px'><a " +
                                "class=face aria-hidden=true tabindex=-1 href='/@face$it'><img " +
                                "src='/p${it + 40}.jpg' width=36 height=36></a><div style='flex:1'><h3 " +
                                "style='margin:0;font-size:15px'>${title(it)}</h3><small><a " +
                                "href='/@channel$it'>Channel $it</a></small><small>3 days " +
                                "ago</small></div>$more</div></div>"
                        } +
                        "</div>",
                // As long as the first page of a big site after some scrolling: listing its pieces takes a browser
                // long.
                "full" to
                    "<title>Full list</title><body><div " +
                        "style='position:absolute;left:20px;top:20px;display:grid;grid-template-columns:repeat(3,300px);gap:30px " +
                        "16px'>" +
                        (51..1550).joinToString("") {
                            "<div>${if (it < 60) pic(it, 300, 168) else "<div style='width:300px;height:168px;background:#ddd'></div>"}<div " +
                                "style='display:flex;gap:12px;margin-top:12px'><a class=face aria-hidden=true " +
                                "tabindex=-1 href='/@face$it'></a><div style='flex:1'><h3 " +
                                "style='margin:0;font-size:15px'>${title(it)}</h3><small><a " +
                                "href='/@channel$it'>Channel $it</a></small><small>3 days " +
                                "ago</small></div>$more</div></div>"
                        } +
                        "</div>",
                // A page with a film that plays: its colours glow softly over the list beside it, below it are comments
                // without end, and everything is drawn anew all the time.
                "watch" to
                    "<title>Watch " +
                        "list</title><style>header{position:fixed;top:0;left:0;right:0;height:40px;background:#0f0f0fee;z-index:9}.c{margin:14px " +
                        "0}</style><body class=dark><header></header><canvas id=g width=96 height=54 " +
                        "style='position:absolute;left:-60px;top:0;width:640px;height:420px;filter:blur(50px);opacity:.5;transform:scale(1.15)'></canvas><video " +
                        "id=v muted autoplay " +
                        "style='position:absolute;left:16px;top:56px;width:500px;height:281px;border-radius:12px;background:#000'></video><div " +
                        "style='position:absolute;left:16px;top:350px;width:500px'><h2>The film that plays</h2>" +
                        (1..700).joinToString("") {
                            "<div class=c><a href='/@someone$it'>@someone$it</a> <small>2 days " +
                                "ago</small><div>Words of a comment, number $it, and some more of them so that it " +
                                "takes two lines here</div><button>Like</button> <button>Reply</button></div>"
                        } +
                        "</div><div style='position:absolute;left:540px;top:56px;width:402px'>" +
                        (101..144).joinToString("") {
                            "<div class=row>${pic(it, 168, 94)}<div style='flex:1'><h3 " +
                                "style='margin:0;font-size:14px;line-height:20px'>${title(it)}</h3><small>Some " +
                                "channel</small><small>12k views</small></div>$more</div>"
                        } +
                        "</div><script>const c=document.createElement('canvas');c.width=640;c.height=360;const " +
                        "x=c.getContext('2d'),g=document.getElementById('g').getContext('2d');let n=0;(function " +
                        "f(){n++;x.fillStyle='hsl('+n%360+',80%,60%)';x.fillRect(0,0,640,360);x.fillStyle='#fff';x.fillRect(n*3%640,120,90,90);if(n%6==0)g.drawImage(c,0,0,96,54);requestAnimationFrame(f)})();document.getElementById('v').srcObject=c.captureStream(30);scrollTo(0,+(location.search.slice(3)||0))</script>",
                "shorts" to
                    "<title>Tall list</title><body class=dark><div " +
                        "style='position:absolute;left:20px;top:20px;display:flex;gap:8px'>" +
                        (21..24).joinToString("") {
                            "<div style='width:210px'>${pic(it, 210, 374)}<h3 style='margin:8px 0 " +
                                "0;font-size:15px'>${title(it)}</h3><small>9k views</small></div>"
                        } +
                        "</div>",
                "search" to
                    "<title>Search list</title><body><div style='position:absolute;left:120px;top:20px;width:640px'>" +
                        (31..34).joinToString("") {
                            "<div style='margin-bottom:26px'><small>site$it.example</small><h3 style='margin:2px " +
                                "0 8px;font-size:19px;font-weight:normal'>${title(it)}</h3><div " +
                                "style='display:flex;gap:14px'>${pic(it, 120, 84)}<div>Words that describe the page, " +
                                "and some more of them, so that there are two or three lines beside the " +
                                "picture.</div></div></div>"
                        } +
                        "</div>",
                "shop" to
                    "<title>Shop list</title><body style='background:#eee'><div " +
                        "style='position:absolute;left:20px;top:20px;display:grid;grid-template-columns:repeat(4,220px);gap:24px'>" +
                        (41..44).joinToString("") {
                            "<div>${pic(it, 220, 220)}<h3 style='margin:10px 0 " +
                                "4px;font-size:15px'>${title(it)}</h3><b>$ 1$it</b><small><a href='/reviews$it'>12 " +
                                "reviews</a></small></div>"
                        } +
                        "</div><a href='/advert' style='position:absolute;left:20px;top:400px'><img " +
                        "src='/p77.jpg' width=300 height=160 alt='An advert with a link of its own'></a><img " +
                        "src='/p78.jpg' width=300 height=160 alt='' " +
                        "style='position:absolute;left:560px;top:400px'>",
            )
        val srv = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", port), 0)
        srv.executor = java.util.concurrent.Executors.newFixedThreadPool(6)
        srv.createContext("/") { x ->
            val q = x.requestURI.path.drop(1)
            val b =
                if (q.endsWith(".jpg")) photo(q.drop(1).dropLast(4).toInt())
                else (css + (pages[q] ?: "<title>Other</title>")).toByteArray()
            x.responseHeaders.add("Content-Type", if (q.endsWith(".jpg")) "image/jpeg" else "text/html")
            x.sendResponseHeaders(200, b.size.toLong())
            x.responseBody.use { it.write(b) }
        }
        srv.start()
        val u = "http://127.0.0.1:$port"
        val prof = File(dir, "thumbs $name").apply { mkdirs() }
        File(prof, "user.js")
            .writeText(
                listOf(
                        "browser.aboutwelcome.enabled" to "false",
                        "termsofuse.bypassNotification" to "true",
                        "datareporting.policy.dataSubmissionEnabled" to "false",
                        "browser.shell.checkDefaultBrowser" to "false",
                        "browser.startup.homepage_override.mstone" to "\"ignore\"",
                    )
                    .joinToString("\n") { "user_pref(\"${it.first}\", ${it.second});" }
            )
        if (name == "firefox") ProcessBuilder(exe.path, "-no-remote", "-profile", prof.path, "$u/side").start()
        else
            ProcessBuilder(exe.path, "--no-first-run", "--no-default-browser-check", "--user-data-dir=$prof", "$u/side")
                .start()
        var w = 0L
        if (
            !until(25000) {
                windows()
                    .firstOrNull { it.getString("app").contains(app) && it.getString("title").startsWith("Side list") }
                    ?.let { w = it.getLong("id") } != null
            }
        )
            return check("$app with thumbnails", false, fake("windows"))
        Thread.sleep(1500)
        put(w, 0, 0, 1010, 720)
        val took = ArrayList<Long>()
        val all = ArrayList<String>()
        var tried = 0
        var below = 0
        fun link(g: JSONObject) = list(g.getJSONArray("items")).filter { it.optString("kind") == "link" }
        var how = ""
        fun held(px: Int, py: Int): JSONObject? {
            val s = System.nanoTime()
            val j = ask("near", "m" to 0, "x" to px, "y" to py, "r" to 110)
            how = "${j.optInt("ms")} ms: ${j.optString("how")}"
            val l = list(j.getJSONArray("spots"))
            took += (System.nanoTime() - s) / 1_000_000
            return l.firstOrNull {
                it.getJSONArray("box").let { b ->
                    px >= b.getInt(0) &&
                        px < b.getInt(0) + b.getInt(2) &&
                        py >= b.getInt(1) &&
                        py < b.getInt(1) + b.getInt(3)
                }
            }
        }

        /**
         * Each picture of a page at several places. [where] says how it lies to its title: left, top, width, height.
         */
        fun page(q: String, n: IntRange, top: Int = 90, where: (JSONObject) -> List<Int>) {
            if (q != "side") {
                keys(17, 76)
                text("$u/$q")
                keys(13)
                Thread.sleep(2200)
            }
            val bad = ArrayList<String>()
            var seen = 0
            val tried0 = tried
            near(500, 400, 110)
            Thread.sleep(700)
            // Windows asks whether this browser may stay on the taskbar, right over the page.
            find(0, "No, thanks")
                .firstOrNull { it.getInt("h") > 0 }
                ?.let { b ->
                    click(b.getInt("x") + b.getInt("w") / 2, b.getInt("y") + b.getInt("h") / 2)
                    Thread.sleep(1200)
                    /* After that nobody has the keyboard. */ click(600, 18)
                    Thread.sleep(300)
                }
            // Right below one of our own markers nobody can tell what is there, not even someone who looks at the
            // monitor.
            val marks =
                list(ask("aim", "on" to true).getJSONArray("monitors").getJSONObject(0).getJSONArray("marks")).map {
                    val e = it.getInt("s") / 6
                    java.awt.Rectangle(it.getInt("x") - e, it.getInt("y") - e, e * 8, e * 8)
                }
            Thread.sleep(250)
            for (k in n) {
                val t =
                    find(w, "Clip number $k and a name that goes on").firstOrNull {
                        it.getInt("kind") == 50005 && it.getInt("h") > 0
                    } ?: continue
                val (l, o, pw, ph) = where(t)
                if (o < top || o + ph > 700) continue
                seen++
                for ((fx, fy) in listOf(.5 to .5, .1 to .12, .9 to .85, .12 to .9, .8 to .2)) {
                    val px = l + (pw * fx).toInt()
                    val py = o + (ph * fy).toInt()
                    if (marks.any { it.contains(px, py) }) {
                        below++
                        val g = held(px, py)?.optString("url")
                        if (g != null && g != "$u/v$k")
                            bad += "$k under a marker at $px,$py holds ${g.substringAfterLast('/')}"
                        continue
                    }
                    tried++
                    val h = held(px, py)
                    if (h?.optString("url") != "$u/v$k") {
                        bad += "$k at $px,$py holds ${h?.optString("url")?.substringAfterLast('/')}"
                        println("    $k at $px,$py, $how")
                    } else {
                        val at = h.getJSONArray("at")
                        val g = link(grab(at.getInt(0), at.getInt(1)))
                        if (g.firstOrNull()?.optString("url") != "$u/v$k")
                            bad += "$k grabbed ${g.map { it.optString("url") }}"
                    }
                    if (fx == .5) {
                        val j = grab(px, py)
                        val g = link(j)
                        if (j.optString("why") != "") println("    $k straight away: ${j.optString("why")}")
                        if (g.firstOrNull()?.optString("url") != "$u/v$k")
                            bad += "$k straight away ${g.map { it.optString("url").substringAfterLast('/') }}"
                    }
                }
            }
            // Whoever aims stays there for a while: it must never let go in between.
            val t = n.firstNotNullOfOrNull { k ->
                find(w, "Clip number $k and a name that goes on")
                    .firstOrNull { it.getInt("kind") == 50005 && it.getInt("h") > 0 }
                    ?.let { k to where(it) }
                    ?.takeIf { it.second[1] >= top && it.second[1] + it.second[3] <= 700 }
            }
            if (t != null) {
                val (k, b) = t
                val r = java.util.Random(5)
                var lost = 0
                var grabs = 0
                var none = 0
                val slow = ArrayList<Long>()
                repeat(40) { i ->
                    val px = b[0] + (b[2] * (.15 + .7 * r.nextDouble())).toInt()
                    val py = b[1] + (b[3] * (.15 + .7 * r.nextDouble())).toInt()
                    if (marks.any { it.contains(px, py) }) return@repeat
                    val s0 = System.nanoTime()
                    val h = held(px, py)
                    slow += (System.nanoTime() - s0) / 1_000_000
                    if (h?.optString("url") != "$u/v$k") {
                        lost++
                        if (lost < 4) println("    look $i at $px,$py, $how")
                    }
                    Thread.sleep(180)
                    if (i % 4 == 0) {
                        val j = grab(px, py)
                        val g = link(j)
                        grabs++
                        if (g.firstOrNull()?.optString("url") != "$u/v$k") {
                            none++
                            println("    grab $i at $px,$py: ${j.optString("why")} $g")
                        } else if ("second" in j.optString("why")) println("    grab $i: ${j.optString("why")}")
                    }
                }
                slow.sort()
                check(
                    "$app, $q: and it holds on to it",
                    lost == 0 && slow.isNotEmpty(),
                    "$lost of ${slow.size} looks lost it, middle ${slow.getOrNull(slow.size / 2)} ms, slowest " +
                        "${slow.lastOrNull()} ms",
                )
                check("$app, $q: and each grab there takes it", none == 0 && grabs > 0, "$none of $grabs found nothing")
            }
            picture("35-thumbs ${q.filter { it.isLetterOrDigit() }} $name")
            println(
                "    $app, $q: right at ${tried - tried0 - bad.count { " holds " in it && "under" !in it }} of " +
                    "${tried - tried0} places"
            )
            check(
                "$app, $q: each picture gives its own title's link",
                seen >= 2 && bad.isEmpty(),
                "$seen pictures, $below places under a marker so far; ${bad.take(6)}",
            )
            all += bad
        }
        ask("aim", "on" to true)
        Thread.sleep(1500)
        // A browser gets its page ready for reading only once someone asks, so the very first looks can find nothing.
        find(w, "Clip number 2 and a name that goes on")
            .firstOrNull { it.getInt("kind") == 50005 }
            ?.let { t ->
                val s = System.nanoTime()
                val ok = until(6000) { near(t.getInt("x") - 90, t.getInt("y") + 40, 110).first.isNotEmpty() }
                check("$app: ready soon after the first look", ok, "${(System.nanoTime() - s) / 1_000_000} ms")
            }
        /** The very first look and the very first grab on a page that only just opened. */
        fun fresh(q: String, k: Int, where: (JSONObject) -> List<Int>) {
            fun open(n: Int) {
                keys(17, 76)
                text("$u/$q?$n")
                keys(13)
            }
            open(0)
            Thread.sleep(2500)
            near(500, 400, 110)
            Thread.sleep(500)
            val t =
                find(w, "Clip number $k and a name that goes on").firstOrNull {
                    it.getInt("kind") == 50005 && it.getInt("h") > 0
                } ?: return println("    $q: no clip $k")
            val (l, o, pw, ph) = where(t)
            val px = l + pw / 2
            val py = o + ph / 2
            println("    $q measured: ${fake("measure", "x" to px, "y" to py)}")
            val bad = ArrayList<String>()
            for (n in 1..16) {
                open(n)
                Thread.sleep(if (n % 2 == 0) 900 else 1800)
                ask("aim", "on" to true)
                Thread.sleep(250)
                if (n % 4 < 2) {
                    val h = held(px, py)
                    if (h?.optString("url") != "$u/v$k") bad += "look $n: ${h?.optString("url")}, $how"
                }
                val s = System.nanoTime()
                val j = grab(px, py)
                if (link(j).firstOrNull()?.optString("url") != "$u/v$k")
                    bad += "grab $n after ${(System.nanoTime() - s) / 1_000_000} ms: ${j.optString("why")} ${link(j)}"
                val again = held(px, py)
                if (again?.optString("url") != "$u/v$k") bad += "look after $n: ${again?.optString("url")}, $how"
            }
            println("    $app, $q just opened, ${bad.size} misses")
            bad.forEach { println("      $it") }
        }
        fresh("shorts", 21) { t -> listOf(t.getInt("x"), t.getInt("y") - 382, 210, 374) }
        fresh("full", 52) { t -> listOf(t.getInt("x") - 48, t.getInt("y") - 180, 300, 168) }
        fresh("grid", 12) { t -> listOf(t.getInt("x") - 48, t.getInt("y") - 180, 300, 168) }
        page("side", 1..6) { t -> listOf(t.getInt("x") - 176, t.getInt("y") - 1, 168, 94) }
        page("grid", 11..16) { t -> listOf(t.getInt("x") - 48, t.getInt("y") - 180, 300, 168) }
        page("full", 51..56) { t -> listOf(t.getInt("x") - 48, t.getInt("y") - 180, 300, 168) }
        for (y in listOf("", "?y=350", "?y=1500")) page("watch$y", 101..124, 150) { t ->
            listOf(t.getInt("x") - 176, t.getInt("y") - 1, 168, 94)
        }
        page("shorts", 21..24) { t -> listOf(t.getInt("x"), t.getInt("y") - 382, 210, 374) }
        page("search", 31..34) { t -> listOf(t.getInt("x"), t.getInt("y") + t.getInt("h") + 9, 120, 84) }
        page("shop", 41..44) { t -> listOf(t.getInt("x"), t.getInt("y") - 230, 220, 220) }
        val t = find(w, "Clip number 41 and a name that goes on").firstOrNull { it.getInt("kind") == 50005 }
        if (t != null) {
            val top = t.getInt("y") - 230 - 20
            val ad = held(t.getInt("x") + 100, top + 470)
            check("$app: a picture with a link of its own keeps it", ad?.optString("url") == "$u/advert", ad)
            val none = held(t.getInt("x") + 690, top + 480)
            val g = link(grab(t.getInt("x") + 690, top + 480))
            check(
                "$app: a picture that belongs to nothing gets nobody's link",
                none == null && g.none { it.optInt("far") == 0 },
                "$none $g",
            )
            fun maybe(x: Int, y: Int) =
                ask("near", "m" to 0, "x" to x, "y" to y, "r" to 90).optBoolean("maybe") to
                    grab(x, y).optBoolean("maybe")
            val lone = maybe(t.getInt("x") + 690, top + 480)
            val bare = maybe(t.getInt("x") + 700, top + 330)
            check(
                "$app: there the phone is told to ask, and beside it isn't",
                lone == (true to true) && bare == (false to false),
                "on the picture $lone, on the empty page $bare",
            )
        }
        took.sort()
        check(
            "$app: aiming at them stays quick",
            took[took.size / 2] < 330,
            "middle ${took[took.size / 2]} ms, slowest ${took.last()} ms of ${took.size}",
        )
        ask("aim", "on" to false)
        srv.stop(0)
        ProcessBuilder("taskkill", "/im", exe.name, "/f", "/t").start().waitFor()
        Thread.sleep(800)
    }

    /** Links in pages, and the words of windows. */
    fun words(exe: File) {
        val name = exe.nameWithoutExtension
        val app =
            when (name) {
                "chrome" -> "Google Chrome"
                "msedge" -> "Microsoft Edge"
                else -> "Firefox"
            }
        val port = 47300 + name.length
        val html =
            """<title>Links</title><meta charset=utf-8><body style="margin:0;font:16px sans-serif;background:#fff">
            <div style="position:absolute;left:40px;top:40px"><a href="/first">The first link</a></div>
            <div style="position:absolute;left:40px;top:62px"><a href="/second">The second link right under it</a></div>
            <div style="position:absolute;left:40px;top:140px"><a href="https://example.org/picture?a=1&b=2">
            <svg width=120 height=60><rect width=120 height=60 fill="#36c"/></svg></a></div>
            <div style="position:absolute;left:40px;top:240px"><a href="javascript:alert(1)">Not a web address</a></div>
            <p id=t style="position:absolute;left:40px;top:300px;width:500px">Plain words about nothing in particular, number 4711.</p>
            <input type=password value="hunter-secret-9" style="position:absolute;left:40px;top:380px;width:300px">
            <input id=f value="a field in the page" style="position:absolute;left:40px;top:420px;width:300px">""" +
                (1..1500).joinToString("") {
                    "<p style='position:absolute;left:600px;top:${40 + it * 22}px'><a href='/n$it'>Row $it</a></p>"
                }
        val srv = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", port), 0)
        srv.createContext("/") { x ->
            val b = html.toByteArray()
            x.responseHeaders.add("Content-Type", "text/html")
            x.sendResponseHeaders(200, b.size.toLong())
            x.responseBody.use { it.write(b) }
        }
        srv.start()
        val u = "http://127.0.0.1:$port"
        val prof = File(dir, "words $name").apply { mkdirs() }
        File(prof, "user.js")
            .writeText(
                listOf(
                        "browser.aboutwelcome.enabled" to "false",
                        "termsofuse.bypassNotification" to "true",
                        "datareporting.policy.dataSubmissionEnabled" to "false",
                        "browser.shell.checkDefaultBrowser" to "false",
                        "browser.startup.homepage_override.mstone" to "\"ignore\"",
                    )
                    .joinToString("\n") { "user_pref(\"${it.first}\", ${it.second});" }
            )
        if (name == "firefox") ProcessBuilder(exe.path, "-no-remote", "-profile", prof.path, u).start()
        else
            ProcessBuilder(exe.path, "--no-first-run", "--no-default-browser-check", "--user-data-dir=$prof", u).start()
        var id: Long? = null
        until(25000) {
            id =
                windows()
                    .firstOrNull {
                        it.getString("app").contains(app.substringAfter("Mozilla ")) &&
                            it.getString("title").startsWith("Links")
                    }
                    ?.getLong("id")
            id != null
        }
        val w = id ?: return check("$app with links", false, fake("windows"))
        Thread.sleep(1500)
        put(w, 0, 0, 1000, 700)
        click(350, 560)
        ask("aim", "on" to true)
        Thread.sleep(2500)
        ask("aim", "on" to false)
        for (k in 1..5) {
            val t0 = System.nanoTime()
            val g0 = grab(100, 200)
            println("  look $k: ${(System.nanoTime() - t0) / 1_000_000} ms, ${g0.getJSONArray("items")}")
            if (g0.getJSONArray("items").length() > 0) break
            println("    " + fake("chain", "x" to 100, "y" to 200))
            Thread.sleep(400)
        }
        picture("30-first look $name")
        fun at(n: String) =
            find(w, n).firstOrNull { it.getInt("w") > 0 && it.getInt("h") > 0 && it.getInt("kind") == 50005 }
                ?: find(w, n).firstOrNull { it.getInt("w") > 0 }
        fun links(g: JSONObject) = list(g.getJSONArray("items")).filter { it.optString("kind") == "link" }
        val a = at("The first link") ?: return check("$app: the first link is there", false, find(w, "The first link"))
        val x = a.getInt("x")
        val y = a.getInt("y")
        val t1 = System.nanoTime()
        val g = grab(x + 20, y + a.getInt("h") / 2)
        val ms = (System.nanoTime() - t1) / 1_000_000
        picture("31-links $name")
        check(
            "$app: the link under the aim comes first",
            links(g).firstOrNull()?.optString("url") == "$u/first" &&
                links(g)[0].optString("name") == "The first link" &&
                links(g)[0].optInt("far") == 0,
            "$ms ms, ${links(g)}",
        )
        check(
            "$app: the page is still there after it",
            list(g.getJSONArray("items")).last().let {
                it.optString("kind") == "page" && it.optString("url").trimEnd('/') == u
            },
            g,
        )
        check("$app: the near one is offered too", links(g).any { it.optString("url") == "$u/second" })
        check(
            "$app: its place on the screen",
            links(g)[0].getJSONArray("box").let {
                kotlin.math.abs(it.getInt(0) - x) < 3 && kotlin.math.abs(it.getInt(1) - y) < 3
            },
        )
        val tn = System.nanoTime()
        val near = links(grab(x + 20, y - 12))
        val mn = (System.nanoTime() - tn) / 1_000_000
        check(
            "$app: aimed a little beside it, it is still found",
            near.firstOrNull()?.optString("url") == "$u/first" && near[0].optInt("far") > 0,
            "$mn ms, $near",
        )
        val p = links(grab(x + 60, y + 130))
        check(
            "$app: a picture that is a link",
            p.firstOrNull()?.optString("url") == "https://example.org/picture?a=1&b=2",
            p,
        )
        check(
            "$app: nothing that isn't a web address",
            links(grab(x + 30, y + 205)).none { "javascript" in it.optString("url") },
            links(grab(x + 30, y + 205)),
        )
        check(
            "$app: where no link is, none is offered",
            links(grab(x + 60, y + 270)).isEmpty(),
            links(grab(x + 60, y + 270)),
        )
        val n1 = near(x + 20, y + 10, 90)
        check(
            "$app: what the aim can hold on to: both links, once each",
            n1.first.count { it.optString("url") == "$u/first" } == 1 &&
                n1.first.count { it.optString("url") == "$u/second" } == 1 &&
                n1.first[0].optString("url") == "$u/first" &&
                n1.first.all { it.getJSONArray("at").let { a -> it.around(a.getInt(0), a.getInt(1)) } } &&
                n1.first.map { it.optString("url") }.let { it.size == it.toSet().size } &&
                n1.first.none { "javascript" in it.optString("url") },
            "${n1.second} ${n1.first}",
        )
        val many = (1..8).map { near(x + 570, y + 30 + it * 26, 110) }
        check(
            "$app: in a long list of links most of the near ones",
            many.all { it.first.size >= 6 },
            many.map { it.second },
        )
        val slow =
            (1..8)
                .map { k ->
                    val s = System.nanoTime()
                    near(x + 620, y + 40 + k * 37, 110)
                    (System.nanoTime() - s) / 1_000_000
                }
                .sorted()
        check("$app: that takes little time", slow[4] < 300, "$slow ms")
        run {
            find(0, "No, thanks")
                .firstOrNull { it.getInt("h") > 0 }
                ?.let { b ->
                    click(b.getInt("x") + b.getInt("w") / 2, b.getInt("y") + b.getInt("h") / 2)
                    Thread.sleep(1200)
                    click(350, 560)
                }
            val s = System.nanoTime()
            val e =
                list(
                        ask("near", "m" to 0, "x" to x + 640, "y" to y + 300, "r" to 270, "all" to true)
                            .getJSONArray("spots")
                    )
                    .map { it.optString("url").substringAfterLast('/') }
                    .filter { it.startsWith("n") }
                    .map { it.drop(1).toInt() }
                    .sorted()
            val ms = (System.nanoTime() - s) / 1_000_000
            check(
                "$app: for a still picture, every link in that part",
                e.size >= 23 && e.zipWithNext().all { it.second == it.first + 1 } && ms < 2500,
                "$ms ms, ${e.size} links: ${e.firstOrNull()} to ${e.lastOrNull()}",
            )
        }
        val times =
            (1..12)
                .map {
                    val s = System.nanoTime()
                    grab(x + 620, y + 40 + it * 30)
                    (System.nanoTime() - s) / 1_000_000
                }
                .sorted()
        check("$app: quick, on a page with 1,500 links", times[6] < 700, "$times ms")
        // Words
        fun read(how: String = "") =
            try {
                ask("read", "window" to w, "m" to 0, "x" to x + 60, "y" to y + 270, "how" to how)
            } catch (e: Exception) {
                obj("err" to e.message)
            }
        val t2 = System.nanoTime()
        val r = read()
        val mr = (System.nanoTime() - t2) / 1_000_000
        check("$app: nobody waits long for words", mr < 3500, "$mr ms")
        check(
            "$app: the words of the page",
            r.optString("text").contains("number 4711") && r.optString("text").contains("The first link"),
            "${(System.nanoTime() - t2) / 1_000_000} ms, ${r.optString("how")}, ${r.optString("err")}, " +
                "${r.optString("text").length} letters: ${r.optString("text").take(160).replace('\n', '|')}",
        )
        check(
            "$app: never what is in a password field",
            !r.optString("text").contains("hunter") &&
                listOf("\u2022\u2022", "\u25cf\u25cf").none { it in r.optString("text") },
        )
        val more =
            (1..4).map {
                val s = System.nanoTime()
                val z = read()
                println("  once more: ${(System.nanoTime() - s) / 1_000_000} ms, ${z.optString("how")}")
                (System.nanoTime() - s) / 1_000_000
            }
        check("$app: quick each time, and the browser never stands still", more.all { it < 2500 }, "$more ms")
        run {
            val s = System.nanoTime()
            val z = read("points")
            println(
                "  between two points: ${(System.nanoTime() - s) / 1_000_000} ms, ${z.optString("text").length} " +
                    "letters ${z.optString("err")}: ${z.optString("text").take(200).replace('\n', '|')}"
            )
        }
        click(x + 60, y + 392 - 40 + 8)
        keys(17, 65)
        val q = read()
        check(
            "$app: nor with the cursor in it, all chosen",
            !q.optString("text").contains("hunter") &&
                listOf("\u2022\u2022", "\u25cf\u25cf").none { it in q.optString("text") } &&
                q.optString("how") != "selected",
            "${q.optString("how")} ${q.optString("text").take(60)}",
        )
        val o = read("seen")
        val seen = o.optString("text")
        println(
            "  by looking at its picture: ${o.optString("lang")} ${o.optString("err")} ${seen.length} letters: " +
                "${seen.take(200).replace('\n', '|')}"
        )
        if (o.optString("err").contains("no text recognition")) println("  this Windows can't read pictures")
        else {
            check("$app: read off the picture", seen.contains("4711") && seen.contains("first link"), seen.take(300))
            check("$app: and no password there", !seen.contains("hunter"))
        }
        val b = box(w)
        val sx = x
        val sy = y + 285
        fake("place", "x" to sx, "y" to sy)
        Thread.sleep(150)
        input(intArrayOf(2, 0, 1))
        for (k in 1..15) {
            fake("place", "x" to sx + 6 * k, "y" to sy)
            Thread.sleep(20)
        }
        Thread.sleep(200)
        input(intArrayOf(2, 0, 0))
        Thread.sleep(400)
        val sel = read()
        check(
            "$app: what is selected comes instead of everything",
            sel.optString("how") == "selected" &&
                sel.optString("text").length in 3..40 &&
                "Plain words about nothing".contains(sel.optString("text").trim()),
            sel,
        )
        picture("32-words $name")
        srv.stop(0)
        ProcessBuilder("taskkill", "/im", exe.name, "/f", "/t").start().waitFor()
        Thread.sleep(800)
        b.length()
    }

    fun otherWords() {
        // Some apps don't let anybody take a picture of their window. This app's own one plays that part.
        fake("show")
        until(8000) { windows().any { it.getString("title") == "LinkWand" } }
        windows()
            .firstOrNull { it.getString("title") == "LinkWand" }
            ?.getLong("id")
            ?.let { me ->
                val on = fake("shut", "id" to me, "on" to true)
                fun no(t: String) =
                    try {
                        ask(t, "window" to me, "m" to 0, "x" to 10, "y" to 10).toString().take(80)
                    } catch (e: Exception) {
                        e.message ?: ""
                    }
                check(
                    "a window that wants to stay private: no words, no picture",
                    "doesn't let" in no("read") && "doesn't let" in no("shot"),
                    "$on ${no("read")} ${no("shot")}",
                )
                fake("shut", "id" to me, "on" to false)
            } ?: check("this app's own window, to try it on", false, fake("windows"))
        val f = folder("words", "letter.txt").let { File(it, "letter.txt") }
        f.writeText("Dear reader,\r\nthis is line two with the number 90125.\r\nBye")
        ProcessBuilder("notepad.exe", f.path).start()
        val w = win { it.startsWith("letter") } ?: return check("Notepad opened", false, fake("windows"))
        put(w, 60, 60, 700, 450)
        fun read(how: String = "") =
            try {
                ask("read", "window" to w, "m" to 0, "x" to 300, "y" to 300, "how" to how)
            } catch (e: Exception) {
                obj("err" to e.message)
            }
        val r = read()
        check(
            "Notepad: its words",
            r.optString("text").replace("\r", "").contains("number 90125") && r.optString("how") == "app",
            r,
        )
        keys(17, 36)
        input(intArrayOf(4, 0, 16, 1))
        keys(35)
        input(intArrayOf(4, 0, 16, 0))
        val ts = System.nanoTime()
        val s = read()
        check(
            "Notepad: the selected line only",
            s.optString("how") == "selected" && s.optString("text").trim() == "Dear reader,",
            "${(System.nanoTime() - ts) / 1_000_000} ms, $s",
        )
        val t = System.nanoTime()
        val o = read("seen")
        if (!o.optString("err").contains("no text recognition"))
            check(
                "Notepad: read off its picture",
                o.optString("text").contains("90125"),
                "${(System.nanoTime() - t) / 1_000_000} ms, $o",
            )
        else println("  $o")
        picture("33-notepad words")
        ProcessBuilder("taskkill", "/im", "notepad.exe", "/f").start().waitFor()
    }
}
