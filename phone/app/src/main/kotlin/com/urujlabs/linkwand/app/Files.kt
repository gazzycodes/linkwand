package com.urujlabs.linkwand.app

import android.app.*
import android.content.*
import android.net.*
import android.os.*
import com.urujlabs.linkwand.link.*
import java.io.File

/** Lets other apps read one file from this app's cache: a picture copied on the PC, a grabbed window. Nothing else. */
class Files : ContentProvider() {
    override fun onCreate() = true

    private fun file(u: Uri): File {
        val f = File(context!!.cacheDir, u.path!!.trimStart('/')).canonicalFile
        if (!f.path.startsWith(File(context!!.cacheDir, "clip").canonicalPath + "/")) throw SecurityException()
        return f
    }

    override fun openFile(u: Uri, m: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(u), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun getType(u: Uri) = Things.mime(u.path!!)

    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): android.database.Cursor {
        val f = file(u)
        val k = (p ?: arrayOf("_display_name", "_size")).filter { it == "_display_name" || it == "_size" }
        return android.database.MatrixCursor(k.toTypedArray()).apply {
            addRow(k.map { if (it == "_size") f.length() else f.name })
        }
    }

    override fun insert(u: Uri, v: ContentValues?): Uri? = null

    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0

    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object {
        fun uri(c: Context, f: File): Uri =
            Uri.parse("content://${c.packageName}.files/clip/${Uri.encode(f.name)}?${f.lastModified()}")
    }
}
