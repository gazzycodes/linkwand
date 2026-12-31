package com.urujlabs.linkwand.sim

import com.urujlabs.linkwand.link.*
import java.io.File
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject

// Files in both directions, and looking around the PC.

fun Both.filesToThePC() {
    val big = File(phone.photos, "big.bin").apply { writeBytes(Random(1).nextBytes(60_000_000)) }
    File(phone.photos, "pic.jpg").writeBytes(Random(2).nextBytes(300_000))
    fun item(f: File, n: String = f.name) = Item(n, f.length(), f.lastModified()) { f.inputStream() }
    val t = System.nanoTime()
    val m = link.put(pc.id, listOf(item(big), item(File(phone.photos, "pic.jpg"), "../../evil/..\\pic.jpg")))
    check(
        "sent",
        until(30000) { m.state == "done" },
        "${60_300_000L * 1000 / ((System.nanoTime() - t) / 1000) / 1000} MB/s",
    )
    val inbox = File(state().getString("inbox"))
    check("arrived whole", File(inbox, "big.bin").readBytes().contentEquals(big.readBytes()))
    check(
        "a name with a path in it stays inside",
        until { File(inbox, "evil/pic.jpg").exists() || File(inbox, "pic.jpg").exists() } &&
            !File(inbox.parentFile.parentFile, "evil").exists(),
    )
    val n = link.put(pc.id, listOf(item(big)))
    until(30000) { n.state == "done" }
    check("the same file twice keeps both", File(inbox, "big (2).bin").exists())
    val slow = link.put(pc.id, (1..8).map { item(big, "many/$it.bin") })
    until { slow.p.done > 100_000_000 }
    link.cancel(slow)
    check("cancel", until { slow.state == "stopped" }, "${slow.p.files} files were through")
    run {
        slow.redo!!.invoke()
        val m2 = link.moves.first()
        check(
            "try again: it goes through",
            until(40000) { m2.state == "done" } && link.moves.none { it === slow },
            m2.state,
        )
    }
    // A save the PC started and stopped.
    run {
        ui("fetch", "items" to JSONArray(listOf(big.name)), "title" to "again.bin")
        val mv = {
            state().getJSONArray("moves").let { l ->
                (0 until l.length()).map { l.getJSONObject(it) }.firstOrNull { it.getString("title") == "again.bin" }
            }
        }
        until { mv() != null }
        ui("stop", "id" to mv()!!.getString("id"))
        until(20000) { mv()!!.getString("state") in listOf("stopped", "done") }
        if (mv()!!.getString("state") == "stopped") {
            check("stopped here: it can be tried again", mv()!!.getBoolean("again"))
            ui("again", "id" to mv()!!.getString("id"))
            check(
                "and then it arrives",
                until(30000) { mv()?.getString("state") == "done" },
                mv()?.optString("state"),
            )
        } else println("        too quick to stop")
    }
    link.lost()
    check("back after the link broke", until { link.now != null })
    val x = link.put(pc.id, (1..12).map { item(big, "trip/$it.bin") })
    until(20000) { x.p.done > 200_000_000 }
    val before = x.p.files
    link.stop()
    check("waits while there's no network", until { x.state == "wait" })
    Thread.sleep(500)
    link.start()
    check("goes on by itself", until(60000) { x.state == "done" }, "after $before of 12 files")
    check(
        "one folder, nothing doubled",
        File(inbox, "trip").list()!!.size == 12 && !File(inbox, "trip (2)").exists(),
        File(inbox, "trip").list()!!.size,
    )
    check("no leftovers", inbox.walk().none { it.name.endsWith(".linkwand-part") && it.path.contains("trip") })
}

