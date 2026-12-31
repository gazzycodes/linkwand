package com.urujlabs.linkwand.sim

import com.urujlabs.linkwand.core.*
import com.urujlabs.linkwand.link.*
import java.io.File
import java.io.RandomAccessFile
import org.json.JSONArray
import org.json.JSONObject

/** Files and folders dragged with the mouse onto the real window and out of it, between real folders of Windows. */
class Dragged(val dir: File, val phone: Folder, val shots: File, val send: (IntArray) -> Unit) {
    private fun all(t: String, vararg kv: Pair<String, Any?>) =
        (fake(t, *kv) as? JSONArray)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
            ?: emptyList()

    private fun picture(n: String) = fake("screen", "path" to File(shots, "$n.png").absolutePath)

    private fun put(id: Long, x: Int, y: Int, w: Int, h: Int) {
        fake("put", "id" to id, "x" to x, "y" to y, "w" to w, "h" to h)
        Thread.sleep(900)
    }

    private fun window(d: File): Long? {
        val old = all("windows").map { it.getLong("id") }
        ProcessBuilder("cmd", "/c", "start", "", "explorer.exe", d.path).start()
        var w: Long? = null
        until(20000) {
            w =
                all("windows")
                    .firstOrNull { it.getLong("id") !in old && d.name in it.getString("title") }
                    ?.getLong("id")
            w != null
        }
        Thread.sleep(1500)
        return w
    }

    /** The middle of something with this name, the smallest there is. */
    private fun spot(id: Long, name: String, ms: Long = 9000): Pair<Int, Int>? {
        var r: Pair<Int, Int>? = null
        until(ms) { /* a line of ours is one button, named by all that stands in it */
            r =
                all("find", "id" to id, "name" to name)
                    .ifEmpty {
                        all("find", "id" to id, "name" to name, "part" to true).filter {
                            it.optString("name").startsWith("$name ")
                        }
                    }
                    .filter { it.getInt("w") > 4 && it.getInt("h") > 4 }
                    .let { l -> l.filter { it.optInt("kind") in listOf(50007, 50029) }.ifEmpty { l } }
                    .minByOrNull { it.getInt("w") * it.getInt("h") }
                    ?.let {
                        // In Explorer only the picture and the name can be taken hold of. The rest of the line starts a
                        // selection.
                        it.getInt("x") +
                            (if (it.optInt("kind") in listOf(50007, 50029)) 26 else minOf(it.getInt("w") / 2, 60)) to
                            it.getInt("y") + it.getInt("h") / 2
                    }
            r != null
        }
        return r
    }

    private fun page(js: String) {
        fake("js", "js" to js)
        Thread.sleep(1200)
    }

    /** Takes hold at one place and lets go at another, in steps, the way a hand does. */
    private fun drag(a: Pair<Int, Int>, b: Pair<Int, Int>, over: () -> Unit = {}, stop: () -> Unit = {}) {
        fake("place", "x" to a.first, "y" to a.second)
        Thread.sleep(250)
        send(intArrayOf(2, 0, 1))
        Thread.sleep(160)
        for (k in 1..30) {
            fake(
                "place",
                "x" to a.first + (b.first - a.first) * k / 30,
                "y" to a.second + (b.second - a.second) * k / 30,
            )
            Thread.sleep(25)
        }
        repeat(6) {
            fake("place", "x" to b.first + it % 2 * 3, "y" to b.second)
            Thread.sleep(90)
        }
        Thread.sleep(500)
        over()
        stop()
        send(intArrayOf(2, 0, 0))
        Thread.sleep(700)
    }

    private fun tree(d: File) =
        d.walkTopDown()
            .filter { it != d }
            .map { it.relativeTo(d).path.replace('\\', '/') + if (it.isDirectory) "/" else " ${it.length()}" }
            .toSortedSet()

    private fun last() = (state().getJSONArray("moves").optJSONObject(0) ?: JSONObject())

    private fun done(ms: Long = 30000) = until(ms) { last().optString("state") == "done" }

