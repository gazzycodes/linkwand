package com.urujlabs.linkwand.app

import android.app.*
import android.content.*
import android.net.*
import android.os.*
import com.urujlabs.linkwand.link.*

/** Keeps the link alive in the background. It holds no locks and does nothing while nothing happens. */
class LinkService : Service() {
    companion object {
        /** Android keeps it going right now. */
        @Volatile
        var up = false
            private set
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onDestroy() {
        up = false
        super.onDestroy()
    }

    override fun onStartCommand(i: Intent?, f: Int, n: Int): Int {
        val s = LinkWand.of(this)
        try {
            if (Build.VERSION.SDK_INT >= 34)
                startForeground(
                    1,
                    Notes.steady(s),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
                )
            else startForeground(1, Notes.steady(s))
            up = true
        } catch (e: Exception) {
            android.util.Log.w("linkwand", "not allowed to stay in the background now: $e")
            stopSelf()
            return START_NOT_STICKY
        }
        if (i?.action == "off") {
            s.store.set("stay", false)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            if (!s.visible) s.link.stop()
            return START_NOT_STICKY
        }
        if (i?.action == "quiet") s.quiet()
        if (i?.action == "toPc") s.turn(toPc = !s.share().toPc)
        else if (i?.action == "toPhone") s.turn(toPhone = !s.share().toPhone)
        if (s.pcs().isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        s.link.start()
        return START_STICKY
    }
}

class Boot : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val s = LinkWand.of(c)
            if (s.store.on("boot")) s.start()
        }
    }
}