fun Both.whenATransferCantGoOn() {
    val inbox = File(state().getString("inbox"))
    val big = File(phone.photos, "large.bin").apply { writeBytes(Random(5).nextBytes(90_000_000)) }
    fun item(n: String, wait: Boolean = false) =
        Item(n, big.length(), big.lastModified()) {
            big.inputStream().let { s ->
                if (!wait) s
                else
                    object : java.io.FilterInputStream(s) {
                        override fun read(b: ByteArray, o: Int, l: Int) = super.read(b, o, l).also { Thread.sleep(8) }
                    }
            }
        }
    fun halves(d: File) = d.walk().filter { it.name.endsWith("part") }.map { it.name }.toList()
    link.put(pc.id, listOf(item("stopped here.bin", true))).let { m ->
        until { m.p.done > 20_000_000 }
        check("half of it is there", halves(inbox).isNotEmpty())
        link.cancel(m)
        check(
            "stopped on the phone: nothing of it stays on the PC",
            until { m.state == "stopped" && halves(inbox).isEmpty() },
            halves(inbox),
        )
    }
    fun mine(n: String) =
        state().getJSONArray("moves").let { l ->
            (0 until l.length()).map { l.getJSONObject(it) }.firstOrNull { it.getString("title") == n }
        }
    link.put(pc.id, listOf(item("stopped there.bin", true))).let { m ->
        until { m.p.done > 20_000_000 }
        ui("stop", "id" to mine("stopped there.bin")!!.getString("id"))
        check(
            "stopped on the PC: the phone hears it, and nothing stays",
            until { m.state == "failed" && halves(inbox).isEmpty() },
            "${m.state}, ${m.err}, ${halves(inbox)}",
        )
    }
    val two = (1..2).map { link.put(pc.id, listOf(item("twice.bin", true))) }
    check(
        "the same file twice at once",
        until(60000) { two.all { it.state == "done" } },
        two.map { it.state + " " + it.err },
    )
    val f = inbox.listFiles()!!.filter { it.name.startsWith("twice") }
    check(
        "both arrive whole",
        f.size == 2 && f.all { it.readBytes().contentEquals(big.readBytes()) },
        f.map { it.name },
    )
    // The disk of this test takes no name of 400 bytes, as a full or locked drive takes no file at all.
    val t = System.nanoTime()
    link.put(pc.id, listOf(item("\u00e9".repeat(190) + ".bin"))).let { m ->
        check(
            "a PC that can't save says so, and the phone doesn't try for an hour",
            until(12000) { m.state == "failed" },
            "${m.state} after ${(System.nanoTime() - t) / 1_000_000} ms: ${m.err}",
        )
        check("in words", m.err.isNotEmpty() && "os error" !in m.err)
    }
    // The same the other way: a phone that can't save.
    val src =
        File(dir, "pcfiles/large.bin").apply {
            parentFile.mkdirs()
            big.copyTo(this, true)
        }
    phone.full = true
    ui("send", "paths" to JSONArray(listOf(src.path)))
    check(
        "a phone that is full says so on the PC",
        until(12000) { mine("large.bin")?.getString("state") == "failed" },
        mine("large.bin")?.let { it.getString("state") + ", " + it.getString("err") },
    )
    phone.full = false
    check("and nothing stays there", halves(phone.inbox).isEmpty(), halves(phone.inbox))
    link.stop()
    until { phoneOn() == 0 }
    val many =
        (1..70).map { n ->
            link.put(
                pc.id,
                listOf(Item("queue/$n.txt", 1, 1_700_000_000_000) { byteArrayOf(65).inputStream() }),
            )
        }
    check("70 waiting ones all stay on the list", many.all { it in link.moves }, link.moves.size)
    link.start()
    check(
        "and all go when the PC is back",
        until(40000) { many.all { it.state == "done" } },
        many.count { it.state == "done" },
    )
    check("nothing is left half", until { halves(inbox).isEmpty() }, halves(inbox))
    big.delete()
    src.delete()
}

