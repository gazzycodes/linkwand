package com.urujlabs.linkwand.ui

import android.os.Build
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import com.urujlabs.linkwand.app.Brand

/**
 * Everything the app does, in plain words. The row at the top jumps to a part, and many cards open what they talk
 * about.
 */
class GuidePage(a: MainActivity, private val first: String = "") : Page(a) {
    private class Tip(
        val icon: String,
        val title: String,
        val text: String,
        val go: Pair<String, (MainActivity) -> Unit>? = null,
        val steps: List<String> = emptyList(),
    )

    private fun settings(t: String = "Open Settings"): Pair<String, (MainActivity) -> Unit> =
        t to { it.open(SettingsPage(it)) }

    private fun page(t: String, p: (MainActivity) -> Page): Pair<String, (MainActivity) -> Unit> =
        t to { if (it.s.pcs().isEmpty()) it.toast("Pair a PC first") else it.open(p(it)) }

    private val parts: List<Pair<String, List<Tip>>> =
        listOf(
            "Start" to
                listOf(
                    Tip(
                        "qr-code",
                        "Pair with your PC",
                        "Both have to be on the same Wi-Fi. You do this once.",
                        "Scan a code" to { it.open(PairPage(it)) },
                        listOf(
                            "Open LinkWand on the PC. Its first page shows a code.",
                            "Here, tap Scan the code and point the camera at it.",
                            "Say yes on the PC.",
                        ),
                    ),
                    Tip(
                        "house",
                        "The first page",
                        "Four big buttons open the trackpad, the remote, Point to grab and your PC's files. " +
                            "Below them are the webcam, the clipboard's two switches, Send files, Send a folder and " +
                            "Copy to PC, and at the end what moved lately. When a permission is still missing, a " +
                            "card near the top says so.",
                    ),
                    Tip(
                        "monitor",
                        "More than one PC or phone",
                        "Pair each of them the same way. In Settings, Pair another PC; on the PC, Settings, Show code.",
                        settings(),
                    ),
                ),
            "Permissions" to
                listOf(
                    Tip(
                        "shield-check",
                        "You decide what the PC sees",
                        "Photos, files, LinkWand's own notifications, showing notifications on the PC, camera " +
                            "and running in the background are asked one at a time after pairing. You can say no to " +
                            "each, and everything else keeps working. Settings shows what is on and what is off, " +
                            "with a button beside it.",
                        settings("See what is on"),
                    ),
                    Tip(
                        "bell-ring",
                        "When the PC asks",
                        "If something is off, the PC shows a button, Ask on the phone. The question comes up " +
                            "here, and only you can answer it. Once you allow it, the page on the PC fills by itself.",
                    ),
                    Tip(
                        "images",
                        "Only some photos",
                        "Android can share just the photos you pick. The PC then shows those. To add more, tap " +
                            "Change beside Photos and videos in Settings.",
                    ),
                    Tip(
                        "lock",
                        "Taking it back",
                        "Open the phone's own settings, Apps, LinkWand, Permissions. All files and Notification " +
                            "access have pages of their own there. The PC notices at once.",
                    ),
                ),
            "Clipboard" to
                listOf(
                    Tip(
                        "clipboard",
                        "Copy on the PC, paste here",
                        "What you copy on the PC is on this phone a moment later: text, pictures, and an offer " +
                            "to fetch copied files.",
                    ),
                    Tip(
                        "clipboard-copy",
                        "Copy here, paste on the PC",
                        "Android wants one tap for this. Use Copy to PC on the first page, the Copy to PC button " +
                            "in Quick Settings, Send to PC in the menu over selected text, or just open LinkWand. " +
                            "With the Keyboard app by the same maker it goes by itself.",
                    ),
                    Tip(
                        "arrow-left-right",
                        "On and off, each way",
                        "Two switches on the first page: copies to the PC, and copies from it. The PC has the " +
                            "same two, and both always show the same. While a way is off nothing is kept for later, " +
                            "and a tap on Copy to PC still sends just that one.",
                    ),
                    Tip(
                        "sliders-horizontal",
                        "Switches in Quick Settings",
                        "Settings, Clipboard, Add puts them there. Then it's one pull down and one tap from any app.",
                        settings(),
                    ),
                    Tip("lock", "Passwords", "What a password manager marks as private is never sent by itself."),
                ),
            "Files" to
                listOf(
                    Tip(
                        "send",
                        "Send something to the PC",
                        "Tap Share in any app and choose LinkWand, or Send files on the first page. Links open " +
                            "on the PC, everything else lands in its Downloads, in the folder From phone, unless " +
                            "another folder was chosen in the PC's Settings.",
                    ),
                    Tip(
                        "folder-up",
                        "Send a whole folder",
                        "Tap Send a folder on the first page and pick one. Everything in it arrives in the same " +
                            "order, folders inside folders and empty ones too. Android asks you to allow that folder " +
                            "first, and it keeps a few of its own closed, like the whole of Downloads. In PC files, " +
                            "plus does the same into the folder you're in. If something can't be read, both devices " +
                            "say its name.",
                    ),
                    Tip(
                        "send",
                        "Drag things onto LinkWand",
                        "With two apps side by side, or on a tablet, hold a photo, a file or marked words in the " +
                            "other app and drag them onto LinkWand. Files go to the PC, into the folder that is open " +
                            "in PC files if there is one. Words are ready to paste there.",
                    ),
                    Tip(
                        "folder",
                        "Look around your PC",
                        "Open PC files, tap a folder, tap files to choose them, then Get. All takes the whole " +
                            "folder's files, and the cross none. You can search, and add, rename or bin things if " +
                            "the PC allows it.",
                        page("Open PC files") { BrowsePage(it) },
                    ),
                    Tip(
                        "images",
                        "Photos on the PC",
                        "On the PC, Browse phone shows this phone's photos by album, only videos or screenshots " +
                            "if you like, in the order you choose, and it goes straight to a month. New photos show " +
                            "up there by themselves.",
                    ),
                    Tip(
                        "download",
                        "Where things land here",
                        "Photos and videos go to your gallery, in an album called LinkWand. Everything else goes " +
                            "to Download, LinkWand. That works without any choice. A transfer that is cut off goes " +
                            "on by itself when the two meet again. What failed or was stopped has Try again.",
                        page("Open transfers") { MovesPage(it) },
                    ),
                    Tip(
                        "folder",
                        "Your own folders",
                        "In Settings, Where things from the PC go, pick one folder for photos and videos and one " +
                            "for everything else, also on a memory card. Android shows its own window for that, so " +
                            "LinkWand needs no permission. Back to the usual place undoes it. In Open PC files the " +
                            "folder button beside Get asks for a folder just this once. If a chosen folder is gone, " +
                            "things go to the usual place and the list says so.",
                        settings(),
                    ),
                ),
            "Notifications" to
                listOf(
                    Tip(
                        "message-square",
                        "Your notifications on the PC",
                        "A message or any other notification on this phone shows up on the PC a moment later, as " +
                            "one of Windows' own, and in LinkWand under Notifications. Android asks you once, on its " +
                            "page Notification access.",
                        page("Open") { NoticesPage(it) },
                    ),
                    Tip(
                        "reply",
                        "Answer from the PC",
                        "Where an app lets you answer from the notification here, you can do it on the PC: type " +
                            "in the pop-up or on LinkWand's page there. The app on this phone sends it, so it comes " +
                            "from you as always. Buttons like Mark as read work too. If it can't be sent, the PC " +
                            "says so and keeps your words.",
                    ),
                    Tip(
                        "layers",
                        "Which apps, and how much",
                        "In Settings, Notifications on the PC, Choose apps, each app has a switch. The button " +
                            "beside it has more: keep its words here, so the PC only says that something came, or no " +
                            "pop-ups. Only some starts with none, and you switch on the ones you want.",
                        page("Choose apps") { AppsPage(it) },
                    ),
                    Tip(
                        "check",
                        "Cleared here, cleared there",
                        "Clear one on either side and it's gone on both. On the PC, Settings has a switch if " +
                            "you'd rather keep them on the phone.",
                    ),
                    Tip(
                        "moon",
                        "Quiet times",
                        "While this phone is on Do not disturb nothing pops up on the PC, it only joins the list " +
                            "there. Windows' own Do not disturb counts as well. While the PC is locked nothing pops " +
                            "up either: once you're back it says how many came.",
                    ),
                    Tip(
                        "lock",
                        "What stays on the phone",
                        "Music, calls, downloads and notes that an app is running. From Android 15 on the phone " +
                            "hides most sign-in codes from other apps, so the PC only says that something came. " +
                            "Nothing of what they say is saved, not here and not on the PC.",
                    ),
                    Tip(
                        "shield-check",
                        "Android says Restricted setting",
                        "Newer ones say App was denied access. Android does that with every app that came as a " +
                            "file and not from a store. You let it in once.",
                        "Set it up" to { it.open(SetupPage(it, com.urujlabs.linkwand.app.Need.NOTICES)) },
                        listOf(
                            "Try to switch LinkWand on under Notification access, and close the message.",
                            "Open the phone's Settings, Apps, LinkWand.",
                            "Tap the three dots at the top, then Allow restricted settings.",
                            "Go back to Notification access and switch it on.",
                        ),
                    ),
                ),
            "Control" to
                listOf(
                    Tip(
                        "touchpad",
                        "Trackpad",
                        "Slide to move, tap to click. Two fingers scroll, or tap for a right click. Pinch to " +
                            "zoom. Tap, then slide right away, to drag. Three fingers: up for all windows, down for " +
                            "the desktop, sideways to switch apps.",
                        page("Open the trackpad") { ControlPage(it, "pad") },
                    ),
                    Tip(
                        "keyboard",
                        "Typing on the PC",
                        "Tap Type, and this phone's keyboard opens. What you type appears on the PC, in any language.",
                    ),
                    Tip(
                        "tv",
                        "Lean back",
                        "Hold the round pad and turn the phone: the pointer follows your hand. Let go and it " +
                            "stays. Tap to click, tap twice to open. To drag, hold Click and turn the phone, or tap " +
                            "the round pad and then hold it. It lights up while something is held, and letting go " +
                            "drops it. Media, volume, lock and sleep are there too.",
                        page("Open the remote") { ControlPage(it, "remote") },
                    ),
                    Tip(
                        "sliders-horizontal",
                        "Your own buttons",
                        "The buttons under the trackpad change with the app in front on the PC. Tap More to see " +
                            "all of them, and Change these buttons there to pick, sort or add your own keys and " +
                            "texts. The first ones in the list are the ones always in view.",
                    ),
                    Tip(
                        "compass",
                        "It follows your hand",
                        "Lay the phone down for the trackpad, pick it up for the remote, raise it to the monitor " +
                            "for the camera. It never switches while you're touching or typing, and it says so when " +
                            "it does: one tap brings you back and turns Auto off. The Auto button does the same, and " +
                            "every mode has its own button.",
                    ),
                    Tip(
                        "sliders-horizontal",
                        "Make it feel right",
                        "Tap Tune on the trackpad, the remote or while you aim. Pick Usual, Exact, Quick or " +
                            "Calm, or move the sliders, and try it on the pad above while you do. Reset takes you " +
                            "back.",
                        page("Tune the trackpad") { ControlPage(it, "pad", true) },
                    ),
                    Tip(
                        "move",
                        "Gestures",
                        "Tap to click and each gesture can be switched off in Settings.",
                        settings(),
                    ),
                ),
            "Grab" to
                listOf(
                    Tip(
                        "scan-line",
                        "Point to grab",
                        "Hold the phone up at the monitor. Small squares appear there. Rest the crosshair on " +
                            "something and its name says what you would get: a link, a file, a page, a folder or the " +
                            "window. Then tap Grab.",
                        page("Try it") { ControlPage(it, "aim") },
                    ),
                    Tip(
                        "crosshair",
                        "It holds on by itself",
                        "The light jumps onto the link, file or window nearest to your aim and stays there while " +
                            "your hand shakes. A light tick says that something new is held, a clear one that it is " +
                            "held firmly. Then tap Grab. Aim somewhere else and it lets go. It finds links in " +
                            "browsers and in other apps that share them, and files in File Explorer and on the " +
                            "desktop. Everywhere else it holds the window, for its words or its picture.",
                        page("Try it") { ControlPage(it, "aim") },
                    ),
                    Tip(
                        "zoom-in",
                        "Things close together",
                        "When Grab can't be sure which one you mean, the picture stands still and comes closer, " +
                            "with a line around everything you can take. Tap the right one, or move the picture with " +
                            "a finger to see more. Close or Back returns to the camera. Zoom in, which shows up " +
                            "where things are packed, does the same, and so does a tap on the camera's picture that " +
                            "covers several things. While the webcam is on you always get the PC's picture, so your " +
                            "call goes on.",
                    ),
                    Tip(
                        "sliders-horizontal",
                        "A stronger pull, or none",
                        "Tap Tune while you aim. Magnetic pull says how far away the light takes hold, all the " +
                            "way down is off. Calm a shaky hand takes out trembling. The ticks follow Feel the taps " +
                            "in Settings.",
                        page("Tune it") { ControlPage(it, "aim", true) },
                    ),
                    Tip(
                        "link",
                        "Links in a page",
                        "Aim at a link and it lights up on the card, with the others close by and the whole page " +
                            "one tap away. On the picture of a video or a product you get the same link as on its " +
                            "title. Open it here or copy it. Nothing opens by itself.",
                        page("Try it") { ControlPage(it, "aim") },
                    ),
                    Tip(
                        "file-text",
                        "The words of a window",
                        "Tap Text on the card. You get what is selected on the PC, or else the words in that " +
                            "window, also from pictures and videos. Copy all of it or hold a word for a part. What " +
                            "is in password fields never comes over, and an app that keeps its window private stays " +
                            "private.",
                    ),
                    Tip(
                        "folder",
                        "In File Explorer",
                        "Aim at a file to get that file, or select several first and aim at the window to get " +
                            "them all. On an empty spot you're offered the whole folder. It's always the tab you see.",
                    ),
                    Tip(
                        "arrow-up",
                        "Throw something back",
                        "Swipe the card at the bottom up, and the photo or file on it lands on the PC: in the " +
                            "folder you aim at, or in the usual one.",
                    ),
                    Tip(
                        "image",
                        "Rather not aim?",
                        "Tap Picture. You see the PC's screen here and tap on that instead. This needs no camera.",
                    ),
                ),
            "Webcam" to
                listOf(
                    Tip(
                        "video",
                        "This phone as the PC's webcam",
                        "Any video call or recorder on the PC can use this phone's camera. Only a tap here turns " +
                            "it on, and the screen always says when it's live.",
                        page("Open Webcam") { WebcamPage(it) },
                        listOf(
                            "Tap Webcam on the first page, then Go live.",
                            "In your call on the PC, choose LinkWand Webcam as the camera.",
                            "Stand the phone up, or lean it on something.",
                        ),
                    ),
                    Tip(
                        "sparkles",
                        "Looks",
                        "Blur, backgrounds, light, frames and more. Swipe through them here while you're live. " +
                            "The Webcam page on the PC has every setting, your own pictures and your name.",
                    ),
                    Tip(
                        "smartphone",
                        "Upright or sideways",
                        "Both work, and you can turn the phone during a call. Upright, you stay as large as " +
                            "sideways, and your background or a soft blur of your room fills the sides. The bright " +
                            "part of the preview is what others see.",
                    ),
                    Tip(
                        "flip-horizontal-2",
                        "Words look backwards?",
                        "Meet, Zoom and Teams show you your own picture as in a mirror, so words look backwards " +
                            "to you there. Others read them properly.",
                    ),
                    Tip(
                        "mic",
                        "This phone as microphone",
                        "It's off until you tap Use this phone's microphone while you're live, and Mute closes " +
                            "it for real. The PC needs a virtual audio cable for it. Without one, keep the PC's own " +
                            "microphone in your call: that always works.",
                        page("Open Webcam") { WebcamPage(it) },
                    ),
                    Tip(
                        "sun",
                        "A dark room",
                        "Light on your face does more than any setting: a lamp or a window in front of you, " +
                            "never behind. In the dark every camera gets grainy, and the edge around you gets " +
                            "rougher.",
                    ),
                    Tip(
                        "layers",
                        "Face to desk",
                        "Tip the phone so its camera looks down, and the picture cuts to your desk. Tip it back " +
                            "for your face. The Face and Desk buttons do the same, and the switch turns the gesture " +
                            "off.",
                    ),
                    Tip(
                        "user",
                        "Face, Desk and Away",
                        "Three buttons for what others see. Face shows you, with your look. Desk shows what lies " +
                            "in front of the phone, without effects. Away hides you behind a card, until you tap " +
                            "Face or Desk.",
                    ),
                    Tip(
                        "coffee",
                        "Short break",
                        "Hold a hand over the lens for a moment, or tap Away. The others see your away card " +
                            "instead of you. After the button only Face or Desk shows you again, so you can pick the " +
                            "phone up.",
                    ),
                    Tip(
                        "battery-charging",
                        "Battery",
                        "The camera rests while no program looks at it, and the screen goes dark by itself. The " +
                            "effects are worked out on the PC. For long calls, plug the phone in.",
                    ),
                ),
            "Connected" to
                listOf(
                    Tip(
                        "wifi",
                        "Staying connected",
                        "With Stay connected on, copies and files arrive while the app is closed, and a quiet " +
                            "notification says so. If you swipe it away, it comes back by itself, because the " +
                            "connection goes on. To hide it for good, open Settings, The connection notification, " +
                            "and switch Connection off on Android's page: everything keeps working, only the sign is " +
                            "gone. Switching Stay connected off ends both, and then things arrive only while " +
                            "LinkWand is open. Nothing is sent and hardly any battery is used while nothing happens.",
                        settings(),
                    ),
                    Tip(
                        "battery-charging",
                        "If the link drops after a while",
                        "Android saves battery by cutting off apps. Allow Stay awake for your PC in Settings: " +
                            "Android calls it unrestricted battery use.",
                        settings(),
                    ),
                ) + brands(),
            "Look" to
                listOf(
                    Tip(
                        "palette",
                        "Themes and light",
                        "Five themes, and on newer phones the colors of your wallpaper. The light effects move " +
                            "only while something happens, and can be calm or off.",
                        settings(),
                    )
                ),
            "Private" to
                listOf(
                    Tip(
                        "pause",
                        "Stopping it at once",
                        "The PC has a Pause button, and Ctrl Alt . on its keyboard does the same. Unpairing on " +
                            "either side ends it for good.",
                    ),
                    Tip(
                        "shield-check",
                        "Who gets in",
                        "Only what you paired. Everything is encrypted and stays on your own network. There is " +
                            "no account and nothing goes to the internet.",
                    ),
                    Tip(
                        "bell-ring",
                        "Lost phone",
                        "On the PC, Ring my phone makes it ring, even on silent, for up to 45 seconds.",
                    ),
                ),
            "Help" to
                listOf(
                    Tip(
                        "wifi",
                        "They don't find each other",
                        "Check that both are on the same Wi-Fi, not on a guest network, and that no VPN is on. " +
                            "If it still doesn't work, type this phone's address on the PC, under Settings. The " +
                            "address stands at the end of the settings here.",
                        settings("See the address"),
                    ),
                    Tip(
                        "clipboard",
                        "A copy didn't come",
                        "Look at the two clipboard switches first. From the phone to the PC Android needs one " +
                            "tap, unless your keyboard helps.",
                    ),
                    Tip(
                        "mouse-pointer-2",
                        "The pointer won't click somewhere",
                        "Windows protects the lock screen, the question \"allow this app to make changes\" and " +
                            "programs run as administrator, like Task Manager. The pointer moves across them, but " +
                            "clicks, scrolling and keys don't get in, only the PC's own mouse and keyboard do. A " +
                            "lock beside the pointer and a line here show it. While such a program is in front, " +
                            "Windows ignores the phone on the whole screen, so your first movement puts it in the " +
                            "background. It stays open where it is, and everything else works again.",
                    ),
                    Tip(
                        "camera",
                        "Point to grab doesn't see the monitor",
                        "Wipe the camera, keep the small squares in the picture, and turn very bright lamps away " +
                            "from the screen. Or tap Picture.",
                    ),
                ),
        )

