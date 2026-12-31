package com.urujlabs.linkwand

import android.app.Application
import android.graphics.*
import android.view.View
import com.urujlabs.linkwand.app.LinkWand
import com.urujlabs.linkwand.link.*
import com.urujlabs.linkwand.ui.MainActivity
import java.io.*
import java.net.*
import java.security.*
import java.security.cert.Certificate
import java.util.*
import java.util.concurrent.TimeUnit
import org.json.*
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLooper

/** The real app, drawn on this computer and connected to the PC side without Windows (fake_pc). */
object Rig {
    val port: Int = (System.getProperty("pc") ?: "47180").toInt()
    val app: Application
        get() = RuntimeEnvironment.getApplication()

    val s
        get() = LinkWand.of(app)

    private val dir = File(System.getProperty("shots") ?: "build/shots").apply { mkdirs() }

    fun post(path: String, vararg kv: Pair<String, Any?>): Any? {
        val c = URI("http://127.0.0.1:$port$path").toURL().openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.outputStream.use { it.write(obj(*kv).toString().toByteArray()) }
        val ok = c.responseCode == 200
        val t = (if (ok) c.inputStream else c.errorStream).bufferedReader().readText()
        check(ok) { t }
        return JSONTokener(t).nextValue()
    }

    fun ui(w: String, vararg kv: Pair<String, Any?>) = post("/do", "do" to w, *kv)

    fun fake(t: String, vararg kv: Pair<String, Any?>) = post("/fake", "t" to t, *kv)

    fun log(clear: Boolean = false) =
        (fake("log", "clear" to clear) as JSONArray).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    fun state() = ui("state") as JSONObject

    fun idle(ms: Long = 0) {
        ShadowLooper.idleMainLooper()
        if (ms > 0) ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
    }

    fun until(ms: Long = 8000, f: () -> Boolean): Boolean {
        val end = System.nanoTime() + ms * 1_000_000
        while (System.nanoTime() < end) {
            idle(20)
            if (f()) return true
            Thread.sleep(10)
        }
        return false
    }

    fun yes(what: String, ok: Boolean, more: Any? = "") {
        println("  ${if (ok) "ok   " else "FAIL "} $what${if (more.toString().isEmpty()) "" else "  ($more)"}")
        if (!ok) throw AssertionError(what)
    }

    fun open(vararg perms: String): MainActivity {
        Key.install()
        org.robolectric.shadows.ShadowEnvironment.addExternalDir("sd")
        org.robolectric.Shadows.shadowOf(app).grantPermissions(*perms)
        return Robolectric.buildActivity(MainActivity::class.java)
            .setup()
            .get()
            .also { /* a bar of the test's own, no phone shows it */
                it.actionBar?.hide()
            }
    }

    fun shoot(
        v: View,
        n: String,
        w: Int = v.resources.displayMetrics.widthPixels,
        h: Int = v.resources.displayMetrics.heightPixels,
    ) {
        idle(700)
        val x = { m: Int, s: Int -> View.MeasureSpec.makeMeasureSpec(s, m) }
        v.measure(
            x(View.MeasureSpec.EXACTLY, w),
            if (h > 0) x(View.MeasureSpec.EXACTLY, h) else x(View.MeasureSpec.AT_MOST, 9999),
        )
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        idle(400)
        val b = Bitmap.createBitmap(v.measuredWidth, v.measuredHeight, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        FileOutputStream(File(dir, "$n.png")).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** A phone that knows no PC yet. */
    fun fresh() {
        (LinkWand::class.java.declaredFields + LinkWand.Companion::class.java.declaredFields)
            .first { it.type == LinkWand::class.java }
            .let {
                it.isAccessible = true
                (it.get(null) as? LinkWand)?.let { s ->
                    s.save(emptyList())
                    s.link.stop()
                }
                it.set(null, null)
            }
    }

    fun pair() {
        ui("pair", "on" to true)
        val o = Offer.parse(state().getJSONObject("pairing").getString("link"))!!
        s.link.start()
        s.link.pair(o)
        yes("the PC asks", until { state().optJSONObject("pairing")?.isNull("asking") == false })
        ui("answer", "yes" to true)
        yes("connected", until { s.link.now != null })
        usual()
    }

    /**
     * What the PC shows and has, whichever test was here before: a browser in front, music, and a file that is large.
     */
    private fun usual() {
        fake("front", "app" to obj("app" to "Browser", "exe" to "chrome.exe", "title" to "Example"))
        fake(
            "media",
            "media" to
                obj("title" to "Night drive", "artist" to "Some band", "playing" to true, "vol" to 40, "mute" to false),
        )
        val documents = java.io.File(state().getString("usual")).resolveSibling("Documents")
        for ((n, k) in listOf("Report.pdf" to 180_000_000L, "Another.txt" to 5L)) java.io
            .RandomAccessFile(documents.resolve(n), "rw")
            .use { it.setLength(k) }
    }

    /** Whether another app is on this phone. */
    fun app(id: String, on: Boolean) {
        val m = org.robolectric.Shadows.shadowOf(app.packageManager)
        if (on)
            m.installPackage(
                android.content.pm.PackageInfo().apply {
                    packageName = id
                    applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = id }
                }
            )
        else m.removePackage(id)
    }

    /** An app somebody can open, with a name. */
    fun launch(id: String, name: String) {
        val i =
            android.content.pm.ApplicationInfo().apply {
                packageName = id
                this.name = name
                nonLocalizedLabel = name
            }
        val m = org.robolectric.Shadows.shadowOf(app.packageManager)
        m.installPackage(
            android.content.pm.PackageInfo().apply {
                packageName = id
                applicationInfo = i
            }
        )
        @Suppress("DEPRECATION")
        m.addResolveInfoForIntent(
            android.content
                .Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER),
            android.content.pm.ResolveInfo().apply {
                activityInfo =
                    android.content.pm.ActivityInfo().apply {
                        packageName = id
                        this.name = "$id.Main"
                        applicationInfo = i
                    }
            },
        )
    }