    fun run() {
        val home =
            File(dir, "drop").apply {
                deleteRecursively()
                mkdirs()
            }
        val box = File(home, "Box").apply { mkdirs() }
        val long = "a long name ".repeat(12).trim() + ".txt"
        File(box, "in/deeper/still").mkdirs()
        File(box, "nothing here").mkdirs()
        for (n in listOf("LICENSE", "naïve 日本 🙂.txt", "a & b (1) #% 'q'.tar.gz", ".hidden", long)) File(box, "in/$n")
            .writeText(n)
        File(box, "in/deeper/x.bin").writeBytes(ByteArray(300_000) { (it * 7).toByte() })
        File(home, "single.txt").writeText("one")
        val link = runCatching {
            java.nio.file.Files.createSymbolicLink(File(box, "round").toPath(), home.toPath())
        }
            .isSuccess
        val phones = File(phone.photos, "Trips").apply { mkdirs() }
        File(phones, "day 1/none").mkdirs()
        File(phones, "day 1/notes.txt").writeText("n")
        File(phones, "map.pdf").writeText("m")
        File(phones, "ticket.pdf").writeText("t")
        phone.inbox.deleteRecursively()
        phone.inbox.mkdirs()
        ps("(New-Object -ComObject Shell.Application).MinimizeAll()")
        Thread.sleep(1500)
        fake("show")
        Thread.sleep(1500)
        val me = all("windows").firstOrNull { it.getString("title") == "LinkWand" }?.getLong("id")
        val ex = window(home)
        if (me == null || ex == null) {
            check("both windows are there", false, fake("windows"))
            return
        }
        put(me, 556, 0, 466, 640)
        put(ex, 0, 0, 640, 640)
        page("go('home')")
        val hold = spot(ex, "Box") ?: return check("the folder is on the screen", false)
        drag(hold, 800 to 330, { picture("70-drop-to-send") })
        check("a folder dropped on the window goes over", done(), last())
        val got = File(phone.inbox, "Box")
        check(
            "with everything in it, folders in folders and empty ones",
            tree(got) ==
                tree(box).filter { !it.startsWith("round") }.map { it.replace("/.hidden", "/_.hidden") }.toSortedSet(),
            "${tree(got)}",
        )
        check(
            "a link stays behind, and both say so",
            !link || "round" in last().optString("note"),
            "links here: $link, ${last().optString("note")}",
        )
        // Into the folder of the phone's that is open, and into one inside it.
        page("go('phone');tab('files');B.path=null;B.list=null;B.places=null;files()")
        spot(me, "Test storage")?.let { click(it) }
        Thread.sleep(900)
        spot(me, "Trips")?.let { click(it) }
        check(
            "a click opens a folder of the phone's",
            spot(me, "map.pdf") != null,
            fake("find", "id" to me, "name" to "Trips", "part" to true),
        )
        picture("71-phone-folder")
        val one =
            (spot(ex, "single.txt", 2500) ?: spot(ex, "single")) ?: return check("the file is on the screen", false)
        drag(one, 800 to 560, { picture("72-into-the-open-folder") })
        check(
            "dropped into the open folder of the phone",
            until { File(phones, "single.txt").isFile },
            "${tree(phones)} ${last()}",
        )
        val inner = spot(me, "day 1")
        if (inner == null) check("the folder inside is on the screen", false)
        else {
            drag(one, inner, { picture("73-into-a-folder-in-it") })
            check("dropped onto a folder in it", until { File(phones, "day 1/single.txt").isFile }, tree(phones))
        }
        // Out of the window: into the folder that is open in Explorer, onto a folder in it, to the desktop.
        page("B.list=null;files()")
        val empty = 330 to 560
        val map = spot(me, "map.pdf") ?: return check("the phone's file is on the screen", false)
        var says = ""
        drag(
            map,
            empty,
            {
                says = fake("carry").toString()
                picture("74-out-to-explorer")
            },
        )
        check("the card names the folder", "drop" in says, says)
        check(
            "a file dragged out lands in that folder",
            until { File(home, "map.pdf").isFile },
            "${tree(home).take(6)} ${last()}",
        )
        val pack = spot(me, "day 1")
        val target = spot(ex, "Box")
        if (pack == null || target == null) check("both folders are on the screen", false)
        else {
            drag(
                pack,
                target,
                {
                    says = fake("carry").toString()
                    picture("75-a-folder-onto-a-folder")
                },
            )
            check("the card names the folder below", "Box" in says, says)
            check(
                "a whole folder lands inside it",
                until { File(box, "day 1/notes.txt").isFile && File(box, "day 1/none").isDirectory },
                tree(box),
            )
        }
        fake("put", "id" to ex, "x" to 0, "y" to 260, "w" to 640, "h" to 380)
        Thread.sleep(700)
        val desk = link_("desktop")
        File(desk, "map.pdf").delete()
        val ticket = spot(me, "map.pdf")
        if (ticket != null) {
            drag(
                ticket,
                330 to 130,
                {
                    says = fake("carry").toString()
                    picture("76-to-the-desktop")
                },
            )
            check("to the desktop", until { File(desk, "map.pdf").isFile }, "$says ${desk.list()?.toList()}")
            File(desk, "map.pdf").delete()
            val n = state().getJSONArray("moves").length()
            drag(
                ticket,
                330 to 130,
                stop = {
                    send(intArrayOf(4, 0, 27, 1))
                    send(intArrayOf(4, 0, 27, 0))
                    Thread.sleep(300)
                },
            )
            Thread.sleep(600)
            check("Esc puts it back", state().getJSONArray("moves").length() == n && !File(desk, "map.pdf").exists())
            drag(ticket, 800 to 200)
            check(
                "so does letting go on LinkWand",
                state().getJSONArray("moves").length() == n && !File(desk, "map.pdf").exists(),
            )
        }
        // A click is still a click after all this.
        spot(me, "map.pdf")?.let { click(it) }
        check(
            "a click still chooses",
            spot(me, "1 chosen", 4000) != null,
            fake("find", "id" to me, "name" to "chosen", "part" to true),
        )
        page("none()")
        picture("77-after")
        ps("(New-Object -ComObject Shell.Application).Windows() | ForEach-Object { \$_.Quit() }")
        // Larger than 4 GB, where old counters end. Windows makes it in a moment, and every byte is still read, sent
        // and checked.
        val big = File(home, "large.iso")
        val size = (4L shl 30) + 12345
        RandomAccessFile(big, "rw").use {
            it.setLength(size)
            it.seek(size - 5)
            it.write("tail!".toByteArray())
        }
        val t = System.currentTimeMillis()
        ui("send", "paths" to JSONArray(listOf(big.path)))
        val ok =
            until(240_000) { last().getString("state") in listOf("done", "failed") } &&
                last().getString("state") == "done"
        val s = (System.currentTimeMillis() - t) / 1000.0
        val there = File(phone.inbox, "large.iso")
        check(
            "a file over 4 GB arrives whole",
            ok &&
                there.length() == size &&
                RandomAccessFile(there, "r").use {
                    it.seek(size - 5)
                    ByteArray(5).also(it::readFully).decodeToString()
                } == "tail!",
            "%.0f s, %.0f MB/s, %s".format(s, size / 1e6 / s, last().optString("err")),
        )
        big.delete()
        there.delete()
    }

    private fun click(p: Pair<Int, Int>) {
        fake("place", "x" to p.first, "y" to p.second)
        Thread.sleep(150)
        send(intArrayOf(2, 0, 1))
        Thread.sleep(40)
        send(intArrayOf(2, 0, 0))
        Thread.sleep(1000)
    }

    private fun ps(c: String) = ProcessBuilder("powershell", "-NoProfile", "-Command", c).start().waitFor()

    private fun link_(k: String) =
        File(
            ProcessBuilder("powershell", "-NoProfile", "-Command", "[Environment]::GetFolderPath('$k')")
                .start()
                .inputStream
                .bufferedReader()
                .readText()
                .trim()
        )
}