fun Both.foldersChosenOnThePC() {
    fun item(n: String) =
        ByteArray(5000) { 7 }.let { b -> Item(n, b.size.toLong(), 1_700_000_000_000) { b.inputStream() } }
    val usual = state().getString("inbox")
    val a = File(dir, "chosen/files").apply { mkdirs() }
    val b = File(dir, "chosen/album").apply { mkdirs() }
    val once = File(dir, "chosen/once").apply { mkdirs() }
    fun set(k: String, f: File?) = ui("set", "key" to k, "value" to (f?.path ?: JSONObject.NULL))
    fun put(vararg n: String): Move {
        val m = link.put(pc.id, n.map { item(it) })
        check("${n.joinToString()} sent", until(20000) { m.state == "done" }, m.err)
        return m
    }
    check(
        "nothing chosen: one usual place for all",
        state().getString("album") == usual && state().getString("usual") == usual,
    )
    set("inbox", a)
    put("first.pdf", "one.jpg")
    check("a folder for files takes photos too", File(a, "first.pdf").exists() && File(a, "one.jpg").exists())
    set("photos", b)
    val m = put("second.pdf", "TWO.JPG", "clip.mp4", "trip/three.jpg")
    check(
        "photos and videos go to their own",
        File(b, "TWO.JPG").exists() && File(b, "clip.mp4").exists() && File(a, "second.pdf").exists(),
    )
    check("a folder stays together", File(a, "trip/three.jpg").exists())
    check("nothing to explain", m.p.note.isEmpty(), m.p.note)
    check(
        "the phone knows both names",
        until { s().place(false) == "chosen, files" && s().place(true) == "chosen, album" },
        "${s().place(false)}; ${s().place(true)}",
    )
    File(phone.photos, "saved.jpg").writeBytes(ByteArray(3000))
    ui("fetch", "items" to JSONArray(listOf("saved.jpg")), "title" to "saved.jpg", "dir" to once.path)
    check("Save to: this one time elsewhere", until { File(once, "saved.jpg").exists() })
    ui("fetch", "items" to JSONArray(listOf("saved.jpg")), "title" to "saved.jpg")
    check("the next one where Settings say", until { File(b, "saved.jpg").exists() })
    File(phone.photos, "saved.jpg").delete()
    b.renameTo(File(dir, "chosen/away"))
    val g = put("four.jpg")
    check("its folder is gone: it lands with the files", File(a, "four.jpg").exists())
    check(
        "and both sides say so",
        b.path in g.p.note &&
            a.path in g.p.note &&
            until { state().getJSONArray("moves").getJSONObject(0).optString("note") == g.p.note },
        g.p.note,
    )
    check(
        "a folder that can't be written is refused",
        try {
            set("inbox", File("/proc"))
            false
        } catch (e: Exception) {
            println("        ${e.message}")
            true
        },
    )
    set("inbox", null)
    set("photos", null)
    put("five.pdf")
    check(
        "back to the usual place",
        File(usual, "five.pdf").exists() &&
            until {
                s().place(false) == "Downloads" ||
                    s().place(false).endsWith("Downloads") ||
                    s().place(false).endsWith("From phone")
            },
        s().place(false),
    )
}

fun Both.filesToThePhone() {
    val src = File(dir, "pcfiles/Trip").apply { mkdirs() }
    val f = File(src, "a.bin").apply { writeBytes(Random(3).nextBytes(50_000_000)) }
    File(src, "sub").mkdirs()
    File(src, "sub/b é.txt").writeText("b")
    ui("send", "paths" to JSONArray(listOf(src.path)))
    val e = phone.next<Event.Arrived>(20000)
    check(
        "a folder with a folder in it",
        e?.move?.got?.size == 2 &&
            File(phone.inbox, "Trip/a.bin").readBytes().contentEquals(f.readBytes()) &&
            File(phone.inbox, "Trip/sub/b é.txt").readText() == "b",
        e?.move?.let { "${it.p.total / 1_000_000} MB" },
    )
    fake("files", "paths" to JSONArray(listOf(f.path)))
    val c = phone.next<Event.Clip>()
    check("copied files are offered", c?.msg?.json?.optString("kind") == "files")
    val taken = link.get(pc.id, obj("offer" to c!!.msg.json.getString("offer")), "a.bin")
    check("and taken", until(20000) { taken.state == "done" } && File(phone.inbox, "a.bin").length() == 50_000_000L)
    val g = link.get(pc.id, obj("paths" to JSONArray(listOf(File(dir, "nope").path))), "nope")
    check("a file that's gone says so", until { g.state == "failed" }, g.err)
    ui("fetch", "items" to JSONArray(listOf("pic.jpg")), "title" to "pic.jpg")
    check(
        "the PC takes a photo",
        until {
            state().getJSONArray("moves").getJSONObject(0).let {
                it.getString("title") == "pic.jpg" && it.getString("state") == "done"
            }
        },
    )
    phone.events.clear()
    link.stop()
    ui("send", "paths" to JSONArray(listOf(f.path)))
    check(
        "without the phone it waits",
        until { state().getJSONArray("moves").getJSONObject(0).getString("state") == "wait" },
    )
    Thread.sleep(1000)
    link.start()
    check("and goes when the phone is back", phone.next<Event.Arrived>(20000) != null)
    check(
        "a dead phone question fails cleanly",
        runCatching { ui("ask", "q" to obj("t" to "nonsense")) }.exceptionOrNull()?.message?.contains("doesn't know") ==
            true,
    )
    val r = ui("ask", "q" to obj("t" to "photos")) as JSONObject
    check("the PC sees the photos", r.getJSONArray("items").length() == 2)
    val tt =
        (1..15)
            .map {
                val x = System.nanoTime()
                ui("ask", "q" to obj("t" to "photos"))
                (System.nanoTime() - x) / 1_000_000
            }
            .sorted()
    check("a question to the phone is quick", tt[7] < 60, "$tt ms")
}

