package com.uruj.sidekick.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.*
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.uruj.sidekick.app.*
import com.uruj.sidekick.link.*

const val HOME_URL = "https://github.com/gazzycodes/sidekick"

/** Four big things, two quick ones, and what happened lately. Settings and the guide are always at the top. */
class HomePage(a: MainActivity) : Page(a) {
    private val pic = LinkView(a); private val body = col(a); private val status = a.label("", 14f, look.dim, false, 2); private val name = a.label("", 20f, look.text, true, 1); private val dot = View(a); private val lately = col(a); private val offer = col(a); private var shape0 = ""
    private val send = Btn(a, "Send files", "send") { a.pick { u -> s.send(u) { m -> if (m == null) a.toast("That couldn't be read") else pic.burst(true) } } }
    private val ways = Ways(a) { out, on -> if (out) s.turn(toPc = on) else s.turn(toPhone = on); if (on && s.link.now != null) pic.burst(out, 9) }
    private val webcam = a.group(Line(a, "video", "Webcam", "This phone as your PC's camera", tail = IconView(a, "chevron-right", 18f, look.dim)) { a.open(WebcamPage(a)) })
    private val copy = Btn(a, "Copy to PC", "clipboard-copy") { val r = s.sendClip(true); if (r == Sidekick.Copied.SENT || r == Sidekick.Copied.ONCE) pic.burst(true); ClipActivity.say(a, r) }
    override val view: View = col(a) {
        addView(row(a) { setPadding(a.dp(18), a.dp(10), a.dp(12), a.dp(6)); addView(col(a) { addView(row(a) { addView(dot, lp(a.dp(10), a.dp(10), r = a.dp(9))); addView(name, lp(0, WRAP_CONTENT, 1f)) }); addView(status, lp(MATCH_PARENT, t = a.dp(4))) }, lp(0, WRAP_CONTENT, 1f)); addView(a.square("circle-help", "Guide") { a.open(GuidePage(a)) }); addView(a.square("settings", "Settings") { a.open(SettingsPage(a)) }, lp(WRAP_CONTENT, l = a.dp(8))) })
        addView(ScrollView(a).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; body.setPadding(a.dp(16), 0, a.dp(16), a.dp(24)); addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }, lp(MATCH_PARENT, 0, 1f))
    }

    private fun build() {
        val k = "${s.pcs().isEmpty()}${a.resources.configuration.screenWidthDp > 560}"; if (k == shape0) return; shape0 = k; body.removeAllViews()
        if (s.pcs().isEmpty()) {
            body.addView(pic, lp(MATCH_PARENT, a.dp(150)))
            body.addView(a.label("Your phone and your PC, working as one", 25f, look.text, true).apply { gravity = Gravity.CENTER }, lp(MATCH_PARENT, t = a.dp(6))); body.addView(a.label("A shared clipboard, files both ways, and your phone as mouse, keyboard and remote.", 16f, look.dim).apply { gravity = Gravity.CENTER }, lp(MATCH_PARENT, t = a.dp(10)))
            body.addView(Btn(a, "Scan the code on your PC", "scan-line", Kind.MAIN, 58) { a.open(PairPage(a)) }, lp(MATCH_PARENT, t = a.dp(24)))
            body.addView(a.section("First time?")); body.addView(a.group(Line(a, "monitor", "Get Sidekick for Windows", "Open it on the PC and it shows the code", tail = Btn(a, "Share link", "") { a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, HOME_URL), null)) }).apply { this.name.maxLines = 2; more.maxLines = 3 }, Line(a, "wifi", "Same Wi-Fi", "Phone and PC have to be on the same network").apply { more.maxLines = 3 }, Line(a, "shield-check", "Private", "Encrypted, no account, nothing leaves your network").apply { more.maxLines = 3 })); return
        }
        body.addView(pic, lp(MATCH_PARENT, a.dp(128)))
        val big = listOf(Tile(a, "touchpad", "Trackpad", "Mouse and keys") { a.open(ControlPage(a, "pad")) }, Tile(a, "tv", "Lean back", "Tilt, media, volume") { a.open(ControlPage(a, "remote")) }, Tile(a, "scan-line", "Point to grab", "Take what you see") { a.open(ControlPage(a, "aim")) }, Tile(a, "folder", "PC files", "Browse and search") { a.open(BrowsePage(a)) })
        val wide = a.resources.configuration.screenWidthDp > 560; val per = if (wide) 4 else 2
        big.chunked(per).forEachIndexed { i, r -> body.addView(row(a) { r.forEachIndexed { j, t -> addView(t, lp(0, a.dp((if (wide) 118 else 124) + ((a.resources.configuration.fontScale - 1).coerceAtLeast(0f) * 60).toInt()), 1f, l = if (j > 0) a.dp(10) else 0)) } }, lp(MATCH_PARENT, t = if (i > 0) a.dp(10) else a.dp(4))) }
        body.addView(webcam, lp(MATCH_PARENT, t = a.dp(10)))
        (ways.parent as? LinearLayout)?.removeView(ways); body.addView(ways, lp(MATCH_PARENT, t = a.dp(10)))
        body.addView(row(a) { listOf(send, copy).forEachIndexed { i, b -> (b.parent as? LinearLayout)?.removeView(b); addView(b, lp(0, a.dp(52), 1f, l = if (i > 0) a.dp(10) else 0)) } }, lp(MATCH_PARENT, t = a.dp(10)))
        // The first time, three things worth trying. One tap and they are gone for good; the guide keeps them.
        if (!s.store.on("seen")) { val box = col(a); box.addView(row(a) { addView(a.section("Try these first"), lp(0, WRAP_CONTENT, 1f)); addView(Btn(a, "Got it", tall = 40) { s.store.set("seen", true); body.removeView(box) }, lp(WRAP_CONTENT, t = a.dp(12), b = a.dp(6))) })
            box.addView(a.group(Line(a, "clipboard-copy", "Copy something on the PC", "Then paste it here. It's already on this phone.").apply { more.maxLines = 3 }, Line(a, "send", "Share a photo to Sidekick", "From your gallery. It lands in the PC's Downloads.").apply { more.maxLines = 3 }, Line(a, "scan-line", "Point at a window", "Open Point to grab, aim at the monitor, tap.").apply { more.maxLines = 3 })); body.addView(box, lp(MATCH_PARENT)) }
        body.addView(offer, lp(MATCH_PARENT)); body.addView(row(a) { addView(a.section("Lately"), lp(0, WRAP_CONTENT, 1f)); addView(Btn(a, "All", "", tall = 40) { a.open(MovesPage(a)) }, lp(WRAP_CONTENT, t = a.dp(12), b = a.dp(6))) }); body.addView(lately, lp(MATCH_PARENT))
    }

    private fun fill() {
        build(); val l = s.link.now; val pcs = s.pcs(); pic.on = l != null; pic.pcName = l?.name ?: pcs.firstOrNull()?.name ?: ""
        s.share().let { ways.show(it.toPc, it.toPhone) }
        name.text = l?.name ?: pcs.firstOrNull()?.name ?: "Sidekick"; dot.visibility = if (pcs.isEmpty()) View.GONE else View.VISIBLE; dot.background = shape(if (l == null) look.dim else if (l.paused) Look.WARN else Look.OK, 99f)
        status.text = when { pcs.isEmpty() -> "Not paired yet"; l == null -> "Looking for it on your Wi-Fi"; l.paused -> "Paused on the PC"; else -> "Connected" }
        val o = s.offer; val k = o?.optString("offer") ?: ""; if (offer.tag != k) { offer.tag = k; offer.removeAllViews(); if (o != null) { val n = o.optInt("count"); val f = o.optJSONArray("files")?.optJSONObject(0)?.optString("n") ?: "Files"; offer.addView(a.group(Line(a, "copy", if (n > 1) "$f and ${n - 1} more" else f, "Copied on your PC", tail = Btn(a, "Get", "download", Kind.MAIN) { a.takeOffer(); fill() })), lp(MATCH_PARENT, t = a.dp(12))) } }
        (webcam.getChildAt(0) as? Line)?.sub(if (s.webcam.on) "The camera is on. Tap to see it." else "This phone as your PC's camera")
        Moves.fill(a, lately, s.link.moves.take(3), "Files you send and get show up here.")
    }
    override fun show() { fill(); if (s.link.now != null) pic.burst(false, 10); view.removeCallbacks(beat); view.post(beat); if (s.pcs().isNotEmpty() && s.link.now == null) s.listenHard(true)
        if (s.pcs().isNotEmpty() && Build.VERSION.SDK_INT >= 33 && !s.store.on("asked.notes")) { s.store.set("asked.notes", true); a.permit(Manifest.permission.POST_NOTIFICATIONS) { } } }
    override fun hide() { view.removeCallbacks(beat); s.listenHard(false) }
    private val beat = object : Runnable { override fun run() { if (s.link.moves.any { it.state == "go" }) { fill(); s.link.moves.firstOrNull { it.state == "go" }?.let { pic.burst(it.out, 4) }; view.postDelayed(this, 400) } } }
    override fun on(e: Event) { if (e is Event.Changed || e is Event.Clip || e is Event.Arrived || e is Event.Unpaired) { if (s.link.now != null) s.listenHard(false); fill(); if (e is Event.Arrived || e is Event.Clip && (s.share().toPhone || e.msg.json.optBoolean("asked"))) pic.burst(false); view.removeCallbacks(beat); view.post(beat) } }
}

