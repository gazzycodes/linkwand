package com.urujlabs.linkwand.app

import android.app.*
import android.content.*
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.*
import android.net.wifi.WifiManager
import android.os.*
import android.provider.Settings
import com.urujlabs.linkwand.link.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet
import org.json.JSONObject

/** The one place that holds the link. Screens and the background service both look here. */
class LinkWand private constructor(val c: Context) : Host {
    val store = Store(c)
    val things = Things(c, Folders(c, store))
    val allow = Allow(c, things, store)
    private val id by lazy { Identity() }
    val link = Link(this)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var list = store.pcs()
    /** What the PC said last: the app in front, and what plays. */
    @Volatile
    var front: JSONObject? = null
        private set

    @Volatile
    var media: JSONObject? = null
        private set

    /** Files the PC copied and offers. */
    @Volatile var offer: JSONObject? = null
    private val ears = CopyOnWriteArraySet<(Event) -> Unit>()
    @Volatile
    var visible = false
        private set

    /** This phone as the PC's camera. */
    val webcam by lazy { com.urujlabs.linkwand.webcam.Webcam(this) }

    /** This phone's notifications on the PC. */
    val notices by lazy { Notices(this) }

    override val name: String
        get() =
            store.word("name").ifEmpty { Settings.Global.getString(c.contentResolver, "device_name") ?: Build.MODEL }

    override val model: String =
        (if (Build.MODEL.startsWith(Build.MANUFACTURER, true)) Build.MODEL else "${Build.MANUFACTURER} ${Build.MODEL}")
            .replaceFirstChar { it.uppercase() }
    override val keys
        get() = id.keys

    override val cert: ByteArray
        get() = id.cert.encoded

    override fun pcs() = list

    override fun save(pcs: List<Pc>) {
        // Copies to a PC start again: what was copied while they were off stays here, also when the app is opened next.
        if (pcs.any { n -> n.share.toPc && list.any { it.id == n.id && !it.share.toPc } })
            store.p.edit().putLong("clip.since", System.currentTimeMillis()).apply()
        list = pcs
        store.save(pcs)
    }

    override fun sink(op: JSONObject) = things.sink(op, store.on("photos.here"))

    override fun items(op: JSONObject) = things.items(op)

    override fun answer(q: JSONObject): Frame.Msg {
        when (q.optString("t")) {
            "please" -> return Frame.Msg(please(q.optString("what")))
            "photos" -> watchGallery()
            "ls" -> return things.answer(q).also { watchFolder(it.json.optString("path")) }
        }
        return things.answer(q)
    }

    override fun answer(q: JSONObject, pc: String) =
        if (q.optString("t").startsWith("notice:")) notices.answer(q, pc) else answer(q)

    fun hear(f: (Event) -> Unit) {
        ears.add(f)
    }

    fun deaf(f: (Event) -> Unit) {
        ears.remove(f)
    }

    val pc: Session?
        get() = link.now

    override fun event(e: Event) {
        when (e) {
            is Event.Clip -> clip(e)
            is Event.Front -> front = e.app
            is Event.Media -> media = e.media
            is Event.Arrived -> if (!visible || e.move.hint == null) Notes.arrived(c, e.move)
            is Event.Unpaired ->
                if (list.isEmpty()) {
                    offer = null
                    c.stopService(Intent(c, LinkService::class.java))
                }
            is Event.WantsCam -> main.post { com.urujlabs.linkwand.webcam.WebcamService.wanted(this, e.who) }
            is Event.Ring -> main.post { ring(e.on) }
            is Event.Changed -> {
                /* Looked at once: the link can go in this very moment. */
                val s = link.now
                if (s == null) {
                    front = null
                    media = null
                } else if (visible) {
                    if (greeted !== s) {
                        greeted = s
                        s.send("awake", "on" to true)
                    }
                } else if (greeted !== s) greeted = s
                follow()
                notices.look()
                main.post { Notes.refresh(this) }
            }
            else -> {}
        }
        main.post { for (f in ears) f(e) }
    }

    private var greeted: Session? = null

    /** The PC the clipboard's switches are about: the connected one, else the one it is waiting for. */
    val mine: Pc?
        get() = link.now?.pc ?: list.firstOrNull()

    fun share(id: String? = mine?.id) = if (id == null) Share() else link.share(id)

    fun turn(toPc: Boolean? = null, toPhone: Boolean? = null) {
        mine?.let { link.turn(it.id, toPc, toPhone) }
    }

    fun shown(on: Boolean) {
        visible = on
        if (on) news()
        link.now?.let {
            it.send("awake", "on" to on)
            greeted = it
        }
        if (on) {
            start()
            link.now?.ping()
        }
    }

