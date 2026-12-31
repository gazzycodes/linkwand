package com.urujlabs.linkwand.link

import javax.net.ssl.KeyManager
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
