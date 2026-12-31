package com.urujlabs.linkwand

import android.content.*
import android.graphics.*
import android.os.*
import android.provider.MediaStore
import java.io.File
import org.json.*

// Looking through the PC's folders and pictures.

fun Hands.browsing() {
    for (p in
        if (Build.VERSION.SDK_INT >= 33) listOf("READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO")
        else listOf("READ_EXTERNAL_STORAGE")) ui.grantRuntimePermission(pkg, "android.permission.$p")
    open()
    tap("PC files")
    check("places", sees("Documents"))
    shot("20-files")
    tap("Documents")
    check("a folder", has("Report.pdf"))
    shot("21-folder")
    tap("Report.pdf")
    SystemClock.sleep(600)
    shot("22-file")
    back()
    back()
    back()
    val p = ask("t" to "photos")
    check(
        "the PC sees the phone's photos",
        p.optJSONArray("items")?.length()?.let { it > 0 } == true,
        p.toString().take(160),
    )
    val id = p.getJSONArray("items").getJSONObject(0)
    val th = ask("t" to "thumb", "id" to id.opt("id"), "ref" to id.opt("ref"), "size" to 200)
    check("and their previews", th.optString("data").length > 200, th.toString().take(80))
    val pl = ask("t" to "places")
    say("        places: " + pl.toString().take(300))
}

