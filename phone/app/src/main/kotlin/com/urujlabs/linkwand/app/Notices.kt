package com.urujlabs.linkwand.app

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.Person
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.urujlabs.linkwand.core.Codes
import com.urujlabs.linkwand.link.*
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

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

/**
 * What the owner decided about one app. [off]: nothing of it leaves the phone. [bare]: the PC hears that something
 * came, not what. [calm]: it never pops up there.
 */
data class Rule(val off: Boolean = false, val bare: Boolean = false, val calm: Boolean = false) {
    val plain
        get() = !off && !bare && !calm

    fun word() =
        if (plain) "on"
        else listOfNotNull("off".takeIf { off }, "bare".takeIf { bare }, "calm".takeIf { calm }).joinToString(" ")

    companion object {
        fun of(w: String) = w.split(' ').let { Rule("off" in it, "bare" in it, "calm" in it) }
    }
}

/**
 * The phone's notifications on the PC. What goes there is decided here, on the phone, before anything is sent. Nothing
 * of what they say is ever written down: it goes over the link, or it stays in Android's shade.
 */
class Notices(private val s: LinkWand) {
    private val c = s.c
    private val hand = Executors.newSingleThreadScheduledExecutor { Thread(it, "notices").apply { isDaemon = true } }

    /** What each connected PC was told, by key: only what is new or different goes out again. */
    private class Told(val line: Session) {
        val what = HashMap<String, String>()

        /** The apps it has heard of. It can ask about no others. */
        val apps = HashSet<String>()
    }

    private val told = HashMap<String, Told>()

    /**
     * When a PC was last heard. A dead line can go unnoticed for minutes, and what came in that time is news to it too.
     * What it already has, it doesn't show twice.
     */
    private val left = HashMap<String, Long>()

    /** Children of groups, by key. A group's own line is worth sending only while it has none. */
    private val kids = HashMap<String, String>()
    private val late = HashMap<String, StatusBarNotification>()
    private val at = HashMap<String, Long>()
    private var ending: ScheduledFuture<*>? = null
    private var asked = 0L

    private fun later(ms: Long = 0, f: () -> Unit): ScheduledFuture<*> =
        hand.schedule(
            {
                try {
                    f()
                } catch (_: Exception) {}
            },
            ms,
            TimeUnit.MILLISECONDS,
        )

    // ---- what the owner allows ----

    val allowed: Boolean
        get() =
            try {
                c.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(Ears.name(c))
            } catch (_: Exception) {
                false
            }

    val on
        get() = s.store.on("notices")

    @Volatile
    private var rules: Map<String, Rule> =
        try {
            JSONObject(s.store.word("notices.apps").ifEmpty { "{}" }).let { j ->
                j.keys().asSequence().associateWith { Rule.of(j.optString(it)) }
            }
        } catch (_: Exception) {
            emptyMap()
        }

    fun rule(app: String) = rules[app] ?: Rule(off = s.store.on("notices.only"))

    /** How many apps somebody decided about, and how. */
    fun chosen(f: (Rule) -> Boolean) = rules.values.count(f)

    /** Goes up with every change, so a page knows when to look again. */
    @Volatile
    var changed = 0
        private set

    fun rule(app: String, r: Rule) {
        rules = rules + (app to r)
        changed++
        s.store.set("notices.apps", JSONObject(rules.mapValues { it.value.word() }).toString())
        anew()
    }

    fun set(k: String, on: Boolean) {
        s.store.set(k, on)
        if (k == "notices") {
            s.news()
            look()
        } else anew()
    }

    /** Apps that have shown something since this was switched on, the latest first. Only their names are kept. */
    val seen: List<String>
        get() = s.store.word("notices.seen").split(' ').filter { it.isNotEmpty() }

    private fun saw(app: String) {
        val l = seen
        if (l.firstOrNull() != app && l.indexOf(app).let { it < 0 || it > 5 })
            s.store.set("notices.seen", (listOf(app) + (l - app)).take(80).joinToString(" "))
    }

    /** An app is its id, and for a second copy of it, or one of a work profile, also whose it is. */
    private fun app(n: StatusBarNotification) =
        if (n.user == Process.myUserHandle()) n.packageName else "${n.packageName}#${n.user.hashCode()}"

