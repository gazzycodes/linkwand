package com.urujlabs.linkwand.link

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import org.json.JSONObject

/** What is on its way. */
class Progress {
    @Volatile var note = ""
    @Volatile var total = 0L
    @Volatile var done = 0L
    @Volatile var files = 0
    @Volatile var file = ""
    @Volatile var stop = false

    fun go() {
        if (stop) throw Stopped()
    }
}

class Stopped : Exception("stopped")

/** The other side said no, in words meant for people. Trying again won't help. */
class Refused(why: String) : Exception(why)

/** Something to send. [open] starts at the beginning. */
class Item(val name: String, val size: Long, val mtime: Long, val open: () -> InputStream)

/** Everything one batch carries: the files, the folders with nothing in them, and what has to stay behind. */
class Load(val items: List<Item>, val empty: List<String> = emptyList(), val left: List<String> = emptyList()) {
    val none
        get() = items.isEmpty() && empty.isEmpty()
}

/** A place incoming files go to. */
interface Sink {
    /** What the person should know about where things go, when that isn't where they chose. */
    val note: String
        get() = ""

    fun room(): Long

    /** [key] is the same when the same file is tried again. */
    fun open(path: String, size: Long, mtime: Long, key: String): Slot

    /** Makes a folder that has nothing in it. Says where it is, or nothing when this place can't have one. */
    fun folder(path: String, key: String): String? = null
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
class Memo {
    val got = java.util.TreeMap<Int, String>()
}

object Batch {
    /** Said on both sides, so nobody finds out later that something is missing. */
    fun left(l: List<String>) =
        when (l.size) {
            0 -> ""
            1 -> "${l[0]} stayed behind: it is a link or can't be read"
            else ->
                "${l.size} things stayed behind, because they are links or can't be read: " +
                    "${l.take(3).joinToString(", ")}${if (l.size > 3) " and ${l.size - 3} more" else ""}"
        }

    private fun say(vararg t: String) = t.filter { it.isNotEmpty() }.joinToString(". ")

    fun send(p: Pipe, load: Load, g: Progress) {
        val items = load.items
        val gone = ArrayList<String>()
        g.total = items.sumOf { it.size }
        g.done = 0
        g.files = 0
        p.write(
            "batch",
            "n" to items.size,
            "size" to g.total,
            "dirs" to org.json.JSONArray(load.empty),
            "left" to left(load.left),
        )
        val head = answer(p)
        g.note = say(head.optString("note"), left(load.left))
        val buf = ByteArray(Frame.CHUNK)
        for (i in items) {
            g.go()
            g.file = i.name
            // An app from before this says nothing about files that vanish on the way, so there the batch stops, as it
            // always did.
            val from =
                if (head.optBoolean("gone") && items.size > 1)
                    try {
                        i.open()
                    } catch (_: Exception) {
                        p.write("file", "gone" to true, "name" to i.name, "size" to i.size)
                        answer(p)
                        gone += i.name
                        g.note = say(head.optString("note"), left(load.left + gone))
                        g.done += i.size
                        continue
                    }
                else null
            p.write("file", "name" to i.name, "size" to i.size, "mtime" to i.mtime)
            p.patience(i.size)
            val r = answer(p)
            p.patience(0)
            if (r.optBoolean("skip")) {
                from?.close()
                g.done += i.size
                g.files++
                continue
            }
            val have = r.optLong("have").coerceIn(0, i.size)
            val d = MessageDigest.getInstance("SHA-256")
            var at = 0L
            (from ?: i.open()).use { s ->
                while (at < i.size) {
                    g.go()
                    val want = minOf(buf.size.toLong(), (if (at < have) have else i.size) - at).toInt()
                    val n = s.read(buf, 0, want)
                    if (n <= 0) throw Refused("${i.name} got shorter while it was being sent")
                    d.update(buf, 0, n)
                    at += n
                    if (at > have) p.write(Frame.Chunk(buf, n))
                    g.done += n
                }
            }
            p.write("end", "sha" to Id.b64(d.digest()))
            answer(p)
            g.files++
        }
    }

