package com.urujlabs.linkwand.webcam

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.urujlabs.linkwand.R
import com.urujlabs.linkwand.app.LinkWand
import com.urujlabs.linkwand.ui.MainActivity

/** Runs while the camera is live, so that Android shows it to everyone at the phone, with a button that stops it. */
class WebcamService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, n: Int): Int {
        val s = LinkWand.of(this)
        try {
            startForeground(LIVE, live(s), kinds(s))
        } catch (e: Exception) {
            android.util.Log.w("linkwand", "no camera from the background: $e")
            s.webcam.stop("Open LinkWand and start the camera there")
            stopSelf()
            return START_NOT_STICKY
        }
        if (i?.action == "stop") s.webcam.stop()
        if (i?.action == "mute") s.webcam.listen(false)
        if (i?.action == "mic") s.webcam.hearNow()
        if (!s.webcam.on) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        // If Android ends the app, the camera stays off until someone starts it again.
        return START_NOT_STICKY
    }

    /** Android wants to know what is in use. The microphone only counts while it's on. */
    private fun kinds(s: LinkWand) =
        ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
            if (s.webcam.listens) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0

    override fun onTaskRemoved(i: Intent?) {
        LinkWand.of(this).webcam.stop()
    }

    companion object {
        private const val LIVE = 11
        private const val WANTED = 12
        private const val MUTE = 13

        fun start(c: Context) {
            try {
                c.startForegroundService(Intent(c, WebcamService::class.java))
            } catch (_: Exception) {}
        }

        /** The microphone comes on or goes off, and Android has to know before it does. */
        fun listens(c: Context) {
            try {
                c.startForegroundService(Intent(c, WebcamService::class.java).setAction("mic"))
            } catch (_: Exception) {}
        }

        fun stop(c: Context) {
            c.stopService(Intent(c, WebcamService::class.java))
        }

        private fun man(c: Context) = c.getSystemService(NotificationManager::class.java)

        private fun page(c: Context, what: String) =
            PendingIntent.getActivity(
                c,
                what.hashCode(),
                MainActivity.to(c, what).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        private fun channel(c: Context, id: String, name: String, level: Int) =
            man(c).createNotificationChannel(NotificationChannel(id, name, level).apply { setSound(null, null) })

        private fun live(s: LinkWand): Notification {
            val c = s.c
            val w = s.webcam
            channel(c, "webcam", "Webcam is live", NotificationManager.IMPORTANCE_LOW)
            val title =
                when (w.phase) {
                    Webcam.Phase.LIVE -> if (w.heard) "Your camera and microphone are live" else "Your camera is live"
                    Webcam.Phase.RESTING -> if (w.heard) "Your microphone is live" else "Your camera is ready"
                    Webcam.Phase.PAUSED -> "Your camera is paused"
                    else -> "Your camera is starting"
                }
            val text =
                when (w.phase) {
                    Webcam.Phase.PAUSED -> "The screen went off. Tap to go on."
                    Webcam.Phase.RESTING -> "Nobody on the PC is looking"
                    Webcam.Phase.LIVE -> "${s.link.now?.name ?: "Your PC"} uses this phone as its webcam"
                    else -> w.trouble
                }
            val stop =
                PendingIntent.getService(
                    c,
                    LIVE,
                    Intent(c, WebcamService::class.java).setAction("stop"),
                    PendingIntent.FLAG_IMMUTABLE,
                )
            val mute =
                PendingIntent.getService(
                    c,
                    MUTE,
                    Intent(c, WebcamService::class.java).setAction("mute"),
                    PendingIntent.FLAG_IMMUTABLE,
                )
            return Notification.Builder(c, "webcam")
                .setGroup("webcam")
                .setSmallIcon(R.drawable.ic_note)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(page(c, "webcam"))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setDeleteIntent(com.urujlabs.linkwand.app.Swept.intent(c, "webcam"))
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(Notification.Action.Builder(null, "Stop the camera", stop).build())
                .apply { if (w.listens) addAction(Notification.Action.Builder(null, "Mute", mute).build()) }
                .build()
        }

        private var last = ""

        fun refresh(s: LinkWand) {
            val now = "${s.webcam.phase} ${s.webcam.trouble} ${s.webcam.listens} ${s.webcam.heard}"
            if (now == last) return
            last = now
            if (s.webcam.on)
                try {
                    man(s.c).notify(LIVE, live(s))
                } catch (_: Exception) {}
        }

        /** Swiped away while the camera goes on: this is the sign that it does, so it comes back. */
        fun again(s: LinkWand) {
            if (s.webcam.on)
                try {
                    man(s.c).notify(LIVE, live(s))
                } catch (_: Exception) {}
        }

        /** A program on the PC looks for a camera. The phone only says so. Starting it takes a tap here. */
        fun wanted(s: LinkWand, who: String?) {
            val c = s.c
            if (who == null || s.webcam.on || !s.store.on("cam.ask")) {
                man(c).cancel(WANTED)
                return
            }
            channel(c, "wanted", "The PC wants the webcam", NotificationManager.IMPORTANCE_HIGH)
            val title = if (who.isEmpty()) "Use this phone as the webcam?" else "$who wants a camera"
            man(c)
                .notify(
                    WANTED,
                    Notification.Builder(c, "wanted")
                        .setSmallIcon(R.drawable.ic_note)
                        .setContentTitle(title)
                        .setContentText("On ${s.link.now?.name ?: "your PC"}. It stays off until you start it here.")
                        .setContentIntent(page(c, "webcam"))
                        .addAction(Notification.Action.Builder(null, "Go live", page(c, "webcam.live")).build())
                        .setAutoCancel(true)
                        .setTimeoutAfter(120_000)
                        .build(),
                )
        }
    }
}