fun Hands.albums() {
    for (p in
        if (Build.VERSION.SDK_INT >= 33) listOf("READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO")
        else listOf("READ_EXTERNAL_STORAGE")) ui.grantRuntimePermission(pkg, "android.permission.$p")
    val r = targetContext.contentResolver
    val table = MediaStore.Images.Media.getContentUri("external_primary")

    /** A photo with the date inside that a camera writes. */
    fun photo(dir: String, n: String, day: String?, side: Int = 40) {
        val f = File(targetContext.cacheDir, n)
        Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            .apply { eraseColor(n.hashCode() or (255 shl 24)) }
            .let { b -> f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 100, it) } }
        if (day != null)
            android.media.ExifInterface(f.path).apply {
                setAttribute("DateTimeOriginal", day)
                setAttribute("DateTime", day)
                setAttribute("OffsetTimeOriginal", "+00:00")
                setAttribute("OffsetTime", "+00:00")
                saveAttributes()
            }
        val u =
            r.insert(
                table,
                android.content.ContentValues().apply {
                    put("_display_name", n)
                    put("mime_type", "image/jpeg")
                    put("relative_path", dir)
                    put("is_pending", 1)
                },
            )!!
        r.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
        r.update(u, android.content.ContentValues().apply { put("is_pending", 0) }, null, null)
        f.delete()
    }
    photo("DCIM/Camera", "march.jpg", "2024:03:05 10:00:00")
    photo("DCIM/Camera", "june.jpg", "2025:06:20 10:00:00", 900)
    photo("Pictures/Holiday", "older.jpg", "2023:01:02 10:00:00")
    photo("Pictures/Screenshots", "Screenshot_1.jpg", null)
    SystemClock.sleep(1200)
    fun names(vararg kv: Pair<String, Any?>) =
        ask("t" to "photos", "count" to 400, *kv).getJSONArray("items").let { l ->
            (0 until l.length()).map { l.getJSONObject(it).getString("n") }
        }
    val al = ask("t" to "albums")
    val list = al.getJSONArray("albums").let { l -> (0 until l.length()).map { l.getJSONObject(it) } }
    fun album(n: String) = list.firstOrNull { it.getString("n") == n }
    say(
        "        " +
            list.joinToString { it.getString("n") + " " + it.getInt("count") } +
            ", " +
            listOf("all", "photos", "videos", "shots").joinToString { it + " " + al.optInt(it) }
    )
    check(
        "the camera's album is first, the others follow",
        list.first().getString("n") == "Camera" &&
            album("Holiday")?.getInt("count") == 1 &&
            album("Screenshots") != null,
        list.map { it.getString("n") },
    )
    check(
        "an album holds only its own",
        names("album" to album("Holiday")!!.getString("id")) == listOf("older.jpg"),
        names("album" to album("Holiday")!!.getString("id")),
    )
    check(
        "its cover can be shown",
        ask("t" to "thumb", "id" to album("Holiday")!!.getString("cover"), "size" to 200).optString("data").length >
            200,
    )
    val taken = names()
    check(
        "by the day they were taken",
        taken.indexOf("june.jpg") < taken.indexOf("march.jpg") &&
            taken.indexOf("march.jpg") < taken.indexOf("older.jpg"),
        taken.take(12),
    )
    check(
        "the oldest first",
        names("old" to true).let {
            it.indexOf("older.jpg") < it.indexOf("march.jpg") && it == taken.reversed()
        },
        names("old" to true).take(12),
    )
    val added = names("by" to "added")
    check(
        "by when they came here",
        added.indexOf("Screenshot_1.jpg") < added.indexOf("older.jpg") &&
            added.indexOf("older.jpg") < added.indexOf("june.jpg") &&
            added.indexOf("june.jpg") < added.indexOf("march.jpg"),
        added.take(12),
    )
    check(
        "by size",
        ask("t" to "photos", "by" to "size", "count" to 400).getJSONArray("items").let { l ->
            (1 until l.length()).all {
                l.getJSONObject(it - 1).getLong("s") >= l.getJSONObject(it).getLong("s")
            }
        },
    )
    check(
        "only screenshots",
        names("kind" to "shots").let { "Screenshot_1.jpg" in it && "march.jpg" !in it },
        names("kind" to "shots"),
    )
    check(
        "only videos",
        names("kind" to "videos").none { it.endsWith(".jpg") },
        names("kind" to "videos").take(5),
    )
    val m = ask("t" to "months").getJSONArray("months").toString()
    check("the months are known", "[2025,6,1]" in m && "[2024,3,1]" in m && "[2023,1,1]" in m, m)
    // A phone with twenty thousand photos.
    val t0 = SystemClock.uptimeMillis()
    for (k in 0 until 40) r.bulkInsert(
        table,
        Array(500) { i ->
            android.content.ContentValues().apply {
                put("_display_name", "many-${k * 500 + i}.jpg")
                put("mime_type", "image/jpeg")
                put("relative_path", "Pictures/Many")
                put("date_modified", 1_500_000_000L + (k * 500L + i) * 9000)
            }
        },
    )
    say("        20,000 rows in ${SystemClock.uptimeMillis() - t0} ms")
    val alone =
        (1..5).map {
            val t = SystemClock.uptimeMillis()
            state()
            SystemClock.uptimeMillis() - t
        }
    say("        a question alone takes $alone ms here")
    fun time(n: String, most: Long, f: () -> JSONObject): JSONObject {
        val l = LongArray(3)
        var o = JSONObject()
        for (i in l.indices) {
            val t = SystemClock.uptimeMillis()
            o = f()
            l[i] = SystemClock.uptimeMillis() - t
        }
        l.sort()
        check("with 20,000 photos: $n", l[1] < most, "${l.toList()} ms")
        return o
    }
    val first = time("the first page", 1500) { ask("t" to "photos", "count" to 120) }
    check("it knows how many", first.optInt("total") >= 20000, first.optInt("total"))
    time("a page far down", 1500) { ask("t" to "photos", "from" to 18000, "count" to 120) }
    time("the albums", 2500) { ask("t" to "albums") }
    time("the months", 2500) { ask("t" to "months") }
    time("choosing them all, a quarter at a time", 2500) { ask("t" to "ids", "from" to 5000) }
    // Only tidying up. Android stumbles over thousands of rows without files, which no real phone has.
    for (n in listOf("Pictures/Holiday/", "DCIM/Camera/", "Pictures/Many/")) try {
        r.delete(table, "relative_path=?", arrayOf(n))
    } catch (e: RuntimeException) {
        say("        tidying up: ${e.message}")
    }
    try {
        r.delete(table, "_display_name=?", arrayOf("Screenshot_1.jpg"))
    } catch (_: RuntimeException) {}
}
