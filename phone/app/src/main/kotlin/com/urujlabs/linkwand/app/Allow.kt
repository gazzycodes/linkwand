package com.urujlabs.linkwand.app

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import org.json.JSONObject

/** What the owner of the phone may allow, in the order it is asked. The PC knows them by [key]. */
enum class Need(val key: String, val icon: String, val title: String, val why: String, val off: String) {
    PHOTOS(
        "photos",
        "images",
        "Photos and videos",
        "So you can see this phone's photos on the PC and save the ones you want there.",
        "The PC can't show your photos",
    ),
    FILES(
        "files",
        "folder",
        "All files",
        "So the PC can open the folders on this phone, like Downloads and Documents. Android asks for this on a " +
            "page of its own.",
        "The PC can't open your folders",
    ),
    NOTES(
        "notes",
        "bell-ring",
        "LinkWand's own notifications",
        "So you hear when a file arrives, and see from the shade that LinkWand is connected. Nothing else, and no ads.",
        "You aren't told when files arrive",
    ),
    NOTICES(
        "notices",
        "message-square",
        "Notifications on your PC",
        "So messages and other notifications show up on your PC, and you can answer them there. They go straight " +
            "to your PC, encrypted, and are never saved. You choose which apps in Settings.",
        "Notifications stay on this phone",
    ),
    CAMERA(
        "camera",
        "camera",
        "Camera",
        "So this phone can read the pairing code and, with Point to grab, see which window you aim at, and be " +
            "your webcam when you go live. Pictures are looked at on the phone and never stored.",
        "No webcam, and Point to grab works with a picture only",
    ),
    MIC(
        "microphone",
        "mic",
        "Microphone",
        "Only for using this phone as your PC's microphone. It stays off until you switch it on while the webcam " +
            "is live, and it's never recorded.",
        "This phone can't be the PC's microphone",
    ),
    BACK(
        "background",
        "battery-charging",
        "Stay awake for your PC",
        "So copies and files still arrive while the app is closed. Android calls it unrestricted battery use. " +
            "LinkWand sleeps until something happens, so it takes very little.",
        "Android may cut the link while the app is closed",
    ),
    BRAND("brand", "shield-check", "One more step on this phone", "", "This phone may close LinkWand");

    companion object {
        fun of(k: String) = entries.firstOrNull { it.key == k }
    }
}

enum class Is {
    ON,
    SOME,
    OFF,
}

/**
 * Looks up what is allowed right now. Always asks Android, because it can be changed in the phone's settings at any
 * time.
 */
class Allow(private val c: Context, private val things: Things, private val store: Store) {
    val brand = Brand.here(c)

    /** What this phone has to ask for at all. */
    val all: List<Need>
        get() =
            Need.entries.filter {
                when (it) {
                    // Up to Android 10 photos and files are one question.
                    Need.FILES -> Build.VERSION.SDK_INT >= 30
                    Need.CAMERA -> c.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
                    Need.MIC -> c.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
                    Need.BRAND -> brand != null
                    else -> true
                }
            }

    fun state(n: Need): Is =
        when (n) {
            Need.PHOTOS -> if (!things.photos) Is.OFF else if (things.somePhotos) Is.SOME else Is.ON
            Need.FILES -> yes(things.allFiles)
            Need.NOTES -> yes(c.getSystemService(NotificationManager::class.java).areNotificationsEnabled())
            Need.NOTICES ->
                yes(
                    c.getSystemService(NotificationManager::class.java)
                        .isNotificationListenerAccessGranted(Ears.name(c))
                )
            Need.CAMERA -> yes(c.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
            Need.MIC ->
                yes(c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            Need.BACK -> yes(c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName))
            // Android has no way to read a maker's own switch, so this is what the user said.
            Need.BRAND -> yes(store.on("brand.done"))
        }

    private fun yes(b: Boolean) = if (b) Is.ON else Is.OFF

    /** What is missing. The microphone doesn't count: nothing needs it until someone wants to use it. */
    fun off() = all.filter { it != Need.MIC && state(it) == Is.OFF }

    private fun skipped() = store.word("skipped").split(',').toSet()

    /** Off, and the user hasn't said "not now" to it yet. */
    fun open() = skipped().let { s -> off().filter { it.key !in s } }

    fun skip(n: Need) = store.set("skipped", (skipped() + n.key).filter { it.isNotEmpty() }.joinToString(","))

    /** Something switched on and later taken away again is worth a new word. */
    fun tidy() {
        val off = off().map { it.key }
        val s = skipped().filter { it in off }
        if (s.toSet() != skipped()) store.set("skipped", s.joinToString(","))
    }

    fun permissions(n: Need): Array<String> =
        when {
            n == Need.PHOTOS -> things.photoPermissions()
            n == Need.CAMERA -> arrayOf(Manifest.permission.CAMERA)
            n == Need.MIC -> arrayOf(Manifest.permission.RECORD_AUDIO)
            n == Need.NOTES && Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.POST_NOTIFICATIONS)
            else -> emptyArray()
        }

