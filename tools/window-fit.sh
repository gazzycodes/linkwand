#!/bin/bash
# Checks the PC app's window in all its sizes, side by side, each with a PC side of its own.
# usage: window-fit.sh <browser> <the stand-in PC> <folder for pictures>
# WIDE=.055 puts that much more room between letters, as other PCs' wider fonts do. J is how many run at once.
cd "$(dirname "$0")/.."
BROWSER=$1
STANDIN=$(realpath "$2")
PICTURES=$3
REPORTS=$(mktemp -d)
export BROWSER STANDIN PICTURES REPORTS LINKWAND_SLOW=1 LINKWAND_UI=$PWD/pc/app/ui WEBCAM=1

one_size() {
  local n=${1%%|*} size=${1#*|}
  local page=http://127.0.0.1:$((47400 + n))
  "$STANDIN" "$(mktemp -d)" $((47400 + n)) >/dev/null 2>&1 &
  local pc=$!
  for k in $(seq 100); do
    curl -s -o /dev/null $page/ && break
    sleep .2
  done
  PORT=$((9400 + n)) timeout 400 node tools/window-fit.mjs "$BROWSER" $page "$PICTURES" "$size" >"$REPORTS/$n.txt" 2>&1
  echo "$? $size" >>"$REPORTS/codes"
  kill $pc
}
export -f one_size

printf '%s\n' '1|usual' '2|small' '3|narrow' '4|half' '5|between' '6|tablet' '7|wide' '8|large letters' '9|scaled' |
  xargs -d '\n' -P "${J:-4}" -I{} bash -c 'one_size "$1"' _ {} 2>/dev/null
cat "$REPORTS"/*.txt
if [ "$(grep -c '^0 ' "$REPORTS/codes")" = 9 ]; then
  echo "all nine sizes fine"
else
  echo "FAIL in:"
  grep -v '^0 ' "$REPORTS/codes"
  exit 1
fi
