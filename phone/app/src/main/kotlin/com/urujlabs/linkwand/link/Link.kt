package com.urujlabs.linkwand.link

import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import org.json.JSONObject

/** A PC this phone is paired with. */
data class Pc(val id: String, val name: String, val find: String, val since: Long = 0, val share: Share = Share()) {
    fun json() = obj("id" to id, "name" to name, "find" to find, "since" to since, "share" to share.json())

    companion object {
        fun of(j: JSONObject) =
            Pc(
                j.getString("id"),
                j.optString("name"),
                j.getString("find"),
                j.optLong("since"),
                Share.of(j.optJSONObject("share")) ?: Share(),
            )
    }
}

/** What the link needs from the phone it runs on. */
interface Host {
    val name: String
    val model: String
    val keys: Array<KeyManager>

    /** This phone's own certificate. */
    val cert: ByteArray

    fun pcs(): List<Pc>

    fun save(pcs: List<Pc>)

    fun sink(op: JSONObject): Sink

    /** Turns what the PC asked for into things to send. */
    fun items(op: JSONObject): Load

    /** Answers a question from the PC. */
    fun answer(q: JSONObject): Frame.Msg

    /** The same, for questions where it matters which PC asks. */
    fun answer(q: JSONObject, pc: String): Frame.Msg = answer(q)

    fun event(e: Event)
}

sealed class Event {
    /** Something about the link changed: who is connected, what is moving. */
    object Changed : Event()

    class Clip(val from: Session, val msg: Frame.Msg) : Event()

    class Front(val from: Session, val app: JSONObject) : Event()

    class Media(val from: Session, val media: JSONObject) : Event()

    class Arrived(val move: Move) : Event()

    class Ring(val on: Boolean) : Event()

    /** A program on the PC wants the webcam. Empty when it no longer does. */
    class WantsCam(val who: String?) : Event()

    class Paired(val pc: Pc) : Event()

    class PairFailed(val why: String) : Event()

    class Unpaired(val pc: Pc) : Event()

    /** Someone at the PC wants to use something this phone hasn't allowed. */
    class Please(val what: String) : Event()
}

class Move(val id: String, val out: Boolean, val pc: String, val title: String) {
    val p = Progress()
    @Volatile var state = "wait"
    @Volatile var err = ""
    @Volatile var got: List<String> = emptyList()
    val at = System.currentTimeMillis()
    val memo = Memo()
    @Volatile var hint: JSONObject? = null
    /** Does the same once more, for what this phone started. */
    @Volatile var redo: (() -> Unit)? = null
    val again
        get() = (state == "failed" || state == "stopped") && redo != null

    private var t0 = System.nanoTime()
    private var d0 = 0L
    private var r = 0.0

    @Synchronized
    fun rate(): Long {
        val t = System.nanoTime()
        val dt = (t - t0) / 1e9
        if (dt > 0.4) {
            val v = (p.done - d0).coerceAtLeast(0) / dt
            r = if (r == 0.0) v else r * 0.6 + v * 0.4
            t0 = t
            d0 = p.done
        }
        return r.toLong()
    }
}

