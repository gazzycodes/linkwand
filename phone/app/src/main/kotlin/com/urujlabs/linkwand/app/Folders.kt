package com.urujlabs.linkwand.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.urujlabs.linkwand.link.*
import java.io.FileOutputStream
import java.io.InputStream

/**
 * Folders somebody picked in Android's own folder window. That needs no permission of the app, works on memory cards,
 * and lasts until it is taken back. [FILES] and [PHOTOS] are where things from the PC go when one is chosen.
 */
class Folders(private val c: Context, private val store: Store) {
    fun chosen(k: String): Uri? = store.p.getString(k, null)?.let(Uri::parse)

    fun choose(k: String, u: Uri?) {
        val old = chosen(k)
        if (u != null)
            try {
                c.contentResolver.takePersistableUriPermission(u, BOTH)
            } catch (_: SecurityException) {}
        store.p.edit().apply { if (u == null) remove(k) else putString(k, u.toString()) }.apply()
        if (old != null && old != u && listOf(FILES, PHOTOS).none { chosen(it) == old })
            try {
                c.contentResolver.releasePersistableUriPermission(old, BOTH)
            } catch (_: SecurityException) {}
    }

    /** Is it there, and may files be made in it? Asks Android, so not on the main thread when it can wait. */
    fun works(u: Uri): Boolean =
        try {
            c.contentResolver.query(root(u), arrayOf(Document.COLUMN_FLAGS), null, null, null)?.use {
                it.moveToFirst() && it.getInt(0) and Document.FLAG_DIR_SUPPORTS_CREATE != 0
            } ?: false
        } catch (_: Exception) {
            false
        }