@SuppressLint("ViewConstructor")
class Tile(c: MainActivity, icon: String, title: String, sub: String, click: () -> Unit) : FrameLayout(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val i = icon
    init { background = c.touch(look.card, c.dp(22).toFloat(), look.line); clipToOutline = true; isClickable = true; isFocusable = true; contentDescription = "$title. $sub"; setOnClickListener { tapFeel(); click() }; setWillNotDraw(false); setPadding(c.dp(16), c.dp(16), c.dp(12), c.dp(14))
        addView(IconView(c, icon, 28f, look.a), LayoutParams(c.dp(28), c.dp(28))); addView(col(c) { addView(c.label(title, 17f, look.text, true, 1)); addView(c.label(sub, 13f, look.dim, false, 1), lp(MATCH_PARENT, t = c.dp(3))) }, LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM)); addView(IconView(c, "chevron-right", 18f, look.dim), LayoutParams(c.dp(18), c.dp(18), Gravity.END or Gravity.TOP)) }
    /** The icon again, large and faint, like a watermark of light. */
    override fun onDraw(c: Canvas) { val d = context.dp; p.shader = RadialGradient(width.toFloat(), 0f, width * .9f, Look.fade(look.b, if (look.light) .12f else .26f), 0, Shader.TileMode.CLAMP); p.style = Paint.Style.FILL; c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p); p.shader = null; p.color = Look.fade(look.a, .09f); Icons.draw(c, i, width - 30 * d, height * .44f, 96 * d, p, 1.4f) }
}

