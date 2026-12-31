package com.urujlabs.linkwand.sim

import com.urujlabs.linkwand.core.*
import com.urujlabs.linkwand.link.*
import org.json.JSONArray
import org.json.JSONObject
import java.awt.Toolkit
import java.awt.datatransfer.*
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import javax.swing.*

/** The phone against the real Windows app: its mouse, its keyboard, its clipboard, its windows. */
fun real(dir: File) {
    val phone = Folder(File(dir, "a"), "Test Phone"); val link = Link(phone, 47111); link.start(); val shots = File(System.getProperty("shots") ?: "shots").apply { mkdirs() }
    ui("pair", "on" to true); Thread.sleep(1500); fake("show"); Thread.sleep(6000); fake("screen", "path" to File(shots, "1-pairing.png").absolutePath)
    link.pair(Offer.parse(state().getJSONObject("pairing").getString("link"))!!); /* The first start on a cold machine can take long. */ val s0 = System.nanoTime(); until(60000) { !state().getJSONObject("pairing").isNull("asking") }; println("  the question was there after ${(System.nanoTime() - s0) / 1_000_000} ms"); Thread.sleep(1200); fake("screen", "path" to File(shots, "2-asking.png").absolutePath); ui("answer", "yes" to true); check("paired with the real app", until { link.now != null })
    val s = { link.now!! }; val pc = phone.pcs().first()
    fun input(vararg b: Int) = s().send(Frame.Input(ByteArray(b.size) { b[it].toByte() }))
    fun text(t: String) { val b = t.toByteArray(); s().send(Frame.Input(byteArrayOf(5, (b.size shr 8).toByte(), b.size.toByte()) + b)) }
    fun cursor() = (fake("cursor") as JSONArray).let { it.getInt(0) to it.getInt(1) }
    val mon = (fake("monitors") as JSONArray).getJSONArray(0); val mw = mon.getInt(2); val mh = mon.getInt(3); println("  monitor $mw x $mh")
    s().send("awake", "on" to true); Thread.sleep(1500); fake("screen", "path" to File(shots, "3-home.png").absolutePath)

    val area = JTextArea(400, 40); area.text = (1..400).joinToString("\n") { "line $it" }; val field = JTextField(); val scroll = JScrollPane(area)
    val f = JFrame("Target window"); SwingUtilities.invokeAndWait { f.contentPane.layout = java.awt.BorderLayout(); f.add(field, java.awt.BorderLayout.NORTH); f.add(scroll); f.setSize(500, 400); f.setLocation(60, 60); f.isAlwaysOnTop = true; f.isVisible = true }; Thread.sleep(1500)
    fun place(c: JComponent) { val p = c.locationOnScreen; val k = f.graphicsConfiguration.defaultTransform.scaleX; val x = ((p.x + c.width / 2) * k * 65536 / mw).toInt(); val y = ((p.y + c.height / 2) * k * 65536 / mh).toInt(); input(6, 0, x shr 8, x, y shr 8, y) }

    // While one thing is being worked on, a run can keep to the steps with these words in their name. It never counts as the full test.
    val only = System.getenv("ONLY").orEmpty().split("|").filter { it.isNotBlank() }; fun step(n: String, f: () -> Unit) { if (only.isEmpty() || only.any { it in n }) com.urujlabs.linkwand.sim.step(n, f) else println("LEFT OUT: $n") }
    if (only.isNotEmpty()) SwingUtilities.invokeAndWait { f.isVisible = false }
    step("Mouse") {
        fake("place", "x" to 300, "y" to 300); Thread.sleep(100); input(1, 80 * 8 shr 8, 80 * 8 and 255, (-40 * 8 shr 8) and 255, -40 * 8 and 255); check("moves exactly", until(2000) { cursor() == 380 to 260 }, cursor())
        repeat(16) { input(1, 0, 1, 0, 0) }; check("slow moves add up", until(2000) { cursor() == 382 to 260 }, cursor()); input(1, 0x80, 0, 0x80, 0); check("stops at the edge", until(2000) { cursor() == 0 to 0 }, cursor())
        place(field); Thread.sleep(200); input(2, 0, 1); input(2, 0, 0); check("a click lands in the field", until(4000) { field.isFocusOwner })
        scroll.viewport.viewPosition = java.awt.Point(0, 0); place(scroll); Thread.sleep(150); input(3, 0xFF, 0x88, 0, 0); input(3, 0xFF, 0x88, 0, 0); check("the wheel scrolls", until(3000) { scroll.viewport.viewPosition.y > 20 }, scroll.viewport.viewPosition.y)
    }
    step("Remote: double click and drag with an unsteady hand") { SwingUtilities.invokeAndWait { f.isVisible = false }; Hands.windows(dir, shots, { input(*it) }, mw to mh); SwingUtilities.invokeAndWait { f.isVisible = true }; Thread.sleep(500) }
    step("Keyboard") {
        place(field); input(2, 0, 1); input(2, 0, 0); until { field.isFocusOwner }
        // This window draws the letters once before, since Java looks for the fonts of such signs for seconds the first time.
        val signs = System.nanoTime(); SwingUtilities.invokeAndWait { field.text = "你好 🌊"; field.paintImmediately(0, 0, field.width, field.height) }; SwingUtilities.invokeAndWait { field.text = "" }; val drawn = (System.nanoTime() - signs) / 1_000_000
        text("Héllo, wörld 你好 🌊 \"q\""); check("types any letters", until(5000) { field.text == "Héllo, wörld 你好 🌊 \"q\"" }, "${field.text}, drawing them took this window $drawn ms, and it answers in ${run { val b = System.nanoTime(); SwingUtilities.invokeAndWait { }; (System.nanoTime() - b) / 1_000_000 }} ms")
        for (k in listOf(17, 65)) input(4, 0, k, 1); for (k in listOf(65, 17)) input(4, 0, k, 0); text("abc"); check("Ctrl A, then typing over it", until(3000) { field.text == "abc" }, field.text)
        for (k in listOf(0x25, 0x25)) { input(4, 0, k, 1); input(4, 0, k, 0) }; text("-"); check("arrows", until(3000) { field.text == "a-bc" }, field.text); input(4, 0, 16, 1); input(4, 0, 0x24, 1); input(4, 0, 0x24, 0); input(4, 0, 16, 0); input(4, 0, 0x2E, 1); input(4, 0, 0x2E, 0); check("Shift Home, Delete", until(3000) { field.text == "bc" }, field.text)
        val t = System.nanoTime(); SwingUtilities.invokeAndWait { field.text = "" }; val long = "the quick brown fox ".repeat(20).trim(); text(long); check("400 letters at once", until(6000) { field.text == long }, "${(System.nanoTime() - t) / 1_000_000} ms")
    }
    val clip = Toolkit.getDefaultToolkit().systemClipboard; fun <T> held(f: () -> T): T { repeat(20) { try { return f() } catch (_: IllegalStateException) { Thread.sleep(50) } }; return f() }
    step("Clipboard") {
        phone.events.clear(); val t = "From the phone: ünï 🌊\nsecond line"; s().send("clip", "kind" to "text", "text" to t); check("phone to PC", until { held { clip.getData(DataFlavor.stringFlavor) as String }.replace("\r\n", "\n") == t }); check("no echo", phone.next<Event.Clip>(1200) == null)
        val n = System.nanoTime(); held { clip.setContents(StringSelection("Copied on Windows ✓"), null) }; val c = phone.next<Event.Clip>(); check("PC to phone", c?.msg?.json?.optString("text") == "Copied on Windows ✓", "${(System.nanoTime() - n) / 1_000_000} ms")
        val img = BufferedImage(320, 200, BufferedImage.TYPE_INT_RGB).apply { createGraphics().apply { color = java.awt.Color(200, 40, 90); fillRect(0, 0, 160, 200) } }; val o = ByteArrayOutputStream(); ImageIO.write(img, "png", o)
        s().send(Frame.Msg(obj("t" to "clip", "kind" to "image", "mime" to "image/png"), o.toByteArray())); check("a picture to the PC", until { held { clip.isDataFlavorAvailable(DataFlavor.imageFlavor) && (clip.getData(DataFlavor.imageFlavor) as java.awt.Image).getWidth(null) == 320 } }); phone.events.clear()
        // Another picture, because the same one coming back would rightly be taken for an echo.
        img.setRGB(319, 199, 0x123456)
        held { clip.setContents(object : Transferable { override fun getTransferDataFlavors() = arrayOf(DataFlavor.imageFlavor); override fun isDataFlavorSupported(f: DataFlavor) = f == DataFlavor.imageFlavor; override fun getTransferData(f: DataFlavor) = img }, null) }; val p = phone.next<Event.Clip>(); check("a picture to the phone", p != null && ImageIO.read(ByteArrayInputStream(p.msg.blob)).let { it.width == 320 && it.getRGB(20, 20) and 0xffffff == 0xc8285a && it.getRGB(300, 20) and 0xffffff == 0 }, p?.msg?.blob?.size ?: fake("clipboard"))
        val file = File(dir, "copied.txt").apply { writeText("hi") }; held { clip.setContents(object : Transferable { override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor); override fun isDataFlavorSupported(f: DataFlavor) = f == DataFlavor.javaFileListFlavor; override fun getTransferData(f: DataFlavor) = listOf(file) }, null) }; val q = phone.next<Event.Clip>(); check("copied files are offered", q?.msg?.json?.optString("kind") == "files"); if (q != null) { val g = link.get(pc.id, obj("offer" to q.msg.json.getString("offer")), "copied.txt"); check("and taken", until { g.state == "done" } && File(phone.inbox, "copied.txt").readText() == "hi") }
    }
    step("Switching the clipboard") {
        fun mine() = link.share(pc.id).let { it.toPc to it.toPhone }
        fun copies(t: String): Boolean { phone.events.clear(); held { clip.setContents(StringSelection(t), null) }; return phone.next<Event.Clip>(1500)?.msg?.json?.optString("text") == t }
        // The menu beside the clock, opened and used with keys, the way a person would.
        fun menu(down: Int, shot: String? = null) { fake("menu"); Thread.sleep(900); shot?.let { fake("screen", "path" to File(shots, it).absolutePath) }; repeat(down) { input(4, 0, 0x28, 1); input(4, 0, 0x28, 0); Thread.sleep(60) }; input(4, 0, 0x0D, 1); input(4, 0, 0x0D, 0); Thread.sleep(300) }
        check("both ways at the start", mine() == true to true); menu(3, "9-menu.png"); check("the menu turns copies to the phone off, and the phone knows", until { mine() == true to false }, mine()); check("then a copy stays on the PC", !copies("stays on Windows"))
        menu(4, "9-menu-off.png"); check("and copies from the phone", until { mine() == false to false }, mine()); fake("screen", "path" to File(shots, "9-window-off.png").absolutePath); held { clip.setContents(StringSelection("mine"), null) }; s().send("clip", "kind" to "text", "text" to "from the phone"); Thread.sleep(700); check("then the PC's clipboard is left alone", held { clip.getData(DataFlavor.stringFlavor) } == "mine")
        phone.events.clear(); link.turn(pc.id, toPc = true, toPhone = true); check("on again from the phone", until { state().getJSONObject("settings").let { it.getBoolean("clip_in") && it.getBoolean("clip_out") } }); check("nothing old follows", phone.next<Event.Clip>(900) == null); check("the next copy goes", copies("goes again")); s().send("clip", "kind" to "text", "text" to "and back"); check("and comes", until { held { clip.getData(DataFlavor.stringFlavor) } == "and back" })
    }
    step("Files") {
        val p = link.ask(s(), "places").json; println("  " + (0 until p.getJSONArray("places").length()).joinToString { p.getJSONArray("places").getJSONObject(it).getString("name") }); val inbox = p.getString("inbox"); check("the inbox is in Downloads", inbox.contains("Downloads"), inbox)
        val pic = File(phone.photos, "p.png"); ImageIO.write(BufferedImage(900, 600, BufferedImage.TYPE_INT_RGB), "png", pic); val m = link.put(pc.id, listOf(Item("p.png", pic.length(), pic.lastModified()) { pic.inputStream() })); check("a photo arrives", until { m.state == "done" } && File(inbox, "p.png").exists()); Thread.sleep(350); fake("screen", "path" to File(shots, "4-landed.png").absolutePath)
        val th = link.ask(s(), "thumb", "path" to File(inbox, "p.png").path, "size" to 200).blob; check("Windows makes a preview", ImageIO.read(ByteArrayInputStream(th)) != null, "${th.size} bytes"); val ic = link.ask(s(), "thumb", "path" to System.getenv("WINDIR") + "\\notepad.exe", "size" to 96).blob; check("and an icon", ImageIO.read(ByteArrayInputStream(ic)) != null)
        link.ask(s(), "trash", "path" to File(inbox, "p.png").path); val bin = ProcessBuilder("powershell", "-NoProfile", "-Command", "(New-Object -ComObject Shell.Application).Namespace(10).Items() | ForEach-Object { \$_.Name }").start().inputStream.bufferedReader().readText(); check("deleted files are in the Recycle Bin", !File(inbox, "p.png").exists() && bin.contains("p"), bin.trim().take(80)); check("a whole drive can't be deleted", refused { link.ask(s(), "trash", "path" to "C:\\") } != null)
        check("ls on C:", link.ask(s(), "ls", "path" to "C:\\").json.getJSONArray("items").length() > 3); val sys = runCatching { link.ask(s(), "act", "what" to "volume", "to" to 30).json.toString() }; check("volume answers or says why", sys.isSuccess || sys.exceptionOrNull()?.message?.contains("sound") == true, sys)
    }
    step("Dragging files in and out") { SwingUtilities.invokeAndWait { f.isVisible = false }; try { Dragged(dir, phone, shots) { input(*it) }.run() } finally { if (only.isEmpty()) SwingUtilities.invokeAndWait { f.isVisible = true } } }
    step("Point to grab") {
        SwingUtilities.invokeAndWait { f.isVisible = false }; val a = link.ask(s(), "aim", "on" to true).json.getJSONArray("monitors").getJSONObject(0); Thread.sleep(700); link.ask(s(), "aim", "on" to true, "keep" to true)
        val r = link.ask(s(), "shot", "m" to 0, "whole" to true); val i = ImageIO.read(ByteArrayInputStream(r.blob)); ImageIO.write(i, "png", File(shots, "5-markers.png")); val y = ByteArray(i.width * i.height) { val c = i.getRGB(it % i.width, it / i.width); ((c shr 16 and 255) * 3 / 10 + (c shr 8 and 255) * 6 / 10 + (c and 255) / 10).toByte() }
        val marks = a.getJSONArray("marks").let { j -> (0 until j.length()).map { j.getJSONObject(it) } }; val seen = Spotter().look(y, i.width, i.height); check("the phone can read the markers the PC draws, all but one a notice may cover", seen.size >= marks.size - 1, "${seen.size} of ${marks.size}"); check("where the PC says they are", seen.all { e -> marks.first { it.getInt("id") == e.id }.let { kotlin.math.abs(e.corners[0] - it.getDouble("x")) < 2 && kotlin.math.abs(e.corners[1] - it.getDouble("y")) < 2 && kotlin.math.abs(e.corners[4] - it.getDouble("x") - it.getDouble("s")) < 2 } })
        Thread.sleep(5000); val r2 = link.ask(s(), "shot", "m" to 0, "whole" to true); val j = ImageIO.read(ByteArrayInputStream(r2.blob)); val y2 = ByteArray(j.width * j.height) { (j.getRGB(it % j.width, it / j.width) shr 8).toByte() }; check("they vanish when the phone stops asking", Spotter().look(y2, j.width, j.height).isEmpty())

        val d = File(dir, "grab me").apply { mkdirs() }; val doc = File(d, "Quarter report.txt").apply { writeText("numbers\n".repeat(50)) }; File(d, "other.txt").writeText("x")
        fun win(t: (JSONObject) -> Boolean): JSONObject? { var w: JSONObject? = null; until(15000) { w = (fake("windows") as JSONArray).let { l -> (0 until l.length()).map { l.getJSONObject(it) }.firstOrNull(t) }; w != null }; return w }
        fun grab(w: JSONObject, fx: Double = 0.5, fy: Double = 0.5) = link.ask(s(), "grab", "m" to w.getInt("m"), "x" to w.getInt("x") + w.getInt("w") * fx, "y" to w.getInt("y") + w.getInt("h") * fy).json
        ProcessBuilder("notepad.exe", doc.path).start(); val np = win { it.getString("title").contains("Quarter report") }; if (np == null) check("Notepad opened", false, fake("windows")) else { Thread.sleep(1000); /* Windows may keep a new window behind the others. */ fake("put", "id" to np.getLong("id"), "x" to np.getInt("x"), "y" to np.getInt("y"), "w" to np.getInt("w"), "h" to np.getInt("h")); Thread.sleep(500); val g = grab(np); check("a document: the file itself", g.getJSONArray("items").let { it.length() == 1 && it.getJSONObject(0).getString("path").equals(doc.path, true) }, g)
            val pic = link.ask(s(), "shot", "window" to g.getLong("window")); check("and a picture of its window", pic.json.getInt("w") > 200); File(shots, "6-window.jpg").writeBytes(pic.blob); ui("set", "key" to "browse", "value" to false); until { !s().allows("browse") }; val take = link.get(pc.id, obj("paths" to JSONArray(listOf(g.getJSONArray("items").getJSONObject(0).getString("path")))), doc.name); check("it lands on the phone, also with files switched off", until { take.state == "done" } && File(phone.inbox, doc.name).readText() == doc.readText(), take.err); ui("set", "key" to "browse", "value" to true); until { s().allows("browse") } }
        ProcessBuilder("taskkill", "/im", "notepad.exe", "/f").start().waitFor(); ProcessBuilder("cmd", "/c", "start", "", "explorer.exe", d.path).start(); val ex = win { it.getString("title").startsWith("grab me") || it.getString("title").contains("grab me") }
        if (ex == null) check("Explorer opened", false, fake("windows")) else { Thread.sleep(2500); fun one(g: JSONObject) = g.getJSONArray("items").let { it.length() == 1 && it.getJSONObject(0).getString("name") == doc.name }
            var at = 0.0; var g = JSONObject(); for (k in 24..60 step 3) { g = grab(ex, 0.3, k / 100.0); if (one(g)) { at = k / 100.0; break } }; check("Explorer: the file under the finger", at > 0, g)
            val p = Pair((ex.getInt("x") + ex.getInt("w") * 0.3).toInt(), (ex.getInt("y") + ex.getInt("h") * at).toInt()); fake("place", "x" to p.first, "y" to p.second); Thread.sleep(100); input(2, 0, 1); input(2, 0, 0); Thread.sleep(900)
            g = grab(ex, 0.6, 0.85); check("Explorer: what is selected", one(g), g); val put = link.put(pc.id, listOf(Item("thrown.txt", 2, 1) { "ok".byteInputStream() }), obj("at" to obj("m" to ex.getInt("m"), "x" to ex.getInt("x") + ex.getInt("w") * 0.6, "y" to ex.getInt("y") + ex.getInt("h") * 0.6))); check("a file thrown at Explorer lands in that folder", until { put.state == "done" } && File(d, "thrown.txt").exists()) }
        fake("screen", "path" to File(shots, "7-explorer.png").absolutePath)
        val edge = listOf("C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe", "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe").map(::File).firstOrNull { it.exists() }
        // Everything out of the way first, or the browser may open behind it.
        for (k in listOf(91, 68)) input(4, 0, k, 1); for (k in listOf(68, 91)) input(4, 0, k, 0); Thread.sleep(1200)
        if (edge != null) { ProcessBuilder(edge.path, "--no-first-run", "--no-default-browser-check", "--user-data-dir=${File(dir, "browser")}", "https://example.com/?q=1").start(); val w = win { it.getString("title").contains("Example Domain") }; if (w == null) check("a browser opened", false, fake("windows")) else { Thread.sleep(1500); val t = System.nanoTime(); val g = grab(w); check("a browser: the page's address", g.getJSONArray("items").let { it.length() == 1 && it.getJSONObject(0).getString("url").contains("example.com/?q=1") }, "$g, ${(System.nanoTime() - t) / 1_000_000} ms") } }
    }
    val aimed = Aimed(dir, phone, link, pc.id, shots, { b -> s().send(Frame.Input(ByteArray(b.size) { b[it].toByte() })) }, ::text)
    step("Point to grab in Explorer with several tabs and windows") { aimed.explorer() }
    step("Point to grab with several documents") { aimed.documents() }
    step("The words of a window") { aimed.otherWords() }
    listOf("C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe", "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe", "C:\\Program Files\\Mozilla Firefox\\firefox.exe").map(::File).filter { it.exists() }.forEach { b -> step("Links and words in a page, ${b.nameWithoutExtension}") { aimed.words(b) } }
    listOf("C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe", "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe", "C:\\Program Files\\Mozilla Firefox\\firefox.exe").map(::File).filter { it.exists() }.forEach { b -> step("Thumbnails, ${b.nameWithoutExtension}") { aimed.thumbs(b) } }
    listOf("C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe" to false, "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe" to false, "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe" to true).filter { File(it.first).exists() }.forEach { (b, own) -> step("Cards and boxes in ${if (own) "another app" else File(b).nameWithoutExtension}") { aimed.deep(File(b), own) } }
    listOf("C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe", "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe").map(::File).filter { it.exists() }.forEach { b -> step("Point to grab with several pages, ${b.nameWithoutExtension}") { aimed.browser(b) } }
    step("The front app and what plays") { phone.events.clear(); s().send("awake", "on" to true); val e = phone.next<Event.Front>(); check("the phone hears which app is in front", e != null, e?.app) }
    step("Sleep and wake") { s().send("awake", "on" to false); val old = s(); fake("woke"); Thread.sleep(500); check("still the same line after waking", link.now === old); link.stop(); Thread.sleep(2500); val t = System.nanoTime(); link.start(); check("the phone is found again", until { link.now != null }, "${(System.nanoTime() - t) / 1_000_000} ms") }
    // Left off, so the next start can show that it is remembered.
    link.turn(pc.id, toPc = false); until { !state().getJSONObject("settings").getBoolean("clip_in") }; f.dispose(); link.stop()
}
