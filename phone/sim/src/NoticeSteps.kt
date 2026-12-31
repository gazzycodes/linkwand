package com.urujlabs.linkwand.sim

import com.urujlabs.linkwand.link.*
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

// The phone's notifications on the PC.

fun Both.notifications() {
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
    s().send(Frame.Msg(obj("t" to "notice", "id" to 5, "title" to JSONArray(), "lines" to "x", "acts" to obj())))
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
                failed { ui("notices:reply", "n" to one("private-words-4")!!.getLong("n"), "text" to "x") }.orEmpty(),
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
