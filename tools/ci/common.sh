# What the tests on Android share. Read by the other scripts here, never run by itself.
# The PC side is the pretend one (pc.sh), which answers on this port.
PC=http://127.0.0.1:47180
APP=com.urujlabs.linkwand
SCREEN=$APP/.ui.MainActivity

# ok "what" ["more"] and fail "what" ["more"]: one line of the report each. The report is searched for FAIL at the end.
ok() { echo "  ok    $1${2:+  ($2)}"; }
fail() {
  bad=$((${bad:-0} + 1))
  echo "  FAIL  $1${2:+  ($2)}"
}
# say <exit code> "what" ["more"]
say() { if [ "$1" = 0 ]; then ok "$2" "${3:-}"; else fail "$2" "${3:-}"; fi; }
# same "what" <expected> <found>
same() { if [ "$2" = "$3" ]; then ok "$1" "$3"; else fail "$1" "$3"; fi; }

# Asks the pretend PC. ask: what its window could ask. fake: what only the pretend one understands.
ask() { curl -s -m 10 -d "$1" $PC/do; }
fake() { curl -s -m 10 -d "$1" $PC/fake; }
state() { ask '{"do":"state"}' | jq -r "$1"; }
set_to() { ask "{\"do\":\"set\",\"key\":\"$1\",\"value\":$2}" >/dev/null; }

# until_true <seconds> <command...>: true as soon as the command is.
until_true() {
  local n=$1 i
  shift
  for i in $(seq "$n"); do
    "$@" && return 0
    sleep 1
  done
  return 1
}

# The screen as text, and pressing what carries a name.
page() {
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1
  adb shell cat /sdcard/u.xml
}
shot() { adb exec-out screencap -p >"$out/shots-$1.png"; }
tap() {
  local box
  box=$(page | grep -oE "(text|content-desc)=\"$1\"[^>]*bounds=\"[^\"]*\"" | head -1 |
    grep -o '\[[0-9,]*\]\[[0-9,]*\]' | tr '[],' '   ')
  [ -n "$box" ] || return 1
  set -- $box
  adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2))
}
open_app() { adb shell am start -n "${1:-$APP}/.ui.MainActivity" >/dev/null; }

version() { adb shell dumpsys package "$1" | grep -oE 'versionName=[^ ]*' | head -1 | tr -d '\r'; }
user_of() { adb shell pm list packages -U "$1" | tr -d '\r' | sed -n "s/^package:$1 uid:\([0-9]*\).*/\1/p" | head -1; }