    /**
     * Since Android 13 an app that came as a file, and not from a store, first has to be let in to pages like
     * Notification access. Android says how the app came. Where it doesn't, the steps are shown too, because then
     * nobody can know.
     */
    val shielded: Boolean
        get() =
            Build.VERSION.SDK_INT >= 33 &&
                try {
                    c.packageManager.getInstallSourceInfo(c.packageName).packageSource !=
                        android.content.pm.PackageInstaller.PACKAGE_SOURCE_STORE
                } catch (_: Exception) {
                    true
                }

    /** The page of this app in the phone's settings. */
    val own: Intent
        get() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))

    /** Told to the PC, so its pages say the right thing. */
    fun told() =
        JSONObject().apply {
            for (n in all) if (n != Need.BRAND && n != Need.MIC)
                put(
                    n.key,
                    when (state(n)) {
                        Is.ON -> "yes"
                        Is.SOME -> "some"
                        Is.OFF -> "no"
                    },
                )
        }

    /** Android's own pages, the best one first. Not every phone has every page. */
    fun pages(n: Need): List<Intent> {
        val me = Uri.parse("package:${c.packageName}")
        val app = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, me)
        return when (n) {
            Need.FILES ->
                if (Build.VERSION.SDK_INT >= 30)
                    listOf(
                        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, me),
                        Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                        app,
                    )
                else listOf(app)
            Need.NOTES ->
                listOf(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName),
                    app,
                )
            Need.NOTICES ->
                listOfNotNull(
                    if (Build.VERSION.SDK_INT >= 30)
                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                            .putExtra(
                                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                                Ears.name(c).flattenToString(),
                            )
                    else null,
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                )
            Need.BACK ->
                listOf(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, me),
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                    app,
                )
            Need.BRAND -> listOfNotNull(brand?.page(c)) + app
            else -> listOf(app)
        }
    }
}

/**
 * Makers who close apps on their own, on top of what Android does. [steps] are in words, because menus differ between
 * versions; [pages] are the makers' own screens, opened only when this phone has one that lets others in.
 */
