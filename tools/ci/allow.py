"""What a phone allows, from the outside: a new user who says yes, one who says no, one who picks a few photos, one who changes
their mind in the phone's settings, someone at the PC who asks, and an update from the version before. Also how fast the PC hears of changes.
Run: python3 allow.py <android version> <folder for pictures> [old apk, new apk: both signed with the same key]"""

import json, re, subprocess, sys, threading, time, urllib.request, xml.etree.ElementTree as X

api, out = int(sys.argv[1]), sys.argv[2]
PKG = "com.urujlabs.linkwand"
bad = good = 0


def adb(*a, t=60):
    try:
        return subprocess.run(["adb", *a], capture_output=True, timeout=t).stdout.decode(errors="replace")
    except subprocess.TimeoutExpired:
        return ""


def put(*a):
    """Installs an app and says what the phone answered, also when it refused."""
    for n in (1, 2):
        try:
            r = subprocess.run(["adb", "install", *a], capture_output=True, timeout=150)
            t = (r.stdout + r.stderr).decode(errors="replace")
        except subprocess.TimeoutExpired:
            t = "no answer in 150 seconds"
        print("        " + " | ".join(l.strip() for l in t.splitlines() if l.strip())[-300:], flush=True)
        if "Success" in t:
            return
        if n == 1:
            print("        once more, since the phone itself didn't take it", flush=True)
            time.sleep(5)
    raise Exception("the phone didn't take the app: " + t.strip()[-300:])


def sh(c, t=60):
    return adb("shell", c, t=t)


def post(path, **m):
    r = urllib.request.Request("http://127.0.0.1:47180" + path, json.dumps(m).encode())
    return json.loads(urllib.request.urlopen(r, timeout=20).read())


def pc(do, **m):
    return post("/do", do=do, **m)


def ask(**q):
    try:
        return pc("ask", q=q)
    except Exception as e:
        return {"err": e.read().decode() if hasattr(e, "read") else str(e)}


def phone():
    p = pc("state")["phones"]
    return p[0] if p else {}


def may(k):
    return (phone().get("may") or {}).get(k)


def until(f, s=15.0, step=0.1):
    end = time.time() + s
    while time.time() < end:
        try:
            if f():
                return True
        except Exception:
            pass
        time.sleep(step)
    return False


def check(what, ok, more=""):
    global bad, good
    if ok:
        good += 1
    else:
        bad += 1
        shot("fail-" + re.sub(r"\W+", "-", what)[:50])
    print(f"  {'ok   ' if ok else 'FAIL '} {what}" + (f"  ({more})" if more != "" else ""), flush=True)
    return ok


def shot(n):
    open(f"{out}/allow-{n}.png", "wb").write(
        subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout
    )


def nodes():
    for _ in range(4):
        sh("rm -f /sdcard/a.xml; uiautomator dump /sdcard/a.xml >/dev/null 2>&1")
        t = sh("cat /sdcard/a.xml")
        try:
            l = []
            for n in X.fromstring(t[t.index("<?xml") :]).iter("node"):
                b = list(map(int, re.findall(r"-?\d+", n.get("bounds"))))
                l.append(
                    dict(
                        text=n.get("text") or "",
                        desc=n.get("content-desc") or "",
                        id=(n.get("resource-id") or "").split("/")[-1],
                        box=b,
                        pkg=n.get("package"),
                        checked=n.get("checked") == "true",
                        kind=n.get("class"),
                    )
                )
            return l
        except Exception:
            time.sleep(0.5)
    return []


def texts():
    return [n["text"] or n["desc"] for n in nodes() if n["text"] or n["desc"]]


def find(*want, l=None):
    l = nodes() if l is None else l
    for w in want:
        for n in l:
            if (
                n["id"] == w[1:]
                if w.startswith("#")
                else n["text"].lower() == w.lower() or n["desc"].lower() == w.lower()
            ) and n["box"][3] > n["box"][1]:
                return n


def sees(*want, s=12):
    return until(lambda: find(*want), s, 0.3)


def has(t, s=12):
    return until(lambda: any(t in x for x in texts()), s, 0.3)