/** The main line to one PC. */
class Session(
    val pc: Pc,
    private val link: Link,
    internal val pipe: Pipe,
    private val socket: Socket,
    hello: JSONObject,
) {
    @Volatile var settings: JSONObject = hello.optJSONObject("settings") ?: JSONObject()
    val name: String = hello.optString("name").ifEmpty { pc.name }
    val since = System.currentTimeMillis()
    @Volatile var alive = true
    /** What this PC was told last about the phone itself, so only changes are sent. */
    val said = ConcurrentHashMap<String, String>()
    @Volatile internal var heard = System.nanoTime()
    /** The same by the wall clock, which goes on while the phone sleeps. */
    @Volatile internal var heardAt = System.currentTimeMillis()
    private val out = LinkedBlockingQueue<Frame>()

    /** Round trip of the last ping, for the little signal in the app. */
    @Volatile var ping = -1L
    private var sent = 0L

    val paused
        get() = settings.optBoolean("paused")

    /** An older PC app knows only one switch for copies from the phone, and no button that goes past it. */
    val shares
        get() = settings.has("share")

    fun allows(k: String) = settings.optBoolean(k, true) && !paused

    /** The PC's folder for what it gets, in words, like "Downloads, From phone". */
    fun place(photos: Boolean) = settings.optString(if (photos) "album" else "into").ifEmpty { "Downloads, From phone" }

    fun send(f: Frame) {
        if (alive) {
            out.offer(f)
            if (f is Frame.Input) {
                val t = System.nanoTime()
                if (t - heard > LONG && t - sent > LONG / 3) ping()
            }
        }
    }

    /**
     * A PC asks a silent phone whether it's there, but one that steers without a pause is never silent. So after a
     * minute without a word from the PC the phone asks, or it would take the line for dead.
     */
    private val LONG = 60_000_000_000L

    fun send(t: String, vararg kv: Pair<String, Any?>) = send(Frame.msg(t, *kv))

    /** Sends it only when it differs from the last time. */
    fun news(t: String, j: JSONObject) {
        val v = j.toString()
        if (said.put(t, v) != v) send(Frame.Msg(j.put("t", t)))
    }

    fun ping() {
        sent = System.nanoTime()
        send("ping")
    }

    fun close() {
        alive = false
        try {
            socket.close()
        } catch (_: Exception) {}
    }

    internal fun run() {
        val w =
            Thread(
                    {
                        try {
                            while (alive) pipe.write(out.take())
                        } catch (_: Exception) {
                            close()
                        }
                    },
                    "link out",
                )
                .apply {
                    isDaemon = true
                    start()
                }
        try {
            while (alive) when (val f = pipe.read()) {
                is Frame.Msg -> {
                    heard = System.nanoTime()
                    heardAt = System.currentTimeMillis()
                    hear(f)
                }
                else -> throw IOException("unexpected")
            }
        } finally {
            close()
            w.interrupt()
        }
    }

    private fun hear(f: Frame.Msg) {
        when (f.t) {
            "ping" -> send("pong")
            "pong" -> ping = (System.nanoTime() - sent) / 1_000_000
            "settings" -> {
                settings = f.json.optJSONObject("settings") ?: settings
                link.told(pc.id, settings)
                link.host.event(Event.Changed)
            }
            "clip" -> link.host.event(Event.Clip(this, f))
            "front" -> link.host.event(Event.Front(this, f.json))
            "media" -> link.host.event(Event.Media(this, f.json))
            "cam" -> link.host.event(Event.WantsCam(if (f.json.isNull("want")) null else f.json.optString("want")))
            "ring" -> link.host.event(Event.Ring(f.json.optBoolean("on")))
            "bye" -> {
                link.dropped(pc)
                close()
            }
            "re" -> link.answered(f)
        }
    }
}

/**
 * The phone's end. It waits for its PC to call: a small question on UDP finds the phone, then the PC opens a TLS line.
 * Nobody else gets an answer, and a caller without the right key is cut off before it can say anything.
 */
class Link(val host: Host, private val port: Int = 47111, private val findPort: Int = Find.PORT) {
    private val pool = Executors.newCachedThreadPool { Thread(it, "link").apply { isDaemon = true } }
    private val sessions = ConcurrentHashMap<String, Session>()

    /** Who waits for a line, and from which PC. */
    private val openers = ConcurrentHashMap<Long, Pair<String, LinkedBlockingQueue<Pair<Pipe, Socket>>>>()
    private val asks = ConcurrentHashMap<Long, LinkedBlockingQueue<Frame.Msg>>()
    private val sides = HashMap<String, Pipe>()
    private val next = AtomicLong(1)

    /**
     * A few transfers move at a time and the others wait their turn. All at once they would only get in each other's
     * way.
     */
    private val turns = java.util.concurrent.Semaphore(6, true)
    private val waiting = java.util.concurrent.ConcurrentLinkedDeque<Socket>()
    private val lines: MutableSet<Socket> = ConcurrentHashMap.newKeySet()

    /** The port the phone answers on right now. */
    val at: Int
        get() = server?.localPort ?: 0

    private var server: ServerSocket? = null
    private var udp: DatagramSocket? = null
    val moves = CopyOnWriteArrayList<Move>()
    @Volatile private var offer: Offer? = null
    @Volatile
    var running = false
        private set

    val connected: List<Session>
        get() = sessions.values.filter { it.alive }.sortedByDescending { it.since }

    val now: Session?
        get() = connected.firstOrNull()

    fun session(id: String) = sessions[id]?.takeIf { it.alive }