    fun label(app: String, info: ApplicationInfo? = null): String {
        val p = app.substringBefore('#')
        val m = c.packageManager
        val name =
            try {
                    (info ?: m.getApplicationInfo(p, 0)).loadLabel(m).toString().trim()
                } catch (_: Exception) {
                    ""
                }
                .ifEmpty { p.substringAfterLast('.').replaceFirstChar { it.uppercase() } }
        return if ('#' in app) "$name (second)" else name
    }

    // ---- which PC wants them ----

    private fun wants(l: Session) = l.alive && l.settings.has("notices") && l.allows("notices")

    /**
     * Looks after everything that may have changed: a PC came or went, a switch was turned, the access was given or
     * taken.
     */
    fun look() {
        later { tend() }
    }

    private fun tend() {
        val open = on && allowed
        val want = if (open) s.link.connected.filter(::wants) else emptyList()
        for ((id, t) in told.toList()) if (want.none { it === t.line }) {
            told.remove(id)
            if (!t.line.alive) left[id] = t.line.heardAt
            else {
                left.remove(id)
                if (t.line.settings.has("notices")) t.line.send("notice-all", "ids" to JSONArray())
            }
        }
        if (want.isEmpty()) {
            late.clear()
            if (Ears.now != null && ending == null)
                ending =
                    later(if (open && s.link.connected.isEmpty()) REST else 1500) {
                        ending = null
                        if (told.isEmpty()) Ears.now?.requestUnbind()
                    }
            return
        }
        ending?.cancel(false)
        ending = null
        val e =
            Ears.now
                ?: run {
                    val t = System.currentTimeMillis()
                    if (t - asked > 4000) {
                        asked = t
                        NotificationListenerService.requestRebind(Ears.name(c))
                        later(4500) { if (Ears.now == null) tend() }
                    }
                    return
                }
        for (l in want) if (told[l.pc.id] == null) {
            val t = Told(l)
            told[l.pc.id] = t
            all(e, t)
        }
    }

    /** After a change of rules every PC gets the list as it is now. */
    private fun anew() {
        later { for (l in told.values.toList()) Ears.now?.let { e -> all(e, l) } }
    }

    /** The whole list, so both sides agree again after a gap. Only what differs is sent. */
    private fun all(e: Ears, t: Told) {
        val l = (e.activeNotifications ?: return).sortedByDescending { it.postTime }
        val map = e.currentRanking
        kids.clear()
        for (n in l) child(n)
        val since = left.remove(t.line.pc.id)
        val now = LinkedHashMap<String, JSONObject>()
        for (n in l) {
            if (now.size >= MOST) break
            read(n, map)?.let {
                now[n.key] =
                    it.put("late", true).put("fresh", since != null && n.postTime > since && it.optBoolean("loud"))
            }
        }
        t.line.send("notice-all", "ids" to JSONArray(now.keys))
        t.what.keys.retainAll(now.keys)
        for ((k, j) in now.entries.reversed()) say(t, k, j, print(j))
    }

    // ---- as they come and go ----

    private fun child(n: StatusBarNotification) {
        if (n.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0) kids[n.key] = n.groupKey
    }

    fun posted(n: StatusBarNotification, map: NotificationListenerService.RankingMap?) {
        later {
            if (told.isEmpty()) return@later
            child(n)
            if (n.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) {
                if (n.key !in late) {
                    late[n.key] = n
                    later(450) { late.remove(n.key)?.let { take(it, map) } }
                } else late[n.key] = n
                return@later
            }
            // Something that changes many times a second is told once in a while, and always as it ends up.
            val t = System.currentTimeMillis()
            val since = t - (at[n.key] ?: 0)
            if (n.key in late) {
                late[n.key] = n
                return@later
            }
            if (since < 700) {
                late[n.key] = n
                later(700 - since) { late.remove(n.key)?.let { take(it, map) } }
            } else take(n, map)
            // Now the group has a child, so its own line says the same twice.
            for (x in told.values.flatMap { it.what.keys }.distinct()) if (
                x != n.key && x !in kids && heads[x] == n.groupKey
            )
                drop(x)
        }
    }

    /** The group each group line stands for. */
    private val heads = HashMap<String, String>()