class Brand(
    val name: String,
    private val makers: List<String>,
    val steps: List<String>,
    private val pages: List<Pair<String, String>> = emptyList(),
) {
    fun page(c: Context): Intent? = pages.firstNotNullOfOrNull { (p, k) ->
        val i = Intent().setComponent(ComponentName(p, k))
        val a = c.packageManager.resolveActivity(i, 0)?.activityInfo
        i.takeIf {
            a != null &&
                a.exported &&
                a.isEnabled &&
                a.applicationInfo.enabled &&
                (a.permission == null || c.checkSelfPermission(a.permission) == PackageManager.PERMISSION_GRANTED)
        }
    }

    companion object {
        private const val LOCK = "Open the list of recent apps, hold LinkWand and tap the lock, if there is one."
        val ALL =
            listOf(
                Brand(
                    "Xiaomi, Redmi and POCO",
                    listOf("xiaomi", "redmi", "poco", "blackshark"),
                    listOf(
                        "In Settings open Apps, then Permissions, then Background autostart, and switch LinkWand " +
                            "on. On older phones: Security app, Permissions, Autostart.",
                        "In Settings open Apps, Manage apps, LinkWand, then Battery saver, and choose No restrictions.",
                        LOCK,
                    ),
                    listOf("com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                ),
                Brand(
                    "Samsung",
                    listOf("samsung"),
                    listOf(
                        "In Settings open Battery (on some phones Device care, then Battery), then Background " +
                            "usage limits.",
                        "Open Never sleeping apps (or Never auto sleeping apps), tap the plus and add LinkWand.",
                    ),
                    listOf(
                        "com.samsung.android.lool" to "com.samsung.android.sm.battery.ui.BatteryActivity",
                        "com.samsung.android.lool" to "com.samsung.android.sm.ui.battery.BatteryActivity",
                    ),
                ),
                Brand(
                    "OPPO, realme and OnePlus",
                    listOf("oppo", "realme", "oneplus"),
                    listOf(
                        "In Settings open Apps, then Auto launch, and switch LinkWand on.",
                        "In Settings open Apps, App management, LinkWand, then Battery usage, and allow " +
                            "background activity.",
                        LOCK,
                    ),
                    listOf(
                        "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
                        "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
                        "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
                        "com.oneplus.security" to "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity",
                    ),
                ),
                Brand(
                    "vivo and iQOO",
                    listOf("vivo", "iqoo"),
                    listOf(
                        "In Settings open Apps (on some phones More settings, then Applications), then " +
                            "Autostart, and switch LinkWand on.",
                        "In Settings open Battery, then Background power consumption management, and allow LinkWand.",
                    ),
                    listOf(
                        "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
                        "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager",
                        "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
                    ),
                ),
                Brand(
                    "Huawei and Honor",
                    listOf("huawei", "honor", "hihonor"),
                    listOf(
                        "In Settings search for App launch and open it.",
                        "Find LinkWand, switch Manage automatically off, and leave Auto-launch, Secondary launch " +
                            "and Run in background on.",
                        LOCK,
                    ),
                    listOf(
                        "com.huawei.systemmanager" to
                            "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                        "com.huawei.systemmanager" to
                            "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
                        "com.huawei.systemmanager" to "com.huawei.systemmanager.optimize.process.ProtectActivity",
                        "com.hihonor.systemmanager" to
                            "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                    ),
                ),
                Brand(
                    "Tecno, Infinix and itel",
                    listOf("tecno", "infinix", "itel", "transsion"),
                    listOf(
                        "In Settings search for Auto-start management and switch LinkWand on.",
                        "In Settings open Apps, LinkWand, then Battery, and choose Unrestricted.",
                        LOCK,
                    ),
                ),
                Brand(
                    "ASUS",
                    listOf("asus"),
                    listOf("In Settings open Battery, then Auto-start Manager, and allow LinkWand."),
                    listOf(
                        "com.asus.mobilemanager" to "com.asus.mobilemanager.autostart.AutoStartActivity",
                        "com.asus.mobilemanager" to "com.asus.mobilemanager.MainActivity",
                    ),
                ),
                Brand(
                    "Meizu",
                    listOf("meizu"),
                    listOf("In the Security app open Permissions, then Background management, and allow LinkWand."),
                ),
                Brand(
                    "LeEco",
                    listOf("letv", "leeco", "lemobile"),
                    listOf("In the phone's manager app open Auto-launch and allow LinkWand."),
                    listOf("com.letv.android.letvsafe" to "com.letv.android.letvsafe.AutobootManageActivity"),
                ),
                Brand(
                    "ZTE and nubia",
                    listOf("zte", "nubia"),
                    listOf(
                        "In Settings open Battery, then App management, switch AI control off for LinkWand and " +
                            "allow it to work in the background."
                    ),
                ),
                Brand(
                    "Sony",
                    listOf("sony"),
                    listOf(
                        "In Settings open Battery and leave STAMINA mode off, or add LinkWand to the apps it " +
                            "leaves alone."
                    ),
                ),
            )

        /** Phones that do what Android says need no more than the battery question. */
        const val OTHERS =
            "Google Pixel, Motorola, Nokia, Nothing and others: the battery question in Settings is enough. If " +
                "the link still drops, open the phone's settings for LinkWand, then its battery usage, and choose " +
                "Unrestricted."

        fun of(maker: String, brand: String) = ALL.firstOrNull { b ->
            b.makers.any { it == maker.lowercase() || it == brand.lowercase() }
        }

        fun here(c: Context) = c.packageName.let { of(Build.MANUFACTURER, Build.BRAND) }
    }
}