    /** Whether LinkWand may hear the phone's notifications. */
    fun hears(on: Boolean) {
        val n = app.getSystemService(android.app.NotificationManager::class.java)
        n.javaClass
            .getMethod(
                "setNotificationListenerAccessGranted",
                android.content.ComponentName::class.java,
                Boolean::class.javaPrimitiveType,
            )
            .invoke(n, com.urujlabs.linkwand.app.Ears.name(app), on)
    }

    fun all(v: View): List<View> =
        listOf(v) +
            ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } }
                ?: emptyList())

    fun find(v: View, t: String) =
        all(v).firstOrNull {
            it.isClickable &&
                (it.contentDescription?.toString() == t ||
                    all(it).any { x -> (x as? android.widget.TextView)?.text?.toString() == t })
        } ?: throw AssertionError("no \"$t\" here")
}

/** Android's key store, played by a file made with keytool. */
class Key : KeyStoreSpi() {
    override fun engineGetKey(a: String, p: CharArray?) = ks.getKey(a, PW)

    override fun engineGetCertificate(a: String): Certificate? = ks.getCertificate(a)

    override fun engineContainsAlias(a: String) = ks.containsAlias(a)

    override fun engineGetCertificateChain(a: String): Array<Certificate>? = ks.getCertificateChain(a)

    override fun engineGetCreationDate(a: String) = Date()

    override fun engineAliases() = ks.aliases()

    override fun engineSize() = 1

    override fun engineIsKeyEntry(a: String) = true

    override fun engineIsCertificateEntry(a: String) = false

    override fun engineGetCertificateAlias(c: Certificate): String? = null

    override fun engineSetKeyEntry(a: String, k: java.security.Key?, p: CharArray?, c: Array<out Certificate>?) {}

    override fun engineSetKeyEntry(a: String, k: ByteArray?, c: Array<out Certificate>?) {}

    override fun engineSetCertificateEntry(a: String, c: Certificate?) {}

    override fun engineDeleteEntry(a: String) {}

    override fun engineStore(s: OutputStream?, p: CharArray?) {}

    override fun engineLoad(s: InputStream?, p: CharArray?) {}

    companion object {
        private val PW = "123456".toCharArray()
        private val ks: KeyStore by lazy {
            val f = File.createTempFile("key", ".p12")
            f.delete()
            val p =
                ProcessBuilder(
                        File(System.getProperty("java.home"), "bin/keytool").path,
                        "-genkeypair",
                        "-alias",
                        "linkwand",
                        "-keyalg",
                        "EC",
                        "-groupname",
                        "secp256r1",
                        "-dname",
                        "CN=linkwand",
                        "-validity",
                        "9999",
                        "-storetype",
                        "PKCS12",
                        "-storepass",
                        "123456",
                        "-keystore",
                        f.path,
                    )
                    .start()
            p.waitFor()
            KeyStore.getInstance("PKCS12").apply {
                f.inputStream().use { load(it, PW) }
                f.delete()
            }
        }

        fun install() {
            if (Security.getProvider("Pretend") == null)
                Security.addProvider(
                    object : Provider("Pretend", "1", "") {
                        init {
                            put("KeyStore.AndroidKeyStore", Key::class.java.name)
                        }
                    }
                )
        }
    }
}
