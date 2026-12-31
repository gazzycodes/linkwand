package com.urujlabs.linkwand.app

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.MediaStore
import com.urujlabs.linkwand.link.obj
import java.time.Instant
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject

/**
 * The phone's photos the way its owner knows them: in albums, by kind, and in an order that can be said in words.
 * Android's own list does the sorting, so it stays quick with tens of thousands of them.
 */
class Gallery(private val c: Context, private val some: () -> Boolean) {
    private val media: Uri = MediaStore.Files.getContentUri("external")

    /** [album] is one of [albums], [kind] is photos, videos, shots or everything, [by] is taken, added or size. */
    class Look(q: JSONObject) {
        val album = q.optString("album")
        val kind = q.optString("kind")
        val by = q.optString("by").takeIf { it in listOf("added", "size") } ?: "taken"
        val old = q.optBoolean("old")
    }

    private fun <T> ask(l: Look, cols: Array<String>, f: (Cursor) -> T): T? {
        val w =
            StringBuilder(
                when (l.kind) {
                    "photos" -> "media_type = 1"
                    "videos" -> "media_type = 3"
                    "shots" -> "media_type in (1, 3) and relative_path like '%screenshot%'"
                    else -> "media_type in (1, 3)"
                }
            )
        if (l.album.isNotEmpty()) w.append(" and bucket_id = ?")
        val way = if (l.old) "asc" else "desc"
        // Pictures without a date of their own, like ones that were sent to the phone, count from when the file was
        // made.
        fun order(o: String) = "$o $way, _id $way"
        val a = if (l.album.isEmpty()) null else arrayOf(l.album)
        val best =
            when (l.by) {
                "added" -> "date_added"
                "size" -> "_size"
                else -> "coalesce(datetaken, date_modified * 1000)"
            }
        val q =
            try {
                c.contentResolver.query(media, cols, w.toString(), a, order(best))
            } catch (e: IllegalArgumentException) {
                if (l.by != "taken") throw e
                c.contentResolver.query(media, cols, w.toString(), a, order("datetaken"))
            }
        return q?.use(f)
    }

    private fun time(q: Cursor, by: String, taken: Int, added: Int, changed: Int): Long =
        if (by == "added") q.getLong(added) * 1000
        else if (q.isNull(taken) || q.getLong(taken) <= 0) q.getLong(changed) * 1000 else q.getLong(taken)

    /** Ids are `i12` for a picture and `v12` for a video. */
    fun page(q: JSONObject): JSONObject {
        val l = Look(q)
        val from = q.optInt("from").coerceAtLeast(0)
        val count = q.optInt("count", 100).coerceIn(1, 400)
        val out = JSONArray()
        var total = 0
        ask(
            l,
            arrayOf(
                "_id",
                "_display_name",
                "_size",
                "media_type",
                "duration",
                "datetaken",
                "date_added",
                "date_modified",
            ),
        ) { x ->
            total = x.count
            if (x.moveToPosition(from))
                do {
                    if (out.length() >= count) break
                    val v = x.getInt(3) == 3
                    out.put(
                        obj(
                            "id" to (if (v) "v" else "i") + x.getLong(0),
                            "n" to (x.getString(1) ?: "photo"),
                            "s" to x.getLong(2),
                            "m" to time(x, l.by, 5, 6, 7),
                            "v" to v,
                            "dur" to if (v) x.getLong(4) else null,
                        )
                    )
                } while (x.moveToNext())
        }
        return obj(
            "items" to out,
            "more" to (from + out.length() < total),
            "total" to total,
            "by" to l.by,
            "some" to some(),
        )
    }

    /** Only what is needed to save them, for choosing thousands at once. */
    fun ids(q: JSONObject): JSONObject {
        val from = q.optInt("from").coerceAtLeast(0)
        val out = JSONArray()
        var total = 0
        ask(Look(q), arrayOf("_id", "_display_name", "_size", "media_type")) { x ->
            total = x.count
            if (x.moveToPosition(from))
                do {
                    if (out.length() >= 5000) break
                    out.put(
                        JSONArray()
                            .put((if (x.getInt(3) == 3) "v" else "i") + x.getLong(0))
                            .put(x.getString(1) ?: "photo")
                            .put(x.getLong(2))
                    )
                } while (x.moveToNext())
        }
        return obj("ids" to out, "more" to (from + out.length() < total))
    }

    /** How many there are in each month, in the same order as the photos, to jump to one. */
    fun months(q: JSONObject): JSONObject {
        val l = Look(q)
        val out = ArrayList<IntArray>()
        if (l.by != "size")
            ask(l, arrayOf("datetaken", "date_added", "date_modified")) { x ->
                val z = ZoneId.systemDefault()
                while (x.moveToNext()) {
                    val d = Instant.ofEpochMilli(time(x, l.by, 0, 1, 2)).atZone(z)
                    val e = out.lastOrNull()
                    if (e != null && e[0] == d.year && e[1] == d.monthValue) e[2]++
                    else out.add(intArrayOf(d.year, d.monthValue, 1))
                }
            }
        return obj("months" to JSONArray(out.map { JSONArray(it.toList()) }))
    }

    private class Album(val id: String, val name: String, val cover: String) {
        var n = 0
    }

    /**
     * Every folder with photos in it, the camera's first, then the one with the newest photo. Also how many there are
     * of each kind.
     */
    fun albums(): JSONObject {
        val all = LinkedHashMap<String, Album>()
        var n = 0
        var v = 0
        var shots = 0
        ask(Look(JSONObject()), arrayOf("_id", "media_type", "bucket_id", "bucket_display_name", "relative_path")) { x
            ->
            while (x.moveToNext()) {
                val film = x.getInt(1) == 3
                val b = x.getString(2) ?: ""
                n++
                if (film) v++
                if (x.getString(4)?.contains("screenshot", true) == true) shots++
                if (b.isNotEmpty())
                    all.getOrPut(b) {
                            Album(
                                b,
                                x.getString(3)?.ifEmpty { null } ?: "Phone",
                                (if (film) "v" else "i") + x.getLong(0),
                            )
                        }
                        .n++
            }
        }
        return obj(
            "albums" to
                JSONArray(
                    all.values
                        .sortedBy { if (it.name.equals("Camera", true)) 0 else 1 }
                        .map { obj("id" to it.id, "n" to it.name, "count" to it.n, "cover" to it.cover) }
                ),
            "all" to n,
            "photos" to n - v,
            "videos" to v,
            "shots" to shots,
            "some" to some(),
        )
    }
}
