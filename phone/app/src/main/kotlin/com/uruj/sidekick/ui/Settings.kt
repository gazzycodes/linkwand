package com.uruj.sidekick.ui

import android.content.Intent
import android.graphics.*
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.HorizontalScrollView
import com.uruj.sidekick.app.Tiles
import com.uruj.sidekick.core.*
import com.uruj.sidekick.link.*
import java.net.NetworkInterface

fun MainActivity.field(hint: String, text: String = "", one: Boolean = true) = EditText(this).apply { this.hint = hint; setText(text); setTextColor(look.text); setHintTextColor(look.dim); textSize = 16f; background = shape(look.low, dp(13).toFloat(), look.line, dp(1)); pad(14, 12); minHeight = dp(50); if (one) { isSingleLine = true } else { minLines = 2; maxLines = 6; gravity = Gravity.TOP; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE } }

class SettingsPage(a: MainActivity) : Page(a) {
    private val body = col(a); override val view: View = page(top("Settings", a.square("circle-help", "Guide") { a.open(GuidePage(a)) }), body)
    private fun sw(k: String, t: String, d: String = "", then: (Boolean) -> Unit = {}) = a.toggle(t, d, s.store.on(k)) { s.store.set(k, it); then(it) }
    override fun show() = fill()
    /** What this page shows about the link. The clipboard's switches move by themselves, so they don't need everything drawn anew. */
    private fun key() = s.pcs().joinToString { "${it.id}${it.name}${s.link.session(it.id) != null}" } + s.mine?.id; private var shown = ""; private var toPc: Line? = null; private var fromPc: Line? = null
    override fun on(e: Event) { if (e is Event.Changed) s.share().let { toPc?.turned(it.toPc); fromPc?.turned(it.toPhone) }; if (e is Event.Changed && !typing && key() != shown) { val y = scroll(); fill(); body.post { (body.parent as View).scrollY = y } } }
    private val typing get() = body.findFocus() is EditText; private fun scroll() = (body.parent as? View)?.scrollY ?: 0

