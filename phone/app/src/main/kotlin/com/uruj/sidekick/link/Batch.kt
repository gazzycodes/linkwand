package com.uruj.sidekick.link

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** What is on its way. */
class Progress { @Volatile var note = ""; @Volatile var total = 0L; @Volatile var done = 0L; @Volatile var files = 0; @Volatile var file = ""; @Volatile var stop = false
    fun go() { if (stop) throw Stopped() } }
class Stopped : Exception("stopped")
/** The other side said no, in words meant for people. Trying again won't help. */
class Refused(why: String) : Exception(why)

/** Something to send. [open] starts at the beginning. */
class Item(val name: String, val size: Long, val mtime: Long, val open: () -> InputStream)

/** A place incoming files go to. */
interface Sink {
    /** What the person should know about where things go, when that isn't where they chose. */
    val note: String get() = ""
    fun room(): Long
    /** [key] is the same when the same file is tried again. */
    fun open(path: String, size: Long, mtime: Long, key: String): Slot
}
interface Slot {
    /** How much an earlier try left here. */
    val have: Long
    fun old(): InputStream
    fun add(b: ByteArray, n: Int)
    fun keep(): String
    fun drop()
    fun close()
}

/** Files that already arrived in a batch, kept between tries. */
class Memo { val got = java.util.TreeMap<Int, String>() }

object Batch {
    fun send(p: Pipe, items: List<Item>, g: Progress) {
        g.total = items.sumOf { it.size }; g.done = 0; g.files = 0
        p.write("batch", "n" to items.size, "size" to g.total); g.note = answer(p).optString("note")
        val buf = ByteArray(Frame.CHUNK)
        for (i in items) {
            g.go(); g.file = i.name
            p.write("file", "name" to i.name, "size" to i.size, "mtime" to i.mtime)
            val r = answer(p); if (r.optBoolean("skip")) { g.done += i.size; g.files++; continue }
            val have = r.optLong("have").coerceIn(0, i.size); val d = MessageDigest.getInstance("SHA-256"); var at = 0L
            i.open().use { s ->
                while (at < i.size) {
                    g.go(); val want = minOf(buf.size.toLong(), (if (at < have) have else i.size) - at).toInt()
                    val n = s.read(buf, 0, want); if (n <= 0) throw Refused("${i.name} got shorter while it was being sent")
                    d.update(buf, 0, n); at += n; if (at > have) p.write(Frame.Chunk(buf, n)); g.done += n
                }
            }
            p.write("end", "sha" to Id.b64(d.digest())); answer(p); g.files++
        }
    }

    fun receive(p: Pipe, sink: Sink, g: Progress, memo: Memo, key: String): List<String> {
        val h = p.message(); if (h.has("err")) throw Refused(h.optString("err")); if (h.optString("t") != "batch") throw IOException("expected a batch")
        g.total = h.optLong("size"); g.done = 0; g.files = 0
        if (sink.room() < g.total + (50L shl 20)) { val e = "Not enough space on the phone"; p.write(Frame.Msg(obj("err" to e))); throw Refused(e) }
        g.note = sink.note; p.write(Frame.Msg(obj("ok" to true, "note" to g.note)))
        for (k in 0 until h.optInt("n")) {
            val f = p.message(); if (f.has("err")) throw Refused(f.optString("err")); g.go()
            val size = f.getLong("size"); val mtime = f.optLong("mtime")
            if (memo.got.containsKey(k)) { p.write(Frame.Msg(obj("skip" to true))); g.done += size; g.files++; continue }
            val name = Names.path(f.optString("name")); g.file = name
            val s = sink.open(name, size, mtime, "$key/$k/$size/$mtime"); var fine = false
            try {
                val d = MessageDigest.getInstance("SHA-256"); var at = s.have
                if (at > 0) s.old().use { o -> val b = ByteArray(Frame.CHUNK); while (true) { val n = o.read(b); if (n <= 0) break; d.update(b, 0, n) } }
                p.write(Frame.Msg(obj("have" to at))); g.done += at
                while (true) when (val x = p.read()) {
                    is Frame.Chunk -> { g.go(); at += x.size; if (at > size) throw IOException("more than it said"); s.add(x.bytes, x.size); d.update(x.bytes, 0, x.size); g.done += x.size }
                    is Frame.Msg -> {
                        if (x.json.has("err")) throw Refused(x.json.optString("err")); if (x.t != "end") throw IOException("not a piece of a file")
                        if (at != size || x.json.optString("sha") != Id.b64(d.digest())) { s.drop(); throw IOException("$name arrived damaged") }
                        memo.got[k] = s.keep(); fine = true; break
                    }
                    else -> throw IOException("not a piece of a file")
                }
            } finally { if (!fine) s.close() }
            g.files++; p.write(Frame.Msg(obj("ok" to true)))
        }
        return memo.got.values.toList()
    }

    private fun answer(p: Pipe): JSONObject { val v = p.message(); if (v.has("err")) throw Refused(v.optString("err")); return v }
}

object Names {
    /** One plain file name: never a path, nothing that hides its real ending. */
    fun clean(s: String): String {
        var n = s.substringAfterLast('/').substringAfterLast('\\').map { if (it.isISOControl() || it in "<>:\"|?*" || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069') '_' else it }.joinToString("").trim().trimEnd('.')
        if (n.isEmpty()) n = "_"; if (n.startsWith(".")) n = "_" + n
        if (n.length > 180) { val e = n.substringAfterLast('.', "").takeIf { it.length in 1..10 }?.let { ".$it" } ?: ""; n = n.take(180 - e.length) + e }
        return n
    }
    fun path(s: String) = s.split('/', '\\').filter { it.isNotEmpty() && it != "." && it != ".." }.take(40).joinToString("/") { clean(it) }.ifEmpty { "_" }
}

/** Plain files, for tests and for folders the app owns. */
class DirSink(private val dir: File) : Sink {
    private val roots = HashMap<String, File>()
    override fun room() = dir.apply { mkdirs() }.usableSpace
    private fun free(f: File): File = if (!f.exists()) f else generateSequence(2) { it + 1 }.map { File(f.parentFile, "${f.nameWithoutExtension} ($it)${if (f.extension.isEmpty()) "" else "." + f.extension}") }.first { !it.exists() }
    override fun open(path: String, size: Long, mtime: Long, key: String): Slot {
        val first = path.substringBefore('/'); val rest = path.substringAfter('/', "")
        val to = if (rest.isEmpty()) File(dir, first) else File(roots.getOrPut(key.substringBefore('/') + "/" + first) { free(File(dir, first)).apply { mkdirs() } }, rest)
        to.parentFile!!.mkdirs(); val part = File(to.parentFile, to.name + "." + Id.hex(Id.sha(key.toByteArray())).take(12) + ".part")
        if (part.length() > size) part.delete()
        return object : Slot {
            override val have = part.length(); private val out = java.io.FileOutputStream(part, true)
            override fun old() = part.inputStream()
            override fun add(b: ByteArray, n: Int) = out.write(b, 0, n)
            override fun keep(): String { out.close(); val f = free(to); if (!part.renameTo(f)) throw Refused("Couldn't save ${f.name}"); if (mtime > 0) f.setLastModified(mtime); return f.path }
            override fun drop() { out.close(); part.delete() }
            override fun close() { out.close() }
        }
    }
}