def hit(n):
    b = n["box"]
    sh(f"input tap {(b[0] + b[2]) // 2} {(b[1] + b[3]) // 2}")
    time.sleep(0.9)


def tap(*want, s=12):
    n = []
    if not until(lambda: n.append(find(*want)) or n[-1], s, 0.3):
        raise Exception(f"can't find {want}; on screen: {' | '.join(texts())[:400]}")
    hit(n[-1])


def scroll_to(t, up=True):
    for _ in range(8):
        n = find(t)
        if n:
            return n
        sh("input swipe 500 1500 500 900 250" if up else "input swipe 500 900 500 1500 250")
        time.sleep(0.6)


def step(name, f):
    global bad
    print("- " + name, flush=True)
    sh("cmd statusbar collapse; input keyevent 224; wm dismiss-keyguard")
    try:
        f()
    except Exception as e:
        bad += 1
        print(f"  FAIL  {name} broke: {e}", flush=True)
        shot("broke-" + re.sub(r"\W+", "-", name)[:40])


YES = ("#permission_allow_all_button", "#permission_allow_foreground_only_button", "#permission_allow_button")
NO = (
    "#permission_deny_and_dont_ask_again_button",
    "#permission_deny_button",
    "#permission_no_upgrade_and_dont_ask_again_button",
    "#permission_no_upgrade_button",
)


def start(page=""):
    sh(f"am start -n {PKG}/.ui.MainActivity" + (f" -a open.{page} --es page {page}" if page else ""))
    time.sleep(1.5)


def fresh():
    for p in pc("state")["phones"]:
        pc("unpair", id=p["id"])
    time.sleep(1)
    sh(f"pm clear {PKG}; appops reset {PKG}; dumpsys deviceidle whitelist -{PKG}; dumpsys battery reset")
    time.sleep(1)
    adb("forward", "tcp:47111", "tcp:47111")


def pair():
    pc("addrs", list=["127.0.0.1:47111"])
    pc("pair", on=True)
    link = pc("state")["pairing"]["link"]
    # Up to 0.63 the question went away when the phone found its network in that very second, so there it's asked again.
    for _ in range(3):
        sh(f"am start -a android.intent.action.VIEW -d '{link}' {PKG}")
        if sees("Pair", s=8):
            break
    tap("Pair")
    check("the PC asks", until(lambda: pc("state")["pairing"]["asking"], 25))
    pc("answer", yes=True)
    return check("paired", until(lambda: phone().get("on"), 25))


def ask_name():
    l = texts()
    return next(
        (
            t
            for t in (
                "All set",
                "Ready to use",
                "Photos and videos",
                "All files",
                "LinkWand's own notifications",
                "Notifications on your PC",
                "Camera",
                "Stay awake for your PC",
                "One more step on this phone",
            )
            if t in l
        ),
        l[:6],
    )


def listen_in(restricted=False):
    """Android's page for notification access: LinkWand's own from 11 on, before that a list of apps."""
    t = "Allow notification access"
    if api < 30:
        check("Android's list of who may read notifications", sees("LinkWand", s=15))
        shot("2-listen")
        tap("LinkWand")
    else:
        check("Android's page for LinkWand's access to notifications", sees(t, s=15), texts()[:8])
        shot("2-listen")
        tap(t)
    if restricted:
        return
    shot("2-listen-sure")
    tap("Allow", "#button1")
    check("the PC hears it, notices", until(lambda: may("notices") == "yes", 12, 0.03))
    sh("input keyevent 4")
    time.sleep(1)
    if not isinstance(ask_name(), str):
        sh("input keyevent 4")


