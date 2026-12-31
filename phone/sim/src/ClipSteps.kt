package com.urujlabs.linkwand.sim

import com.urujlabs.linkwand.link.*

// Copies in both directions, and the switches for them.

fun Both.clipboard() {
    log(true)
    val t = "Copied on the phone 🌊\nline two \"quotes\""
    s().send("clip", "kind" to "text", "text" to t)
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
    check("the PC keeps a short history", until { state().getJSONArray("clips").length() >= 1 })
}

fun Both.clipboardOnAndOffEachWay() {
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
        if (i % 2 == 0) link.turn(pc.id, toPc = i % 4 == 0) else ui("set", "key" to "clip_in", "value" to (i % 3 == 0))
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
