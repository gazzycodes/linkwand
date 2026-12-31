package com.urujlabs.linkwand.link

import org.json.JSONObject

/**
 * Which way copies go by themselves between this phone and one PC. Both devices hold the same two switches, and each
 * switch remembers when it was last turned, so two devices that were apart agree again once they talk: the later turn
 * counts.
 */
data class Share(val toPc: Boolean = true, val toPhone: Boolean = true, val pcAt: Long = 0, val phoneAt: Long = 0) {
    val off
        get() = !toPc && !toPhone

    /** Turned here. Always later than the turn before it, also when the other device's clock runs ahead. */
    fun turn(pc: Boolean = toPc, phone: Boolean = toPhone, now: Long = System.currentTimeMillis()) =
        Share(
            pc,
            phone,
            if (pc != toPc) maxOf(now, pcAt + 1) else pcAt,
            if (phone != toPhone) maxOf(now, phoneAt + 1) else phoneAt,
        )

    /** Takes over what was turned later on the other side. When there is no telling which was later, off counts. */
    fun merge(o: Share): Share {
        fun later(a: Boolean, at: Long, b: Boolean, bt: Long) = bt in 0..LATEST && (bt > at || bt == at && a && !b)
        val p = later(toPc, pcAt, o.toPc, o.pcAt)
        val q = later(toPhone, phoneAt, o.toPhone, o.phoneAt)
        return Share(
            if (p) o.toPc else toPc,
            if (q) o.toPhone else toPhone,
            if (p) o.pcAt else pcAt,
            if (q) o.phoneAt else phoneAt,
        )
    }

    fun json() = obj("pc" to toPc, "pc_at" to pcAt, "phone" to toPhone, "phone_at" to phoneAt)

    companion object {
        /** The year 2200. No honest clock is past it, and a wrong one must not win forever. */
        const val LATEST = 7_258_118_400_000L

        fun of(j: JSONObject?): Share? =
            if (j == null || j.opt("pc") !is Boolean || j.opt("phone") !is Boolean) null
            else Share(j.getBoolean("pc"), j.getBoolean("phone"), j.optLong("pc_at", -1), j.optLong("phone_at", -1))
    }
}