def restricted():
    """Apps that came as a file have to be let in first, from Android 13 on. The way our words describe it, step by step."""
    fresh()
    pair()
    sh(f"appops set {PKG} ACCESS_RESTRICTED_SETTINGS deny")
    r = ask(t="please", what="notices")
    check("asked from the PC", r.get("how") == "shown" and has("asks for this"), r)
    check("it says what Android may answer", has("Restricted setting"))
    tap("Allow")
    listen_in(True)
    time.sleep(1.5)
    shot("11-restricted")
    print("        Android says: " + " | ".join(texts())[:300], flush=True)
    said = until(lambda: any(w in t for t in texts() for w in ("Restricted setting", "denied access")), 4)
    tap("OK", "Close", "#button1", s=4) if said else None
    sh("input keyevent 4")
    time.sleep(1)
    back = has("App info", 6)
    check("back in LinkWand the way on is there", back, texts()[:12])
    tap("App info")
    time.sleep(1.5)
    shot("11-app-info")
    more = find("More options")
    check("App info has three dots", bool(more), texts()[:12])
    if more:
        hit(more)
        shot("11-dots")
        print("        behind them: " + " | ".join(texts())[:300], flush=True)
        check("with Allow restricted settings behind them", sees("Allow restricted settings", s=5))
        tap("Allow restricted settings")
        time.sleep(1.5)
    sh("input keyevent 4")
    time.sleep(1)
    sees("Allow", s=6) or sh("input keyevent 4")
    tap("Allow")
    listen_in()
    check("then it's allowed", may("notices") == "yes")


def yes_to_all():
    fresh()
    start()
    check("a new phone is told what to do", sees("Scan the code on your PC"))
    tap("Scan the code on your PC")
    check("the camera is asked for when the code is to be read", sees(*YES))
    shot("1-camera")
    tap(*YES)
    check("and then it looks for the code", has("Point at the code"))
    sh("input keyevent 4")
    pair()
    asked = []
    for _ in range(8):
        n = ask_name()
        asked.append(n if isinstance(n, str) else str(n))
        shot(f"2-{len(asked)}")
        if n in ("All set", "Ready to use") or not isinstance(n, str):
            break
        tap("Allow")
        if n == "All files":
            check("Android's page for all files", sees("Allow access to manage all files", s=15))
            shot("2-files")
            tap("Allow access to manage all files")
            t = time.time()
            check(
                "the PC hears it",
                until(lambda: may("files") == "yes", 20, 0.03),
                f"{time.time() - t:.1f} s, before going back",
            )
            sh("input keyevent 4")
        elif n == "Notifications on your PC":
            listen_in()
        elif n == "Stay awake for your PC":
            check("Android's own question about the background", sees("#button1"))
            shot("2-battery")
            tap("#button1")
        else:
            tap(*YES)
            t = time.time()
            k = "photos" if n.startswith("Photos") else "notes"
            check(f"the PC hears it, {k}", until(lambda: may(k) == "yes", 10, 0.03), f"{time.time() - t:.1f} s")
        time.sleep(1)
    want = (
        ["Photos and videos"]
        + (["All files"] if api >= 30 else [])
        + (["LinkWand's own notifications"] if api >= 33 else [])
        + ["Notifications on your PC"]
        + ["Stay awake for your PC", "All set"]
    )
    check("one question at a time, and none for what is allowed already", asked == want, asked)
    shot("3-end")
    check("the PC knows it all", may("background") == "yes" and may("camera") == "yes", phone().get("may"))
    tap("Done")
    check("back on the first page, with nothing missing", has("Connected") and not has("still off", 1))
    shot("4-home")
    p = ask(t="photos", count=50)
    check("the PC sees the photos", len(p.get("items", [])) > 0 and not p.get("some"), len(p.get("items", [])))
    p = ask(t="places")
    check("and the folders", len(p.get("places", [])) > 0)