    /** "Trips, Summer", or "Memory card, Photos". */
    fun name(u: Uri): String {
        val id =
            try {
                DocumentsContract.getTreeDocumentId(u)
            } catch (_: Exception) {
                return "a folder"
            }
        val p = id.substringAfter(':', "").trim('/').split('/').filter { it.isNotEmpty() }
        if (u.authority != "com.android.externalstorage.documents")
            return try {
                c.contentResolver.query(root(u), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            } catch (_: Exception) {
                null
            } ?: "a folder"
        val on = if (id.startsWith("primary:") || id.startsWith("home:")) "" else "Memory card"
        return (listOf(on).filter { it.isNotEmpty() } +
                (if (id.startsWith("home:")) listOf("Documents") else emptyList()) +
                p.takeLast(2))
            .joinToString(", ")
            .ifEmpty { "This phone's storage" }
    }

    private fun root(u: Uri) = DocumentsContract.buildDocumentUriUsingTree(u, DocumentsContract.getTreeDocumentId(u))

    /** Free bytes, when Android can say it for that place. */
    fun room(u: Uri): Long =
        if (DocumentsContract.getTreeDocumentId(u).startsWith("primary:"))
            StatFs(Environment.getExternalStorageDirectory().path).availableBytes
        else Long.MAX_VALUE

    /** Everything in a picked folder, however deep, under its own name. */
    fun load(tree: Uri): Load {
        val r = c.contentResolver
        val items = ArrayList<Item>()
        val empty = ArrayList<String>()
        val left = ArrayList<String>()
        fun go(id: String, at: String, deep: Int) {
            val inside = ArrayList<Pair<String, String>>()
            var any = false
            try {
                r.query(
                        DocumentsContract.buildChildDocumentsUriUsingTree(tree, id),
                        arrayOf(
                            Document.COLUMN_DOCUMENT_ID,
                            Document.COLUMN_DISPLAY_NAME,
                            Document.COLUMN_MIME_TYPE,
                            Document.COLUMN_SIZE,
                            Document.COLUMN_LAST_MODIFIED,
                        ),
                        null,
                        null,
                        null,
                    )
                    ?.use { q ->
                        while (q.moveToNext()) {
                            any = true
                            val n = at + "/" + (q.getString(1) ?: "file")
                            val u = DocumentsContract.buildDocumentUriUsingTree(tree, q.getString(0))
                            if (q.getString(2) == Document.MIME_TYPE_DIR) inside += q.getString(0) to n
                            else if (q.isNull(3)) left += n
                            else
                                items +=
                                    Item(n, q.getLong(3), q.getLong(4)) {
                                        r.openInputStream(u) ?: throw Refused("The phone can't open $n")
                                    }
                        }
                    }
                    ?: run {
                        left += at
                        return
                    }
            } catch (_: Exception) {
                left += at
                return
            }
            if (items.size > 100_000) throw Refused("more than 100,000 files at once")
            if (!any && empty.size < 5000) empty += at
            if (deep < 40) for ((i, n) in inside) go(i, n, deep + 1) else inside.forEach { left += it.second }
        }
        go(DocumentsContract.getTreeDocumentId(tree), title(tree), 0)
        return Load(items, empty, left)
    }

    private fun title(u: Uri) =
        try {
            c.contentResolver.query(root(u), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
            ?: DocumentsContract.getTreeDocumentId(u)
                .trimEnd('/')
                .substringAfterLast('/')
                .substringAfterLast(':')
                .ifEmpty { "Folder" }

    /** The folder at [path] in there, made where it's missing. */
    fun make(tree: Uri, path: String): Uri {
        var dir = root(tree)
        for (d in path.split('/').filter { it.isNotEmpty() }) dir =
            child(tree, dir, d)
                ?: DocumentsContract.createDocument(c.contentResolver, dir, Document.MIME_TYPE_DIR, d)
                ?: throw Refused("The phone couldn't make the folder $d")
        return dir
    }

    /** One file in such a folder. It carries another ending until it is whole. */
    fun open(tree: Uri, path: String, size: Long, key: String): Slot {
        val r = c.contentResolver
        val name = path.substringAfterLast('/')
        if (TIDY.add(tree)) tidy(tree)
        val dir = make(tree, path.substringBeforeLast('/', ""))
        val kept =
            PART[key]?.takeIf {
                try {
                    r.openFileDescriptor(it, "rw")?.use { true } ?: false
                } catch (_: Exception) {
                    false
                }
            }
        val u =
            kept
                ?: DocumentsContract.createDocument(r, dir, "application/octet-stream", "$name.linkwand-part")?.also {
                    PART[key] = it
                }
                ?: throw Refused("The phone couldn't make $name")
        val fd: ParcelFileDescriptor = r.openFileDescriptor(u, "rw") ?: throw Refused("The phone couldn't make $name")
        val had =
            fd.statSize.coerceAtLeast(0).let {
                if (it > size) {
                    android.system.Os.ftruncate(fd.fileDescriptor, 0)
                    0
                } else it
            }
        if (had > 0) android.system.Os.lseek(fd.fileDescriptor, had, android.system.OsConstants.SEEK_SET)
        return object : Slot {
            override val have = had
            private val out = FileOutputStream(fd.fileDescriptor)

            override fun old(): InputStream = r.openInputStream(u)!!

            override fun add(b: ByteArray, n: Int) = out.write(b, 0, n)

            override fun keep(): String {
                out.flush()
                fd.close()
                PART.remove(key)
                return (named(tree, dir, u, name) ?: throw Refused("The phone couldn't save $name")).toString()
            }

            override fun drop() {
                fd.close()
                PART.remove(key)
                try {
                    DocumentsContract.deleteDocument(r, u)
                } catch (_: Exception) {}
            }

            override fun close() {
                fd.close()
            }
        }
    }

    /** Halves from another day, when the app was ended in the middle. Nothing goes on with those. */
    private fun tidy(tree: Uri) =
        try {
            val old = ArrayList<Uri>()
            c.contentResolver
                .query(
                    DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)),
                    arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_LAST_MODIFIED),
                    null,
                    null,
                    null,
                )
                ?.use { q ->
                    while (q.moveToNext()) if (
                        q.getString(1).orEmpty().endsWith(".linkwand-part") &&
                            q.getLong(2) in 1..System.currentTimeMillis() - 86_400_000
                    )
                        old += DocumentsContract.buildDocumentUriUsingTree(tree, q.getString(0))
                }
            old.forEach { DocumentsContract.deleteDocument(c.contentResolver, it) }
        } catch (_: Exception) {}

    /**
     * Gives the finished file its real name. When there is one like it already, it gets a number, never the other's
     * place.
     */
    private fun named(tree: Uri, dir: Uri, u: Uri, name: String): Uri? {
        val stem = name.substringBeforeLast('.', name)
        val end = if ('.' in name) "." + name.substringAfterLast('.') else ""
        for (n in 1..500) {
            val x = if (n == 1) name else "$stem ($n)$end"
            if (child(tree, dir, x) == null)
                return try {
                    DocumentsContract.renameDocument(c.contentResolver, u, x) ?: u
                } catch (e: Exception) {
                    if (e is java.io.FileNotFoundException || n == 500) null else continue
                }
        }
        return null
    }

    private fun child(tree: Uri, dir: Uri, name: String): Uri? =
        c.contentResolver
            .query(
                DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(dir)),
                arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )
            ?.use { q ->
                while (q.moveToNext()) if (q.getString(1).equals(name, true))
                    return DocumentsContract.buildDocumentUriUsingTree(tree, q.getString(0))
                null
            }

    companion object {
        const val FILES = "to.files"
        const val PHOTOS = "to.photos"
        const val BOTH = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        private val TIDY: MutableSet<Uri> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        private val PART = java.util.concurrent.ConcurrentHashMap<String, Uri>()
    }
}
