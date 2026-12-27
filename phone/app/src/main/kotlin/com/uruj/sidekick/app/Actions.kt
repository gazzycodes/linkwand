package com.uruj.sidekick.app

import android.app.Activity
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast

/** Has no picture of its own. Android lets only the app on screen read the clipboard, so this comes up for a blink, reads it and leaves. */
class ClipActivity : Activity() {
    private var done = false
    override fun onWindowFocusChanged(f: Boolean) {
        super.onWindowFocusChanged(f); if (!f || done) return; done = true; val s = Sidekick.of(this); s.start()
        // The link may need a moment when the app was asleep.
        val end = System.currentTimeMillis() + 3500; val h = Handler(Looper.getMainLooper()); lateinit var go: Runnable; go = Runnable { if (s.link.now == null && s.pcs().isNotEmpty() && System.currentTimeMillis() < end) h.postDelayed(go, 60) else { say(this, s.sendClip(true)); finish(); overridePendingTransition(0, 0) } }; go.run()
    }
    companion object {
        fun say(c: Context, r: Sidekick.Copied) { val n = Sidekick.of(c).link.now?.name; Toast.makeText(c, when (r) { Sidekick.Copied.SENT -> "On $n's clipboard"; Sidekick.Copied.NOTHING -> "Nothing is copied"; Sidekick.Copied.NO_PC -> if (Sidekick.of(c).pcs().isEmpty()) "Pair a PC first" else "Your PC isn't here right now"; Sidekick.Copied.OFF -> "The PC doesn't take copies right now"; Sidekick.Copied.SAME -> "Already sent" }, Toast.LENGTH_SHORT).show() }
    }
}

/** "Share" from any app, and "Send to PC" in the menu over selected text. */
class SendActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); val s = Sidekick.of(this); s.start(); if (s.pcs().isEmpty()) { Toast.makeText(this, "Pair a PC first", Toast.LENGTH_SHORT).show(); startActivity(Intent(this, com.uruj.sidekick.ui.MainActivity::class.java)); finish(); return }
        @Suppress("DEPRECATION") val given: List<Uri> = when (intent.action) { Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM)); Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty(); else -> emptyList() }
        // Only what another app hands over properly. A path into this app's own folder would come from someone with bad ideas.
        val uris = given.filter { it.scheme == "content" && it.authority?.startsWith(packageName) != true }
        val text = (if (intent.action == Intent.ACTION_PROCESS_TEXT) intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) else intent.getCharSequenceExtra(Intent.EXTRA_TEXT))?.toString()?.trim().orEmpty(); val name = s.link.now?.name ?: s.pcs().first().name
        if (uris.isNotEmpty()) s.send(uris) { m -> say(if (m == null) "That couldn't be read" else if (s.link.now != null) "Sending to $name" else "It goes as soon as $name is here"); finish() }
        else if (text.isNotEmpty()) { val h = Handler(Looper.getMainLooper()); val end = System.currentTimeMillis() + 3500; lateinit var go: Runnable; go = Runnable { if (s.link.now == null && System.currentTimeMillis() < end) h.postDelayed(go, 60) else { val l = s.link.now
            // A shared link opens on the PC. Anything else goes to its clipboard.
            if (l == null) say("$name isn't here right now") else if (intent.action == Intent.ACTION_SEND && Regex("https?://\\S+").matches(text) && l.allows("control")) { l.send("open", "url" to text); say("Opening on $name") } else { s.sendText(text); say("On $name's clipboard") }; finish() } }; go.run() }
        else { say("There's nothing here to send"); finish() }
    }
    private fun say(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
}

/** The button in Quick Settings: one tap sends what is copied. */
class ClipTile : TileService() {
    override fun onStartListening() { val s = Sidekick.of(this); s.start(); draw(s) }
    private fun draw(s: Sidekick) { val t = qsTile ?: return; val on = s.link.now; t.state = if (on != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE; t.label = "Copy to PC"; if (Build.VERSION.SDK_INT >= 29) t.subtitle = on?.name ?: "Not here"; t.updateTile() }
    override fun onClick() { val i = Intent(this, ClipActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 5, i, PendingIntent.FLAG_IMMUTABLE)) else @Suppress("DEPRECATION") startActivityAndCollapse(i) }
    companion object { fun refresh(c: Context) = try { requestListeningState(c, ComponentName(c, ClipTile::class.java)) } catch (_: Exception) { } }
}
