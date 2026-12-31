package com.urujlabs.linkwand.link

import java.io.IOException
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import org.json.JSONObject

/**
 * Keeps the picture close to now. When the network can't keep up, the picture gets lighter, and if that isn't enough
 * some of it is left out. Being late is worse than either.
 */
class Pace(private val most: Int, private val least: Int = 700_000) {
    enum class Turn {
        STAY,
        LIGHTER,
        HEAVIER,
        DROP,
    }

    /** Bits a second to aim for. */
    var bits = most
        private set

    /** From the moment a picture is ready until the PC is done with it, there and back, in milliseconds. */
    var delay = 0
        private set

    private val flying = ArrayDeque<Pair<Int, Long>>()
    private var changed = 0L
    private var goodSince = 0L

    @Synchronized
    fun sent(number: Int, now: Long): Turn {
        flying.addLast(number to now)
        val age = now - flying.first().second
        return when {
            age > DROP -> Turn.DROP.also { lower(now) }
            age > LATE && now - changed > 500 && bits > least -> Turn.LIGHTER.also { lower(now) }
            age <= LATE / 2 && bits < most && now - goodSince > 4000 && now - changed > 4000 ->
                Turn.HEAVIER.also { raise(now) }
            else -> {
                if (age > LATE / 2) goodSince = now
                Turn.STAY
            }
        }
    }

    @Synchronized
    fun got(number: Int, now: Long) {
        while (flying.isNotEmpty() && flying.first().first <= number) {
            val age = (now - flying.removeFirst().second).toInt()
            delay = if (delay == 0) age else (delay * 7 + age) / 8
        }
    }

    /** Whether everything that was sent has arrived. */
    @get:Synchronized
    val clear
        get() = flying.isEmpty()

    @Synchronized fun forget() = flying.clear()

    private fun lower(now: Long) {
        bits = (bits * 0.65).toInt().coerceAtLeast(least)
        changed = now
        goodSince = now
    }

    private fun raise(now: Long) {
        bits = (bits * 1.25).toInt().coerceAtMost(most)
        changed = now
    }

    private companion object {
        const val LATE = 260L
        const val DROP = 900L
    }
}

/** What the webcam wants to hear about its line. */
interface CamEars {
    /** Something from the PC that isn't about the line itself. */
    fun told(m: Frame.Msg)

    /** The next picture has to stand for itself. */
    fun key()

    fun bits(perSecond: Int)

    /** The line is gone. [final] means the PC ended it on purpose, and says why. */
    fun ended(why: String, final: Boolean)
}

/**
 * One run of the webcam: pictures go to the PC, wishes come back. Only the phone opens such a line, so nothing on the
 * PC can switch the camera on.
 */