def live():
    events = []

    def listen():
        try:
            for l in urllib.request.urlopen("http://127.0.0.1:47180/events", timeout=400):
                if l.startswith(b"data:"):
                    events.append(json.loads(l[5:]))
        except Exception:
            pass

    threading.Thread(target=listen, daemon=True).start()
    time.sleep(0.5)

    def level(n, how, s=10):
        t = time.time()
        sh(f"dumpsys battery set level {n}")
        ok = until(lambda: phone()["battery"]["level"] == n, s, 0.02)
        check(f"the battery's level is on the PC, {how}", ok, f"{time.time() - t:.2f} s with telling the phone")
        return ok

    level(48, "app open")
    level(52, "app open")
    t = time.time()
    sh("dumpsys battery unplug")
    check("unplugged", until(lambda: phone()["battery"]["charging"] is False, 10, 0.02), f"{time.time() - t:.2f} s")
    t = time.time()
    sh("dumpsys battery set usb 1")
    check("plugged in", until(lambda: phone()["battery"]["charging"] is True, 10, 0.02), f"{time.time() - t:.2f} s")
    sh("input keyevent 3")
    time.sleep(2)
    level(53, "app closed")
    sh("input keyevent 223")
    time.sleep(8)
    level(54, "screen off")
    sh("cmd deviceidle force-idle")
    time.sleep(4)
    level(55, "deep sleep, with the background allowed", 20)
    sh("cmd deviceidle unforce; input keyevent 224; wm dismiss-keyguard")
    old = sh("settings get global device_name").strip()
    t = time.time()
    sh("settings put global device_name 'Another name'")
    check("a new name", until(lambda: phone()["name"] == "Another name", 10, 0.02), f"{time.time() - t:.2f} s")
    sh(f"settings put global device_name '{old}'")
    ask(t="photos", count=5)
    events.clear()
    adb("push", f"{out}/allow-1-camera.png", "/sdcard/Pictures/live.png")
    t = time.time()
    sh(
        "content call --uri content://media --method scan_file --arg /sdcard/Pictures/live.png >/dev/null 2>&1; am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///storage/emulated/0/Pictures/live.png >/dev/null"
    )
    check(
        "a new photo is announced while the PC looks",
        until(lambda: any(e.get("t") == "fresh" and e.get("what") == "photos" for e in events), 20, 0.05),
        f"{time.time() - t:.1f} s",
    )
    check("and is the first in the list", until(lambda: ask(t="photos", count=1)["items"][0]["n"] == "live.png", 5))
    d = "/storage/emulated/0/Download"
    ask(t="ls", path=d)
    events.clear()
    t = time.time()
    sh("echo x > /sdcard/Download/live.txt")
    check(
        "a new file in the open folder is announced",
        until(lambda: any(e.get("t") == "fresh" and e.get("path") == d for e in events), 10, 0.05),
        f"{time.time() - t:.1f} s",
    )
    check("and is in the folder", any(i["n"] == "live.txt" for i in ask(t="ls", path=d)["items"]))
    for k, w in (("clip_in", "Copies to the PC"), ("clip_out", "Copies from it")):
        pc("set", key=k, value=False)
        check(
            f"{w} off on the PC, off on the phone",
            until(lambda: (start() or True) and has("Only" if k == "clip_in" else "Off", 3), 12),
        )
    for k in ("clip_in", "clip_out"):
        pc("set", key=k, value=True)
    pc("pause", on=True)
    check("paused shows on the phone", has("Paused"))
    pc("pause", on=False)
    check("and that it's over", has("Connected"))
    sh("dumpsys battery reset")


def taken_back():
    start()
    sh("input keyevent 3")
    for p in (
        ["READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO"] + (["READ_MEDIA_VISUAL_USER_SELECTED"] if api >= 34 else [])
        if api >= 33
        else ["READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE"]
    ):
        sh(f"pm revoke {PKG} android.permission.{p}")
    if api >= 30:
        sh(f"appops set --uid {PKG} MANAGE_EXTERNAL_STORAGE deny; appops set {PKG} MANAGE_EXTERNAL_STORAGE deny")
    # Android closes an app when something is taken away. It comes back by itself, or when it is opened.
    t = time.time()
    back = until(lambda: phone().get("on") and may("photos") == "no", 40, 0.2)
    print(f"        closed by Android, back by itself: {back}, {time.time() - t:.0f} s", flush=True)
    if not back:
        start()
    check(
        "taken back in the phone's settings: the PC knows",
        until(
            lambda: (
                may("photos") == "no"
                and may(
                    "files",
                )
                in ("no", None)
            ),
            25,
        ),
        phone().get("may"),
    )
    p = ask(t="photos")
    check("and sees no photo", p.get("denied") is True and not p["items"])
    start()
    check("the first page says what is off now", has("still off"))
    shot("5-taken")


