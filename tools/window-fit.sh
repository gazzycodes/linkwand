#!/bin/bash
# Checks the PC app's window in all its sizes, side by side, each with a PC side of its own.
# usage: window-fit.sh <browser> <the stand-in PC> <folder for pictures>; WIDE=.055 puts that much more room between letters, as other PCs' wider fonts do, J is how many at once.
cd "$(dirname "$0")/.."; B=$1 S=$(realpath "$2") O=$3 D=$(mktemp -d); export B S O D
printf '%s\n' '1|usual' '2|small' '3|narrow' '4|half' '5|between' '6|tablet' '7|wide' '8|large letters' '9|scaled' | xargs -d '\n' -P "${J:-4}" -I{} bash -c '
  n=${1%%|*} z=${1#*|}; LINKWAND_SLOW=1 LINKWAND_UI=$PWD/pc/app/ui "$S" "$(mktemp -d)" $((47400+n)) >/dev/null 2>&1 & P=$!; for k in $(seq 100); do curl -s -o /dev/null http://127.0.0.1:$((47400+n))/ && break; sleep .2; done
  PORT=$((9400+n)) WEBCAM=1 timeout 400 node tools/window-fit.mjs "$B" http://127.0.0.1:$((47400+n)) "$O" "$z" > "$D/$n.txt" 2>&1; echo "$? $z" >> "$D/codes"; kill $P' _ {} 2>/dev/null
cat "$D"/*.txt; [ "$(grep -c '^0 ' "$D/codes")" = 9 ] && echo "all nine sizes fine" || { echo "FAIL in:"; grep -v '^0 ' "$D/codes"; exit 1; }