class CamLine
internal constructor(private val pipe: Pipe, private val socket: Socket, bits: Int, private val ears: CamEars) {
    private val pace = Pace(bits)
    private val out = LinkedBlockingQueue<Frame>()
    @Volatile private var open = true
    @Volatile private var left = false
    @Volatile private var dropping = false
    private var asked = false
    private var number = 0

    /**
     * When the PC last said anything. An older LinkWand there doesn't answer every second, so its silence means
     * nothing.
     */
    @Volatile private var heard = now()
    @Volatile private var answers = false

    /** About how long a picture takes from the phone to other programs on the PC. */
    val delay
        get() = pace.delay

    internal fun run() {
        Thread({ write() }, "webcam out").apply {
            isDaemon = true
            start()
        }
        Thread({ read() }, "webcam in").apply {
            isDaemon = true
            start()
        }
    }

    /** Sends one compressed picture. [bytes] has room for the head in front. [taken] is when, in milliseconds. */
    fun picture(bytes: ByteArray, key: Boolean, front: Boolean, turn: Int, taken: Long = 0) {
        if (!open || left) return
        if (dropping && !(key && pace.clear)) {
            // Once the jam is gone it goes on with a picture that needs none of those left out.
            if (pace.clear && !asked) {
                asked = true
                ears.key()
            }
            return
        }
        dropping = false
        asked = false
        val n = ++number
        ByteBuffer.wrap(bytes)
            .put(marks(key, front, false))
            .put((turn and 3).toByte())
            .putShort(taken.toShort())
            .putInt(n)
        out.offer(Frame.Chunk(bytes))
        when (pace.sent(n, now())) {
            Pace.Turn.STAY -> {}
            Pace.Turn.DROP -> {
                dropping = true
                ears.bits(pace.bits)
            }
            else -> ears.bits(pace.bits)
        }
    }

    /**
     * Sends a piece of sound, [taken] by the same clock as the pictures. When the network is stuck, old sound is no
     * use.
     */
    fun sound(bytes: ByteArray, taken: Long) {
        if (!open || left || out.size > 25) return
        ByteBuffer.wrap(bytes).put(marks(false, false, true)).put(0).putShort(0).putInt(taken.toInt())
        out.offer(Frame.Chunk(bytes))
    }

    fun say(t: String, vararg kv: Pair<String, Any?>) {
        if (!open) return
        out.offer(Frame.msg(t, *kv))
        if (t == "about" && answers && now() - heard > QUIET)
            Thread { end("The PC went quiet", false) }
                .apply {
                    isDaemon = true
                    start()
                }
    }

    /** Says goodbye and hangs up. From now on nothing is heard from this line, so it can't end the one after it. */
    fun close() {
        if (!open || left) return
        // First, because the PC hangs up as soon as it reads the goodbye, and that is no broken link.
        left = true
        say("bye")
        Thread {
            Thread.sleep(250)
            end("", true)
        }
            .apply {
                isDaemon = true
                start()
            }
    }

    private fun write() {
        try {
            while (open) pipe.write(out.take())
        } catch (_: Exception) {
            end("The link to the PC broke", false)
        }
    }

    private fun read() {
        try {
            while (open) (pipe.read() as? Frame.Msg)?.let { hear(it) }
        } catch (_: Exception) {
            end("The link to the PC broke", false)
        }
    }

    private fun hear(m: Frame.Msg) {
        heard = now()
        if (left) return
        when (m.t) {
            "here" -> answers = true
            "got" -> pace.got(m.json.optInt("n"), now())
            "key" -> ears.key()
            "stop" -> end(m.json.optString("why"), true)
            else -> ears.told(m)
        }
    }

    private fun end(why: String, final: Boolean) {
        synchronized(this) {
            if (!open) return
            open = false
        }
        if (!left) ears.ended(why, final)
        // Last, because hanging up on a dead network can take its time.
        try {
            socket.close()
        } catch (_: Exception) {}
    }

    companion object {
        /** The PC reads the same in `pc/core/src/cam.rs`. */
        const val HEAD = 8

        /** The PC gives up on a silent phone after the same time. */
        private const val QUIET = 8000L

        private fun now() = System.nanoTime() / 1_000_000

        private fun marks(key: Boolean, front: Boolean, sound: Boolean) =
            ((if (key) 1 else 0) or (if (front) 2 else 0) or (if (sound) 4 else 0)).toByte()

        /** Asks for the line and waits for the PC's first answer. */
        internal fun open(
            pipe: Pipe,
            socket: Socket,
            about: JSONObject,
            bits: Int,
            ears: CamEars,
        ): Pair<CamLine, JSONObject> {
            socket.soTimeout = 10_000
            pipe.write(Frame.Msg(about.put("op", "cam")))
            val first = pipe.message()
            first.optString("err").let { if (it.isNotEmpty()) throw Refused(it) }
            if (first.optString("t") != "live") throw IOException("The PC answered something else")
            socket.soTimeout = 0
            return CamLine(pipe, socket, bits, ears) to first
        }
    }
}