def from_the_pc():
    start()
    sh("input keyevent 3")
    time.sleep(1.5)
    r = ask(t="please", what="photos")
    check("asked while the app is closed: a notification", r.get("how") == "notice", r)
    sh("cmd statusbar expand-notifications")
    check("it says who asks", has("Photos and videos for"))
    shot("6-notice")
    n = next(x for x in nodes() if "Photos and videos for" in x["text"])
    hit(n)
    check("a tap brings the question", has("asks for this"))
    shot("6-question")
    tap("Allow")
    tap(*YES)
    check("allowed, and the PC hears it", until(lambda: may("photos") == "yes", 10))
    check("it says so", sees("All set"))
    tap("Done")
    check("back on the first page", has("Clipboard"))
    r = ask(t="please", what="photos")
    check("asked again: nothing to do", r.get("how") == "done", r)
    r = ask(t="please", what="everything")
    check("asked for nonsense: no", "err" in r, r)
    if api >= 30:
        r = ask(t="please", what="files")
        check("asked while the app is open: the question comes up", r.get("how") == "shown" and has("asks for this"), r)
        shot("6-files")
        tap("Not now")
        tap("Done")
        check("said no: still off", may("files") == "no")
    if api >= 33:
        sh(f"pm revoke {PKG} android.permission.POST_NOTIFICATIONS")
        time.sleep(4)
        until(lambda: phone().get("on"), 40) or start()
        until(lambda: phone().get("on"), 20)
        sh("input keyevent 3")
        time.sleep(1)
        r = ask(t="please", what="files")
        check("without notifications the PC says: open the app", r.get("how") == "open", r)
        start()
        check("and there the question waits", has("asks for this"))
        sh("input keyevent 4")


def no_to_all():
    fresh()
    pair()
    asked = []
    for _ in range(8):
        n = ask_name()
        asked.append(str(n))
        if n in ("All set", "Ready to use") or not isinstance(n, str):
            break
        tap("Allow")
        if n == "All files":
            sees("Allow access to manage all files", s=15)
            sh("input keyevent 4")
        elif n == "Notifications on your PC":
            time.sleep(2)
            sh("input keyevent 4")
            time.sleep(1.5)
            if ask_name() == n:
                check("where a file has to be let in first, the question stays", has("App info"))
                tap("Not now")
        elif n == "Stay awake for your PC":
            tap("#button2")
        else:
            tap(*NO)
        time.sleep(1)
    check("no to everything still gets to the end", asked[-1] == "Ready to use", asked)
    shot("7-all-no")
    check("the PC knows", may("photos") == "no" and may("background") == "no", phone().get("may"))
    tap("Done")
    check("and nobody nags", has("Connected") and not has("still off", 1))
    check("copies work all the same", bool(post("/fake", t="text", text="without anything") is None))
    tap("Settings")
    check("Settings show what is off", has("The PC can't show your photos"))
    shot("8-settings-off")
    n = find("Photos and videos")
    y = n["box"][1]
    allow = min((x for x in nodes() if x["text"] == "Allow"), key=lambda x: abs(x["box"][1] - y))
    hit(allow)
    if sees(*NO, s=6):
        shot("8-second")
        tap(*NO)
        allow = min((x for x in nodes() if x["text"] == "Allow"), key=lambda x: abs(x["box"][1] - y))
        hit(allow)
    check("after two times no: the way through the phone's settings", has("Android no longer asks"))
    shot("8-no-longer")
    tap("Open settings")
    check(
        "LinkWand's own page there",
        until(lambda: any(x["pkg"] == "com.android.settings" for x in nodes()) and has("LinkWand", 1), 12),
    )
    shot("8-page")
    for p in (
        ["READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO"]
        if api >= 33
        else ["READ_EXTERNAL_STORAGE"] + (["WRITE_EXTERNAL_STORAGE"] if api < 30 else [])
    ):
        sh(f"pm grant {PKG} android.permission.{p}")
    sh("input keyevent 4")
    time.sleep(1)
    check("allowed there: Settings say so", not has("The PC can't show your photos", 2) and has("Allowed"))
    check("and the PC knows", until(lambda: may("photos") == "yes", 10))


