package com.urujlabs.linkwand.sim

import com.urujlabs.linkwand.link.*
import java.io.File

// Pointer, keys and the markers of Point to grab.

fun Both.mouseKeysAndStoppingThem() {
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

fun Both.steeringForMinutesWithoutAPause() {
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

fun Both.markersAfterASilence() {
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
