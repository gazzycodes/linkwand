package com.urujlabs.linkwand.app

import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.urujlabs.linkwand.link.*

/**
 * Where Android hands over what lands in the shade. Bound only while a PC wants it, so away from the PC it costs
 * nothing at all.
 */
class Ears : NotificationListenerService() {
    companion object {
        @Volatile
        var now: Ears? = null
            private set

        fun name(c: Context) = ComponentName(c, Ears::class.java)
    }

    private val s
        get() = LinkWand.of(this)

    override fun onListenerConnected() {
        now = this
        s.notices.look()
        s.news()
    }

    override fun onListenerDisconnected() {
        if (now === this) now = null
        s.news()
    }

    override fun onDestroy() {
        if (now === this) now = null
        super.onDestroy()
    }

    override fun onNotificationPosted(n: StatusBarNotification?, r: RankingMap?) {
        if (n != null) s.notices.posted(n, r)
    }

    override fun onNotificationRemoved(n: StatusBarNotification?) {
        if (n != null) s.notices.gone(n.key)
    }
}