object Moves {
    fun words(m: Move) = when (m.state) { "go" -> { val r = m.rate(); val left = if (r > 1000) (m.p.total - m.p.done) / r else 0; "${bytes(m.p.done)} of ${bytes(m.p.total)}" + (if (r > 0) ", ${bytes(r)}/s" else "") + if (left > 2) ", ${if (left < 90) "$left s" else "${left / 60 + 1} min"} left" else "" }; "wait" -> "Waiting for the PC, goes on by itself"; "done" -> "${if (m.out) "Sent" else "Arrived"} ${ago(m.at)}, ${bytes(m.p.total)}"; "failed" -> m.err.ifEmpty { "Didn't work" }; else -> "Stopped" }
    fun fill(a: MainActivity, box: LinearLayout, l: List<Move>, empty: String) {
        val k = l.joinToString { it.id + it.state } + "."; if (box.tag != k) { box.tag = k; box.removeAllViews()
            if (l.isEmpty()) box.addView(a.group(a.label(empty, 15f, look.dim).apply { pad(16, 20); gravity = Gravity.CENTER })) else box.addView(a.group(*l.map { m -> val got = m.got.firstOrNull(); Line(a, if (m.state == "failed") "triangle-alert" else if (m.out) "arrow-up-right" else "arrow-down-left", m.title, "", if (m.state == "failed") Look.BAD else if (m.out) look.a else look.b,
                if (m.state == "go" || m.state == "wait") Btn(a, "Stop") { a.s.link.cancel(m) } else if (m.state == "done" && !m.out && got != null) Btn(a, "Open") { open(a, got) } else null).apply { tag = m } }.toTypedArray())) }
        val g = box.getChildAt(0) as? LinearLayout ?: return; for (i in 0 until g.childCount) (g.getChildAt(i) as? Line)?.let { v -> val m = v.tag as? Move ?: return@let; v.sub(words(m)); v.bar.visibility = if (m.state == "go") View.VISIBLE else View.GONE; v.bar.f = if (m.p.total > 0) m.p.done.toFloat() / m.p.total else 0f }
    }
    fun open(a: MainActivity, ref: String) { val u = Uri.parse(ref); try { if (u.scheme == "content") a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, a.contentResolver.getType(u) ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) else a.toast("Saved in $ref") } catch (_: Exception) { a.toast("No app on this phone opens that. It's in Download, Sidekick.") } }
}