    /** Runs while a PC is paired: in the background when allowed, else only while the app is open. */
    fun start() {
        if (list.isEmpty() && !link.pairing) return
        link.start()
        watchNet()
        if (store.on("stay") && list.isNotEmpty())
            try {
                c.startForegroundService(Intent(c, LinkService::class.java))
            } catch (_: Exception) {}
    }

    fun hidden() {
        shown(false)
        if (!store.on("stay"))
            main.postDelayed(
                { if (!visible && !store.on("stay") && link.moves.none { it.state == "go" }) link.stop() },
                20_000,
            )
    }

    fun stop() {
        link.stop()
        c.stopService(Intent(c, LinkService::class.java))
        event(Event.Changed)
    }

    private var net: ConnectivityManager.NetworkCallback? = null

    private fun watchNet() {
        if (net != null) return
        net =
            object : ConnectivityManager.NetworkCallback() {
                override fun onLost(n: Network) {
                    link.lost()
                }
            }
        try {
            c.getSystemService(ConnectivityManager::class.java)
                .registerNetworkCallback(
                    NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),
                    net!!,
                )
        } catch (_: Exception) {
            net = null
        }
    }

    /** Hearing broadcasts costs battery, so only while someone is looking for the PC with the app open. */
    private val multicast by lazy {
        c.getSystemService(WifiManager::class.java).createMulticastLock("linkwand").apply { setReferenceCounted(false) }
    }

    fun listenHard(on: Boolean) =
        try {
            if (on) multicast.acquire() else multicast.release()
        } catch (_: Exception) {}

    private val quick by lazy {
        c.getSystemService(WifiManager::class.java)
            .createWifiLock(
                if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                else WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                "linkwand",
            )
            .apply { setReferenceCounted(false) }
    }

    fun quickWifi(on: Boolean) =
        try {
            if (on) quick.acquire() else quick.release()
        } catch (_: Exception) {}

    // ---- what the PC shows about this phone ----

    /**
     * Android says by itself when the battery changes. Listening costs nothing while nothing changes, and stops when no
     * PC is there.
     */
    private var power: BroadcastReceiver? = null
    @Volatile private var charge: JSONObject? = null
    /** All files is switched on a page of Android's own, and nobody has to come back from there. */
    private val ops = c.getSystemService(android.app.AppOpsManager::class.java)
    private val opened = android.app.AppOpsManager.OnOpChangedListener { _, _ -> main.postDelayed({ news() }, 300) }
    private val label =
        object : android.database.ContentObserver(main) {
            override fun onChange(self: Boolean) = news()
        }

    @Synchronized
    private fun follow() {
        val on = link.now != null
        if (on && power == null) {
            power =
                object : BroadcastReceiver() {
                    override fun onReceive(x: Context, i: Intent) {
                        charge = level(i)
                        news()
                    }
                }
            charge = c.registerReceiver(power, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { level(it) }
            c.contentResolver.registerContentObserver(Settings.Global.getUriFor("device_name"), false, label)
            if (Build.VERSION.SDK_INT >= 30)
                try {
                    ops.startWatchingMode("android:manage_external_storage", c.packageName, opened)
                } catch (_: Exception) {}
        } else if (!on && power != null) {
            c.unregisterReceiver(power)
            power = null
            c.contentResolver.unregisterContentObserver(label)
            ops.stopWatchingMode(opened)
            lookAway()
        }
        if (on) news()
    }

    private fun level(i: Intent) =
        obj(
            "level" to i.getIntExtra("level", 0) * 100 / i.getIntExtra("scale", 100).coerceAtLeast(1),
            "charging" to (i.getIntExtra("plugged", 0) != 0),
        )

    /** Tells each connected PC what is new since the last time: battery, name, and what is allowed. */
    fun news() = link.later {
        for (s in link.connected) {
            charge?.let { s.news("battery", JSONObject(it.toString())) }
            s.news("facts", obj("name" to name, "may" to allow.told(), "notices" to notices.on))
        }
    }

    /** While a PC looks at the photos or at a folder, it hears when something there changed. */
    private var gallery: android.database.ContentObserver? = null
    private var folder: FileObserver? = null
    private var at = ""
    private val photosNew = Runnable { for (s in link.connected) s.send("fresh", "what" to "photos") }
    private val folderNew = Runnable { for (s in link.connected) s.send("fresh", "what" to "files", "path" to at) }

    private fun soon(r: Runnable) {
        main.removeCallbacks(r)
        main.postDelayed(r, 700)
    }

    @Synchronized
    private fun watchGallery() {
        if (gallery != null || !things.photos) return
        val o =
            object : android.database.ContentObserver(main) {
                override fun onChange(self: Boolean) = soon(photosNew)
            }
        try {
            c.contentResolver.registerContentObserver(
                android.provider.MediaStore.Files.getContentUri("external"),
                true,
                o,
            )
            gallery = o
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    @Synchronized
    private fun watchFolder(p: String) {
        if (p == at && folder != null) return
        folder?.stopWatching()
        at = p
        folder =
            object : FileObserver(p, CREATE or DELETE or MOVED_FROM or MOVED_TO or CLOSE_WRITE) {
                    override fun onEvent(e: Int, n: String?) = soon(folderNew)
                }
                .apply { startWatching() }
    }

    @Synchronized
    private fun lookAway() {
        gallery?.let { c.contentResolver.unregisterContentObserver(it) }
        gallery = null
        folder?.stopWatching()
        folder = null
        at = ""
    }

    /** What the PC asked for and nobody has answered yet. It waits a while for the app to be opened. */
    @Volatile private var wish: Pair<Need, Long>? = null

    fun wished(): Need? {
        val w = wish
        wish = null
        return w?.takeIf { SystemClock.elapsedRealtime() - it.second < 15 * 60_000L && allow.state(it.first) != Is.ON }
            ?.first
    }

    /**
     * Nothing is ever allowed from the PC. It can only bring the question up here, where the owner of the phone answers
     * it.
     */
    private fun please(what: String): JSONObject {
        val n = Need.of(what)?.takeIf { it in allow.all } ?: throw Refused("The phone doesn't know that yet")
        if (allow.state(n) == Is.ON) {
            news()
            return obj("how" to "done")
        }
        if (visible) {
            event(Event.Please(n.key))
            return obj("how" to "shown")
        }
        wish = n to SystemClock.elapsedRealtime()
        if (allow.state(Need.NOTES) == Is.OFF) return obj("how" to "open")
        Notes.please(c, n, link.now?.name ?: "Your PC")
        return obj("how" to "notice")
    }

    // ---- clipboard ----

    private val board
        get() = c.getSystemService(ClipboardManager::class.java)

    @Volatile private var lastSent = ""

    private fun clip(e: Event.Clip) {
        // What someone sends from the PC with a click comes through even while copies don't come by themselves.
        val j = e.msg.json
        if (!share(e.from.pc.id).toPhone && !j.optBoolean("asked")) return
        when (j.optString("kind")) {
            "text" -> {
                val t = j.optString("text")
                lastSent = "t$t"
                main.post { place(ClipData.newPlainText(MARK, t)) }
            }
            "image" ->
                if (store.on("clip.pics")) {
                    val mime = if (j.optString("mime") == "image/jpeg") "image/jpeg" else "image/png"
                    val f =
                        File(c.cacheDir, "clip")
                            .apply { mkdirs() }
                            .let { File(it, if (mime == "image/jpeg") "copied.jpg" else "copied.png") }
                    f.writeBytes(e.msg.blob)
                    lastSent = "p"
                    main.post { place(ClipData(MARK, arrayOf(mime), ClipData.Item(Files.uri(c, f)))) }
                }
            "files" -> {
                offer = j
                Notes.offered(c, j)
            }
        }
    }

    /** Android hands copies from app to app in pieces of at most a megabyte, and throws at whoever comes with more. */
    private fun place(d: ClipData) =
        try {
            board.setPrimaryClip(d)
        } catch (_: RuntimeException) {
            android.widget.Toast.makeText(
                    c,
                    "What was copied on the PC is too long for this phone's clipboard",
                    android.widget.Toast.LENGTH_LONG,
                )
                .show()
        }

    enum class Copied {
        SENT,
        ONCE,
        NOTHING,
        NO_PC,
        SAME,
        OFF,
    }

    /** Whether copies go to this PC without anyone asking. */
    private fun flows(s: Session) = share(s.pc.id).toPc && !s.paused && (s.shares || s.allows("clip"))

    /** Sends what is on this phone's clipboard. Android shows it only to the app on screen. */
    fun sendClip(asked: Boolean): Copied {
        val s = link.now ?: return Copied.NO_PC
        val on = flows(s)
        if (!on && (!asked || s.paused || !s.shares && !s.allows("clip"))) return Copied.OFF
        val d = board.primaryClipDescription ?: return Copied.NOTHING
        if (
            !asked &&
                (d.label == MARK ||
                    d.label == BEFORE ||
                    d.timestamp == store.p.getLong("clip.at", 0) ||
                    d.timestamp <= store.p.getLong("clip.since", 0))
        )
            return Copied.SAME
        val sent = if (on) Copied.SENT else Copied.ONCE
        // What a password manager marks as private is sent only when asked for.
        if (!asked && Build.VERSION.SDK_INT >= 24 && d.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true)
            return Copied.SAME
        store.p.edit().putLong("clip.at", d.timestamp).apply()
        val i = board.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return Copied.NOTHING
        val u = i.uri
        if (u != null && d.hasMimeType("image/*")) {
            link.later {
                picture(u)?.let {
                    s.send(
                        Frame.Msg(obj("t" to "clip", "kind" to "image", "mime" to "image/png", "asked" to asked), it)
                    )
                }
            }
            return sent
        }
        val t = i.coerceToText(c)?.toString().orEmpty()
        if (t.isEmpty()) return Copied.NOTHING
        if (!asked && lastSent == "t$t") return Copied.SAME
        sendText(t, asked)
        return sent
    }

    /** [asked]: someone tapped for just this text, so it goes even while copies stay here by themselves. */
    fun sendText(t: String, asked: Boolean): Boolean {
        val s = link.now ?: return false
        if (if (asked) s.paused else !flows(s)) return false
        lastSent = "t$t"
        s.send("clip", "kind" to "text", "text" to t.take(1 shl 20), "asked" to asked)
        return true
    }

    private fun picture(u: Uri): ByteArray? =
        try {
            val b = c.contentResolver.openInputStream(u)!!.use { BitmapFactory.decodeStream(it) }
            ByteArrayOutputStream()
                .also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                .toByteArray()
                .takeIf { it.size < 16 shl 20 }
                ?: listOf(95, 80).firstNotNullOfOrNull { q ->
                    ByteArrayOutputStream()
                        .also { b.compress(Bitmap.CompressFormat.JPEG, q, it) }
                        .toByteArray()
                        .takeIf { it.size < 16 shl 20 }
                }
        } catch (_: Exception) {
            null
        }

    /** Sends files, photos or anything shared with the app. */
    fun send(uris: List<Uri>, at: JSONObject? = null, to: String? = null, done: (Move?) -> Unit = {}) =
        give({ Load(uris.mapNotNull { things.item(it) }) }, at, to, done)

    /** A whole folder somebody picked, with everything in it. */
    fun sendFolder(tree: Uri, to: String? = null, done: (Move?) -> Unit = {}) {
        // Without this the folder could be read only until the app is swiped away, in the middle of a long way.
        val r = c.contentResolver
        val had = r.persistedUriPermissions.any { it.uri == tree }
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        if (!had)
            try {
                r.takePersistableUriPermission(tree, read)
            } catch (_: Exception) {}
        give({ things.folders.load(tree) }, null, to) { m ->
            done(m)
            if (!had)
                link.later {
                    while (m != null && (m.state == "go" || m.state == "wait")) Thread.sleep(3000)
                    if (things.folders.chosen(Folders.FILES) != tree && things.folders.chosen(Folders.PHOTOS) != tree)
                        r.releasePersistableUriPermission(tree, read)
                }
        }
    }

    private fun give(what: () -> Load, at: JSONObject?, to: String?, done: (Move?) -> Unit) {
        val id = link.now?.pc?.id ?: list.firstOrNull()?.id ?: return done(null)
        link.later {
            val i =
                try {
                    what()
                } catch (_: Exception) {
                    Load(emptyList())
                }
            val m =
                if (i.none) null
                else
                    link.put(
                        id,
                        i,
                        JSONObject().apply {
                            at?.let { put("at", it) }
                            to?.let { put("dir", it) }
                        },
                    )
            main.post { done(m) }
        }
    }

    // ---- ringing ----

    private var player: android.media.MediaPlayer? = null
    private val hush = Runnable { ring(false) }

    private fun ring(on: Boolean) {
        main.removeCallbacks(hush)
        if (!on) link.connected.forEach { it.send("ringing", "on" to false) }
        player?.release()
        player = null
        val v = c.getSystemService(Vibrator::class.java)
        v.cancel()
        Notes.ringing(c, on)
        if (!on) return
        try {
            player =
                android.media.MediaPlayer().apply {
                    setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
                    setDataSource(
                        c,
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                    )
                    isLooping = true
                    prepare()
                    start()
                }
        } catch (_: Exception) {}
        v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 400), 0))
        main.postDelayed(hush, 45_000)
    }

    fun quiet() = ring(false)

    companion object {
        const val MARK = "LinkWand"

        /**
         * What the app was called before. Both can be on one phone for a while, and what came from the PC through that
         * one doesn't go back either.
         */
        const val BEFORE = "Sidekick"
        const val BEFORE_ID = "com.uruj.sidekick"
        @Volatile private var it: LinkWand? = null

        fun of(c: Context): LinkWand =
            it ?: synchronized(this) { it ?: LinkWand(c.applicationContext).also { s -> it = s } }
    }
}
