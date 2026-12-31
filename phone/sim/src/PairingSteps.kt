package com.urujlabs.linkwand.sim

import com.urujlabs.linkwand.link.*
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject

// Pairing, and who gets in after it.

fun Both.pairing() {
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

// The phone was cleared or lost its PC while the two were apart, and is paired once more. The PC is searching for
// it with the old key at that moment.
fun Both.pairingTheSamePhoneAgain() {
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

fun Both.thePageWithTheCodeClosedAndOpenedAgain() {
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

fun Both.whatThePCShowsAboutThePhone() {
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
    val d = link.ask(s(), "places").json.getJSONArray("places").getJSONObject(0).getString("path")
    val a = link.ask(s(), "stamp", "path" to d).json.getLong("at")
    Thread.sleep(30)
    link.ask(s(), "mkdir", "path" to d, "name" to "stamped")
    check("a folder that changed says so", link.ask(s(), "stamp", "path" to d).json.getLong("at") > a)
    File(d, "stamped").delete()
}

// Back means back: once the link is there again, it stays.
fun Both.theLinkAfterItCameBack() {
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

fun Both.strangers() {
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

// An address typed in by hand is tried for every phone the PC knows. The one that lives there must not be taken for
// another that's gone, such as an app of an earlier name on the same phone.
fun Both.anotherPhoneAtTheSameAddress() {
    val other = Folder(File(dir, "c"), "Gone soon")
    val second = Link(other, 47121)
    second.start()
    ui("addrs", "list" to JSONArray(listOf("127.0.0.1:${link.at}", "127.0.0.1:47121")))
    ui("pair", "on" to true)
    second.pair(Offer.parse(state().getJSONObject("pairing").getString("link"))!!)
    until(20000) { !state().getJSONObject("pairing").isNull("asking") }
    ui("answer", "yes" to true)
    check("a second phone is there too", until(20000) { second.now != null && phoneOn() == 2 })
    if (second.now != null && link.now != null) {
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
fun Both.nonsenseFromAPhone() {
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

fun Both.unpairing() {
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
