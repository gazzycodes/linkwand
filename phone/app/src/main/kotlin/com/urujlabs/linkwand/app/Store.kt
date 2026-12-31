package com.urujlabs.linkwand.app

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.urujlabs.linkwand.core.Act
import com.urujlabs.linkwand.link.Pc
import com.urujlabs.linkwand.link.Share
import com.urujlabs.linkwand.link.obj
import java.math.BigInteger
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager
import javax.security.auth.x500.X500Principal
import org.json.JSONArray

/** Settings and paired PCs. Names are short because they are written out in one place, the settings page. */
class Store(c: Context) {
    val p: SharedPreferences = c.getSharedPreferences("linkwand", Context.MODE_PRIVATE)

    fun on(k: String) = p.getBoolean(k, DEFAULTS[k] as? Boolean ?: false)

    fun num(k: String) = p.getFloat(k, DEFAULTS[k] as? Float ?: 1f)

    fun word(k: String): String = p.getString(k, DEFAULTS[k] as? String ?: "")!!

    fun set(k: String, v: Any) =
        p.edit()
            .apply {
                when (v) {
                    is Boolean -> putBoolean(k, v)
                    is Float -> putFloat(k, v)
                    is String -> putString(k, v)
                }
            }
            .apply()

    fun pcs(): List<Pc> =
        try {
            JSONArray(p.getString("pcs", "[]")).let { a ->
                (0 until a.length()).map {
                    a.getJSONObject(it).let { j ->
                        val pc = Pc.of(j)
                        /* From before both devices shared the switches. */ if (
                            j.has("share") || p.getBoolean("clip.in", true)
                        )
                            pc
                        else pc.copy(share = Share(toPhone = false))
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }

    fun save(l: List<Pc>) = p.edit().putString("pcs", JSONArray(l.map { it.json() }).toString()).apply()

    /** The user's own buttons: for one app on the PC, or for "all". */
    fun acts(app: String): List<Act>? =
        try {
            p.getString("acts.$app", null)
                ?.let { JSONArray(it) }
                ?.let { a ->
                    (0 until a.length()).map {
                        a.getJSONObject(it).let { j ->
                            Act(j.optString("n"), j.optString("k"), j.optString("t"), j.optString("i"))
                        }
                    }
                }
        } catch (_: Exception) {
            null
        }

    fun acts(app: String, l: List<Act>?) {
        if (l == null) p.edit().remove("acts.$app").apply()
        else
            p.edit()
                .putString(
                    "acts.$app",
                    JSONArray(l.map { obj("n" to it.name, "k" to it.keys, "t" to it.text, "i" to it.icon) }).toString(),
                )
                .apply()
    }

    companion object {
        val DEFAULTS: Map<String, Any> =
            mapOf(
                "stay" to true,
                "boot" to true,
                "clip.open" to true,
                "clip.pics" to true,
                "auto" to true,
                "auto.aim" to true,
                "tap" to true,
                "natural" to true,
                "three" to true,
                "pinch" to true,
                "haptic" to true,
                "awake" to true,
                "speed" to 1f,
                "tilt" to 1f,
                "scroll" to 1f,
                "boost" to 1f,
                "steady" to 0f,
                "tap.ms" to 220f,
                "still" to com.urujlabs.linkwand.core.Tilt.STILL,
                "calm" to 0f,
                "aim.pull" to com.urujlabs.linkwand.core.Knob.PULL.usual,
                "aim.calm" to com.urujlabs.linkwand.core.Knob.SHAKE.usual,
                "theme" to "moss",
                "fx" to "full",
                "photos.here" to true,
                "bridge" to true,
                "seen" to false,
                "old.kept" to false,
                "cam.ask" to true,
                "notices" to true,
                "notices.silent" to true,
                "notices.codes" to true,
                "notices.only" to false,
                "cam.calm" to true,
            )
    }
}

/** This phone's own key. It is made inside Android's key store and can't be copied out of it, not even by this app. */
class Identity {
    private val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    val cert: X509Certificate = run {
        if (!store.containsAlias(NAME)) make()
        store.getCertificate(NAME) as X509Certificate
    }
    private val key
        get() = store.getKey(NAME, null) as PrivateKey

    private fun make() =
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
            .apply {
                initialize(
                    KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setDigests(
                            KeyProperties.DIGEST_NONE,
                            KeyProperties.DIGEST_SHA256,
                            KeyProperties.DIGEST_SHA384,
                            KeyProperties.DIGEST_SHA512,
                        )
                        .setCertificateSubject(X500Principal("CN=linkwand"))
                        .setCertificateSerialNumber(BigInteger.ONE)
                        .setCertificateNotBefore(Date(1577836800000))
                        .setCertificateNotAfter(Date(4070908800000))
                        .build()
                )
            }
            .generateKeyPair()

    val keys: Array<KeyManager> =
        arrayOf(
            object : X509ExtendedKeyManager() {
                override fun chooseClientAlias(t: Array<String>, i: Array<Principal>?, s: Socket?) = NAME

                override fun chooseEngineClientAlias(t: Array<String>, i: Array<Principal>?, e: SSLEngine?) = NAME

                override fun getClientAliases(t: String, i: Array<Principal>?) = arrayOf(NAME)

                override fun getCertificateChain(a: String) = arrayOf(cert)

                override fun getPrivateKey(a: String) = key

                override fun getServerAliases(t: String, i: Array<Principal>?): Array<String>? = null

                override fun chooseServerAlias(t: String, i: Array<Principal>?, s: Socket?): String? = null
            }
        )

    private companion object {
        const val NAME = "linkwand"
    }
}