    private fun take(n: StatusBarNotification, map: NotificationListenerService.RankingMap?) {
        at[n.key] = System.currentTimeMillis()
        if (at.size > 300) at.entries.minByOrNull { it.value }?.let { at.remove(it.key) }
        val j = read(n, map) ?: return drop(n.key)
        val p = print(j)
        saw(j.getString("app"))
        for (t in told.values) if (t.what[n.key] != p) {
            val again = n.key in t.what && n.notification.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0
            say(
                t,
                n.key,
                JSONObject(j.toString()).put("fresh", j.optBoolean("loud") && !again && !j.optBoolean("mine")),
                p,
            )
        }
    }

    private fun print(j: JSONObject) =
        JSONObject(j.toString())
            .apply {
                remove("ago")
                remove("busy")
                remove("fresh")
                remove("late")
            }
            .toString()
            .hashCode()
            .toString()

    private fun say(t: Told, key: String, j: JSONObject, p: String) {
        t.apps.add(j.getString("app"))
        if (t.what.put(key, p) != p) t.line.send(Frame.Msg(j.put("t", "notice")))
    }

    fun gone(key: String) {
        later {
            kids.remove(key)
            late.remove(key)
            at.remove(key)
            drop(key)
        }
    }

    private fun drop(key: String) {
        heads.remove(key)
        for (t in told.values) if (t.what.remove(key) != null)
            t.line.send("notice-gone", "ids" to JSONArray(listOf(key)))
    }

    // ---- what one of them says ----

    private val covered =
        try {
            Resources.getSystem().let { r ->
                r.getIdentifier("redacted_notification_message", "string", "android")
                    .takeIf { it != 0 }
                    ?.let { r.getString(it) }
            }
        } catch (_: Exception) {
            null
        }

    private fun clean(x: CharSequence?, most: Int): String =
        x?.toString()?.filter { it == '\n' || !it.isISOControl() }?.trim()?.take(most) ?: ""

    /** Nothing when it isn't for the PC. What an app packs in there can be broken, and that mustn't stop the others. */
    internal fun read(n: StatusBarNotification, map: NotificationListenerService.RankingMap?): JSONObject? =
        try {
            look(n, map)
        } catch (_: Exception) {
            null
        }

    private fun look(n: StatusBarNotification, map: NotificationListenerService.RankingMap?): JSONObject? {
        val x = n.notification
        val e = x.extras
        val f = x.flags
        if (n.packageName == c.packageName || n.packageName == LinkWand.BEFORE_ID) return null
        // What goes on for a while, like music, a call, a download or a running app, belongs to the phone. So does what
        // an app asks to keep there.
        if (
            n.isOngoing ||
                f and
                    (Notification.FLAG_FOREGROUND_SERVICE or
                        Notification.FLAG_ONGOING_EVENT or
                        Notification.FLAG_LOCAL_ONLY) != 0
        )
            return null
        if (
            x.category == Notification.CATEGORY_TRANSPORT ||
                x.category == Notification.CATEGORY_CALL ||
                e.getInt(Notification.EXTRA_PROGRESS_MAX) > 0 ||
                e.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)
        )
            return null
        if (f and Notification.FLAG_GROUP_SUMMARY != 0) {
            if (n.groupKey in kids.values) return null
            heads[n.key] = n.groupKey
        }
        val app = app(n)
        val rule = rule(app)
        if (rule.off) return null
        val r = NotificationListenerService.Ranking()
        val known = map?.getRanking(n.key, r) == true
        if (
            known &&
                (r.importance == NotificationManager.IMPORTANCE_MIN ||
                    r.importance == NotificationManager.IMPORTANCE_NONE ||
                    r.isSuspended)
        )
            return null
        val silent = known && r.importance < NotificationManager.IMPORTANCE_DEFAULT
        if (silent && !s.store.on("notices.silent")) return null