    private fun fill() {
        body.removeAllViews(); shown = key()
        fun add(v: View) = body.addView(v, lp(MATCH_PARENT))
        val c = a
        add(c.section("Your PC")); val pcs = s.pcs()
        add(c.group(*(pcs.map { p -> val on = s.link.session(p.id); Line(c, "monitor", p.name, if (on != null) "Connected" else "Not here right now", if (on != null) look.a else look.dim, Btn(c, "Unpair", kind = Kind.BAD) { a.ask("Unpair ${p.name}?", "This phone and that PC forget each other. To use them together again, scan a new code.", "Unpair", true) { s.link.later { s.link.unpair(p.id) } } }) } + Line(c, "plus", if (pcs.isEmpty()) "Pair a PC" else "Pair another PC", "Scan the code it shows") { a.open(PairPage(a)) }).toTypedArray()))
        add(c.section("Look")); add(HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(row(c) { val all = Look.ALL + if (Build.VERSION.SDK_INT >= 31) listOf(Look.yours(c)) else emptyList(); all.forEach { l -> addView(swatch(l), lp(c.dp(92), WRAP_CONTENT, r = c.dp(9))) } }) })
        add(c.label("Light effects", 16f).apply { setPadding(c.dp(4), c.dp(16), 0, c.dp(8)) }); add(Pick(c, listOf(Triple("full", "", "Full"), Triple("calm", "", "Calm"), Triple("off", "", "Off")), s.store.word("fx")) { s.store.set("fx", it); Fx.level = it }); add(c.label("They only move while you touch, so a still screen costs no battery.", 13f, look.dim).apply { setPadding(c.dp(4), c.dp(8), 0, 0) })
        add(c.section("Trackpad and tilt")); add(c.group(c.slider("Pointer speed", s.store.num("speed"), .4f, 2.4f) { s.store.set("speed", it) }, c.slider("Tilt speed", s.store.num("tilt"), .4f, 2.4f) { s.store.set("tilt", it) }, c.slider("Scroll speed", s.store.num("scroll"), .4f, 2.4f) { s.store.set("scroll", it) }, sw("natural", "Scroll like a phone", "The page follows your fingers"), sw("haptic", "Feel the taps"), sw("awake", "Keep the screen on while controlling")))
        add(c.section("Gestures")); add(c.group(sw("auto", "Follow how I hold the phone", "Flat is the trackpad, leaning back is the remote"), sw("auto.aim", "Holding it up opens the camera", "For Point to grab, on the control screen only"), sw("tap", "Tap to click", "Off: use the buttons under the trackpad"), sw("three", "Three finger swipes"), sw("pinch", "Pinch to zoom")))
        val h = s.share(); toPc = if (s.mine == null) null else a.toggle("Copies here go to the PC", "By your keyboard, or when you open Sidekick. A tap on Copy to PC always works.", h.toPc) { s.turn(toPc = it) }; fromPc = if (s.mine == null) null else a.toggle("Copies on the PC come here", "The PC has the same two switches", h.toPhone) { s.turn(toPhone = it) }
        add(c.section("Clipboard")); add(c.group(toPc, fromPc, Line(c, "", "Switches in Quick Settings", "One pull down, one tap", tail = Btn(c, "Add") { if (Build.VERSION.SDK_INT >= 33) Tiles.add(a) else a.sheet { close -> addView(c.label("Add them by hand", 20f, look.text, true)); addView(c.label("Pull down from the top twice, tap the pencil, and drag Clip to PC and Clip from PC up to the others.", 15f, look.dim), lp(MATCH_PARENT, t = c.dp(10))); addView(Btn(c, "Got it", kind = Kind.MAIN) { close() }, lp(MATCH_PARENT, t = c.dp(18))) } }).apply { name.maxLines = 2 }, sw("clip.pics", "Pictures too"), sw("clip.open", "Send what I copied when I open Sidekick", "Android shows a short notice when an app reads the clipboard"), sw("bridge", "Let my keyboard send copies", "Works with the Keyboard app by the same maker. No other app gets in.")))
        val pm = c.getSystemService(PowerManager::class.java)
        add(c.section("In the background")); add(c.group(sw("stay", "Stay connected", "So copies and files arrive while the app is closed. It shows a quiet notification.") { if (it) s.start() else c.stopService(Intent(c, com.uruj.sidekick.app.LinkService::class.java)) }, sw("boot", "Start with the phone"), if (pm.isIgnoringBatteryOptimizations(c.packageName)) null else Line(c, "", "Phone keeps closing it?", "Allow unrestricted battery use for Sidekick", tail = Btn(c, "Open") { try { c.startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) { } }).apply { name.maxLines = 2 }))
        add(c.section("What the PC may see")); add(c.group(if (s.things.photos) Line(c, "images", "Photos and videos", "Allowed") else Line(c, "images", "Photos and videos", "Not allowed yet", look.dim, Btn(c, "Allow") { a.permit(*s.things.photoPermissions()) { fill() } }), if (s.things.allFiles) Line(c, "folder", "All files", "Allowed") else Line(c, "folder", "All files", "To browse folders from the PC", look.dim, Btn(c, "Allow") { a.allFiles() }), sw("photos.here", "Photos from the PC go to the gallery", "Off: everything goes to Download, Sidekick")))
        add(c.section("If the two don't find each other")); add(c.group(Line(c, "wifi", address(), "This phone's address. Type it on the PC under Settings.").apply { more.maxLines = 3 }))
        add(c.label("Sidekick ${try { c.packageManager.getPackageInfo(c.packageName, 0).versionName } catch (_: Exception) { "" }}. Working name. Icons by Lucide.", 13f, look.dim).apply { gravity = Gravity.CENTER; setPadding(0, c.dp(22), 0, 0) })
    }
    private fun address(): String { val ip = try { NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.sortedBy { !it.name.startsWith("wlan") }.flatMap { it.inetAddresses.toList() }.firstOrNull { it is java.net.Inet4Address && it.isSiteLocalAddress }?.hostAddress } catch (_: Exception) { null }; return if (ip == null) "Not on a Wi-Fi" else "$ip:${s.link.at.takeIf { it > 0 } ?: 47111}" }
    private fun swatch(l: Look) = col(a) { background = context.touch(look.card, context.dp(16).toFloat(), if (look.id == l.id) look.a else look.line); setPadding(dp(7), dp(7), dp(7), dp(9)); isClickable = true; isFocusable = true; isSelected = look.id == l.id; contentDescription = "Theme ${l.name}"; addView(object : View(context) { val p = Paint(Paint.ANTI_ALIAS_FLAG); override fun onDraw(c: Canvas) { val r = dp(11).toFloat(); p.color = l.bg; c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p); p.shader = RadialGradient(width * .72f, height * .34f, width * .62f, intArrayOf(l.a, l.b, 0), floatArrayOf(0f, .42f, 1f), Shader.TileMode.CLAMP); c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p); p.shader = null } }, lp(MATCH_PARENT, dp(50))); addView(context.label(l.name, 13f, if (look.id == l.id) look.a else look.text, true, 1).apply { gravity = Gravity.CENTER }, lp(MATCH_PARENT, t = dp(7))); setOnClickListener { tapFeel(); s.store.set("theme", l.id); a.repaint() } }
}

