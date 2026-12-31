package com.urujlabs.linkwand.link

import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/** What travels inside the encrypted link. The PC side has the same in `pc/core/src/frame.rs`. */
sealed class Frame {
    class Msg(val json: JSONObject, val blob: ByteArray = EMPTY) : Frame() {
        val t: String
            get() = json.optString("t")
    }

    class Input(val bytes: ByteArray) : Frame()

    class Chunk(val bytes: ByteArray, val size: Int = bytes.size) : Frame()

    companion object {
        val EMPTY = ByteArray(0)
        const val MAX = 24 shl 20
        const val CHUNK = 256 shl 10

        fun msg(t: String, vararg kv: Pair<String, Any?>) = Msg(obj("t" to t, *kv))
    }
}

fun obj(vararg kv: Pair<String, Any?>) = JSONObject().apply { for ((k, v) in kv) if (v != null) put(k, v) }

/** One side of a link: reads and writes whole frames. Writing is safe from any thread. */
class Pipe(input: InputStream, private val out: OutputStream) {
    private val inp = DataInputStream(input)
    private val lock = Any()

    /** Set by whoever owns the socket: how long, in milliseconds, a silence may last from now on. */
    var quiet: ((Int) -> Unit)? = null

    /**
     * The other side has to read [bytes] of an earlier try again before it can say anything, and an old drive needs its
     * time for that.
     */
    fun patience(bytes: Long) {
        quiet?.invoke((30_000 + bytes / 25_000).coerceAtMost(1_800_000).toInt())
    }

    fun read(): Frame {
        val n = inp.readInt()
        if (n <= 0 || n > Frame.MAX) throw IOException("bad frame length $n")
        val kind = inp.readUnsignedByte()
        val body = ByteArray(n - 1)
        inp.readFully(body)
        return when (kind) {
            0 -> {
                if (body.size < 4) throw IOException("short message")
                val j = ByteBuffer.wrap(body).int
                if (j < 0 || j > body.size - 4) throw IOException("message longer than its frame")
                Frame.Msg(
                    try {
                        JSONObject(String(body, 4, j))
                    } catch (e: Exception) {
                        throw IOException("not a message")
                    },
                    if (4 + j == body.size) Frame.EMPTY else body.copyOfRange(4 + j, body.size),
                )
            }
            1 -> Frame.Input(body)
            2 -> Frame.Chunk(body)
            else -> throw IOException("unknown frame $kind")
        }
    }

    fun message(): JSONObject = (read() as? Frame.Msg ?: throw IOException("expected a message")).json

    fun write(f: Frame) {
        when (f) {
            is Frame.Msg -> {
                val j = f.json.toString().toByteArray()
                val h = ByteBuffer.allocate(9 + j.size)
                h.putInt(5 + j.size + f.blob.size).put(0).putInt(j.size).put(j)
                send(h.array(), f.blob, f.blob.size)
            }
            is Frame.Input ->
                send(
                    ByteBuffer.allocate(5 + f.bytes.size).putInt(1 + f.bytes.size).put(1).put(f.bytes).array(),
                    Frame.EMPTY,
                    0,
                )
            is Frame.Chunk -> send(ByteBuffer.allocate(5).putInt(1 + f.size).put(2).array(), f.bytes, f.size)
        }
    }

    fun write(t: String, vararg kv: Pair<String, Any?>) = write(Frame.msg(t, *kv))

    private fun send(a: ByteArray, b: ByteArray, n: Int) =
        synchronized(lock) {
            out.write(a)
            if (n > 0) out.write(b, 0, n)
            out.flush()
        }
}

object Id {
    fun b64(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

    fun unb64(s: String): ByteArray = Base64.getUrlDecoder().decode(s)

    fun sha(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)

    fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** A tag over several parts, each with its length in front, so they can't be shifted into each other. */
    fun tag(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key, "HmacSHA256"))
        for (p in parts) {
            m.update(ByteBuffer.allocate(4).putInt(p.size).array())
            m.update(p)
        }
        return m.doFinal()
    }

    fun same(a: ByteArray, b: ByteArray) = MessageDigest.isEqual(a, b)
}

/** The code on the PC's screen. */
class Offer(val secret: ByteArray, val print: ByteArray, val name: String) {
    val findKey: ByteArray
        get() = Id.tag(secret, "find".toByteArray())

    fun proof(me: ByteArray) = Id.tag(secret, "phone".toByteArray(), me, print)

    companion object {
        /** Null when it isn't a pairing code at all. */
        fun parse(link: String): Offer? =
            try {
                val q = link.trim().removePrefix("linkwand://pair?").removePrefix("sidekick://pair?")
                if (q == link.trim()) null
                else {
                    val m =
                        q.split('&')
                            .mapNotNull { p ->
                                p.indexOf('=').takeIf { it > 0 }?.let { p.substring(0, it) to p.substring(it + 1) }
                            }
                            .toMap()
                    val s = Id.unb64(m.getValue("s"))
                    val f = Id.unb64(m.getValue("f"))
                    if (m["v"] != "1" || s.size != 16 || f.size != 32) null
                    else
                        Offer(
                            s,
                            f,
                            java.net.URLDecoder.decode((m["n"] ?: "").replace("+", "%2B"), "UTF-8")
                                .filter { !it.isISOControl() }
                                .take(60),
                        )
                }
            } catch (_: Exception) {
                null
            }
    }
}

/** The small question and answer the two use to find each other. */
object Find {
    const val PORT = 47110
    private val MAGIC = "SDK1".toByteArray()

    fun nonce(key: ByteArray, b: ByteArray, n: Int): ByteArray? {
        if (n != 37 || (0..3).any { b[it] != MAGIC[it] } || b[4].toInt() != 1) return null
        val x = b.copyOfRange(5, 21)
        return x.takeIf { Id.same(Id.tag(key, "probe".toByteArray(), x).copyOf(16), b.copyOfRange(21, 37)) }
    }

    fun reply(key: ByteArray, nonce: ByteArray, port: Int): ByteArray {
        val p = byteArrayOf((port shr 8).toByte(), port.toByte())
        return MAGIC + byteArrayOf(2) + nonce + p + Id.tag(key, "reply".toByteArray(), nonce, p).copyOf(16)
    }
}
