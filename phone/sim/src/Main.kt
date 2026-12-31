package com.urujlabs.linkwand.sim

import com.urujlabs.linkwand.link.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.KeyStore
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory
import kotlin.random.Random
import kotlin.system.exitProcess

/** A phone made of folders. */
class Folder(val dir: File, override val name: String) : Host {
    override val model = "Simulated"
    private val ks: KeyStore
    init {
        dir.mkdirs(); val f = File(dir, "key.p12")
        if (!f.exists()) { val p = ProcessBuilder(File(System.getProperty("java.home"), "bin/keytool").path, "-genkeypair", "-alias", "me", "-keyalg", "EC", "-groupname", "secp256r1", "-dname", "CN=linkwand", "-validity", "9999", "-storetype", "PKCS12", "-storepass", "123456", "-keystore", f.path).redirectErrorStream(true).start(); val t = p.inputStream.bufferedReader().readText(); check(p.waitFor() == 0) { t } }
        ks = KeyStore.getInstance("PKCS12").apply { f.inputStream().use { load(it, "123456".toCharArray()) } }
    }
    override val keys: Array<KeyManager> = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, "123456".toCharArray()) }.keyManagers
    override val cert: ByteArray = (ks.getCertificate("me") as X509Certificate).encoded
    private var list = emptyList<Pc>()
    override fun pcs() = list
    override fun save(pcs: List<Pc>) { list = pcs }
    val inbox = File(dir, "inbox"); val photos = File(dir, "photos").apply { mkdirs() }
    /** What the PC sees of this phone is the folder with the photos, under /p. */
    private fun at(p: Any) = File(photos, ((p as? JSONObject)?.optString("path") ?: p.toString()).removePrefix("/p").trim('/')).also { if (".." in it.path) throw Refused("no") }
    /** No room for anything, noticed only while writing. */
    @Volatile var full = false
    override fun sink(op: JSONObject): Sink = DirSink(op.optString("to").ifEmpty { null }?.let(::at) ?: inbox).let { d -> object : Sink by d { override fun open(path: String, size: Long, mtime: Long, key: String) = d.open(path, size, mtime, key).let { s -> object : Slot by s { override fun add(b: ByteArray, n: Int) { if (full) throw java.io.IOException("write failed: ENOSPC (No space left on device)"); s.add(b, n) } } } } }
    override fun items(op: JSONObject) = op.getJSONArray("items").let { a -> (0 until a.length()).map { at(a.get(it)) }.flatMap { d -> d.walkTopDown().filter { it.isFile }.map { f -> Item(if (f == d) d.name else d.name + "/" + f.relativeTo(d).path, f.length(), f.lastModified()) { f.inputStream() } } }.let { l -> Load(l, (0 until a.length()).map { at(a.get(it)) }.flatMap { d -> d.walkTopDown().filter { it.isDirectory && it.list()!!.isEmpty() }.map { if (it == d) d.name else d.name + "/" + it.relativeTo(d).path } }) } }
    override fun answer(q: JSONObject) = when (q.optString("t")) { "photos" -> Frame.Msg(obj("items" to JSONArray(photos.list()!!.sorted()))); "thumb" -> Frame.Msg(JSONObject(), ByteArray(5000) { 7 }); "places" -> Frame.Msg(obj("all" to true, "places" to JSONArray(listOf(obj("name" to "Test storage", "kind" to "folder", "path" to "/p"))))); "ls" -> Frame.Msg(obj("path" to q.optString("path"), "items" to JSONArray(at(q.optString("path")).listFiles()!!.sortedWith(compareBy({ !it.isDirectory }, { it.name })).map { obj("n" to it.name, "d" to it.isDirectory, "s" to it.length(), "m" to it.lastModified()) }))); else -> throw Refused("The phone doesn't know that") }
    val events = java.util.concurrent.LinkedBlockingQueue<Event>()
    override fun event(e: Event) { if (e != Event.Changed) events.put(e) }
}

lateinit var base: String
fun post(path: String, j: JSONObject): Any? {
    val c = URI(base + path).toURL().openConnection() as HttpURLConnection; c.requestMethod = "POST"; c.doOutput = true; c.outputStream.use { it.write(j.toString().toByteArray()) }
    val ok = c.responseCode == 200; val t = (if (ok) c.inputStream else c.errorStream).bufferedReader().readText(); if (!ok) throw RuntimeException(t); return org.json.JSONTokener(t).nextValue()
}
fun ui(what: String, vararg kv: Pair<String, Any?>) = post("/do", obj("do" to what, *kv))
fun state() = ui("state") as JSONObject
fun fake(t: String, vararg kv: Pair<String, Any?>) = post("/fake", obj("t" to t, *kv))
fun log(clear: Boolean = false) = (fake("log", "clear" to clear) as JSONArray).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