    @Synchronized
    fun start() {
        if (running) return
        running = true
        val s =
            (1..3).firstNotNullOfOrNull {
                try {
                    ServerSocket().apply {
                        reuseAddress = true
                        bind(InetSocketAddress(port))
                    }
                } catch (_: IOException) {
                    Thread.sleep(60)
                    null
                }
            } ?: ServerSocket(0)
        server = s
        pool.execute {
            while (running) {
                val c =
                    try {
                        s.accept()
                    } catch (_: IOException) {
                        if (s.isClosed) break
                        Thread.sleep(200)
                        continue
                    }
                // Callers who haven't shown a known key yet share a few places. The oldest makes room, so nobody can
                // block the PC by just waiting.
                waiting.addLast(c)
                while (waiting.size > 12) waiting.pollFirst()?.let {
                    try {
                        it.close()
                    } catch (_: Exception) {}
                }
                pool.execute {
                    lines.add(c)
                    try {
                        met(c) { waiting.remove(c) }
                    } catch (_: Exception) {} finally {
                        lines.remove(c)
                        waiting.remove(c)
                        try {
                            c.close()
                        } catch (_: Exception) {}
                    }
                }
            }
        }
        pool.execute { listen(s.localPort) }
    }

    @Synchronized
    fun stop() {
        running = false
        server?.close()
        udp?.close()
        server = null
        udp = null
        lost()
        sessions.clear()
        synchronized(sides) { sides.clear() }
    }

    /** The network changed: old lines are dead even if nobody noticed yet. */
    fun lost() {
        sessions.values.forEach { it.close() }
        lines.forEach {
            try {
                it.close()
            } catch (_: Exception) {}
        }
    }

