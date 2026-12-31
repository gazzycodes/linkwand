package com.urujlabs.linkwand.app

import android.app.*
import android.content.*
import android.net.*
import android.os.*
import android.provider.Settings
import com.urujlabs.linkwand.R
import com.urujlabs.linkwand.link.*
import com.urujlabs.linkwand.ui.MainActivity
import org.json.JSONObject

/**
 * Since Android 14 people can swipe away a notification that says something is running, while it goes on running. Then
 * nothing would tell any more that this phone is connected or its camera on, so it comes back once the shade has
 * settled. Not when that has ended meanwhile.
 */
class Swept : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val s = LinkWand.of(c)
        val cam = i.action == "webcam"
        Handler(Looper.getMainLooper())
            .postDelayed({ if (cam) com.urujlabs.linkwand.webcam.WebcamService.again(s) else Notes.again(s) }, 1200)
    }

    companion object {
        fun intent(c: Context, what: String): PendingIntent =
            PendingIntent.getBroadcast(
                c,
                what.hashCode(),
                Intent(c, Swept::class.java).setAction(what),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
    }
}

/** Everything in the notification shade. */
object Notes {
    private fun man(c: Context) = c.getSystemService(NotificationManager::class.java)

    private fun channel(c: Context, id: String, name: String, level: Int) =
        man(c)
            .createNotificationChannel(
                NotificationChannel(id, name, level).apply {
                    setShowBadge(id != "link")
                    if (id != "ring") setSound(null, null)
                }
            )

    private fun go(c: Context, i: Intent, n: Int) =
        PendingIntent.getActivity(
            c,
            n,
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun home(c: Context, page: String = "") = go(c, MainActivity.to(c, page), page.hashCode())

    private var last = ""

    fun steady(s: LinkWand): Notification {
        val c = s.c
        channel(c, "link", "Connection", NotificationManager.IMPORTANCE_MIN)
        val on = s.link.now
        // A group of its own: otherwise Android folds it in with the files that came, and its buttons are out of sight.
        return Notification.Builder(c, "link")
            .setGroup("link")
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle(
                if (on != null) "Connected to ${on.name}" else "Looking for ${s.pcs().firstOrNull()?.name ?: "your PC"}"
            )
            .setContentIntent(home(c))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setDeleteIntent(Swept.intent(c, "link"))
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .apply {
                if (on != null) {
                    addAction(
                        Notification.Action.Builder(null, "Send copy", go(c, Intent(c, ClipActivity::class.java), 2))
                            .build()
                    )
                }
                if (s.mine != null) {
                    val h = s.share()
                    setContentText("Clipboard: ${words(h)}")
                    for ((k, t, v) in
                        listOf(Triple("toPc", "To PC", h.toPc), Triple("toPhone", "From PC", h.toPhone))) addAction(
                        Notification.Action.Builder(
                                null,
                                "$t: ${if (v) "on" else "off"}",
                                PendingIntent.getService(
                                    c,
                                    k.hashCode(),
                                    Intent(c, LinkService::class.java).setAction(k),
                                    PendingIntent.FLAG_IMMUTABLE,
                                ),
                            )
                            .build()
                    )
                }
            }
            .build()
    }

    fun words(h: Share) =
        when {
            h.off -> "off"
            !h.toPhone -> "only to the PC"
            !h.toPc -> "only from the PC"
            else -> "both ways"
        }

    fun refresh(s: LinkWand) {
        val h = s.share()
        val k = "${s.link.now?.name} ${s.mine?.id} ${h.toPc} ${h.toPhone}"
        if (k == last) return
        last = k
        Tiles.refresh(s.c)
        if (s.store.on("stay") && s.pcs().isNotEmpty() && s.link.running)
            try {
                man(s.c).notify(1, steady(s))
            } catch (_: Exception) {}
    }

    /** Android's page for just this one kind of notification. */
    fun page(c: Context) =
        Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, c.packageName)
            .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, "link")

    /** After a swipe: the same one again, only while the link is really kept up in the background. */
    fun again(s: LinkWand) {
        if (LinkService.up && s.store.on("stay") && s.pcs().isNotEmpty() && s.link.running)
            try {
                man(s.c).notify(1, steady(s))
            } catch (_: Exception) {}
    }

    fun arrived(c: Context, m: Move) {
        channel(c, "files", "Files from the PC", NotificationManager.IMPORTANCE_DEFAULT)
        val u = Uri.parse(m.got.firstOrNull() ?: return)
        val open =
            if (m.got.size == 1 && u.scheme == "content")
                go(
                    c,
                    Intent.createChooser(
                        Intent(Intent.ACTION_VIEW)
                            .setDataAndType(u, c.contentResolver.getType(u) ?: "*/*")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                        null,
                    ),
                    m.id.hashCode(),
                )
            else home(c, "moves")
        man(c)
            .notify(
                m.id.hashCode(),
                Notification.Builder(c, "files")
                    .setSmallIcon(R.drawable.ic_note)
                    .setContentTitle(m.title)
                    .setContentText(
                        if (m.got.size == 1) "From your PC. Tap to open." else "${m.got.size} files from your PC"
                    )
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build(),
            )
    }

    fun offered(c: Context, j: JSONObject) {
        channel(c, "files", "Files from the PC", NotificationManager.IMPORTANCE_DEFAULT)
        val n = j.optInt("count")
        val f = j.optJSONArray("files")?.optJSONObject(0)?.optString("n") ?: "Files"
        man(c)
            .notify(
                7,
                Notification.Builder(c, "files")
                    .setSmallIcon(R.drawable.ic_note)
                    .setContentTitle(if (n > 1) "$f and ${n - 1} more" else f)
                    .setContentText("Copied on your PC. Tap to get ${if (n > 1) "them" else "it"} here.")
                    .setContentIntent(home(c, "offer"))
                    .setAutoCancel(true)
                    .setTimeoutAfter(600_000)
                    .build(),
            )
    }

    fun please(c: Context, n: Need, pc: String) {
        channel(c, "asks", "Questions from the PC", NotificationManager.IMPORTANCE_HIGH)
        man(c)
            .notify(
                6,
                Notification.Builder(c, "asks")
                    .setSmallIcon(R.drawable.ic_note)
                    .setContentTitle("${n.title} for $pc?")
                    .setContentText("Someone at the PC asked. Tap to see and decide.")
                    .setContentIntent(home(c, "allow:${n.key}"))
                    .setAutoCancel(true)
                    .setTimeoutAfter(900_000)
                    .build(),
            )
    }

    fun answered(c: Context) = man(c).cancel(6)

    fun ringing(c: Context, on: Boolean) {
        if (!on) {
            man(c).cancel(8)
            return
        }
        channel(c, "ring", "Ring my phone", NotificationManager.IMPORTANCE_HIGH)
        man(c)
            .notify(
                8,
                Notification.Builder(c, "ring")
                    .setSmallIcon(R.drawable.ic_note)
                    .setContentTitle("Here I am")
                    .setContentText("Your PC is ringing this phone.")
                    .setContentIntent(home(c))
                    .setAutoCancel(true)
                    .addAction(
                        Notification.Action.Builder(
                                null,
                                "Stop",
                                PendingIntent.getService(
                                    c,
                                    9,
                                    Intent(c, LinkService::class.java).setAction("quiet"),
                                    PendingIntent.FLAG_IMMUTABLE,
                                ),
                            )
                            .build()
                    )
                    .build(),
            )
    }
}