    private fun brands(): List<Tip> {
        val mine = s.allow.brand
        val rest = Brand.ALL.filter { it !== mine }
        return (if (mine == null) listOf(Tip("smartphone", "Other phones", Brand.OTHERS))
        else
            listOf(
                Tip(
                    "smartphone",
                    "On your phone: ${mine.name}",
                    "These phones close apps on top of what Android does.",
                    settings("Open the extra step"),
                    mine.steps,
                )
            )) +
            rest.map { Tip("smartphone", it.name, "Only if you use one of these.", null, it.steps) } +
            if (mine != null) listOf(Tip("smartphone", "Other phones", Brand.OTHERS)) else emptyList()
    }

    private val heads = HashMap<String, View>()
    private val list = col(a) { setPadding(dp(16), dp(2), dp(16), dp(28)) }
    private val scroll =
        ScrollView(a).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(list)
        }
    private val tabs = Strip(a, "guide")
    private var mark = -1

    /** The chapter on the screen is the one that's lit. */
    private fun light() {
        val y = scroll.scrollY + a.dp(40)
        val end = scroll.getChildAt(0).height - scroll.height
        val k =
            if (end > 0 && scroll.scrollY >= end - 2) parts.size - 1
            else parts.indices.lastOrNull { (heads[parts[it].first]?.top ?: 0) <= y } ?: 0
        if (k == mark) return
        mark = k
        tabs.buttons.forEachIndexed { i, v ->
            val b = v as Btn
            val on = i == k
            b.background = a.touch(if (on) look.a else look.high, a.dp(14).toFloat(), if (on) 0 else look.line)
            b.text.setTextColor(if (on) look.on else look.text)
            b.isSelected = on
        }
        tabs.reveal(tabs.buttons[k])
    }

    override val view: View =
        col(a) {
            addView(top("Guide"), lp(MATCH_PARENT))
            parts.forEach { (n, _) -> tabs.add(Btn(a, n) { jump(n, true) }) }
            addView(tabs, lp(MATCH_PARENT, l = a.dp(16), t = a.dp(2), r = a.dp(16), b = a.dp(8)))
            parts.forEach { (n, tips) ->
                val h = a.section(n)
                heads[n] = h
                list.addView(h, lp(MATCH_PARENT))
                tips.forEach { list.addView(card(it), lp(MATCH_PARENT, b = a.dp(10))) }
            }
            addView(scroll, lp(MATCH_PARENT, 0, 1f))
            scroll.setOnScrollChangeListener { _, _, _, _, _ -> light() }
            scroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> light() }
        }

    override fun show() {
        if (first.isNotEmpty()) view.post { jump(first, false) }
    }

    private fun jump(n: String, move: Boolean) {
        val y = heads[n]?.top ?: return
        if (move && Fx.level != "off") scroll.smoothScrollTo(0, y) else scroll.scrollTo(0, y)
    }

    private fun card(t: Tip): LinearLayout =
        col(a) {
            background = shape(look.card, a.dp(18).toFloat(), look.line, a.dp(1))
            pad(16, 15)
            addView(
                row(a) {
                    addView(IconView(a, t.icon, 22f, look.a))
                    addView(
                        a.label(t.title, 17f, look.text, true).apply {
                            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
                        },
                        lp(0, WRAP_CONTENT, 1f, l = a.dp(10)),
                    )
                }
            )
            addView(a.label(t.text, 15f, look.dim), lp(MATCH_PARENT, t = a.dp(8)))
            if (t.steps.isNotEmpty()) addView(a.steps(t.steps), lp(MATCH_PARENT, t = a.dp(12)))
            t.go?.let { (w, f) ->
                addView(Btn(a, w, "arrow-right", tall = 44) { f(a) }, lp(WRAP_CONTENT, t = a.dp(12)))
            }
        }
}