/** The user's own buttons for one app on the PC, or for all of them. */
class ButtonsPage(a: MainActivity, private val app: String, private val called: String, private val start: List<Act>) : Page(a) {
    private var list = (s.store.acts(app) ?: start).toMutableList(); private val body = col(a)
    override val view: View = page(top("Buttons for $called", Btn(a, "Add", "plus", Kind.MAIN) { edit(null) }), body)
    override fun show() = fill()
    private fun save() { s.store.acts(app, list); fill() }
    private fun fill() { body.removeAllViews(); body.addView(row(a) { addView(a.label("Tap one to change it.", 15f, look.dim), lp(0, WRAP_CONTENT, 1f)); if (s.store.acts(app) != null) addView(Btn(a, "Back to the usual ones", "rotate-ccw", tall = 42) { s.store.acts(app, null); list = start.toMutableList(); fill() }) }, lp(MATCH_PARENT, b = a.dp(10)))
        if (list.isNotEmpty()) body.addView(a.group(*list.mapIndexed { i, x -> Line(a, x.icon.ifEmpty { if (x.text.isEmpty()) "command" else "keyboard" }, x.name, if (x.text.isEmpty()) x.keys.replace("+", " + ") else "Types: ${x.text}", tail = row(a) { if (i > 0) addView(a.square("arrow-up", "Move ${x.name} up", 44) { list.add(i - 1, list.removeAt(i)); save() }) }) { edit(i) } }.toTypedArray())) }
    private fun edit(i: Int?) { val old = i?.let { list[it] }; val name = a.field("Name", old?.name ?: ""); val keys = a.field("For example Ctrl+Shift+T", old?.keys ?: ""); val text = a.field("Text to type", old?.text ?: "", false); var kind = if (old?.text.isNullOrEmpty()) "keys" else "text"; val held = col(a)
        fun paint() { held.removeAllViews(); if (kind == "keys") { held.addView(keys, lp(MATCH_PARENT)); held.addView(Flow(a, 7).apply { for (k in listOf("Ctrl", "Alt", "Shift", "Win", "Enter", "Tab", "Esc", "Left", "Right", "Up", "Down", "F5", "F11")) addView(Btn(a, k, tall = 40) { val t = keys.text.toString().trim(); keys.setText(if (t.isEmpty() || t.endsWith("+")) t + k else "$t+$k"); keys.setSelection(keys.text.length) }) }, lp(MATCH_PARENT, t = a.dp(10))) } else held.addView(text, lp(MATCH_PARENT)) }
        a.sheet { close -> addView(a.label(if (old == null) "New button" else "Change button", 20f, look.text, true)); addView(name, lp(MATCH_PARENT, t = a.dp(14))); addView(Pick(a, listOf(Triple("keys", "command", "Press keys"), Triple("text", "keyboard", "Type text")), kind) { kind = it; paint() }, lp(MATCH_PARENT, t = a.dp(10))); addView(held, lp(MATCH_PARENT, t = a.dp(10))); paint()
            addView(row(a) { if (i != null) addView(a.square("trash-2", "Remove") { close(); list.removeAt(i); save() }, lp(WRAP_CONTENT, r = a.dp(8))); addView(Btn(a, "Cancel") { close() }, lp(0, WRAP_CONTENT, 1f)); addView(Btn(a, "Save", kind = Kind.MAIN) { val x = if (kind == "keys") Act(name.text.toString().trim(), keys.text.toString().trim(), "", old?.icon ?: "") else Act(name.text.toString().trim(), "", text.text.toString(), old?.icon ?: ""); when { x.name.isEmpty() -> name.error = "Give it a name"; kind == "keys" && Vk.parse(x.keys) == null -> keys.error = "Keys joined with +, like Ctrl+S"; kind == "text" && x.text.isEmpty() -> text.error = "What should it type?"; else -> { close(); if (i == null) list.add(0, x) else list[i] = x; save() } } }, lp(0, WRAP_CONTENT, 1f, l = a.dp(8))) }, lp(MATCH_PARENT, t = a.dp(18))) } }
}