class MovesPage(a: MainActivity) : Page(a) {
    private val box = col(a); override val view: View = page(top("Files", Btn(a, "Clear", "") { s.link.tidy() }), col(a) { addView(box, lp(MATCH_PARENT)) })
    private fun fill() = Moves.fill(a, box, s.link.moves.toList(), "Nothing moved yet. Share something with Sidekick from any app, or drop files on the PC's window.")
    private val beat = object : Runnable { override fun run() { fill(); if (s.link.moves.any { it.state == "go" }) view.postDelayed(this, 350) } }
    override fun show() { view.post(beat) }
    override fun hide() { view.removeCallbacks(beat) }
    override fun on(e: Event) { if (e is Event.Changed || e is Event.Arrived) { view.removeCallbacks(beat); view.post(beat) } }
}

class GuidePage(a: MainActivity) : Page(a) {
    private val tips = listOf(
        Triple("touchpad", "Trackpad", "Tap to click. Two fingers scroll, or tap for a right click. Pinch to zoom. Tap, then slide right away, to drag. Three fingers: up for all windows, down for the desktop, sideways to switch apps."), Triple("tv", "Lean back", "Hold the round pad and turn the phone: the pointer follows your hand. Let go and it stays. Tap to click. Media and volume sit under your thumb."),
        Triple("scan-line", "Point to grab", "Hold the phone up at the monitor. Windows light up in the picture. Tap one and its file or web page comes over. Swipe up from the bottom card to throw a photo or file at the PC. Rather not aim? Tap Picture."), Triple("compass", "It follows your hand", "On the control screen, lay the phone flat for the trackpad, lean back for the remote, hold it up for the camera. The Auto switch turns that off, and every mode has its own button."),
        Triple("video", "Webcam", "Tap Webcam, then Go live, and choose Sidekick Webcam in your call on the PC. Only a tap here turns the camera on. Looks, backgrounds, light and your name are on the PC's Webcam page, and the looks are here too."), Triple("square", "Face to desk", "While live, tip the phone until its camera looks down: others see your desk. Tip it back for your face. A hand over the lens shows your away card. Buttons do all of that too."),
        Triple("clipboard-copy", "Copy to PC", "What you copy on the PC is here at once. The other way Android wants one tap: the Copy to PC button in Quick Settings, Send to PC in the menu over selected text, or just open this app."), Triple("clipboard", "Clipboard on and off", "Two switches on the first screen: copies to the PC, and copies from it. The PC has the same two, and both always show the same. They also fit in Quick Settings. While a way is off nothing is kept for later, and a tap on Copy to PC still sends just that one."), Triple("send", "Send anything", "Tap Share in any app and choose Sidekick. Links open on the PC, everything else lands in its Downloads."),
        Triple("sliders-horizontal", "Your own buttons", "The buttons under the trackpad change with the app in front on the PC. Tap the pencil beside them to add your own keys or texts."), Triple("lock", "What Windows keeps for itself", "The lock screen, the question \"allow this app to make changes\", and apps running as administrator can't be reached from the phone."), Triple("shield-check", "Stopping it", "The PC has a Pause button, and Ctrl Alt . on its keyboard does the same. Unpairing on either side ends it for good."))
    override val view: View = page(top("Guide"), col(a) { tips.forEach { (i, t, d) -> addView(col(a) { background = shape(look.card, a.dp(18).toFloat(), look.line, a.dp(1)); pad(16, 15); addView(row(a) { addView(IconView(a, i, 22f, look.a)); addView(a.label(t, 17f, look.text, true), lp(0, WRAP_CONTENT, 1f, l = a.dp(10))) }); addView(a.label(d, 15f, look.dim), lp(MATCH_PARENT, t = a.dp(8))) }, lp(MATCH_PARENT, b = a.dp(10))) } })
}