def some_photos():
    fresh()
    pair()
    check("photos first", ask_name() == "Photos and videos")
    tap("Allow")
    shot("9-dialog")
    tap("#permission_allow_selected_button")
    time.sleep(3)
    shot("9-picker")
    l = nodes()
    pics = [
        n for n in l if n["desc"].startswith(("Photo taken", "Photo", "Media")) and n["box"][3] - n["box"][1] > 100
    ] or [n for n in l if n["id"] in ("icon_thumbnail", "media_item", "image")]
    if not pics:
        print(
            "        picker: "
            + " | ".join(f"{n['id']}/{n['text']}/{n['desc']}" for n in l if n["id"] or n["text"] or n["desc"])[:900],
            flush=True,
        )
    hit(pics[0])
    shot("9-picked")
    tap("#button_add", "Allow", "Add", "Add (1)", "Done", "Allow (1)")
    check("only the picked photo is shared", until(lambda: may("photos") == "some", 12), phone().get("may"))
    p = ask(t="photos")
    check("the PC gets that one, and knows it's not all", len(p["items"]) == 1 and p["some"], p)
    check("the setup goes on", ask_name() == "All files", ask_name())
    tap("Skip all")
    shot("9-end")
    check("the summary says so", has("Only the photos you picked"))
    tap("Done")
    r = ask(t="please", what="photos")
    check("asking for more from the PC", r.get("how") == "shown" and has("asks for this"), r)
    tap("Allow")
    check("Android asks again", sees("#permission_allow_all_button", "#permission_allow_selected_button"))
    shot("9-again")
    tap("#permission_allow_all_button")
    check("now all of them", until(lambda: may("photos") == "yes", 10))
    check("on the PC too", len(ask(t="photos").get("items", [])) > 1)


def update():
    old, new = sys.argv[3], sys.argv[4]
    if open(old, "rb").read()[:4096] == open(new, "rb").read()[:4096]:
        print("        no published version with this app id yet, so this one is put over itself")
    for p in pc("state")["phones"]:
        pc("unpair", id=p["id"])
    adb("uninstall", PKG + ".test")
    adb("uninstall", PKG)
    put(old)
    adb("forward", "tcp:47111", "tcp:47111")
    sh(f"dumpsys deviceidle whitelist -{PKG}")
    pair()
    time.sleep(2)
    if sees(*YES, s=5):
        tap(*YES)
    # What the user had allowed by hand, the way the old version made them.
    for p in (
        ["READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO"]
        if api >= 33
        else ["READ_EXTERNAL_STORAGE"] + (["WRITE_EXTERNAL_STORAGE"] if api < 30 else [])
    ) + ["CAMERA"]:
        sh(f"pm grant {PKG} android.permission.{p}")
    # Up to 0.26 it asked for this one at the start, since 0.41 in the setup, which this test doesn't walk through on
    # the old version.
    if api >= 33:
        sh(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")
    if api >= 30:
        sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
    start()
    shot("10-old")
    put("-r", new)
    check("still paired after the update", until(lambda: phone().get("on"), 60))
    start()
    check(
        "only what is missing is offered",
        has("2 things are still off") and has("tay awake for your PC", 2) and has("otifications on your PC", 2),
    )
    shot("10-new")
    check(
        "and what was allowed still is",
        may("photos") == "yes" and may("files") in ("yes", None) and may("camera") == "yes",
        phone().get("may"),
    )
    tap("Set up")
    check("two questions, the new one first", ask_name() == "Notifications on your PC", ask_name())
    tap("Not now")
    check("and then the other", until(lambda: ask_name() == "Stay awake for your PC", 5), ask_name())
    tap("Not now")
    tap("Done")
    check("after a no it stays quiet", not has("still off", 2))
    tap("Settings")
    check("and waits in Settings", has("Android may cut the link"))
    shot("10-settings")


sh("settings put secure show_first_crash_dialog 0; svc power stayon true")
step("A new user says yes to everything", yes_to_all)
step("What the PC shows is live", live)
step("Taken back later", taken_back)
step("Asked from the PC", from_the_pc)
step("A new user says no to everything", no_to_all)
if api >= 33:
    step("An app that came as a file", restricted)
if api >= 34:
    step("Only some photos", some_photos)
if len(sys.argv) > 4:
    step("An update from the version before", update)
print(f"{good} passed, {bad} failed" + ("" if bad else "\nALL GOOD"), flush=True)
sys.exit(1 if bad else 0)
