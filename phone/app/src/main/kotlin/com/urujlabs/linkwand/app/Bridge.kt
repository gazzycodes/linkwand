package com.urujlabs.linkwand.app

import android.app.*
import android.content.*
import android.net.*
import android.os.*
import com.urujlabs.linkwand.link.*

/**
 * The door for the user's own keyboard. A keyboard sees every copy, and has no internet of its own, so it hands the
 * text over here. Only that keyboard gets in: its package and its signing key are both checked. It can hand over text
 * and ask whether a PC is there, nothing more.
 */
class Bridge : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val c = context!!
        val s = LinkWand.of(c)
        val who = callingPackage
        if (who == null || !trusted(c, who) || !s.store.on("bridge")) throw SecurityException("not for this app")
        return Bundle().apply {
            when (method) {
                "copied" -> {
                    val t = extras?.getString("text").orEmpty()
                    putBoolean("sent", t.isNotEmpty() && s.sendText(t, false))
                }
                "there" -> putBoolean("there", s.link.now != null).also { putString("name", s.link.now?.name) }
            }
        }
    }

    private fun trusted(c: Context, p: String): Boolean =
        p in KEYBOARDS &&
            try {
                c.packageManager.hasSigningCertificate(
                    p,
                    Id.unhex(KEYBOARDS.getValue(p)),
                    android.content.pm.PackageManager.CERT_INPUT_SHA256,
                )
            } catch (_: Exception) {
                false
            }

    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null

    override fun getType(u: Uri): String? = null

    override fun insert(u: Uri, v: ContentValues?): Uri? = null

    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0

    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    /** The same keyboard under its present name and its next one, both signed with the same key. */
    companion object {
        private const val KEY = "f566d9ccf9455750c091c8b5efadc637a913dacc524d7cf9c84ca1acc1207859"
        val KEYBOARDS = mapOf("com.uruj.keyboard" to KEY, "com.urujlabs.thumbolt" to KEY)
    }
}
