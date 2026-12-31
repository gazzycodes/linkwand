package com.urujlabs.linkwand.link

import java.io.IOException
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import org.json.JSONObject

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