var fails = 0; var passes = 0
fun check(what: String, ok: Boolean, more: Any? = null) { if (ok) { passes++; println("  ok    $what${more?.let { "  ($it)" } ?: ""}") } else { fails++; println("  FAIL  $what${more?.let { "  ($it)" } ?: ""}") } }
fun until(ms: Long = 8000, f: () -> Boolean): Boolean { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { try { if (f()) return true } catch (_: Exception) { }; Thread.sleep(15) }; return false }
inline fun <reified T : Event> Folder.next(ms: Long = 8000): T? { val end = System.currentTimeMillis() + ms; while (true) { val left = end - System.currentTimeMillis(); if (left <= 0) return null; val e = events.poll(left, java.util.concurrent.TimeUnit.MILLISECONDS) ?: return null; if (e is T) return e } }
fun step(n: String, f: () -> Unit) { println(n); try { f() } catch (e: Throwable) { fails++; println("  FAIL  $n threw $e"); e.printStackTrace(System.out) } }
fun refused(f: () -> Unit) = try { f(); null } catch (e: Refused) { e.message }

fun main(a: Array<String>) {
    if (a[0] == "logic") { Logic.run(); webcamLogic(); step("Curved monitors") { Curve.run(); Curve.close() }; step("A shaking hand") { Shake.check() }; println("\n$passes passed, $fails failed"); exitProcess(if (fails == 0) 0 else 1) }
    // Gravity as a phone gave it, "seconds x y z;" each: when does the screen follow?
    if (a[0] == "hold") { val l = readln().split(";").mapNotNull { q -> q.trim().split(Regex("\\s+")).mapNotNull { it.toDoubleOrNull() }.takeIf { it.size == 4 } }.sortedBy { it[0] }; val p = com.urujlabs.linkwand.core.Posture(); val t0 = (l[0][0] * 1000).toLong(); fun go(v: List<Double>, t: Long) = p.feel(v[1].toFloat(), v[2].toFloat(), v[3].toFloat(), t)
        for (k in 60 downTo 1) go(l[0], 100_000 - k * 66L); println("at first: ${p.now}"); var flat = -1L; for (v in l) { val t = 100_000 + (v[0] * 1000).toLong() - t0; val tip = Math.toDegrees(kotlin.math.acos((v[3] / kotlin.math.sqrt(v[1] * v[1] + v[2] * v[2] + v[3] * v[3])).coerceIn(-1.0, 1.0))); if (tip < 10 && flat < 0) { flat = t; println("the values say flat after ${t - 100_000} ms") }; go(v, t)?.let { println("$it after ${t - 100_000} ms" + (if (flat >= 0) ", ${t - flat} ms after that" else "")) } }; println("values: ${l.size}, over ${((l.last()[0] - l[0][0]) * 1000).toLong()} ms, the last one ${l.last().drop(1)}"); exitProcess(0) }
    if (a[0] == "brief") { for (c in a.drop(1)) Shake.brief(c.substringBefore(",").toFloat(), c.substringAfter(",").toFloat()); exitProcess(0) }
    if (a[0] == "close") { Curve.close(all = true); exitProcess(0) }
    if (a[0] == "shake") { Shake.table(a.getOrNull(1)?.toFloat() ?: .5f, a.getOrNull(2)?.toFloat() ?: .4f); exitProcess(0) }
    if (a[0] == "code") { for (l in com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.values()) { println(l); Lens.code(a[1].toInt(), l) }; exitProcess(0) }
    if (a[0] == "lens") { Lens.run(a.getOrNull(1)?.toInt() ?: 24); println("\n$passes passed, $fails failed"); exitProcess(if (fails == 0) 0 else 1) }
    base = a[0]; val dir = File(a[1]); dir.deleteRecursively(); val real = a.getOrNull(2) == "windows"
    if (a.getOrNull(2) == "soak") soak(dir) else if (a.getOrNull(2) == "stream") stream(dir, Film(File(a[3])), a[4].toInt(), File(a[5])) else if (a.getOrNull(2) == "webcam") webcam(dir, Film(File(a[3]))) else if (real) real(dir) else scenario(dir, false)
    println("\n$passes passed, $fails failed"); exitProcess(if (fails == 0) 0 else 1)
}