        @Suppress("DEPRECATION")
        val info =
            try {
                e.getParcelable<ApplicationInfo>("android.appInfo")?.takeIf {
                    it.packageName == n.packageName /* What Android covers up carries Android's own. */
                }
            } catch (_: Exception) {
                null
            }
        val j =
            obj(
                "id" to n.key,
                "app" to app,
                "name" to label(app, info),
                "ago" to
                    (System.currentTimeMillis() -
                            (if (
                                x.`when` in 1..System.currentTimeMillis() &&
                                    System.currentTimeMillis() - x.`when` < 7 * 86_400_000L
                            )
                                x.`when`
                            else n.postTime))
                        .coerceAtLeast(0),
                "clear" to n.isClearable,
                "busy" to busy(),
                "loud" to (!silent && !rule.calm && !(known && !r.matchesInterruptionFilter())),
            )
        var title =
            clean(e.getCharSequence(Notification.EXTRA_TITLE_BIG) ?: e.getCharSequence(Notification.EXTRA_TITLE), 200)
        var text =
            clean(
                e.getCharSequence(Notification.EXTRA_BIG_TEXT)?.takeIf { it.isNotBlank() }
                    ?: e.getCharSequence(Notification.EXTRA_TEXT),
                4000,
            )
        val lines = JSONArray()
        val talk = messages(e)
        var mine = false
        if (talk.isNotEmpty()) {
            val group = clean(e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE), 200)
            if (group.isNotEmpty()) title = group
            for (m in talk.takeLast(6)) lines.put(obj("who" to m.who, "text" to m.text, "me" to m.me))
            talk.last().let {
                mine = it.me
                if (it.text.isNotEmpty()) text = it.text
                if (title.isEmpty()) title = it.who
            }
        } else
            e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.let { l ->
                for (q in l.takeLast(6)) clean(q, 300)
                    .takeIf { it.isNotEmpty() }
                    ?.let { lines.put(obj("who" to "", "text" to it, "me" to false)) }
                if (text.isEmpty() && lines.length() > 0)
                    text = lines.getJSONObject(lines.length() - 1).getString("text")
            }
        if (title.isEmpty() && text.isEmpty()) return null
        // Newer Androids keep sign-in codes and the like from every app that isn't their own.
        if (covered != null && (text == covered || title == covered || talk.any { it.text == covered }))
            return j.put("title", title.takeIf { it != covered } ?: "").put("text", "").put("hidden", "android")
        val code = Codes.find("$title\n$text")
        if (rule.bare || code != null && !s.store.on("notices.codes"))
            return j.put("title", "").put("text", "").put("hidden", if (rule.bare) "owner" else "code")
        j.put("title", title)
            .put("text", text)
            .put("lines", lines)
            .put("sub", clean(e.getCharSequence(Notification.EXTRA_SUB_TEXT), 100))
            .put("mine", mine)
        if (code != null) j.put("code", code)
        j.put("face", x.getLargeIcon() != null || talk.any { it.face != null })
            .put("pic", picture(e) != null || talk.lastOrNull()?.pic != null)
        answer(x)?.let { (_, a, i) ->
            j.put(
                "reply",
                obj(
                    "label" to clean(a.title, 30),
                    "quick" to
                        JSONArray(
                            i.choices?.map { q -> clean(q, 60) }?.filter { q -> q.isNotEmpty() }?.take(3)
                                ?: emptyList<String>()
                        ),
                ),
            )
        }
        val acts = JSONArray()
        buttons(x).take(3).forEach { (k, a) -> acts.put(obj("k" to k, "n" to clean(a.title, 40))) }
        return j.put("acts", acts)
    }

    private class Said(val who: String, val text: String, val me: Boolean, val face: Icon?, val pic: Uri?)

    /** The messages of a conversation, the newest last. Without a sender it's the phone's owner who wrote. */
    @Suppress("DEPRECATION")
    private fun messages(e: Bundle): List<Said> {
        val me = e.getParcelable<Person>(Notification.EXTRA_MESSAGING_PERSON)
        val self = clean(e.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME) ?: me?.name, 100)
        return (e.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return emptyList())
            .mapNotNull { it as? Bundle }
            .map { b ->
                val p = b.getParcelable<Person>("sender_person")
                val name = clean(p?.name ?: b.getCharSequence("sender"), 100)
                val image = b.getString("type")?.startsWith("image/") == true
                Said(
                    name,
                    clean(b.getCharSequence("text"), 1500),
                    name.isEmpty() || me?.key != null && p?.key == me.key || p?.key == null && name == self,
                    p?.icon,
                    if (image) b.getParcelable("uri") else null,
                )
            }
            .filter { it.text.isNotEmpty() || it.pic != null }
    }

    @Suppress("DEPRECATION")
    private fun picture(e: Bundle): Any? =
        e.getParcelable<Bitmap>(Notification.EXTRA_PICTURE)
            ?: if (Build.VERSION.SDK_INT >= 31) e.getParcelable<Icon>("android.pictureIcon") else null

    /**
     * Everything that can be pressed, each with a name that stays the same. Some apps keep their answer button for
     * watches only.
     */
    private fun actions(x: Notification): List<Pair<String, Notification.Action>> =
        (x.actions?.mapIndexed { i, a -> "a$i" to a } ?: emptyList()) +
            try {
                Notification.WearableExtender(x).actions.mapIndexed { i, a -> "w$i" to a }
            } catch (_: Exception) {
                emptyList()
            }

    private fun answer(x: Notification): Triple<String, Notification.Action, RemoteInput>? =
        actions(x)
            .filter { it.second.actionIntent != null }
            .mapNotNull { (k, a) -> a.remoteInputs?.firstOrNull { it.allowFreeFormInput }?.let { Triple(k, a, it) } }
            .let { l ->
                l.firstOrNull { it.second.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY }
                    ?: l.firstOrNull()
            }

    /**
     * Buttons that do their work by themselves. One that opens a page of the app would only light up a phone nobody
     * looks at.
     */
    private fun buttons(x: Notification) =
        actions(x).filter { (k, a) ->
            k[0] == 'a' &&
                a.actionIntent != null &&
                a.remoteInputs.isNullOrEmpty() &&
                !a.isContextual &&
                clean(a.title, 40).isNotEmpty() &&
                if (Build.VERSION.SDK_INT >= 31) !a.actionIntent.isActivity
                else a.semanticAction != Notification.Action.SEMANTIC_ACTION_NONE
        }

    /** Somebody has the phone in the hand right now. */
    private fun busy() =
        c.getSystemService(PowerManager::class.java).isInteractive &&
            !c.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    // ---- what the PC asks ----

    /** Only what this very PC was told about, and only while its switches still let it hear. */
    private fun <T> known(pc: String, f: (Told) -> T): T =
        hand.submit<T?> { told[pc]?.takeIf { wants(it.line) }?.let(f) }.get(3, TimeUnit.SECONDS)
            ?: throw Refused("Notifications are switched off")

    private fun mine(pc: String, id: String): StatusBarNotification {
        if (!known(pc) { id in it.what }) throw Refused(GONE)
        return Ears.now?.getActiveNotifications(arrayOf(id))?.firstOrNull() ?: throw Refused(GONE)
    }

    fun answer(q: JSONObject, pc: String): Frame.Msg {
        if (!on || !allowed) throw Refused("Notifications are switched off on the phone")
        val id = q.optString("id")
        return when (q.optString("t").substringAfter(':')) {
            "icon" ->
                Frame.Msg(
                    JSONObject(),
                    png(
                        q.optString("app")
                            .also { a -> if (!known(pc) { a in it.apps }) throw Refused("No picture") }
                            .substringBefore('#')
                            .let { p ->
                                try {
                                    c.packageManager.getApplicationIcon(p)
                                } catch (_: Exception) {
                                    throw Refused("No picture")
                                }
                            },
                        96,
                    ),
                )
            "face" -> {
                val n = open(pc, id)
                val e = n.notification
                val d = e.getLargeIcon() ?: messages(e.extras).lastOrNull { it.face != null }?.face
                Frame.Msg(JSONObject(), png(d?.let(::load) ?: throw Refused("No picture"), 144))
            }
            "pic" -> {
                val e = open(pc, id).notification.extras
                val b =
                    when (val p = picture(e)) {
                        is Bitmap -> p
                        is Icon -> load(p)?.let { bitmap(it, 1000) }
                        else ->
                            messages(e).lastOrNull()?.pic?.takeIf(::theirs)?.let { u ->
                                ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, u)) { d, i, _ ->
                                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                                    d.setTargetSampleSize((maxOf(i.size.width, i.size.height) / 1000).coerceAtLeast(1))
                                }
                            }
                    } ?: throw Refused("No picture")
                Frame.Msg(JSONObject(), jpeg(b))
            }
            "reply" -> {
                reply(mine(pc, id), q.optString("text").take(5000))
                Frame.Msg(JSONObject())
            }
            "act" -> {
                press(mine(pc, id), q.optString("k"))
                Frame.Msg(JSONObject())
            }
            "clear" -> {
                val l = q.optJSONArray("ids")
                val ids = (0 until (l?.length() ?: 0)).map { l!!.getString(it) }
                val own = known(pc) { t -> ids.filter { it in t.what } }
                val e = Ears.now ?: throw Refused(GONE)
                if (own.isNotEmpty()) e.cancelNotifications(own.toTypedArray())
                Frame.Msg(JSONObject())
            }
            // From the PC an app can only be switched off. On again goes here, on the phone.
            "mute" -> {
                val a = q.optString("app")
                if (!known(pc) { a in it.apps }) throw Refused("The phone doesn't know that app")
                rule(a, rule(a).copy(off = true))
                s.event(Event.Changed)
                Frame.Msg(JSONObject())
            }
            else -> throw Refused("The phone doesn't know that yet")
        }
    }

    /**
     * An app may name any address for its pictures. Only one of another app is opened, never a file, and never
     * something of LinkWand's own.
     */
    private fun theirs(u: Uri) =
        u.scheme == "content" &&
            u.authority.orEmpty().substringAfterLast('@').let { it.isNotEmpty() && !it.startsWith(c.packageName) }

    private fun load(i: Icon): Drawable? =
        if ((i.type == Icon.TYPE_URI || i.type == Icon.TYPE_URI_ADAPTIVE_BITMAP) && !theirs(i.uri)) null
        else i.loadDrawable(c)

    /** Pictures of what is kept private stay here too. */
    private fun open(pc: String, id: String) =
        mine(pc, id).also {
            if (read(it, Ears.now?.currentRanking)?.has("hidden") != false) throw Refused("No picture")
        }

    private fun reply(n: StatusBarNotification, text: String) {
        if (text.isBlank()) throw Refused("There is nothing to send")
        val (_, a, i) = answer(n.notification) ?: throw Refused("That one can't be answered any more")
        shut(a)
        val back = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        RemoteInput.addResultsToIntent(a.remoteInputs, back, Bundle().apply { putCharSequence(i.resultKey, text) })
        RemoteInput.setResultsSource(
            back,
            if (i.choices?.any { it.toString() == text } == true) RemoteInput.SOURCE_CHOICE
            else RemoteInput.SOURCE_FREE_FORM_INPUT,
        )
        send(a, back, n)
    }

    private fun press(n: StatusBarNotification, k: String) {
        val a = buttons(n.notification).firstOrNull { it.first == k }?.second ?: throw Refused("That button is gone")
        shut(a)
        send(a, null, n)
    }

    /** Some apps want the phone unlocked first. The PC is no way around that. */
    private fun shut(a: Notification.Action) {
        if (
            Build.VERSION.SDK_INT >= 31 &&
                a.isAuthenticationRequired &&
                c.getSystemService(KeyguardManager::class.java).isDeviceLocked
        )
            throw Refused("Unlock the phone first, that app asks for it")
    }

    private fun send(a: Notification.Action, i: Intent?, n: StatusBarNotification) {
        try {
            a.actionIntent.send(c, 0, i)
        } catch (_: android.app.PendingIntent.CanceledException) {
            throw Refused("${label(app(n))} didn't take it. Answer on the phone")
        }
    }

    private fun bitmap(d: Drawable, most: Int): Bitmap {
        (d as? BitmapDrawable)?.bitmap?.let { b ->
            return fit(b, most)
        }
        val w = d.intrinsicWidth.let { if (it <= 0) most else it }
        val h = d.intrinsicHeight.let { if (it <= 0) most else it }
        val k =
            minOf(1f, most.toFloat() / maxOf(w, h)).let {
                if (maxOf(w, h) < most && d !is BitmapDrawable) most.toFloat() / maxOf(w, h) else it
            }
        return Bitmap.createBitmap(
                (w * k).toInt().coerceAtLeast(1),
                (h * k).toInt().coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
            .also {
                d.setBounds(0, 0, it.width, it.height)
                d.draw(Canvas(it))
            }
    }

    private fun fit(b: Bitmap, most: Int): Bitmap {
        val soft = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
        val k = most.toFloat() / maxOf(soft.width, soft.height)
        return if (k >= 1) soft
        else
            Bitmap.createScaledBitmap(
                soft,
                (soft.width * k).toInt().coerceAtLeast(1),
                (soft.height * k).toInt().coerceAtLeast(1),
                true,
            )
    }

    private fun png(d: Drawable, most: Int) =
        ByteArrayOutputStream().also { bitmap(d, most).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    private fun jpeg(b: Bitmap) =
        ByteArrayOutputStream().also { fit(b, 1000).compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()

    private companion object {
        const val MOST = 60
        const val REST = 120_000L
        const val GONE = "It's no longer on the phone"
    }
}
