package com.urujlabs.linkwand.sim

import com.urujlabs.linkwand.link.*
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject

fun phoneOn(s: JSONObject = state()) =
    s.getJSONArray("phones").let { a -> (0 until a.length()).count { a.getJSONObject(it).getBoolean("on") } }

/** The phone and the PC together, over real sockets and real encryption. */
fun scenario(dir: File, real: Boolean) {
    val phone = Folder(File(dir, "a"), "Test Phone")
    val link = Link(phone, 47111)
    link.start()
    val stranger = Folder(File(dir, "b"), "Stranger")

    // While one thing is being worked on, a run can keep to it. It never counts as the full test.
    val only = System.getenv("ONLY").orEmpty().split("|").filter { it.isNotBlank() }
    fun step(n: String, f: () -> Unit) {
        if (only.isEmpty() || n == "Pairing" || only.any { it in n }) com.urujlabs.linkwand.sim.step(n, f)
        else println("LEFT OUT: $n")
    }
    step("Pairing") {
        ui("pair", "on" to true)
        val p = state().getJSONObject("pairing")
        val o = Offer.parse(p.getString("link"))!!
        check("the code can be read", o.name.isNotEmpty(), o.name)
        check(
            "nonsense is not a code",
            Offer.parse("https://example.com") == null && Offer.parse("linkwand://pair?v=1") == null,
        )
        val wrong = Offer(ByteArray(16), o.print, o.name)
        link.pair(wrong)
        Thread.sleep(1500)
        check(
            "a wrong secret isn't even found",
            phone.pcs().isEmpty() && state().getJSONObject("pairing").isNull("asking"),
        )
        val t = System.nanoTime()
        link.pair(o)
        check(
            "the PC asks who it is",
            until { !state().getJSONObject("pairing").isNull("asking") },
            state().getJSONObject("pairing").opt("asking"),
        )
        ui("answer", "yes" to false)
        check("no means no", phone.next<Event.PairFailed>()?.why == "The PC said no." && phone.pcs().isEmpty())
        link.pair(o)
        Thread.sleep(1500)
        check("a used code is dead", phone.pcs().isEmpty() && state().getJSONObject("pairing").isNull("asking"))
        link.stopPairing()
        val o2 = Offer.parse(state().getJSONObject("pairing").getString("link"))!!
        check("a new code came", !o2.secret.contentEquals(o.secret))
        link.pair(o2)
        until { !state().getJSONObject("pairing").isNull("asking") }
        ui("answer", "yes" to true)
        check("paired", phone.next<Event.Paired>() != null)
        check(
            "connected",
            until { link.now != null && phoneOn() == 1 },
            "${(System.nanoTime() - t) / 1_000_000} ms in all",
        )
        check("the code is gone from the PC", state().isNull("pairing"))
    }
    val s = { link.now!! }
    val pc = phone.pcs().first()

    // The phone was cleared or lost its PC while the two were apart, and is paired once more. The PC is searching for
    // it with the old key at that moment.
    step("Pairing the same phone again") {
        val took =
            (0..6).map { k ->
                link.stop()
                phone.save(emptyList())
                Thread.sleep(600L + 650 * k)
                link.start()
                ui("pair", "on" to true)
                link.pair(Offer.parse(state().getJSONObject("pairing").getString("link"))!!)
                if (!until(20000) { !state().getJSONObject("pairing").isNull("asking") }) return@map -1L
                val t = System.nanoTime()
                ui("answer", "yes" to true)
                if (until(20000) { link.now != null }) (System.nanoTime() - t) / 1_000_000 else -2L
            }
        phone.events.clear()
        check("it's connected soon after the yes, every time", took.all { it in 0..2500 }, "$took ms")
    }
    step("The page with the code, closed and opened again") {
        val took =
            (1..4).map {
                link.stop()
                phone.save(emptyList())
                link.start()
                phone.events.clear()
                repeat(3) {
                    ui("pair", "on" to true)
                    Thread.sleep(60)
                    ui("pair", "on" to false)
                    Thread.sleep(20)
                }
                ui("pair", "on" to true)
                link.pair(Offer.parse(state().getJSONObject("pairing").getString("link"))!!)
                until(20000) { !state().getJSONObject("pairing").isNull("asking") }
                Thread.sleep(2500)
                val no = phone.next<Event.PairFailed>(50)?.why
                if (state().isNull("pairing")) "gone"
                else {
                    ui("answer", "yes" to true)
                    if (!until(15000) { link.now != null }) "never" else no ?: "fine"
                }
            }
        phone.events.clear()
        check("the phone waits for the answer, every time", took.all { it == "fine" }, took)
    }
    step("What the PC shows about the phone") {
        fun ph() = state().getJSONArray("phones").getJSONObject(0)
        fun soon(what: String, f: () -> Boolean) {
            val t = System.nanoTime()
            val ok = until(3000, f)
            check(what, ok, "${(System.nanoTime() - t) / 1_000_000} ms with asking")
        }
        s().news("battery", obj("level" to 48, "charging" to false))
        soon("its battery") { ph().getJSONObject("battery").getInt("level") == 48 }
        s().news("battery", obj("level" to 49, "charging" to true))
        soon("each new level") {
            ph().getJSONObject("battery").let { it.getInt("level") == 49 && it.getBoolean("charging") }
        }
        s().news("battery", obj("level" to "<b>9</b>", "charging" to true))
        soon("only a number counts as one") { ph().getJSONObject("battery").isNull("level") }
        s().news("battery", obj("level" to 49, "charging" to true))
        s().news("facts", obj("name" to "New name", "may" to obj("photos" to "some", "files" to "no")))
        soon("its new name") { ph().getString("name") == "New name" }
        soon("what it allows") { ph().getJSONObject("may").getString("photos") == "some" }
        s().news("facts", obj("name" to phone.name, "may" to obj("photos" to "yes")))
        soon("and back") {
            ph().getString("name") == phone.name && ph().getJSONObject("may").getString("photos") == "yes"
        }
        if (!real) {
            val d = link.ask(s(), "places").json.getJSONArray("places").getJSONObject(0).getString("path")
            val a = link.ask(s(), "stamp", "path" to d).json.getLong("at")
            Thread.sleep(30)
            link.ask(s(), "mkdir", "path" to d, "name" to "stamped")
            check("a folder that changed says so", link.ask(s(), "stamp", "path" to d).json.getLong("at") > a)
            File(d, "stamped").delete()
        }
    }
    step("Clipboard") {
        log(true)
        val t = "Copied on the phone 🌊\nline two \"quotes\""
        s().send("clip", "kind" to "text", "text" to t)
        if (!real) {
            check("phone to PC", until { log().any { it.optString("clip") == t } })
            fake("text", "text" to t)
            Thread.sleep(200)
            check("it doesn't echo back", phone.next<Event.Clip>(300) == null)
            val n = System.nanoTime()
            fake("text", "text" to "from the PC")
            val c = phone.next<Event.Clip>()
            check(
                "PC to phone",
                c?.msg?.json?.optString("text") == "from the PC",
                "${(System.nanoTime() - n) / 1_000_000} ms",
            )
            s().send(
                Frame.Msg(
                    obj("t" to "clip", "kind" to "image", "mime" to "image/png"),
                    ByteArray(3_000_000) { it.toByte() },
                )
            )
            check("a picture", until { log().any { it.optInt("image") == 3_000_000 } })
            val line = s()
            phone.events.clear()
            val large = fake("grain", "size" to 3200) as Int
            phone.next<Event.Clip>(30000)?.msg.let {
                check(
                    "a picture too large for the link comes as a smaller one",
                    it != null && it.json.optString("mime") == "image/jpeg" && it.blob.size in 100_000..(16 shl 20),
                    "${large shr 20} MB became ${(it?.blob?.size ?: 0) shr 20}",
                )
            }
            check("and the link holds", link.now === line && line.alive)
            fake("text", "text" to "x".repeat(2 shl 20))
            check("two million letters are left alone", phone.next<Event.Clip>(400) == null)
        }
        check("the PC keeps a short history", until { state().getJSONArray("clips").length() >= 1 })
    }

    step("Clipboard on and off, each way") {
        fun mine() = link.share(pc.id)
        fun theirs() = state().getJSONObject("settings").let { it.getBoolean("clip_in") to it.getBoolean("clip_out") }
        fun same(a: Boolean, b: Boolean) = until {
            theirs() == a to b && mine().let { it.toPc to it.toPhone } == a to b
        }
        fun toPc(t: String) {
            log(true)
            s().send("clip", "kind" to "text", "text" to t, "asked" to false)
        }
        fun arrives(t: String) = until(1500) { log().any { it.optString("clip") == t } }
        fun stays(t: String): Boolean {
            Thread.sleep(350)
            return log().none { it.optString("clip") == t }
        }
        fun comes(t: String): Boolean {
            phone.events.clear()
            fake("text", "text" to t)
            return phone.next<Event.Clip>(1500)?.msg?.json?.optString("text") == t
        }
        fun holds(t: String): Boolean {
            phone.events.clear()
            fake("text", "text" to t)
            return phone.next<Event.Clip>(400) == null
        }
        check("both ways at the start, on both", same(true, true))
        link.turn(pc.id, toPc = false)
        check("off to the PC, switched on the phone", same(false, true))
        toPc("stays on the phone")
        check("then copies don't reach the PC", stays("stays on the phone"))
        check("the other way still works", comes("still to the phone"))
        log(true)
        s().send("clip", "kind" to "text", "text" to "just this one", "asked" to true)
        check("a tap still sends one", arrives("just this one"))
        ui("set", "key" to "clip_out", "value" to false)
        check("off to the phone, switched on the PC", same(false, false))
        check("then nothing comes from the PC", holds("secret on the PC"))
        check(
            "nor is it kept in the list",
            (0 until state().getJSONArray("clips").length()).none {
                state().getJSONArray("clips").getJSONObject(it).optString("text").startsWith("secret")
            },
        )
        phone.events.clear()
        ui("text", "text" to "sent by hand")
        phone.next<Event.Clip>().let {
            check(
                "a click on the PC still sends one, and says so",
                it?.msg?.json?.optString("text") == "sent by hand" && it.msg.json.optBoolean("asked"),
            )
        }
        phone.events.clear()
        log(true)
        ui("set", "key" to "clip_out", "value" to true)
        link.turn(pc.id, toPc = true)
        check("both on again", same(true, true))
        check(
            "what was copied while off doesn't follow",
            phone.next<Event.Clip>(700) == null && log().none { it.has("clip") },
        )
        check("the same copy made again does go", comes("secret on the PC"))
        toPc("to the PC again")
        check("and the other way too", arrives("to the PC again"))
        // Switched while the two are apart: the later turn counts, for each switch on its own.
        link.stop()
        until { phoneOn() == 0 }
        link.turn(pc.id, toPc = false)
        ui("set", "key" to "clip_out", "value" to false)
        link.start()
        until { link.now != null }
        check("switched on both while apart: both turns count", same(false, false))
        link.stop()
        until { phoneOn() == 0 }
        link.turn(pc.id, toPc = true)
        Thread.sleep(20)
        ui("set", "key" to "clip_in", "value" to true)
        ui("set", "key" to "clip_in", "value" to false)
        link.turn(pc.id, toPhone = true)
        link.start()
        until { link.now != null }
        check("the same switch turned on both: the later one counts", same(false, true))
        // The phone's clock far ahead, then the PC switches: that must still count.
        phone.save(
            phone.pcs().map {
                it.copy(share = it.share.turn(pc = true, now = System.currentTimeMillis() + 86_400_000L * 30))
            }
        )
        link.lost()
        until { link.now != null }
        check("a clock a month ahead", same(true, true))
        ui("set", "key" to "clip_in", "value" to false)
        check("can still be answered from the PC", same(false, true))
        ui("set", "key" to "clip_in", "value" to true)
        check("and turned back", same(true, true))
        repeat(40) { i ->
            if (i % 2 == 0) link.turn(pc.id, toPc = i % 4 == 0)
            else ui("set", "key" to "clip_in", "value" to (i % 3 == 0))
        }
        check(
            "a fight over one switch ends the same on both",
            until { theirs().first == mine().toPc } &&
                run {
                    Thread.sleep(300)
                    theirs().first == mine().toPc
                },
        )
        link.turn(pc.id, toPc = true, toPhone = true)
        check("and works after it", same(true, true))
        // An older phone app knows nothing of the switches and an older PC says nothing about them.
        s().send("share", "share" to obj("pc" to false))
        s().send("share")
        Thread.sleep(200)
        check("rubbish changes nothing", same(true, true))
        fake("stop")
        until { s().paused }
        link.turn(pc.id, toPhone = false)
        check("switching works while paused", same(true, false))
        fake("stop")
        until { !s().paused }
        link.turn(pc.id, toPhone = true)
        same(true, true)
    }

    step("Files to the PC") {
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
                    (0 until l.length())
                        .map { l.getJSONObject(it) }
                        .firstOrNull { it.getString("title") == "again.bin" }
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

    if (!real)
        step("When a transfer can't go on") {
            val inbox = File(state().getString("inbox"))
            val big = File(phone.photos, "large.bin").apply { writeBytes(Random(5).nextBytes(90_000_000)) }
            fun item(n: String, wait: Boolean = false) =
                Item(n, big.length(), big.lastModified()) {
                    big.inputStream().let { s ->
                        if (!wait) s
                        else
                            object : java.io.FilterInputStream(s) {
                                override fun read(b: ByteArray, o: Int, l: Int) =
                                    super.read(b, o, l).also { Thread.sleep(8) }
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

    step("Folders chosen on the PC") {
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

    step("Files to the phone") {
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
        if (!real) {
            fake("files", "paths" to JSONArray(listOf(f.path)))
            val c = phone.next<Event.Clip>()
            check("copied files are offered", c?.msg?.json?.optString("kind") == "files")
            val g = link.get(pc.id, obj("offer" to c!!.msg.json.getString("offer")), "a.bin")
            check("and taken", until(20000) { g.state == "done" } && File(phone.inbox, "a.bin").length() == 50_000_000L)
        }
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
            runCatching { ui("ask", "q" to obj("t" to "nonsense")) }
                .exceptionOrNull()
                ?.message
                ?.contains("doesn't know") == true,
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

    step("Looking around the PC") {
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

    if (!real)
        step("Grabbing with files switched off") {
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

    // Back means back: once the link is there again, it stays.
    if (!real)
        step("The link after it came back") {
            var gone = 0
            var slow = 0L
            repeat(12) { k ->
                val was = link.now
                if (k % 2 == 0) link.lost() else was?.send(Frame.Input(byteArrayOf(99)))
                val t = System.nanoTime()
                check(
                    "back",
                    until {
                        val x = link.now
                        x != null && x !== was
                    },
                )
                slow = maxOf(slow, (System.nanoTime() - t) / 1_000_000)
                val back = link.now
                val end = System.nanoTime() + 900_000_000
                while (System.nanoTime() < end) {
                    if (back == null || link.now !== back) {
                        gone++
                        break
                    }
                    Thread.sleep(1)
                }
            }
            check("and there it stays", gone == 0, "$gone of 12 went again, the slowest took $slow ms")
        }

    if (!real)
        step("Mouse, keys and stopping them") {
            log(true)
            s().send(Frame.Input(byteArrayOf(2, 0, 1, 4, 0, 17, 1)))
            until { log().size >= 2 }
            link.lost()
            check(
                "nothing stays held when the phone vanishes",
                until {
                    log().map { it.optString("input") }.let { "Button(0, false)" in it && "Key(17, false)" in it }
                },
            )
            until { link.now != null }
            log(true)
            s().send(Frame.Input(byteArrayOf(4, 0, 16, 1)))
            until { log().any { it.has("steering") } }
            fake("stop")
            check("the stop key pauses", until { state().getBoolean("paused") })
            check("the phone knows", until { s().paused })
            check("held keys were let go", until(2000) { log().any { it.optString("input") == "Key(16, false)" } })
            log(true)
            s().send(Frame.Input(byteArrayOf(1, 0, 8, 0, 8)))
            s().send("clip", "kind" to "text", "text" to "while paused")
            Thread.sleep(300)
            check(
                "nothing gets through while paused",
                log().none { it.optString("input").startsWith("Move") || it.has("clip") },
            )
            check("no looking around either", refused { link.ask(s(), "ls", "path" to "/") } == "Paused on the PC")
            val f = File(phone.photos, "pic.jpg")
            val m = link.put(pc.id, listOf(Item("x.jpg", f.length(), 1) { f.inputStream() }))
            check("no files either", until { m.state == "failed" }, m.err)
            fake("stop")
            until { !s().paused }
            ui("set", "key" to "control", "value" to false)
            until { !s().allows("control") }
            log(true)
            s().send(Frame.Input(byteArrayOf(1, 0, 8, 0, 8)))
            Thread.sleep(300)
            check("control switched off holds", log().none { it.has("input") })
            ui("set", "key" to "control", "value" to true)
            // Held down and then nothing more from the phone: whoever stops it here must not be left with a key that
            // stays down.
            fun held(what: String, stop: () -> Unit) {
                until { s().allows("control") }
                log(true)
                s().send(Frame.Input(byteArrayOf(2, 0, 1, 4, 0, 17, 1)))
                until { log().count { it.has("input") } >= 2 }
                stop()
                check(
                    what,
                    until(3000) {
                        log().map { it.optString("input") }.let { "Button(0, false)" in it && "Key(17, false)" in it }
                    },
                )
            }
            held("a pause lets go at once") { fake("stop") }
            fake("stop")
            held("and so does switching control off") { ui("set", "key" to "control", "value" to false) }
            ui("set", "key" to "control", "value" to true)
            until { s().allows("control") }
            log(true)
            val t = System.nanoTime()
            repeat(2000) { s().send(Frame.Input(byteArrayOf(1, 0, 8, 0, 8))) }
            check(
                "2000 moves",
                until { log().count { it.optString("input").startsWith("Move") } == 2000 },
                "${(System.nanoTime() - t) / 1_000_000} ms",
            )
            val bad = s()
            bad.send(Frame.Input(byteArrayOf(99)))
            check("rubbish ends the link, and it comes back", until { link.now.let { it != null && it !== bad } })
            s().send("open", "url" to "file:///C:/Windows/System32/calc.exe")
            s().send("open", "url" to "https://example.com/")
            check(
                "only web pages open",
                until { log().any { it.optString("open") == "https://example.com/" } } &&
                    log().none { it.optString("open").startsWith("file") },
            )
        }

    if (!real)
        step("Steering for minutes without a pause") {
            // Neither side may take the other for dead only because all the words go one way.
            val at = s()
            val t = System.nanoTime()
            var gone = -1L
            while (System.nanoTime() - t < 170_000_000_000) {
                if (link.now !== at) {
                    gone = (System.nanoTime() - t) / 1_000_000_000
                    break
                }
                at.send(Frame.Input(byteArrayOf(1, 0, 8, 0, 8)))
                Thread.sleep(100)
            }
            check("170 seconds on the same line", gone < 0, if (gone < 0) "it held" else "gone after $gone s")
            until { link.now != null }
        }

    step("Strangers") {
        // A phone that was never paired, on the right port.
        link.stop()
        until { phoneOn() == 0 }
        stranger.save(phone.pcs())
        val evil = Link(stranger, 47111)
        evil.start()
        Thread.sleep(4000)
        check("an unpaired phone is turned away, even with the key to be found", phoneOn() == 0 && evil.now == null)
        evil.stop()
        link.start()
        check("the real one still gets in", until { link.now != null })
        // Someone on the network calls the phone.
        val c = Socket()
        c.connect(InetSocketAddress("127.0.0.1", link.at))
        c.soTimeout = 3000
        c.getOutputStream().write("GET / HTTP/1.1\r\n\r\n".toByteArray())
        val b = ByteArray(4000)
        var got = ""
        try {
            while (true) {
                val n = c.getInputStream().read(b)
                if (n < 0) break
                got += String(b, 0, n, Charsets.ISO_8859_1)
            }
        } catch (_: Exception) {}
        check("a stranger calling the phone learns nothing", !got.contains("Test Phone") && !got.contains("Simulated"))
        c.close()
        val u = java.net.DatagramSocket()
        u.soTimeout = 500
        u.send(java.net.DatagramPacket(ByteArray(37), 37, InetSocketAddress("127.0.0.1", Find.PORT)))
        check("nor by asking who is there", runCatching { u.receive(java.net.DatagramPacket(b, 100)) }.isFailure)
        val many = (1..40).map { Socket().apply { connect(InetSocketAddress("127.0.0.1", link.at)) } }
        Thread.sleep(300)
        check("40 idle callers don't break the link", link.ask(s(), "places").json.has("places"))
        many.forEach { it.close() }
    }

    if (!real)
        step("Notifications") {
            fun note(id: String, text: String, vararg more: Pair<String, Any?>) =
                s().send(
                    "notice",
                    "id" to id,
                    "app" to "app.chat",
                    "name" to "Chat",
                    "title" to "Somebody",
                    "text" to text,
                    "ago" to 0,
                    "clear" to true,
                    "loud" to true,
                    "fresh" to true,
                    *more,
                )
            fun list() =
                (ui("notices") as JSONObject).getJSONArray("list").let { a ->
                    (0 until a.length()).map { a.getJSONObject(it) }
                }
            fun one(id: String) = list().firstOrNull { it.optString("text") == id }
            fun pops() = log().filter { it.has("pop") }
            fun gone() = log().filter { it.has("unpop") }.map { it.opt("unpop") }
            fun told(t: String): JSONObject? {
                while (true) {
                    val q = phone.told.poll(4, java.util.concurrent.TimeUnit.SECONDS) ?: return null
                    if (q.optString("t") == t) return q
                }
            }
            fun set(k: String, v: Any?) {
                ui("set", "key" to k, "value" to v)
            }
            fun quiet() = Thread.sleep(8300) // so many at once are told together
            val reply = "reply" to obj("label" to "Reply", "quick" to JSONArray(listOf("Yes")))
            log(true)
            phone.says = { q ->
                when (q.optString("t")) {
                    "notice:icon" -> Frame.Msg(JSONObject(), ByteArray(900) { 3 })
                    "notice:face" -> Frame.Msg(JSONObject(), ByteArray(700) { 4 })
                    else -> Frame.Msg(JSONObject())
                }
            }
            s().news("facts", obj("name" to phone.name, "notices" to true, "may" to obj("notices" to "yes")))
            check(
                "the PC knows the phone can",
                until { state().getJSONArray("phones").getJSONObject(0).optBoolean("notices") },
            )
            var t = System.nanoTime()
            note(
                "k1",
                "hello",
                reply,
                "acts" to JSONArray(listOf(obj("k" to "a0", "n" to "Mark as read"))),
                "face" to true,
            )
            check("one pops up", until { pops().isNotEmpty() }, "${(System.nanoTime() - t) / 1_000_000} ms")
            pops().firstOrNull()?.let {
                check(
                    "with who, the words, a box and buttons",
                    it.optString("title") == "Somebody" &&
                        it.optString("text") == "hello" &&
                        it.optString("reply") == "Reply" &&
                        it.toString().contains("Mark as read") &&
                        it.toString().contains("Yes"),
                    it,
                )
            }
            check(
                "it's on the page and new",
                one("hello")?.optBoolean("new") == true && state().getJSONObject("notices").getInt("new") == 1,
            )
            val n = one("hello")!!.getLong("n")
            check(
                "its picture comes through",
                (ui("notices:face", "n" to n) as JSONObject).getString("data").length > 900,
            )
            log(true)
            note("k1", "hello", reply)
            Thread.sleep(400)
            check("the same again says nothing", pops().isEmpty())
            note("k1", "second", reply)
            check("more words do", until { pops().singleOrNull()?.optString("text") == "second" } && list().size == 1)
            // Answers.
            phone.told.clear()
            log(true)
            fake("notice", "notice" to obj("n" to n, "do" to "reply", "text" to " on my way 🌊 "))
            told("notice:reply").let {
                check(
                    "an answer from the pop-up reaches the phone",
                    it?.optString("text") == "on my way 🌊" && it.optString("id") == "k1",
                    it,
                )
            }
            check(
                "then the pop-up goes and it's shown as sent",
                until { gone().isNotEmpty() && one("second")!!.getJSONArray("sent").length() == 1 },
            )
            phone.says = { throw Refused("The app didn't take it") }
            log(true)
            fake("notice", "notice" to obj("n" to n, "do" to "reply", "text" to "lost?"))
            check(
                "one that fails says so and keeps the words",
                until {
                    one("second")!!.let { it.optString("draft") == "lost?" && "didn't take" in it.optString("err") } &&
                        pops().any { "didn't go out" in it.optString("title") }
                },
            )
            phone.says = {
                Thread.sleep(11000)
                Frame.Msg(JSONObject())
            }
            t = System.nanoTime()
            val slow = Thread { failed { ui("notices:reply", "n" to n, "text" to "slow") } }.also { it.start() }
            until { one("second")!!.optBoolean("busy") }
            check(
                "a second answer waits for the first",
                failed { ui("notices:reply", "n" to n, "text" to "twice") } != null,
            )
            slow.join()
            check(
                "no word from the phone isn't called a no",
                "didn't say whether" in one("second")!!.optString("err"),
                "${(System.nanoTime() - t) / 1_000_000} ms",
            )
            phone.says = { Frame.Msg(JSONObject()) }
            ui("notices:reply", "n" to n, "text" to "again")
            check(
                "sending again clears that",
                one("second")!!.let { it.optString("err") == "" && it.optString("draft") == "" },
            )
            check("an empty answer isn't sent", failed { ui("notices:reply", "n" to n, "text" to "  ") } != null)
            // Clearing, both ways.
            note("k2", "to clear", "clear" to true)
            note("k3", "stays there", "clear" to false)
            until { list().size == 3 }
            phone.told.clear()
            log(true)
            fake("notice", "notice" to obj("n" to one("to clear")!!.getLong("n"), "do" to "clear"))
            told("notice:clear").let {
                check("cleared here, cleared there", it?.optJSONArray("ids")?.toString() == "[\"k2\"]", it)
            }
            ui("notices:clear", "n" to one("stays there")!!.getLong("n"))
            Thread.sleep(300)
            check(
                "what the phone won't clear isn't asked for",
                phone.told.none { it.optString("t") == "notice:clear" } && one("stays there") == null,
            )
            note("k3", "stays there", "clear" to false)
            Thread.sleep(300)
            check("and stays away until it changes", one("stays there") == null)
            note("k3", "changed", "clear" to false)
            check("then it's back", until { one("changed") != null })
            log(true)
            s().send("notice-gone", "ids" to JSONArray(listOf("k1")))
            check(
                "cleared there, gone here with its pop-up",
                until { one("second") == null && gone().contains(n.toInt()) },
                gone(),
            )
            set("notices_clear", false)
            note("k4", "only here")
            until { one("only here") != null }
            phone.told.clear()
            ui("notices:clear", "n" to one("only here")!!.getLong("n"))
            Thread.sleep(300)
            check("with that switched off the phone keeps it", phone.told.none { it.optString("t") == "notice:clear" })
            set("notices_clear", true)
            // Buttons, codes, addresses.
            quiet()
            log(true)
            note(
                "k5",
                "554433 is your code. https://example.com/a?b=1",
                "app" to "app.sms",
                "code" to "554433",
                "acts" to JSONArray(listOf(obj("k" to "a1", "n" to "Archive"))),
            )
            until { pops().isNotEmpty() }
            val m = one("554433 is your code. https://example.com/a?b=1")!!.getLong("n")
            check("a code has its button", pops().first().optString("code") == "554433")
            fake("notice", "notice" to obj("n" to m, "do" to "copy"))
            check("and is copied as one", until { log().any { it.optString("code") == "554433" } })
            phone.told.clear()
            fake("notice", "notice" to obj("n" to m, "do" to "act", "k" to "a1"))
            told("notice:act").let {
                check("a button of the app", it?.optString("k") == "a1" && it.optString("id") == "k5", it)
            }
            ui("notices:web", "n" to m, "url" to "https://example.com/a?b=1")
            check("an address in it opens", log().any { it.optString("open") == "https://example.com/a?b=1" }, log())
            check(
                "one that isn't in it doesn't",
                failed { ui("notices:web", "n" to m, "url" to "https://example.com/other") } != null &&
                    failed { ui("notices:web", "n" to m, "url" to "your code") } != null,
            )
            // Kept words.
            quiet()
            log(true)
            note("k6", "", "hidden" to "android", "title" to "")
            check(
                "words the phone keeps are said to be kept",
                until { pops().any { "keeps its words" in it.optString("text") } },
                pops(),
            )
            set("notices_words", false)
            note("k7", "secret words", reply)
            check(
                "the pop-up can leave the words out",
                until { pops().any { "Something new" in it.optString("text") && "Click" in it.optString("text") } } &&
                    log().none { "secret words" in it.toString() || "Somebody" in it.optString("title") },
            )
            set("notices_words", true)
            // When it stays quiet.
            quiet()
            log(true)
            note("k8", "soft", "fresh" to false)
            set("notices_busy", true)
            note("k9", "in hand", "busy" to true)
            until { one("in hand") != null }
            set("notices_busy", false)
            ui("notices:quiet", "app" to "app.loud", "name" to "Loud", "on" to true)
            note("k10", "quiet app", "app" to "app.loud")
            ui("notices:look", "on" to true)
            note("k11", "looked at")
            Thread.sleep(700)
            check(
                "silent, phone in use, a quiet app, or being looked at: no pop-up, and all listed",
                pops().isEmpty() && listOf("soft", "in hand", "quiet app", "looked at").all { one(it) != null },
                pops(),
            )
            ui("notices:look", "on" to true)
            check("what's looked at isn't new", state().getJSONObject("notices").getInt("new") == 0)
            ui("notices:look", "on" to false)
            ui("notices:quiet", "app" to "app.loud", "on" to false)
            set("notices_pop", false)
            note("k12", "no pop")
            Thread.sleep(400)
            check("pop-ups can be off altogether", pops().isEmpty() && one("no pop") != null)
            set("notices_pop", true)
            // Many at once, and a locked PC.
            quiet()
            log(true)
            repeat(30) { note("m$it", "many $it", "app" to "app.${it % 5}", "name" to "App ${it % 5}") }
            check(
                "30 at once: a few, then one line",
                until(9000) { pops().any { "new from your phone" in it.optString("title") } } && pops().size <= 5,
                pops().map { it.optString("title") + ": " + it.optString("text") },
            )
            quiet()
            log(true)
            File(dir.parentFile, "pc/home/locked").createNewFile()
            note("l1", "while locked")
            Thread.sleep(3500)
            check("nothing while the PC is locked", pops().isEmpty())
            File(dir.parentFile, "pc/home/locked").delete()
            check("it's told afterwards", until(6000) { pops().any { it.optString("text") == "while locked" } })
            // Off on the phone for good, the icon asked for once, the list after a gap.
            phone.told.clear()
            ui("notices:mute", "n" to one("while locked")!!.getLong("n"))
            check("an app can be sent away from here", told("notice:mute")?.optString("app") == "app.chat")
            s().send("notice-all", "ids" to JSONArray(listOf("k5")))
            check(
                "after a gap only what's still there stays",
                until { list().size == 1 && list()[0].optLong("n") == m },
            )
            repeat(130) { note("b$it", "bulk $it", "fresh" to false) }
            check(
                "never more than a hundred",
                until { list().any { it.optString("text") == "bulk 129" } } && list().size == 100,
                list().size,
            )
            val big = "z".repeat(60_000)
            note("huge", big)
            check(
                "a very long one is cut",
                until { list().any { it.optString("text").startsWith("zzz") } } &&
                    list().first { it.optString("text").startsWith("zzz") }.optString("text").length == 4000,
            )
            s().send(
                Frame.Msg(obj("t" to "notice", "id" to 5, "title" to JSONArray(), "lines" to "x", "acts" to obj()))
            )
            s().send("notice")
            s().send("notice-gone", "ids" to 7)
            check("nonsense breaks nothing", link.ask(s(), "places").json.has("places") && list().size == 100)
            // Private: nothing on the disk, gone when paused, switched off or not allowed.
            ui("pause", "on" to true)
            check("pausing the phone wipes them", until { state().getJSONObject("notices").getInt("all") == 0 })
            ui("pause", "on" to false)
            until { link.now != null }
            note("p1", "private-words-1")
            until { one("private-words-1") != null }
            set("notices", false)
            check("switching off wipes them", until { state().getJSONObject("notices").getInt("all") == 0 })
            note("p2", "private-words-2")
            Thread.sleep(300)
            check("and lets none in", state().getJSONObject("notices").getInt("all") == 0)
            set("notices", true)
            note("p3", "private-words-3")
            until { one("private-words-3") != null }
            s().news("facts", obj("name" to phone.name, "notices" to false))
            check("off on the phone wipes them here", until { list().isEmpty() })
            s().news("facts", obj("name" to phone.name, "notices" to true))
            note("p4", "private-words-4")
            until { one("private-words-4") != null }
            link.stop()
            until { phoneOn() == 0 }
            check(
                "they stay readable while the phone is away",
                one("private-words-4")?.optBoolean("here") == false &&
                    "isn't here" in
                        failed { ui("notices:reply", "n" to one("private-words-4")!!.getLong("n"), "text" to "x") }
                            .orEmpty(),
            )
            link.start()
            until(20000) { link.now != null }
            check(
                "their words are never on the disk",
                File(dir.parentFile, "pc")
                    .walkTopDown()
                    .filter { it.isFile && it.length() < 5_000_000 }
                    .none { "private-words" in it.readText() || "secret words" in it.readText() },
            )
            s().send("notice-all", "ids" to JSONArray())
            until { list().isEmpty() }
            phone.told.clear()
            phone.events.clear()
            log(true)
        }

    // An address typed in by hand is tried for every phone the PC knows. The one that lives there must not be taken for
    // another that's gone, such as an app of an earlier name on the same phone.
    step("Another phone at the same address") {
        val other = Folder(File(dir, "c"), "Gone soon")
        val second = Link(other, 47121)
        second.start()
        ui("addrs", "list" to JSONArray(listOf("127.0.0.1:${link.at}", "127.0.0.1:47121")))
        ui("pair", "on" to true)
        second.pair(Offer.parse(state().getJSONObject("pairing").getString("link"))!!)
        until(20000) { !state().getJSONObject("pairing").isNull("asking") }
        ui("answer", "yes" to true)
        check("a second phone is there too", until(20000) { second.now != null && phoneOn() == 2 })
        if (!real && second.now != null && link.now != null) {
            phone.events.clear()
            other.events.clear()
            fake("text", "text" to "for both")
            check(
                "a copy on the PC reaches both",
                other.next<Event.Clip>()?.msg?.json?.optString("text") == "for both" &&
                    phone.next<Event.Clip>()?.msg?.json?.optString("text") == "for both",
            )
            log(true)
            second.now!!.send("clip", "kind" to "text", "text" to "from the second")
            check(
                "a copy on one phone reaches the PC",
                until { log().any { it.optString("clip") == "from the second" } },
            )
            val file = File(dir, "both.bin").apply { writeBytes(Random.nextBytes(20 shl 20)) }
            fun item(n: String) = listOf(Item(n, file.length(), 1) { file.inputStream() })
            val a = link.put(pc.id, item("one.bin"))
            val b = second.put(other.pcs().first().id, item("two.bin"))
            check(
                "both send at once, and both arrive",
                until(30000) { a.state == "done" && b.state == "done" },
                "${a.state} ${b.state} ${a.err}${b.err}",
            )
            // Each holds a key. The one that goes takes only its own along.
            log(true)
            s().send(Frame.Input(byteArrayOf(4, 0, 17, 1)))
            second.now!!.send(Frame.Input(byteArrayOf(4, 0, 16, 1)))
            until { log().count { it.has("input") } == 2 }
            second.lost()
            check(
                "one that vanishes lets go of its own key",
                until { log().any { it.optString("input") == "Key(16, false)" } },
            )
            check("and of no other", log().none { it.optString("input") == "Key(17, false)" })
            s().send(Frame.Input(byteArrayOf(4, 0, 17, 0)))
            until(20000) { second.now != null }
            val two = { second.now!! }
            log(true)
            fun marks() = log().filter { it.has("aim") }.map { it.getBoolean("aim") }
            link.ask(s(), "aim", "on" to true)
            second.ask(two(), "aim", "on" to true)
            second.ask(two(), "aim", "on" to false)
            check("the markers stay while one of them still aims", marks().last() && !marks().contains(false), marks())
            link.ask(s(), "aim", "on" to false)
            check("and go with the last one", !marks().last(), marks())
        }
        second.stop()
        until { phoneOn() == 1 }
        ui("addrs", "list" to JSONArray(listOf("127.0.0.1:${link.at}")))
        until { link.now != null }
        val line = s()
        val on = line.since
        var gone = 0
        val end = System.currentTimeMillis() + 12000
        while (System.currentTimeMillis() < end) {
            if (link.now !== line || !line.alive || phoneOn() != 1) gone++
            Thread.sleep(50)
        }
        check(
            "while the PC looks for that one, the first phone's line holds",
            gone == 0,
            "$gone of 240 looks found it broken or replaced, up since $on",
        )
        check("and it still answers", link.ask(s(), "places").json.has("places"))
        ui(
            "unpair",
            "id" to
                state()
                    .getJSONArray("phones")
                    .let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
                    .first { !it.getBoolean("on") }
                    .getString("id"),
        )
        ui("addrs", "list" to JSONArray())
        check("the one that's gone can be removed", state().getJSONArray("phones").length() == 1)
    }

    // Every word a phone can say, with nonsense in place of what belongs there. Whatever comes, the PC goes on as
    // before.
    if (!real)
        step("Nonsense from a phone") {
            val dice = Random(7)
            val names =
                listOf(
                    "on",
                    "id",
                    "q",
                    "name",
                    "may",
                    "what",
                    "path",
                    "share",
                    "kind",
                    "text",
                    "url",
                    "asked",
                    "mime",
                    "size",
                    "m",
                    "x",
                    "y",
                    "r",
                    "all",
                    "keep",
                    "window",
                    "max",
                    "whole",
                    "level",
                    "at",
                    "from",
                    "count",
                    "way",
                    "to_pc",
                    "to_phone",
                    "items",
                    "paths",
                    "ids",
                    "app",
                    "title",
                    "lines",
                    "acts",
                    "reply",
                    "hidden",
                    "code",
                    "fresh",
                    "ago",
                    "clear",
                )
            fun odd(deep: Int = 0): Any? =
                when (dice.nextInt(if (deep > 3) 8 else 11)) {
                    0 -> null
                    1 -> dice.nextBoolean()
                    2 -> dice.nextInt()
                    3 -> dice.nextLong()
                    4 -> dice.nextDouble() * 1e300
                    5 -> ""
                    6 -> "\u0000\u202e../..\\..\\" + "ä".repeat(dice.nextInt(300))
                    7 -> listOf("text", "image", "/", "C:\\", "https://", "file:///etc", "-1")[dice.nextInt(7)]
                    8 -> JSONArray((0..dice.nextInt(4)).map { odd(deep + 1) ?: JSONObject.NULL })
                    else ->
                        JSONObject().also { o ->
                            repeat(dice.nextInt(4)) {
                                o.put(names[dice.nextInt(names.size)], odd(deep + 1) ?: JSONObject.NULL)
                            }
                        }
                }
            fun message(t: String) =
                JSONObject().also { o ->
                    repeat(dice.nextInt(7)) { o.put(names[dice.nextInt(names.size)], odd() ?: JSONObject.NULL) }
                    o.put("t", t)
                }
            val words =
                listOf(
                    "pong",
                    "ping",
                    "awake",
                    "battery",
                    "facts",
                    "fresh",
                    "ringing",
                    "share",
                    "clip",
                    "dial",
                    "places",
                    "ls",
                    "stamp",
                    "thumb",
                    "search",
                    "shot",
                    "aim",
                    "windows",
                    "grab",
                    "near",
                    "read",
                    "notice",
                    "notice-gone",
                    "notice-all",
                    "nothing",
                    "",
                )
            val was = state().getJSONObject("settings").toString()
            repeat(4000) { k ->
                if (link.now == null) until { link.now != null }
                link.now?.send(
                    Frame.Msg(
                        message(words[k % words.size]),
                        if (dice.nextInt(9) == 0) dice.nextBytes(dice.nextInt(2000)) else ByteArray(0),
                    )
                )
            }
            check(
                "the link is there, or comes back",
                until { link.now != null && link.ask(s(), "places").json.has("places") },
            )
            log(true)
            s().send("clip", "kind" to "text", "text" to "sense again")
            check("and works as before", until { log().any { it.optString("clip") == "sense again" } })
            // The clipboard's switches are the only thing here that a phone may change.
            fun rest(t: String) =
                JSONObject(t)
                    .apply {
                        remove("clip_in")
                        remove("clip_out")
                    }
                    .toString()
            check("nothing was switched", rest(state().getJSONObject("settings").toString()) == rest(was))
            ui("set", "key" to "clip_in", "value" to true)
            ui("set", "key" to "clip_out", "value" to true)
            s().news("facts", obj("name" to "Test Phone", "may" to JSONObject()))
            link.ask(s(), "aim", "on" to false)
        }

    if (!real)
        step("Markers after a silence") {
            fun marks() = log().filter { it.has("aim") }.map { it.getBoolean("aim") }
            log(true)
            link.ask(s(), "aim", "on" to true)
            check("they come up", marks() == listOf(true))
            check("they go when the phone says nothing for a while", until { marks() == listOf(true, false) })
            link.ask(s(), "aim", "on" to true, "keep" to true)
            check("and are back once it goes on", marks() == listOf(true, false, true), marks())
            link.ask(s(), "aim", "on" to false)
            link.ask(s(), "aim", "on" to true, "keep" to true)
            check("after the end nothing brings them back", marks() == listOf(true, false, true, false), marks())
        }

    step("Unpairing") {
        ui("unpair", "id" to state().getJSONArray("phones").getJSONObject(0).getString("id"))
        check("the phone forgets too", phone.next<Event.Unpaired>() != null && phone.pcs().isEmpty())
        check("the PC has no phones", state().getJSONArray("phones").length() == 0)
        phone.save(listOf(pc))
        Thread.sleep(3000)
        check("an unpaired phone can't come back", link.now == null)
        phone.save(emptyList())
        ui("pair", "on" to true)
        link.pair(Offer.parse(state().getJSONObject("pairing").getString("link"))!!)
        until { !state().getJSONObject("pairing").isNull("asking") }
        ui("answer", "yes" to true)
        check("pairing again works", until { link.now != null })
        link.unpair(phone.pcs().first().id)
        check("unpairing on the phone reaches the PC", until { state().getJSONArray("phones").length() == 0 })
    }
    link.stop()
}
