package com.urujlabs.linkwand

import android.Manifest
import com.urujlabs.linkwand.link.obj
import com.urujlabs.linkwand.ui.*
import org.json.JSONObject
import org.junit.*
import org.robolectric.annotation.Config

/** The first start: what the app asks for, on every brand of phone. */
class SetupScreensTest : Screens() {
    /** The setup after pairing: one question at a time, each can be skipped, and what is on never shows up. */
    @Test
    fun setup() {
        // This stand-in for Android allows some things from the start.
        org.robolectric.Shadows.shadowOf(Rig.app.getSystemService(android.app.AppOpsManager::class.java))
            .setMode(
                "android:manage_external_storage",
                android.os.Process.myUid(),
                Rig.app.packageName,
                android.app.AppOpsManager.MODE_ERRORED,
            )
        org.robolectric.Shadows.shadowOf(Rig.app.packageManager)
            .setSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY, true)
        org.robolectric.Shadows.shadowOf(Rig.app.getSystemService(android.app.NotificationManager::class.java))
            .setNotificationsEnabled(false)
        val a = Rig.open()
        Rig.pair()
        a.back()
        val s = Rig.s
        shot(a, "60-home-missing")
        fun has(t: String) =
            Rig.all(a.window.decorView).any { (it as? android.widget.TextView)?.text?.contains(t) == true }
        Rig.yes("the first screen says what is off", has("things are still off"))
        tap(a, "Set up")
        for (n in
            listOf(
                "Photos and videos",
                "All files",
                "LinkWand's own notifications",
                "Notifications on your PC",
                "Camera",
                "Stay awake for your PC",
            )) {
            Rig.yes(
                "asks: $n",
                has(n),
                Rig.all(a.window.decorView).mapNotNull { (it as? android.widget.TextView)?.text }.take(4),
            )
            shot(a, "61-ask-" + n.substringBefore(' ').lowercase())
            tap(a, "Not now")
        }
        Rig.yes("ends with what is on and off", has("Ready to use"))
        shot(a, "62-end")
        tap(a, "Done")
        Rig.yes("skipped things aren't asked again", !has("still off"))
        a.open(SettingsPage(a))
        shot(a, "63-settings-off")
        Rig.yes("Settings still show them", has("The PC can't show your photos") && has("Allow"))
        a.back()
        Rig.yes(
            "the PC knows",
            Rig.until {
                Rig.state().getJSONArray("phones").getJSONObject(0).optJSONObject("may")?.optString("photos") == "no"
            },
            Rig.state().getJSONArray("phones"),
        )
        val r = Rig.ui("ask", "q" to obj("t" to "please", "what" to "photos")) as org.json.JSONObject
        Rig.yes(
            "asked from the PC, it comes up here",
            r.optString("how") == "shown" && Rig.until { a.now is SetupPage && has("asks for this") },
            r,
        )
        shot(a, "64-asked")
        org.robolectric.Shadows.shadowOf(Rig.app)
            .grantPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        s.news()
        Rig.yes(
            "allowed: the PC hears it at once",
            Rig.until {
                Rig.state().getJSONArray("phones").getJSONObject(0).optJSONObject("may")?.optString("photos") == "yes"
            },
        )
        a.now!!.show()
        Rig.idle(200)
        shot(a, "65-thanks")
        a.back()
        a.open(GuidePage(a))
        shot(a, "66-guide")
        tap(a, "Connected")
        Rig.idle(600)
        shot(a, "67-guide-connected")
        Rig.shoot(
            Rig.all(a.now!!.view)
                .first { it is android.widget.ScrollView }
                .let { (it as android.view.ViewGroup).getChildAt(0) },
            "68-guide-all",
            h = 0,
        )
    }

    /** Brands with a switch of their own: words for everyone, and a page only where the phone has one. */
    @Test
    fun brands() {
        org.robolectric.shadows.ShadowBuild.setManufacturer("Xiaomi")
        org.robolectric.shadows.ShadowBuild.setBrand("Redmi")
        val a = Rig.open()
        Rig.pair()
        a.back()
        val b = Rig.s.allow.brand
        Rig.yes("the brand is known", b?.name?.startsWith("Xiaomi") == true, b?.name)
        Rig.yes("no page of its own here, so none is offered", b?.page(a) == null)
        a.open(SetupPage(a, com.urujlabs.linkwand.app.Need.BRAND))
        shot(a, "70-brand")
        a.back()
        val pm = org.robolectric.Shadows.shadowOf(a.packageManager)
        val c =
            android.content.ComponentName(
                "com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity",
            )
        pm.addActivityIfNotPresent(c)
        val i = pm.addActivityIfNotPresent(c)
        i.exported = false
        pm.addOrUpdateActivity(i)
        Rig.yes("a page that lets nobody in isn't offered", b!!.page(a) == null)
        i.exported = true
        i.permission = "maker.ONLY"
        pm.addOrUpdateActivity(i)
        Rig.yes("nor one behind the maker's own permission", b.page(a) == null)
        i.permission = null
        pm.addOrUpdateActivity(i)
        Rig.yes("an open one is", b.page(a)?.component == c)
        for ((m, n) in
            listOf(
                "samsung" to "Samsung",
                "OPPO" to "OPPO",
                "realme" to "OPPO",
                "OnePlus" to "OPPO",
                "vivo" to "vivo",
                "HONOR" to "Huawei",
                "TECNO" to "Tecno",
            )) Rig.yes("known: $m", com.urujlabs.linkwand.app.Brand.of(m, "")?.name?.startsWith(n) == true)
        for (m in listOf("motorola", "Google", "Nothing", "HMD Global")) Rig.yes(
            "no extra step: $m",
            com.urujlabs.linkwand.app.Brand.of(m, m) == null,
        )
        a.open(SettingsPage(a))
        shot(a, "71-settings-brand")
        a.back()
        a.open(GuidePage(a, "Connected"))
        Rig.idle(300)
        shot(a, "72-guide-brand")
        org.robolectric.shadows.ShadowBuild.reset()
    }

    /** The setup, Settings and the guide where room is short, and in daylight colors. */
    private fun again(n: String, theme: String = "moss") {
        val a = Rig.open()
        Rig.s.store.set("theme", theme)
        a.repaint()
        Rig.pair()
        a.back()
        org.robolectric.shadows.ShadowBuild.setBrand("Redmi")
        for (k in
            listOf(
                com.urujlabs.linkwand.app.Need.BACK,
                com.urujlabs.linkwand.app.Need.BRAND,
                com.urujlabs.linkwand.app.Need.PHOTOS,
            )) {
            a.open(SetupPage(a, k))
            shot(a, "$n-setup-${k.name.lowercase()}")
            a.back()
        }
        a.open(SettingsPage(a))
        shot(a, "$n-settings")
        a.back()
        a.open(GuidePage(a))
        shot(a, "$n-guide")
        a.back()
        org.robolectric.shadows.ShadowBuild.reset()
    }

    @Test @Config(qualifiers = "w360dp-h640dp-320dpi", fontScale = 1.3f) fun smallSetup() = again("80-small")

    @Test @Config(qualifiers = "w873dp-h393dp-land-440dpi") fun sideSetup() = again("81-side")

    @Test
    fun daySetup() {
        again("82-day", "paper")
        Rig.s.store.set("theme", "moss")
    }
}
