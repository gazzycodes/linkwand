package com.urujlabs.linkwand.app

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Size
import android.webkit.MimeTypeMap
import com.urujlabs.linkwand.link.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONObject

/** Photos and files on this phone: what the PC may look at, and where things from the PC go. */
class Things(private val c: Context, val folders: Folders) {
    val allFiles: Boolean
        get() =
            if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
            else
                c.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
                    c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                        PackageManager.PERMISSION_GRANTED

    private fun may(p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    val photos: Boolean
        get() =
            allFiles ||
                when {
                    Build.VERSION.SDK_INT >= 34 ->
                        may(Manifest.permission.READ_MEDIA_IMAGES) ||
                            may(Manifest.permission.READ_MEDIA_VIDEO) ||
                            may("android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
                    Build.VERSION.SDK_INT >= 33 ->
                        may(Manifest.permission.READ_MEDIA_IMAGES) || may(Manifest.permission.READ_MEDIA_VIDEO)
                    else -> may(Manifest.permission.READ_EXTERNAL_STORAGE)
                }

    /** Android 14 and newer: only the photos the user picked, not all of them. */
    val somePhotos: Boolean
        get() =
            Build.VERSION.SDK_INT >= 34 &&
                !allFiles &&
                !may(Manifest.permission.READ_MEDIA_IMAGES) &&
                !may(Manifest.permission.READ_MEDIA_VIDEO) &&
                may("android.permission.READ_MEDIA_VISUAL_USER_SELECTED")

    fun photoPermissions(): Array<String> =
        when {
            Build.VERSION.SDK_INT >= 34 ->
                arrayOf(
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VIDEO,
                    "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
                )
            Build.VERSION.SDK_INT >= 33 ->
                arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
            Build.VERSION.SDK_INT >= 30 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }

    private val media: Uri = MediaStore.Files.getContentUri("external")

    private fun uri(id: Long, video: Boolean) =
        ContentUris.withAppendedId(
            if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            id,
        )

    private val gallery = Gallery(c) { somePhotos }

    /**
     * Photos can be added or deleted while Android goes through them, and then it gives up. A second look sees them as
     * they are now.
     */
    private fun look(f: () -> JSONObject): Frame.Msg =
        Frame.Msg(
            if (photos)
                try {
                    f()
                } catch (e: RuntimeException) {
                    Thread.sleep(200)
                    f()
                }
            else
                obj(
                    "items" to JSONArray(),
                    "albums" to JSONArray(),
                    "ids" to JSONArray(),
                    "months" to JSONArray(),
                    "more" to false,
                    "denied" to true,
                )
        )

    private fun byId(s: String) = uri(s.drop(1).toLong(), s.startsWith("v"))

    fun newest(): Uri? =
        c.contentResolver
            .query(media, arrayOf("_id", "media_type"), "media_type in (1, 3)", null, "date_added desc, _id desc")
            ?.use { if (it.moveToFirst()) uri(it.getLong(0), it.getInt(1) == 3) else null }

    fun thumb(u: Uri, n: Int): Bitmap = c.contentResolver.loadThumbnail(u, Size(n, n), null)

    fun answer(q: JSONObject): Frame.Msg =
        when (q.optString("t")) {
            "photos" -> look { gallery.page(q) }
            "albums" -> look { gallery.albums() }
            "months" -> look { gallery.months(q) }
            "ids" -> look { gallery.ids(q) }
            "thumb" -> {
                val o = ByteArrayOutputStream()
                val n = q.optInt("size", 256).coerceIn(32, 1600)
                val b =
                    if (q.has("id")) thumb(byId(q.getString("id")), n)
                    else android.media.ThumbnailUtils.createImageThumbnail(open(q.getString("path")), Size(n, n), null)
                b.compress(Bitmap.CompressFormat.JPEG, 82, o)
                Frame.Msg(JSONObject(), o.toByteArray())
            }
            "places" ->
                Frame.Msg(
                    obj(
                        "all" to allFiles,
                        "places" to
                            JSONArray(
                                if (allFiles)
                                    roots().map { (n, f) ->
                                        val s = StatFs(f.path)
                                        obj(
                                            "name" to n,
                                            "kind" to "drive",
                                            "path" to f.path,
                                            "free" to s.availableBytes,
                                            "total" to s.totalBytes,
                                        )
                                    } +
                                        listOf(
                                                "DCIM" to "Camera",
                                                "Download" to "Downloads",
                                                "Documents" to "Documents",
                                                "Pictures" to "Pictures",
                                                "Movies" to "Movies",
                                                "Music" to "Music",
                                                "WhatsApp" to "WhatsApp",
                                                "Android/media/com.whatsapp/WhatsApp/Media" to "WhatsApp media",
                                            )
                                            .map { (d, n) -> n to File(Environment.getExternalStorageDirectory(), d) }
                                            .filter { it.second.isDirectory }
                                            .map { (n, f) -> obj("name" to n, "kind" to "folder", "path" to f.path) }
                                else emptyList<JSONObject>()
                            ),
                    )
                )
            "ls" -> {
                val d = open(q.getString("path"))
                val l = d.listFiles() ?: throw Refused("The phone doesn't let this folder be seen")
                Frame.Msg(
                    obj(
                        "path" to d.path,
                        "items" to
                            JSONArray(
                                l.filter { !it.name.startsWith(".") }
                                    .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
                                    .map {
                                        obj(
                                            "n" to it.name,
                                            "d" to it.isDirectory,
                                            "s" to it.length(),
                                            "m" to it.lastModified(),
                                        )
                                    }
                            ),
                    )
                )
            }
            else -> throw Refused("The phone doesn't know that yet")
        }

    private fun roots(): List<Pair<String, File>> =
        c.getSystemService(android.os.storage.StorageManager::class.java).storageVolumes.mapNotNull { v ->
            val d =
                if (Build.VERSION.SDK_INT >= 30) v.directory
                else if (v.isPrimary) Environment.getExternalStorageDirectory() else null
            d?.let { (if (v.isPrimary) "Phone storage" else v.getDescription(c)) to it }
        }

    /** Only shared storage, and only when the user has allowed all files. This app's own folder is never reachable. */
    private fun open(p: String): File {
        if (!allFiles) throw Refused("Allow all files in LinkWand on the phone first")
        val f = File(p).canonicalFile
        if (roots().none { (_, r) -> f.path == r.canonicalPath || f.path.startsWith(r.canonicalPath + "/") })
            throw Refused("That folder isn't shared")
        if (!f.exists()) throw Refused("It's no longer there")
        return f
    }

    fun items(op: JSONObject): Load {
        val empty = ArrayList<String>()
        val left = ArrayList<String>()
        val a = op.getJSONArray("items")
        return Load(
            (0 until a.length())
                .map { a.getJSONObject(it) }
                .flatMap { j ->
                    if (j.has("id")) listOfNotNull(item(byId(j.getString("id")), false))
                    else {
                        val f = open(j.getString("path"))
                        if (f.isDirectory) {
                            val name = { x: File -> if (x == f) f.name else f.name + "/" + x.relativeTo(f).path }
                            f.walkTopDown()
                                .onFail { x, _ -> left += name(x) }
                                .filter { x ->
                                    if (x.isDirectory && x.list()?.isEmpty() == true && empty.size < 5000)
                                        empty += name(x)
                                    x.isFile
                                }
                                .map { file(it, name(it)) }
                                .toList()
                        } else listOf(file(f, f.name))
                    }
                },
            empty,
            left,
        )
    }

    private fun file(f: File, n: String) = Item(n, f.length(), f.lastModified()) { FileInputStream(f) }

    /**
     * Something shared with this app, or a photo. Null when it can't be read. [keep] is for what other apps hand over.
     * This phone's own photos can be thousands, and stay readable.
     */
    fun item(u: Uri, keep: Boolean = true): Item? =
        try {
            var n: String? = null
            var s = -1L
            var m = 0L
            c.contentResolver.query(u, null, null, null, null)?.use { q ->
                if (q.moveToFirst()) {
                    q.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { n = q.getString(it) }
                    q.getColumnIndex(OpenableColumns.SIZE)
                        .takeIf { it >= 0 && !q.isNull(it) }
                        ?.let { s = q.getLong(it) }
                    q.getColumnIndex("date_modified").takeIf { it >= 0 }?.let { m = q.getLong(it) * 1000 }
                }
            }
            // It's opened now and stays open: what another app shares may be read only while that app's page is up, and
            // the PC may be here much later.
            var fd = c.contentResolver.openFileDescriptor(u, "r") ?: throw Refused("can't be read")
            // The size has to be exact. An app that hands over a stream instead of a file can't tell it, so that is
            // written down first. The copy has no name, so it's gone with the last look at it.
            if (fd.statSize < 0) {
                val f = File.createTempFile("shared", null, c.cacheDir)
                try {
                    ParcelFileDescriptor.AutoCloseInputStream(fd).use { i ->
                        f.outputStream().use { i.copyTo(it, 256 shl 10) }
                    }
                    fd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
                } finally {
                    f.delete()
                }
            }
            s = fd.statSize
            if (!keep) fd.close()
            var name = n ?: u.lastPathSegment?.substringAfterLast('/') ?: "file"
            if ('.' !in name)
                c.contentResolver
                    .getType(u)
                    ?.takeIf { it != "application/octet-stream" }
                    ?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
                    ?.let { name += ".$it" }
            Item(name, s, m) {
                if (keep) Kept(fd) else c.contentResolver.openInputStream(u) ?: throw Refused("$name can't be read")
            }
        } catch (_: Exception) {
            null
        }

    /**
     * Reads an open file from its start, as often as it's asked to. The file is closed once nobody can ask any more.
     */
    private class Kept(private val fd: ParcelFileDescriptor) : InputStream() {
        private var at = 0L
        private val one = ByteArray(1)

        override fun read() = if (read(one, 0, 1) < 1) -1 else one[0].toInt() and 255

        override fun read(b: ByteArray, o: Int, n: Int): Int {
            if (n == 0) return 0
            val k = android.system.Os.pread(fd.fileDescriptor, b, o, n, at)
            if (k <= 0) return -1
            at += k
            return k
        }
    }

    fun sink(op: JSONObject, photosApart: Boolean): Sink =
        op.optString("to").takeIf { it.isNotEmpty() && allFiles }?.let { DirSink(open(it)) }
            ?: Shelf(photosApart, op.optString("tree").ifEmpty { null }?.let(Uri::parse))

    /**
     * Where things go: the folder asked for [once], else the folders chosen in Settings, else Android's own shelves.
     * There pictures go where the gallery looks and everything else to Download/LinkWand, which needs no permission.
     */
    private inner class Shelf(private val apart: Boolean, once: Uri?) : Sink {
        private val lost = ArrayList<String>()

        private fun see(u: Uri?) = u?.takeIf {
            folders.works(it).also { ok -> if (!ok) folders.name(it).let { n -> if (n !in lost) lost.add(n) } }
        }

        private val one = see(once)
        private val files = one ?: see(folders.chosen(Folders.FILES))
        private val pics = one ?: see(folders.chosen(Folders.PHOTOS))
        override val note =
            if (lost.isEmpty()) ""
            else
                "The folder ${lost.joinToString(" and ")} couldn't be used, so this went to " +
                    "${if (files != null) folders.name(files) else "the usual place"}"

        override fun room() =
            minOf(
                StatFs(Environment.getExternalStorageDirectory().path).availableBytes,
                listOfNotNull(files, pics).minOfOrNull { folders.room(it) } ?: Long.MAX_VALUE,
            )

        /** In a chosen folder always. On Android's own shelf an app may do it too, except on Android 10. */
        override fun folder(path: String, key: String): String? =
            try {
                files?.let { folders.make(it, path).toString() }
                    ?: File(
                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                            "LinkWand/$path",
                        )
                        .let { if (it.isDirectory || it.mkdirs()) it.path else null }
            } catch (_: Exception) {
                null
            }

        override fun open(path: String, size: Long, mtime: Long, key: String): Slot {
            val name = path.substringAfterLast('/')
            val dir = path.substringBeforeLast('/', "")
            val mime = mime(name)
            (if (dir.isEmpty() && (mime.startsWith("image/") || mime.startsWith("video/")))
                    pics ?: files.takeIf { !apart }
                else files)
                ?.let {
                    return folders.open(it, path, size, key)
                }
            val (table, base) =
                when {
                    apart && dir.isEmpty() && mime.startsWith("image/") ->
                        MediaStore.Images.Media.getContentUri("external_primary") to "Pictures/LinkWand"
                    apart && dir.isEmpty() && mime.startsWith("video/") ->
                        MediaStore.Video.Media.getContentUri("external_primary") to "Movies/LinkWand"
                    else ->
                        MediaStore.Downloads.getContentUri("external_primary") to
                            "Download/LinkWand" + if (dir.isEmpty()) "" else "/$dir"
                }
            val r = c.contentResolver
            val kept =
                PENDING[key]?.takeIf { u ->
                    try {
                        r.openFileDescriptor(u, "r")?.use { true } ?: false
                    } catch (_: Exception) {
                        false
                    }
                }
            val u =
                kept
                    ?: r.insert(
                            table,
                            ContentValues().apply {
                                put("_display_name", name)
                                put("mime_type", mime)
                                put("relative_path", base)
                                put("is_pending", 1)
                            },
                        )
                        ?.also { PENDING[key] = it }
                    ?: throw Refused("The phone couldn't make $name")
            val fd: ParcelFileDescriptor =
                r.openFileDescriptor(u, "rw") ?: throw Refused("The phone couldn't make $name")
            val had =
                fd.statSize.coerceAtLeast(0).let {
                    if (it > size) {
                        android.system.Os.ftruncate(fd.fileDescriptor, 0)
                        0
                    } else it
                }
            android.system.Os.lseek(fd.fileDescriptor, had, android.system.OsConstants.SEEK_SET)
            return object : Slot {
                override val have = had
                private val out = FileOutputStream(fd.fileDescriptor)

                override fun old(): InputStream = r.openInputStream(u)!!

                override fun add(b: ByteArray, n: Int) = out.write(b, 0, n)

                override fun keep(): String {
                    out.flush()
                    fd.close()
                    PENDING.remove(key)
                    r.update(
                        u,
                        ContentValues().apply {
                            put("is_pending", 0)
                            if (mtime > 0 && table != MediaStore.Downloads.getContentUri("external_primary"))
                                put("datetaken", mtime)
                        },
                        null,
                        null,
                    )
                    return u.toString()
                }

                override fun drop() {
                    fd.close()
                    PENDING.remove(key)
                    r.delete(u, null, null)
                }

                override fun close() {
                    fd.close()
                }
            }
        }
    }

    companion object {
        private val PENDING = java.util.concurrent.ConcurrentHashMap<String, Uri>()

        fun mime(n: String) =
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(n.substringAfterLast('.', "").lowercase())
                ?: "application/octet-stream"
    }
}