fun Both.lookingAroundThePC() {
    until { link.now != null }
    val p = link.ask(s(), "places").json
    check("places", p.getJSONArray("places").length() >= 5)
    val inbox = p.getString("inbox")
    val l = link.ask(s(), "ls", "path" to inbox).json.getJSONArray("items")
    check("a folder", l.length() > 2 && l.getJSONObject(0).getBoolean("d"))
    val d = link.ask(s(), "mkdir", "path" to inbox, "name" to "made by phone").json.getString("path")
    val q = link.ask(s(), "rename", "path" to d, "name" to "..\\renamed").json.getString("path")
    check("make and rename stay in place", File(q).parentFile == File(inbox) && File(q).isDirectory, q)
    check(
        "no overwriting by renaming",
        refused { link.ask(s(), "rename", "path" to q, "name" to "big.bin") } != null,
    )
    link.ask(s(), "trash", "path" to q)
    check("to the bin", !File(q).exists())
    check("a missing folder says so", refused { link.ask(s(), "ls", "path" to q) } != null)
    check(
        "search",
        link.ask(s(), "search", "text" to "big", "path" to inbox).json.getJSONArray("items").length() >= 2,
    )
    val n = 60
    val t = System.nanoTime()
    val th = (1..n).map { Thread { link.ask(s(), "ls", "path" to inbox) }.apply { start() } }
    th.forEach { it.join() }
    check("$n questions at once", true, "${(System.nanoTime() - t) / 1_000_000} ms")
}

fun Both.grabbingWithFilesSwitchedOff() {
    val home = link.ask(s(), "places").json.getJSONArray("places").getJSONObject(3).getString("path")
    val report =
        File(home, "Report.pdf").apply {
            parentFile.mkdirs()
            writeText("the report")
        }
    val other = File(home, "Other.pdf").apply { writeText("another one") }
    fun take(p: File) = link.get(pc.id, obj("paths" to JSONArray(listOf(p.path))), p.name)
    fun ends(m: Move, how: String) = until { m.state != "go" && m.state != "wait" } && m.state == how
    fun turn(k: String, v: Boolean) {
        ui("set", "key" to k, "value" to v)
        until { s().allows(k) == v }
    }
    turn("browse", false)
    check("looking around is off", refused { link.ask(s(), "ls", "path" to home) } != null)
    val i = link.ask(s(), "grab", "m" to 0, "x" to 500, "y" to 300).json.getJSONArray("items").getJSONObject(0)
    check("a grab still works", i.getString("path") == report.path, i.getString("name"))
    take(report).let { check("and brings its file", ends(it, "done"), it.err) }
    take(other).let { check("a file that wasn't grabbed stays there", ends(it, "failed"), it.err) }
    link.get(pc.id, obj("paths" to JSONArray(listOf(report.path, other.path))), "both").let {
        check("nor does it come along with one that was", ends(it, "failed"), it.err)
    }
    link.lost()
    until { link.now != null }
    take(report).let {
        check("after the link broke, what was grabbed can still be had", ends(it, "done"), it.err)
    }
    turn("grab", false)
    take(report).let { check("with both off nothing comes", ends(it, "failed"), it.err) }
    turn("grab", true)
    turn("browse", true)
    take(other).let { check("with files on again it does", ends(it, "done"), it.err) }
}