    private fun listen(tcp: Int) {
        val b = ByteArray(128)
        val seen = ArrayDeque<String>()
        while (running) try {
            val u =
                DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(InetSocketAddress(findPort))
                }
            udp = u
            while (running) {
                val p = DatagramPacket(b, b.size)
                u.receive(p)
                val key =
                    (listOfNotNull(offer?.findKey) +
                            host.pcs().filter { session(it.id) == null || true }.map { Id.unb64(it.find) })
                        .firstOrNull { Find.nonce(it, b, p.length) != null } ?: continue
                val n = Find.nonce(key, b, p.length)!!
                // The same question twice within a moment comes over two networks; one answer is enough, and old ones
                // aren't answered.
                val h = Id.hex(n) + p.address
                if (h in seen) continue
                seen.addLast(h)
                if (seen.size > 200) seen.removeFirst()
                val r = Find.reply(key, n, tcp)
                u.send(DatagramPacket(r, r.size, p.socketAddress))
            }
        } catch (_: Exception) {
            if (running) Thread.sleep(1000)
        }
    }

    private fun secure(c: Socket): Pair<SSLSocket, String> {
        c.tcpNoDelay = true
        c.keepAlive = true
        c.soTimeout = 15_000
        var who = ""
        val trust =
            object : X509TrustManager {
                override fun checkClientTrusted(a: Array<X509Certificate>, t: String) = throw CertificateException()

                override fun checkServerTrusted(a: Array<X509Certificate>, t: String) {
                    val p = Id.sha(a[0].encoded)
                    val h = Id.hex(p)
                    if (host.pcs().none { it.id == h } && offer?.let { Id.same(it.print, p) } != true)
                        throw CertificateException("not a PC this phone knows")
                    who = h
                }

                override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            }
        val x = SSLContext.getInstance("TLS")
        x.init(host.keys, arrayOf(trust), SecureRandom())
        // The PC opens the line, but the phone speaks first in TLS, so both sides use the usual roles for checking
        // keys.
        val s = x.socketFactory.createSocket(c, "linkwand", c.port, true) as SSLSocket
        s.useClientMode = true
        s.enabledProtocols = arrayOf("TLSv1.3")
        s.startHandshake()
        if (who.isEmpty()) throw IOException("no certificate")
        return s to who
    }

    private fun met(c: Socket, free: () -> Unit) {
        val (s, who) = secure(c)
        val pipe = Pipe(s.inputStream.buffered(64 shl 10), s.outputStream)
        val h = pipe.message()
        val kind = h.optString("kind")
        if (kind == "pair") {
            free()
            return pair(pipe, s, who, h)
        }
        val pc = host.pcs().firstOrNull { it.id == who } ?: throw IOException("not paired")
        free()
        when (kind) {
            "main" -> {
                told(pc.id, h.optJSONObject("settings"))
                val said = share(pc.id)
                pipe.write("hello", "v" to 1, "name" to host.name, "model" to host.model, "share" to said.json())
                s.soTimeout = 150_000
                val me = Session(pc, this, pipe, s, h)
                sessions.put(pc.id, me)?.close()
                // Turned in this very moment? Then the greeting was too early to say so.
                share(pc.id).let { if (it != said) me.send("share", "share" to it.json()) }
                edit(pc.id) { it.copy(name = me.name) }
                host.event(Event.Changed)
                try {
                    me.run()
                } finally {
                    sessions.remove(pc.id, me)
                    synchronized(sides) { sides.remove(pc.id) }
                    host.event(Event.Changed)
                }
            }
            "open" -> {
                val id = h.optLong("id")
                val q =
                    openers[id]?.takeIf { it.first == pc.id && openers.remove(id, it) }?.second
                        ?: throw IOException("nobody waits for this")
                val gate = Object()
                val held = Held(s, gate)
                q.put(pipe to held)
                held.hold()
            }
            "side" -> {
                s.soTimeout = 0
                while (running && s.isConnected) {
                    val f = pipe.read() as? Frame.Msg ?: break
                    pool.execute {
                        val r =
                            try {
                                host.answer(f.json, pc.id).also { it.json.put("ok", true) }
                            } catch (e: Exception) {
                                Frame.Msg(obj("ok" to false, "err" to (e.message ?: "That didn't work")))
                            }
                        r.json.put("t", "re").put("q", f.json.optLong("q"))
                        try {
                            pipe.write(r)
                        } catch (_: Exception) {}
                    }
                }
            }
            "put" -> {
                val m =
                    moves.firstOrNull { it.id == h.optString("batch") }
                        ?: Move(h.optString("batch"), false, pc.id, h.optString("title")).also { add(it) }
                if (m.p.stop || m.state == "failed") {
                    pipe.write(Frame.Msg(obj("err" to if (m.p.stop) "Stopped on the phone" else m.err)))
                    drain(pipe, s)
                    return
                }
                settle(m, pipe, s) {
                    h.remove("tree")
                    m.got = Batch.receive(pipe, host.sink(h), m.p, m.memo, m.id)
                }
            }
            "get" -> {
                val items =
                    try {
                        host.items(h).also { if (it.none) throw Refused("Those are no longer on the phone") }
                    } catch (e: Exception) {
                        pipe.write(Frame.Msg(obj("err" to (e.message ?: "Can't read that"))))
                        drain(pipe, s)
                        return
                    }
                val m =
                    moves.firstOrNull { it.id == h.optString("batch") }
                        ?: Move(h.optString("batch"), true, pc.id, label(items)).also { add(it) }
                settle(m, pipe, s) { Batch.send(pipe, items, m.p) }
            }
        }
    }

    /** Keeps the thread that owns a socket waiting until whoever uses it is done. */
    private class Held(val s: SSLSocket, val gate: Object) : Socket() {
        private var shut = false

        override fun close() {
            synchronized(gate) {
                shut = true
                gate.notifyAll()
            }
            s.close()
        }

        override fun setSoTimeout(t: Int) {
            s.soTimeout = t
        }

        fun hold() {
            synchronized(gate) { while (!shut) gate.wait() }
        }
    }

    private fun drain(p: Pipe, s: Socket) {
        try {
            s.soTimeout = 2000
            while (true) p.read()
        } catch (_: Exception) {}
    }

    /** What was picked, as people see it: a whole folder counts as one thing and goes by its own name. */
    private fun label(i: List<Item>) = named(i.map { it.name })

    private fun add(m: Move) {
        moves.add(0, m)
        /* What still moves never falls off the list. */ while (moves.size > 60) moves.remove(
            moves.lastOrNull { it.state != "go" && it.state != "wait" } ?: break
        )
        host.event(Event.Changed)
    }

    private fun settle(m: Move, p: Pipe, s: Socket, work: () -> Unit) {
        m.state = "go"
        m.err = ""
        host.event(Event.Changed)
        s.soTimeout = 30_000
        p.quiet = { s.soTimeout = it }
        try {
            work()
            m.state = "done"
            m.redo = null
            if (!m.out) host.event(Event.Arrived(m))
        } catch (e: Stopped) {
            m.state = "stopped"
            try {
                p.write(Frame.Msg(obj("err" to "Stopped on the phone")))
            } catch (_: Exception) {}
        } catch (e: Refused) {
            m.state = "failed"
            m.err = e.message ?: ""
            try {
                p.write(Frame.Msg(obj("err" to m.err)))
                drain(p, s)
            } catch (_: Exception) {}
        } catch (e: IOException) {
            m.state = if (m.p.stop) "stopped" else "wait"
            m.err = e.message ?: ""
        } catch (e: Exception) {
            m.state = "failed"
            m.err = e.message ?: "That didn't work"
        }
        host.event(Event.Changed)
    }

    /** Changes what is remembered about one PC. */
    private fun edit(id: String, f: (Pc) -> Pc) = change { l -> l.map { if (it.id == id) f(it) else it } }

    private fun change(f: (List<Pc>) -> List<Pc>): Boolean =
        synchronized(asks) {
            val l = host.pcs()
            val n = f(l)
            if (n == l) false
            else {
                host.save(n)
                true
            }
        }

    // ---- which way copies go by themselves ----

    fun share(id: String) = host.pcs().firstOrNull { it.id == id }?.share ?: Share()

    /** Turns the switches here, and there as soon as that PC is connected. */
    fun turn(id: String, toPc: Boolean? = null, toPhone: Boolean? = null) {
        if (edit(id) { it.copy(share = it.share.turn(toPc ?: it.share.toPc, toPhone ?: it.share.toPhone)) }) {
            session(id)?.send("share", "share" to share(id).json())
            host.event(Event.Changed)
        }
    }

    internal fun told(id: String, settings: JSONObject?) {
        val o = Share.of(settings?.optJSONObject("share")) ?: return
        edit(id) { it.copy(share = it.share.merge(o)) }
    }

    // ---- things the phone starts ----

    /** Asks the PC for another line. */
    private fun open(s: Session): Pair<Pipe, Socket> {
        val id = next.getAndIncrement()
        val q = LinkedBlockingQueue<Pair<Pipe, Socket>>()
        openers[id] = s.pc.id to q
        s.send("dial", "id" to id)
        return q.poll(10, TimeUnit.SECONDS)
            ?: run {
                openers.remove(id)
                throw IOException("the PC didn't open a line")
            }
    }

    private fun side(s: Session): Pipe {
        synchronized(sides) {
            sides[s.pc.id]?.let {
                return it
            }
        }
        val (p, c) = open(s)
        c.soTimeout = 0
        p.write(Frame.Msg(obj("op" to "side")))
        val first = synchronized(sides) { sides.putIfAbsent(s.pc.id, p) }
        if (first != null) {
            c.close()
            return first
        }
        pool.execute {
            try {
                while (s.alive) (p.read() as? Frame.Msg)?.let { answered(it) }
            } catch (_: Exception) {} finally {
                synchronized(sides) { if (sides[s.pc.id] === p) sides.remove(s.pc.id) }
                c.close()
            }
        }
        return p
    }

    internal fun answered(f: Frame.Msg) {
        asks.remove(f.json.optLong("q"))?.put(f)
    }

    /** Asks the PC something and waits. Call it away from the main thread. */
    fun ask(s: Session, t: String, vararg kv: Pair<String, Any?>, wait: Long = 20): Frame.Msg {
        for (again in listOf(true, false)) {
            val q = next.getAndIncrement()
            val box = LinkedBlockingQueue<Frame.Msg>()
            asks[q] = box
            val p = side(s)
            try {
                p.write(Frame.msg(t, *kv, "q" to q))
            } catch (e: IOException) {
                asks.remove(q)
                synchronized(sides) { if (sides[s.pc.id] === p) sides.remove(s.pc.id) }
                if (again && s.alive) continue
                throw e
            }
            val r = box.poll(wait, TimeUnit.SECONDS)
            asks.remove(q)
            if (r == null) throw IOException("The PC took too long")
            if (!r.json.optBoolean("ok")) throw Refused(r.json.optString("err", "The PC said no"))
            return r
        }
        throw IOException("The link broke")
    }

    fun later(work: () -> Unit) {
        pool.execute {
            try {
                work()
            } catch (_: Exception) {}
        }
    }

    fun put(pc: String, items: List<Item>, op: JSONObject = JSONObject()) = put(pc, Load(items), op)

    private fun label(l: Load) = named(l.items.map { it.name } + l.empty)

    private fun named(n: List<String>) =
        n.map { it.trimStart('/').substringBefore('/') }
            .distinct()
            .let { it[0] + if (it.size > 1) " and ${it.size - 1} more" else "" }

    /** Sends files. A broken link is picked up where it stopped, for up to an hour. */
    fun put(pc: String, items: Load, op: JSONObject = JSONObject()): Move {
        val m = Move(Id.hex(ByteArray(8).also { SecureRandom().nextBytes(it) }), true, pc, label(items))
        m.hint = op
        m.redo = {
            moves.remove(m)
            put(pc, items, JSONObject(op.toString()))
        }
        add(m)
        op.put("op", "put").put("batch", m.id).put("title", m.title)
        pool.execute { keepTrying(m, op) { p -> Batch.send(p, items, m.p) } }
        return m
    }

    fun get(pc: String, op: JSONObject, title: String): Move {
        val m = Move(Id.hex(ByteArray(8).also { SecureRandom().nextBytes(it) }), false, pc, title)
        m.hint = op
        m.redo = {
            moves.remove(m)
            get(pc, JSONObject(op.toString()), title)
        }
        add(m)
        op.put("op", "get").put("batch", m.id)
        pool.execute {
            val sink = host.sink(op)
            keepTrying(m, op) { p -> m.got = Batch.receive(p, sink, m.p, m.memo, m.id) }
        }
        return m
    }

    private fun keepTrying(m: Move, op: JSONObject, work: (Pipe) -> Unit) {
        val end = System.currentTimeMillis() + 3_600_000
        while (true) {
            val s = session(m.pc)
            if (s != null) {
                turns.acquire()
                try {
                    if (!m.p.stop) {
                        val (p, c) = open(s)
                        try {
                            settle(m, p, c) {
                                p.write(Frame.Msg(op))
                                work(p)
                            }
                        } finally {
                            c.close()
                        }
                    }
                } catch (_: IOException) {
                    m.state = "wait"
                } finally {
                    turns.release()
                }
            }
            if (m.state != "wait" && s != null) return
            if (m.p.stop) {
                m.state = "stopped"
                break
            }
            if (System.currentTimeMillis() > end || !running && s == null && m.state == "stopped") {
                m.state = "failed"
                m.err = "The PC didn't come back"
                break
            }
            Thread.sleep(700)
        }
        host.event(Event.Changed)
    }

    fun cancel(m: Move) {
        m.p.stop = true
        if (m.state == "wait") m.state = "stopped"
        host.event(Event.Changed)
    }

    fun tidy() {
        moves.removeAll { it.state != "go" && it.state != "wait" }
        host.event(Event.Changed)
    }

    /** Opens the webcam's line. Call it away from the main thread. Throws [Refused] when the PC doesn't want it. */
    fun cam(s: Session, about: JSONObject, bits: Int, ears: CamEars): Pair<CamLine, JSONObject> {
        val (pipe, socket) = open(s)
        try {
            return CamLine.open(pipe, socket, about, bits, ears).also { it.first.run() }
        } catch (e: Exception) {
            socket.close()
            throw e
        }
    }

    // ---- pairing ----

    fun pair(o: Offer) {
        offer = o
    }

    fun stopPairing() {
        offer = null
    }

    val pairing
        get() = offer != null

    private fun pair(p: Pipe, s: SSLSocket, who: String, h: JSONObject) {
        val o = offer ?: return
        if (!Id.same(Id.unhex(who), o.print)) return
        val find = ByteArray(32).also { SecureRandom().nextBytes(it) }
        p.write(
            "pair",
            "proof" to Id.b64(o.proof(Id.sha(host.cert))),
            "find" to Id.b64(find),
            "name" to host.name,
            "model" to host.model,
        )
        s.soTimeout = 120_000
        val r =
            try {
                p.message()
            } catch (e: IOException) {
                if (offer === o) {
                    host.event(Event.PairFailed("The PC hung up. Try again."))
                }
                throw e
            }
        offer = null
        if (!r.optBoolean("ok")) {
            host.event(Event.PairFailed(r.optString("err", "The PC said no.")))
            return
        }
        val pc = Pc(who, r.optString("name").ifEmpty { o.name }, Id.b64(find), System.currentTimeMillis())
        change { l -> l.filter { it.id != who } + pc }
        p.write(Frame.Msg(obj("ok" to true)))
        host.event(Event.Paired(pc))
        host.event(Event.Changed)
    }

    fun unpair(id: String) {
        val pc = host.pcs().firstOrNull { it.id == id } ?: return
        session(id)?.let {
            it.send("bye")
            Thread.sleep(150)
            it.close()
        }
        change { l -> l.filter { it.id != id } }
        host.event(Event.Changed)
    }

    internal fun dropped(pc: Pc) {
        change { l -> l.filter { it.id != pc.id } }
        host.event(Event.Unpaired(pc))
    }
}
