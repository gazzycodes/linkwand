package com.urujlabs.linkwand.app

import android.app.Activity
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.urujlabs.linkwand.R

/**
 * Has no picture of its own. Android lets only the app on screen read the clipboard, so this comes up for a blink,
 * reads it and leaves.
 */
class ClipActivity : Activity() {
    private var done = false

    override fun onWindowFocusChanged(f: Boolean) {
        super.onWindowFocusChanged(f)
        if (!f || done) return
        done = true
        val s = LinkWand.of(this)
        s.start()
        // The link may need a moment when the app was asleep.
        val end = System.currentTimeMillis() + 3500
        val h = Handler(Looper.getMainLooper())
        lateinit var go: Runnable
        go = Runnable {
            if (s.link.now == null && s.pcs().isNotEmpty() && System.currentTimeMillis() < end) h.postDelayed(go, 60)
            else {
                say(this, s.sendClip(true))
                finish()
                overridePendingTransition(0, 0)
            }
        }
        go.run()
    }

    companion object {
        fun say(c: Context, r: LinkWand.Copied) {
            val n = LinkWand.of(c).link.now?.name
            Toast.makeText(
                    c,
                    when (r) {
                        LinkWand.Copied.SENT -> "On $n's clipboard"
                        LinkWand.Copied.ONCE -> "Sent just this one. Other copies stay here"
                        LinkWand.Copied.NOTHING -> "Nothing is copied"
                        LinkWand.Copied.NO_PC ->
                            if (LinkWand.of(c).pcs().isEmpty()) "Pair a PC first" else "Your PC isn't here right now"
                        LinkWand.Copied.OFF -> "The PC doesn't take copies right now"
                        LinkWand.Copied.SAME -> "Already sent"
                    },
                    Toast.LENGTH_SHORT,
                )
                .show()
        }
    }
}

/** "Share" from any app, and "Send to PC" in the menu over selected text. */
class SendActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val s = LinkWand.of(this)
        s.start()
        if (s.pcs().isEmpty()) {
            Toast.makeText(this, "Pair a PC first", Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, com.urujlabs.linkwand.ui.MainActivity::class.java))
            finish()
            return
        }
        @Suppress("DEPRECATION")
        val given: List<Uri> =
            when (intent.action) {
                Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM))
                Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                else -> emptyList()
            }
        // Only what another app hands over properly. A path into this app's own folder would come from someone with bad
        // ideas.
        val uris = given.filter {
            it.scheme == "content" && it.authority?.substringAfterLast('@')?.startsWith(packageName) != true
        }
        val text =
            (if (intent.action == Intent.ACTION_PROCESS_TEXT) intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
                else intent.getCharSequenceExtra(Intent.EXTRA_TEXT))
                ?.toString()
                ?.trim()
                .orEmpty()
        val name = s.link.now?.name ?: s.pcs().first().name
        if (uris.isNotEmpty())
            s.send(uris) { m ->
                say(
                    if (m == null) "That couldn't be read"
                    else if (s.link.now != null) "Sending to $name" else "It goes as soon as $name is here"
                )
                finish()
            }
        else if (text.isNotEmpty()) {
            val h = Handler(Looper.getMainLooper())
            val end = System.currentTimeMillis() + 3500
            lateinit var go: Runnable
            go = Runnable {
                if (s.link.now == null && System.currentTimeMillis() < end) h.postDelayed(go, 60)
                else {
                    val l = s.link.now
                    // A shared link opens on the PC. Anything else goes to its clipboard.
                    if (l == null) say("$name isn't here right now")
                    else if (
                        intent.action == Intent.ACTION_SEND &&
                            Regex("https?://\\S+").matches(text) &&
                            l.allows("control")
                    ) {
                        l.send("open", "url" to text)
                        say("Opening on $name")
                    } else say(if (s.sendText(text, true)) "On $name's clipboard" else "$name is paused")
                    finish()
                }
            }
            go.run()
        } else {
            say("There's nothing here to send")
            finish()
        }
    }

    private fun say(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
}

/** What all buttons in Quick Settings share. */
abstract class Button : TileService() {
    /**
     * After the app was killed Android sometimes brings back only a button, and then forgets the service that holds the
     * link. So a button wakes the link too.
     */
    override fun onCreate() {
        super.onCreate()
        LinkWand.of(this).start()
    }

    /** Android asks a new button nothing by itself, so it would look off until something changes. */
    override fun onTileAdded() = Tiles.refresh(this)
}

/** The button in Quick Settings: one tap sends what is copied. */
class ClipTile : Button() {
    override fun onStartListening() {
        val s = LinkWand.of(this)
        s.start()
        draw(s)
    }

    private fun draw(s: LinkWand) {
        val t = qsTile ?: return
        val on = s.link.now
        t.state = if (on != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = "Copy to PC"
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = on?.name ?: "Not here"
        t.updateTile()
    }

    override fun onClick() {
        val i = Intent(this, ClipActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34)
            startActivityAndCollapse(PendingIntent.getActivity(this, 5, i, PendingIntent.FLAG_IMMUTABLE))
        else @Suppress("DEPRECATION") startActivityAndCollapse(i)
    }
}

/** One of the clipboard's two switches, as a button in Quick Settings. */
abstract class FlowTile(private val out: Boolean) : Button() {
    override fun onStartListening() {
        val s = LinkWand.of(this)
        s.start()
        draw(s)
    }

    private fun draw(s: LinkWand) {
        val t = qsTile ?: return
        val h = s.share()
        val on = if (out) h.toPc else h.toPhone
        t.state = if (s.mine == null) Tile.STATE_UNAVAILABLE else if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = getString(if (out) R.string.tile_to else R.string.tile_from)
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = if (s.mine == null) "No PC yet" else if (on) "On" else "Off"
        t.updateTile()
    }

    override fun onClick() {
        val s = LinkWand.of(this)
        val h = s.share()
        if (out) s.turn(toPc = !h.toPc) else s.turn(toPhone = !h.toPhone)
        draw(s)
    }
}

class ToPcTile : FlowTile(true)

class FromPcTile : FlowTile(false)

object Tiles {
    val ALL =
        listOf(
            ToPcTile::class.java to R.string.tile_to,
            FromPcTile::class.java to R.string.tile_from,
            ClipTile::class.java to R.string.tile,
        )

    fun refresh(c: Context) {
        for ((k, _) in ALL) try {
            TileService.requestListeningState(c, ComponentName(c, k))
        } catch (_: Exception) {}
    }

    /** Asks Android to put the buttons there, one after the other. Each time Android asks the user. */
    fun add(a: Activity, i: Int = 0) {
        if (Build.VERSION.SDK_INT < 33 || i >= ALL.size) return
        val (k, t) = ALL[i]
        try {
            a.getSystemService(android.app.StatusBarManager::class.java).requestAddTileService(
                ComponentName(a, k),
                a.getString(t),
                Icon.createWithResource(
                    a,
                    when (i) {
                        0 -> R.drawable.ic_to
                        1 -> R.drawable.ic_from
                        else -> R.drawable.ic_note
                    },
                ),
                a.mainExecutor,
            ) { r ->
                if (r <= 2 && !a.isFinishing) add(a, i + 1)
            }
        } catch (_: Exception) {}
    }
}
