package com.urujlabs.linkwand.sim

import com.urujlabs.linkwand.link.*
import java.io.File
import org.json.JSONArray

/**
 * A long day in a minute: does either side keep more and more memory, threads or open files? `sim <address> <folder>
 * soak`, with the PC side as the only fake_pc.
 */
fun soak(dir: File) {
    val phone = Folder(File(dir, "a"), "Test Phone")
    val link = Link(phone, 47111)
    link.start()
    val pid =
        ProcessHandle.allProcesses()
            .filter { it.info().command().orElse("").endsWith("fake_pc") }
            .findFirst()
            .get()
            .pid()
    class Use(val pc: Long, val fds: Int, val threads: Int, val heap: Long) {
        override fun toString() = "PC $pc MB and $fds open files, phone $heap MB and $threads threads"
    }
    fun use(): Use {
        repeat(3) {
            System.gc()
            Thread.sleep(150)
        }
        val r = Runtime.getRuntime()
        return Use(
            File("/proc/$pid/status").readLines().first { it.startsWith("VmRSS") }.filter { it.isDigit() }.toLong() /
                1024,
            File("/proc/$pid/fd").list()!!.size,
            Thread.activeCount(),
            (r.totalMemory() - r.freeMemory()) shr 20,
        )
    }
    fun time(what: String, f: () -> Unit) {
        val t = System.nanoTime()
        f()
        println("        $what: ${(System.nanoTime() - t) / 1_000_000} ms, ${use()}")
    }
    step("A long day") {
        ui("pair", "on" to true)
        link.pair(Offer.parse(state().getJSONObject("pairing").getString("link"))!!)
        until(20000) { !state().getJSONObject("pairing").isNull("asking") }
        ui("answer", "yes" to true)
        until(20000) { link.now != null }
        val pc = phone.pcs().first()
        val src = File(phone.photos, "many").apply { mkdirs() }
        repeat(5000) { File(src, "photo $it.jpg").writeBytes(ByteArray(20_000) { b -> (b * 7).toByte() }) }
        val inbox = File(state().getString("inbox"))
        fun ask() {
            until { link.now != null }
            repeat(200) {
                try {
                    link.ask(link.now!!, "places")
                } catch (_: Exception) {}
            }
        }
        time("the first round") {
            ask()
            repeat(5) {
                link.lost()
                until { link.now != null }
            }
        }
        val before = use()
        time("lost and found 40 times") {
            check(
                "back every time",
                (1..40).all {
                    link.lost()
                    until(8000) { link.now != null }
                },
            )
        }
        time("3000 copies each way") {
            until { link.now != null }
            repeat(3000) {
                fake("text", "text" to "copy $it")
                link.now?.send("clip", "kind" to "text", "text" to "from the phone $it")
            }
            phone.events.clear()
        }
        time("3000 questions") { repeat(15) { ask() } }
        time("5000 photos to the PC") {
            val m =
                link.put(
                    pc.id,
                    src.listFiles()!!.map { f ->
                        Item("lot/" + f.name, f.length(), f.lastModified()) { f.inputStream() }
                    },
                )
            check(
                "they all arrive",
                until(60000) { m.state == "done" } && File(inbox, "lot").list()!!.size == 5000,
                m.state,
            )
        }
        time("and back to the phone") {
            phone.events.clear()
            ui("send", "paths" to JSONArray(listOf(File(inbox, "lot").path)))
            check("they all arrive there too", phone.next<Event.Arrived>(60000)?.move?.got?.size == 5000)
        }
        time("saved by the PC") {
            ui("fetch", "items" to JSONArray(listOf("many")), "title" to "many")
            check(
                "and once more, chosen there",
                until(60000) {
                    state().getJSONArray("moves").getJSONObject(0).let {
                        it.getString("title") == "many" && it.getString("state") == "done"
                    }
                },
            )
        }
        time("a rest") {
            link.tidy()
            ui("tidy")
            Thread.sleep(3000)
        }
        val after = use()
        println("        before: $before\n        after:  $after")
        check("the PC side doesn't grow", after.pc < before.pc + 60 && after.fds < before.fds + 12)
        check("nor does the phone's", after.heap < before.heap + 40 && after.threads < before.threads + 12)
    }
    link.stop()
}
