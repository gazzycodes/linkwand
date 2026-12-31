# LinkWand

<picture><source media="(prefers-color-scheme: dark)" srcset="art/linkwand-dark.svg"><img alt="LinkWand" src="art/linkwand-light.svg" width="420"></picture>

Your phone and your Windows PC working as one: a shared clipboard, files and photos both ways, and the phone as trackpad, keyboard, remote and "point to grab" camera.

## Get it

1. **PC:** [LinkWand.exe](https://github.com/gazzycodes/linkwand/raw/apk/LinkWand.exe) for Windows 11, and for Windows 10 where it can. It isn't signed yet, so Windows may show "Windows protected your PC" the first time and names no publisher. Where Smart App Control is on, Windows may refuse unsigned apps altogether.
2. **Phone:** [LinkWand.apk](https://github.com/gazzycodes/linkwand/raw/apk/LinkWand.apk) for Android 10 and newer.
3. Open both, scan the code on the PC with the phone, and say yes on the PC.

**Coming from Sidekick**, as LinkWand was called before: on the PC, open LinkWand.exe. It takes over the phones, the settings and the webcam's looks, and then removes Sidekick by itself. On the phone LinkWand is a new app: install it, pair once, allow what you want to use, and remove Sidekick.

Both have to be on the same network. New versions install over the old ones. If they don't find each other, guest networks often keep devices apart, and the PC's Settings take the phone's address by hand, which the phone shows under its own Settings.

## What it does

- **Clipboard:** what you copy on the PC is on the phone at once. From the phone it takes one tap, because Android lets only the app on screen read the clipboard: a Quick Settings button, "Send to PC" over selected text, or opening the app.
- **Clipboard on and off, each way:** two switches, copies to the PC and copies from it. On the phone they are on the first screen, in Quick Settings and in the notification; on the PC at the top of the window and in the menu beside the clock. Both devices always show the same. What is copied while a way is off is never sent later, and a tap on "Copy to PC" or "To phone" still sends just that one.
- **Files and photos:** share from any app, drop on the PC's window, "Send to" in Explorer, browse the phone from the PC and the PC from the phone. A broken transfer goes on where it stopped.
- **The phone's photos on the PC:** by album, only photos, videos or screenshots, in an order you choose, and straight to a month. Choose many with Shift or Ctrl A.
- **Your own folders:** without a choice everything lands where you expect it. In Settings each device takes one folder for files and one for photos and videos, and "Save to" asks for one just this once.
- **Trackpad and keyboard:** taps, scrolling, pinch, three finger swipes, and buttons that change with the app in front on the PC. Every gesture has a plain button too, and gestures can be switched off.
- **Tuning:** a button on the trackpad and the remote opens names like Usual, Exact, Quick and Calm, and sliders for those who want them, beside the pad so every change is felt at once. One button brings the usual back.
- **Remote:** hold the round pad and turn the phone to point. Media, volume, full screen, lock.
- **Point to grab:** aim the camera at the monitor, see the name of what you would get, tap Grab, and that file, folder, link or web page is on the phone, from the tab that is open. In a web page it finds the link you aim at. The light holds on to the nearest link, file or window by itself while the hand shakes, with ticks to feel and as strongly as you like, and when it isn't sure which one you mean, the picture stands still, comes closer, and you tap it. It can take the words of any window or a picture of it. Throw a photo back with a swipe. There is a mode without the camera as well. This part is new and still being tried out.

- **Webcam:** the phone is the PC's camera in any program that has a camera list, such as a video call, a recorder or a browser. Blur, backgrounds, light, frames, your name and reactions are drawn on the PC. Tip the phone and the picture cuts from your face to your desk; hand over the lens and others see your away card. Each of these has a plain button too: Face, Desk and Away. Up to 1080 lines and 30 pictures a second, without a watermark.

- **The phone's notifications on the PC:** they pop up as Windows' own and wait on a page of their own. Answer a message right there, press the app's buttons, copy a sign-in code with one click, and clear a notification on both devices at once. Every app can be on, off, without its words, or without a pop-up. Do not disturb counts on both sides, and nothing pops up while the PC is locked.

- **You decide what is allowed:** after pairing the phone asks for each thing once, with its reason and a way to skip it. What is off shows in Settings and where it is needed, and the PC can bring the question up on the phone, where only you can answer it.
- **Always up to date:** battery, name, photos and folders change on the PC as they change on the phone.
- **A guide in both apps**, in plain words.

## How the two find and trust each other

- **Pairing:** the PC shows a code, the phone scans it. The code holds the PC's fingerprint and a secret that works once and for three minutes.
- **The link:** TLS 1.3, where both sides prove a key that never leaves the device. A phone that isn't paired is turned away before a single message.
- **No open door on the PC:** the PC always calls the phone, so it listens on no port and needs no firewall rule.
- **No account, no server:** everything stays on your own network.
- **You can stop it:** Pause on the PC or Ctrl Alt . on its keyboard, switches for each kind of access, and unpairing from either side.

## The webcam, and what keeps it private

- **Only a tap on the phone turns the camera on.** The PC can ask for it, and the phone then shows a notification. While it is live the phone says so, and one tap there stops it. When the screen goes off the camera does too, unless you choose otherwise.
- **The picture takes the same link** as everything else: encrypted, to the paired PC, on your own network. When nobody looks, the camera rests.
- **Which programs can use it:** LinkWand adds itself to the camera list that most programs read, for you alone and without an administrator. On Windows 11 a button reaches the rest, like the Camera app; for that Windows asks an administrator once. On Windows 10 the Camera app and some programs from the Microsoft Store can't show it.
- **The microphone is off until it's tapped on the phone.** A call can always keep the PC's own one. The phone's sound takes the same link and is played into a virtual audio cable, which the call then uses as its microphone. Windows needs such a driver for that. LinkWand has none and installs none, and says so when there is none. Mute really closes the microphone, and the PC can mute it but never switch it on.

## Notifications, and what keeps them private

- **The phone decides what leaves it.** Apps you switched off, calls, music and what only shows progress never go to the PC. Android asks you once whether LinkWand may see notifications at all. For an app installed from a file, Android 13 and newer want one more step first, and the app shows which.
- **Never saved.** What they say goes over the encrypted link and is kept in memory only. It's gone when you clear it, pause the phone, switch it off or close LinkWand.
- **Sign-in codes:** since Android 15 the phone hides many of them from other apps. The PC then only says that something came.
- **While no PC wants them, LinkWand doesn't listen,** so away from the PC it costs no battery.

What Windows keeps for itself: the lock screen, "allow this app to make changes", and programs that run as administrator, like Task Manager, can't be steered from the phone. The pointer moves across them with a small lock beside it, and the phone says which program it is.

## Folders

| Folder | What it holds |
|---|---|
| `pc/core` | The link, pairing, file moving and rules, without anything from Windows. Tested on any system. |
| `pc/app` | The Windows app. |
| `pc/studio` | The webcam's looks: finds the person and draws the picture on the graphics card. |
| `pc/cam` | Joins the phone's video, the looks and the programs that watch. |
| `pc/lens` | The small part that other programs load to see the camera. |
| `phone/app` | The Android app. Plain Kotlin, with one library, for reading the pairing code. |
| `phone/sim` | A phone made of folders, for trying the whole link on a computer. |
| `phone/tools/local` | Draws every screen of the phone app without an Android SDK. |
| `tools` | Icons, and the scripts that use both apps on test machines. |

Every push builds both apps and uses them: on Windows with a pretend phone, and on several Android versions with a pretend PC.
