package com.urujlabs.linkwand

import android.content.*
import android.graphics.*
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import java.io.File
import org.json.*

// Files and folders in both directions.

fun Hands.files() {
    val big = "$home/big.bin"
    val h = File(targetContext.cacheDir, "h")
    pc("send", "paths" to JSONArray(listOf("$home/photo.png", "$home/note.txt")))
    check(
        "a photo lands in the gallery",
        until {
            rows(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "_display_name=?", "photo.png").isNotEmpty()
        },
    )
    check("a file lands in Download", until { rows(downloads, "_display_name=?", "note.txt").isNotEmpty() })
    val t = System.nanoTime()
    pc("send", "paths" to JSONArray(listOf(big)))
    check(
        "150 MB arrive",
        until(90000) {
            rows(downloads, "_display_name=?", "big.bin").any { it.second == 150_000_000L } &&
                state().getJSONArray("moves").getJSONObject(0).getString("state") == "done"
        },
        "${150_000_000_000 / ((System.nanoTime() - t) / 1000) / 1000} MB/s",
    )
    targetContext.contentResolver
        .query(downloads, arrayOf("_id"), "_display_name=?", arrayOf("big.bin"), "_id DESC")!!
        .use { c ->
            c.moveToFirst()
            val u = ContentUris.withAppendedId(downloads, c.getLong(0))
            check(
                "bit for bit",
                hash(targetContext.contentResolver.openInputStream(u)!!) == (fake("x", "hash" to big) as String),
            )
            targetContext.startActivity(
                Intent(Intent.ACTION_SEND)
                    .setClassName(pkg, "$pkg.app.SendActivity")
                    .setType("*/*")
                    .putExtra(Intent.EXTRA_STREAM, u)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
            check(
                "and go back through Share",
                until(90000) {
                    (fake("x", "hash" to "$home/Downloads/big.bin") as? String) == (fake("x", "hash" to big) as String)
                },
            )
        }
    open()
    shot("06-moved")
    tap("All")
    check("the list shows them", has("big.bin"))
    shot("07-moves")
    back()
    h.delete()
    log(true)
    fake("files", "paths" to JSONArray(listOf("$home/note2.txt")))
    check("files copied on the PC are offered", has("note2.txt"))
    shot("08-offer")
    tap("Get")
    check("and come over", until { rows(downloads, "_display_name=?", "note2.txt").isNotEmpty() })
}

fun Hands.folders() {
    // Two folders of the person's own, picked in Android's window for that. No permission is needed for it.
    val kept = targetContext.getSharedPreferences("linkwand", 0)
    fun choose(k: String, u: Uri) {
        kept.edit().putString(k, u.toString()).apply()
    }
    val tree = { n: String ->
        android.provider.DocumentsContract.buildTreeDocumentUri(
            "com.android.externalstorage.documents",
            "primary:$n",
        )
    }
    val here = "/storage/emulated/0"
    sh("mkdir -p $here/Movies/Trips")
    sh("mkdir -p $here/Documents/Letters")
    fun ls(p: String) = sh("ls $here/$p").trim().split('\n').filter { it.isNotBlank() }
    fun note() = state().getJSONArray("moves").getJSONObject(0).optString("note")
    fun done() = until(30000) { state().getJSONArray("moves").getJSONObject(0).getString("state") == "done" }
    fun send(vararg n: String) {
        pc("send", "paths" to JSONArray(n.map { "$home/$it" }))
        SystemClock.sleep(400)
        done()
    }
    // Not picked by a person, so the app may not write there. It has to say so and use the usual place.
    choose("to.files", tree("Documents/Letters"))
    val had = rows(downloads, "_display_name LIKE ?", "note2%").size
    send("note2.txt")
    check(
        "a folder it can't use: the file is in the usual place",
        until { rows(downloads, "_display_name LIKE ?", "note2%").size > had },
    )
    check("and the PC hears why", "Letters" in note(), note())
    fun home() {
        open()
        repeat(3) { if (find("Trackpad") == null) back() }
    }

    /** Brings a row with all of its height onto the screen, clear of the bar at the bottom. */
    fun show(t: String) {
        val h = targetContext.resources.displayMetrics.heightPixels
        val w = targetContext.resources.displayMetrics.widthPixels
        repeat(8) {
            val n = find(t)
            if (n != null && box(n).bottom < h * .8f) return
            slide(1, w * .5f, h * .7f, 0f, -h * .25f)
            SystemClock.sleep(700)
        }
    }
    fun places() {
        home()
        tap("Settings")
        show("Everything else")
    }
    fun pick(row: String) {
        show(row)
        val r =
            nodes().firstOrNull { it.text?.toString() == row }?.let { box(it) }
                ?: throw IllegalStateException("no row $row")
        val b =
            nodes()
                .filter { it.text?.toString() == "Change" }
                .minByOrNull { kotlin.math.abs(box(it).centerY() - r.centerY()) }!!
        touch(box(b).exactCenterX(), box(b).exactCenterY())
        SystemClock.sleep(2500)
        shot("44-android-asks-$row")
        if (
            !until(9000) {
                nodes().any { n ->
                    n.isEnabled &&
                        n.text?.toString()?.let {
                            it.equals("Use this folder", true) || it.startsWith("Allow access to", true)
                        } == true
                }
            }
        )
            throw IllegalStateException("no folder window: " + texts().joinToString("|").take(300))
        val u =
            nodes().first { n ->
                n.text?.toString()?.let {
                    it.equals("Use this folder", true) || it.startsWith("Allow access to", true)
                } == true
            }
        touch(box(u).exactCenterX(), box(u).exactCenterY())
        SystemClock.sleep(1500)
        if (sees("Allow", ms = 4000)) tap("Allow")
        SystemClock.sleep(900)
    }
    places()
    shot("43-places")
    choose("to.photos", tree("Movies/Trips"))
    places()
    pick("Everything else")
    show("Everything else")
    check("the folder's name is there", has("Documents, Letters"), texts().joinToString("|").take(400))
    shot("45-chosen")
    pick("Photos and videos")
    check("and the other one's", has("Movies, Trips"))
    shot("46-both")
    send("note2.txt", "photo.png")
    check(
        "a file lands in the chosen folder",
        until { "note2.txt" in ls("Documents/Letters") },
        ls("Documents/Letters"),
    )
    check("a photo in its own", until { "photo.png" in ls("Movies/Trips") }, ls("Movies/Trips"))
    check("nothing to explain now", note().isEmpty(), note())
    send("note2.txt")
    check(
        "the same name twice keeps both",
        ls("Documents/Letters").count { it.startsWith("note2") && it.endsWith(".txt") } == 2,
        ls("Documents/Letters"),
    )
    val big = "$home/big.bin"
    val t = System.nanoTime()
    send("big.bin")
    check(
        "150 MB arrive whole",
        until(60000) {
            sh("sha256sum $here/Documents/Letters/big.bin").substringBefore(' ') == (fake("x", "hash" to big) as String)
        },
        "${150_000_000_000 / ((System.nanoTime() - t) / 1000) / 1000} MB/s",
    )
    check("no leftovers", ls("Documents/Letters").none { "linkwand-part" in it }, ls("Documents/Letters"))
    home()
    check("the list shows it", has("big.bin"))
    sh("rm -r $here/Movies/Trips")
    val shelf =
        rows(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                "relative_path LIKE ? and _display_name LIKE 'photo%'",
                "Pictures/LinkWand/%",
            )
            .size
    send("photo.png")
    check("the folder is gone: said on the PC", "Trips" in note(), note())
    check(
        "and in the gallery again",
        until {
            rows(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    "relative_path LIKE ? and _display_name LIKE 'photo%'",
                    "Pictures/LinkWand/%",
                )
                .size > shelf
        },
    )
    home()
    check("and said here", has("couldn't be used"))
    shot("47-gone")
    places()
    repeat(2) {
        show("Back to the usual place")
        if (sees("Back to the usual place", ms = 1500)) tap("Back to the usual place")
    }
    check("one tap goes back to the usual", !kept.contains("to.files") && !kept.contains("to.photos"))
    check(
        "Android's permission is given back too",
        targetContext.contentResolver.persistedUriPermissions.isEmpty(),
        targetContext.contentResolver.persistedUriPermissions,
    )
    back()
    sh("rm -r $here/Documents/Letters")
}

fun Hands.wholeFolders() {
    // A folder with folders in it, one of them empty, and names that aren't plain letters, picked in Android's
    // own window.
    val d = "/storage/emulated/0/Documents"
    sh("rm -r $d/Trip")
    sh("mkdir -p $d/Trip/deep/er $d/Trip/nothing")
    sh("cp /system/etc/hosts $d/Trip/a.txt")
    sh("cp /system/etc/hosts $d/Trip/deep/caf\u00e9-\u6771\u4eac.txt")
    sh("dd if=/dev/urandom of=$d/Trip/deep/er/film.bin bs=1048576 count=30")
    fun inside(p: String) =
        (fake("x", "inside" to p) as? JSONArray)?.let { l -> List(l.length()) { l.getString(it) } } ?: emptyList()
    fun into(n: String): Boolean {
        for (k in 1..3) {
            nodes()
                .firstOrNull { it.isVisibleToUser && it.text?.toString() == n && box(it).top > 250 }
                ?.let {
                    touch(box(it).exactCenterX(), box(it).exactCenterY())
                    SystemClock.sleep(1800)
                    return true
                }
            slide(1, 500f, targetContext.resources.displayMetrics.heightPixels * .7f, 0f, -600f)
            SystemClock.sleep(900)
        }
        return false
    }
    fun choose(): Boolean {
        SystemClock.sleep(2500)
        /* It may still stand where it was the last time. */ if (find("Files in Trip", "Files on Trip") == null) {
            shot("48-opens")
            if (find("Documents") == null)
                find("Show roots")?.let {
                    touch(box(it).exactCenterX(), box(it).exactCenterY())
                    SystemClock.sleep(1500)
                    val w = nodes().filter { it.isVisibleToUser && it.text != null && box(it).left < 700 }
                    shot("48-roots")
                    w.firstOrNull {
                            val t = it.text.toString()
                            t.equals(Build.MODEL, true) ||
                                t.startsWith("Android SDK") ||
                                t.startsWith("sdk_gphone") ||
                                t.startsWith("Internal")
                        }
                        ?.let { r ->
                            touch(box(r).exactCenterX(), box(r).exactCenterY())
                            SystemClock.sleep(1800)
                        } ?: say("        roots: " + w.map { it.text })
                }
            if (!into("Documents") || !into("Trip")) {
                say("        the folder window shows: " + texts().joinToString("|").take(500))
                shot("48-lost")
                return false
            }
        }
        shot("48-picked")
        val u =
            nodes().firstOrNull { n ->
                n.text?.toString()?.let {
                    it.equals("Use this folder", true) || it.startsWith("Allow access to", true)
                } == true
            } ?: return false
        touch(box(u).exactCenterX(), box(u).exactCenterY())
        SystemClock.sleep(1500)
        if (sees("Allow", ms = 4000)) tap("Allow")
        return true
    }
    val want =
        listOf("a.txt", "deep/", "deep/caf\u00e9-\u6771\u4eac.txt", "deep/er/", "deep/er/film.bin", "nothing/").sorted()
    val film = sh("sha256sum $d/Trip/deep/er/film.bin").substringBefore(' ')
    open()
    repeat(3) { if (!sees("Send a folder", ms = 7000)) back() }
    shot("48-home")
    tap("Send a folder")
    check("Android's window for folders", choose())
    val to = "$home/Downloads/Trip"
    check(
        "the whole folder is on the PC, the empty one too",
        until(60000) { inside(to) == want && fake("x", "hash" to "$to/deep/er/film.bin") == film },
        inside(to),
    )
    tap("All")
    check("the list says so, by the folder's name", has("Trip"), texts().joinToString("|").take(300))
    shot("48-sent")
    back()
    // Into the folder that is open on the PC.
    open()
    tap("PC files")
    check("places", sees("Documents"))
    tap("Documents")
    check("a folder of the PC", has("Report.pdf"))
    tap("Add here")
    tap("A whole folder from this phone")
    check("the window again", choose())
    check(
        "it lands in the open folder",
        until(60000) { inside("$home/Documents/Trip") == want },
        inside("$home/Documents/Trip"),
    )
    check("and shows up there", has("Trip", 12000))
    shot("48-there")
    back()
    back()
    // Dragged onto LinkWand. Android hands over what another app drags in exactly this way.
    val name = "dropped-${SystemClock.uptimeMillis()}.txt"
    val u =
        targetContext.contentResolver.insert(
            downloads,
            android.content.ContentValues().apply { put("_display_name", name) },
        )!!
    targetContext.contentResolver.openOutputStream(u)!!.use { it.write("let go".toByteArray()) }
    val w = targetContext.resources.displayMetrics
    fun drag(c: ClipData, during: () -> Unit) {
        val root = main {
            android.view.inspector.WindowInspector.getGlobalWindowViews().first { it.hasWindowFocus() }
        }
        val t = SystemClock.uptimeMillis()
        val a = PointF(w.widthPixels * .3f, w.heightPixels * .3f)
        val b = PointF(w.widthPixels * .5f, w.heightPixels * .55f)
        ev(t, 0, listOf(a), t)
        SystemClock.sleep(60)
        val on = main {
            root.startDragAndDrop(
                c,
                object : android.view.View.DragShadowBuilder() {
                    override fun onProvideShadowMetrics(s: android.graphics.Point, p: android.graphics.Point) {
                        s.set(120, 120)
                        p.set(60, 60)
                    }

                    override fun onDrawShadow(g: android.graphics.Canvas) {
                        g.drawColor(0x8800FFFF.toInt())
                    }
                },
                null,
                android.view.View.DRAG_FLAG_GLOBAL or android.view.View.DRAG_FLAG_GLOBAL_URI_READ,
            )
        }
        if (!on) say("        Android didn't start the drag")
        for (k in 1..12) {
            SystemClock.sleep(40)
            ev(t, 2, listOf(PointF(a.x + (b.x - a.x) * k / 12, a.y + (b.y - a.y) * k / 12)))
        }
        SystemClock.sleep(500)
        during()
        ev(t, 1, listOf(b))
        SystemClock.sleep(900)
    }
    open()
    repeat(3) { if (!sees("Send a folder", ms = 7000)) back() }
    drag(ClipData.newUri(targetContext.contentResolver, name, u)) {
        check(
            "while something hangs over it, it says where it goes",
            has("Drop to send", 4000),
            texts().joinToString("|").take(200),
        )
        shot("49-over")
    }
    check(
        "let go: it is on the PC",
        until(20000) { "$name" in inside("$home/Downloads") },
        inside("$home/Downloads"),
    )
    check("and the page is itself again", !has("Drop to send", 300))
    open()
    tap("PC files")
    tap("Documents")
    check("the folder again", has("Report.pdf"))
    drag(ClipData.newUri(targetContext.contentResolver, name, u)) {
        check("over an open folder it names that one", has("into Documents", 4000))
        shot("49-into")
    }
    check("and it lands there", until(20000) { name in inside("$home/Documents") }, inside("$home/Documents"))
    back()
    back()
    open()
    log(true)
    drag(ClipData.newPlainText("words", "words let go over it")) {
        check("words: it says that they are copied", has("Drop to copy it to your PC", 4000))
    }
    check("and they are on the PC", until { "words let go over it" in log() }, log().take(200))
    sh("rm -r $d/Trip")
    targetContext.contentResolver.delete(u, null, null)
}