    fun receive(p: Pipe, sink: Sink, g: Progress, memo: Memo, key: String): List<String> {
        val h = p.message()
        if (h.has("err")) throw Refused(h.optString("err"))
        if (h.optString("t") != "batch") throw IOException("expected a batch")
        g.total = h.optLong("size")
        g.done = 0
        g.files = 0
        if (sink.room() < g.total + (50L shl 20)) {
            val e = "Not enough space on the phone"
            p.write(Frame.Msg(obj("err" to e)))
            throw Refused(e)
        }
        g.note = sink.note
        p.write(Frame.Msg(obj("ok" to true, "note" to g.note, "gone" to true)))
        val missing = ArrayList<String>()
        g.note = say(sink.note, h.optString("left").take(400))
        for (k in 0 until h.optInt("n")) {
            val f = p.message()
            if (f.has("err")) throw Refused(f.optString("err"))
            g.go()
            val size = f.getLong("size")
            val mtime = f.optLong("mtime")
            if (memo.got.containsKey(k)) {
                p.write(Frame.Msg(obj("skip" to true)))
                g.done += size
                g.files++
                continue
            }
            if (f.optBoolean("gone")) {
                missing += f.optString("name").take(200)
                g.note = say(sink.note, h.optString("left").take(400), left(missing))
                g.done += size
                p.write(Frame.Msg(obj("ok" to true)))
                continue
            }
            val name = Names.path(f.optString("name"))
            g.file = name
            val s = sink.open(name, size, mtime, "$key/$k/$size/$mtime")
            var fine = false
            try {
                val d = MessageDigest.getInstance("SHA-256")
                var at = s.have
                if (at > 0)
                    s.old().use { o ->
                        val b = ByteArray(Frame.CHUNK)
                        while (true) {
                            val n = o.read(b)
                            if (n <= 0) break
                            d.update(b, 0, n)
                        }
                    }
                p.write(Frame.Msg(obj("have" to at)))
                g.done += at
                if (at > 0) p.patience(at)
                while (true) when (val x = p.read()) {
                    is Frame.Chunk -> {
                        if (at == s.have) p.patience(0)
                        g.go()
                        at += x.size
                        if (at > size) throw IOException("more than it said")
                        kept(name) { s.add(x.bytes, x.size) }
                        d.update(x.bytes, 0, x.size)
                        g.done += x.size
                    }
                    is Frame.Msg -> {
                        if (x.json.has("err")) throw Refused(x.json.optString("err"))
                        if (x.t != "end") throw IOException("not a piece of a file")
                        if (at != size || x.json.optString("sha") != Id.b64(d.digest())) {
                            s.drop()
                            throw IOException("$name arrived damaged")
                        }
                        memo.got[k] = kept(name) { s.keep() }
                        fine = true
                        break
                    }
                    else -> throw IOException("not a piece of a file")
                }
            } catch (e: Exception) {
                // Half a file is only worth keeping while this batch still goes on.
                if (e is Refused || e is Stopped) {
                    fine = true
                    s.drop()
                }
                throw e
            } finally {
                if (!fine) s.close()
            }
            g.files++
            p.write(Frame.Msg(obj("ok" to true)))
        }
        // Folders with nothing in them come last, next to what they belong to.
        val dirs = h.optJSONArray("dirs")
        val made = (0 until minOf(dirs?.length() ?: 0, 5000)).map { sink.folder(Names.path(dirs!!.optString(it)), key) }
        if (null in made) g.note = say(g.note, "Folders with nothing in them couldn't be made there")
        return memo.got.values.toList().ifEmpty { made.filterNotNull() }
    }

    /** A full phone isn't a broken link, so it's said instead of tried again. */
    private fun <T> kept(name: String, f: () -> T): T =
        try {
            f()
        } catch (e: IOException) {
            throw Refused(
                if ("ENOSPC" in e.toString() || "No space" in e.toString()) "Not enough space on the phone"
                else "The phone couldn't save $name"
            )
        }

    private fun answer(p: Pipe): JSONObject {
        val v = p.message()
        if (v.has("err")) throw Refused(v.optString("err"))
        return v
    }
}

object Names {
    /** One plain file name: never a path, nothing that hides its real ending. */
    fun clean(s: String): String {
        var n =
            s.substringAfterLast('/')
                .substringAfterLast('\\')
                .map {
                    if (it.isISOControl() || it in "<>:\"|?*" || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069')
                        '_'
                    else it
                }
                .joinToString("")
                .trim()
                .trimEnd('.')
        if (n.isEmpty()) n = "_"
        if (n.startsWith(".")) n = "_" + n
        if (n.length > 180) {
            val e = n.substringAfterLast('.', "").takeIf { it.length in 1..10 }?.let { ".$it" } ?: ""
            n = n.take(180 - e.length) + e
        }
        return n
    }

    fun path(s: String) =
        s.split('/', '\\')
            .filter { it.isNotEmpty() && it != "." && it != ".." }
            .take(40)
            .joinToString("/") { clean(it) }
            .ifEmpty { "_" }
}

/** Plain files, for tests and for folders the app owns. */
class DirSink(private val dir: File) : Sink {
    /**
     * A folder of a batch gets a new name once when there is one like it already, then always the same, also after the
     * link broke.
     */
    private fun root(first: String, key: String) =
        ROOTS.getOrPut("$dir|${key.substringBefore('/')}/$first") { free(File(dir, first)).apply { mkdirs() } }

    override fun folder(path: String, key: String): String? {
        val f = File(root(path.substringBefore('/'), key), path.substringAfter('/', ""))
        return if (f.isDirectory || f.mkdirs()) f.path else null
    }

    private companion object {
        val ROOTS = java.util.concurrent.ConcurrentHashMap<String, File>()
    }

    override fun room() = dir.apply { mkdirs() }.usableSpace

    private fun free(f: File): File =
        if (!f.exists()) f
        else
            generateSequence(2) { it + 1 }
                .map {
                    File(
                        f.parentFile,
                        "${f.nameWithoutExtension} ($it)${if (f.extension.isEmpty()) "" else "." + f.extension}",
                    )
                }
                .first { !it.exists() }

    override fun open(path: String, size: Long, mtime: Long, key: String): Slot {
        val first = path.substringBefore('/')
        val rest = path.substringAfter('/', "")
        val to = if (rest.isEmpty()) File(dir, first) else File(root(first, key), rest)
        to.parentFile!!.mkdirs()
        val part = File(to.parentFile, to.name + "." + Id.hex(Id.sha(key.toByteArray())).take(12) + ".part")
        if (part.length() > size) part.delete()
        return object : Slot {
            override val have = part.length()
            private val out = java.io.FileOutputStream(part, true)

            override fun old() = part.inputStream()

            override fun add(b: ByteArray, n: Int) = out.write(b, 0, n)

            override fun keep(): String {
                out.close()
                val f = free(to)
                if (!part.renameTo(f)) throw Refused("Couldn't save ${f.name}")
                if (mtime > 0) f.setLastModified(mtime)
                return f.path
            }

            override fun drop() {
                out.close()
                part.delete()
            }

            override fun close() {
                out.close()
            }
        }
    }
}
