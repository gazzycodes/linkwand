#!/bin/sh
# Compiles the app and shows only what is wrong.
cd "$(dirname "$0")" && gradle -q --console=plain ${1:-compileKotlin} 2>&1 | grep -E "^e:|FAILED|Could not" | sed 's#file://.*/sidekick/ui/#ui/#;s#file://.*/com/uruj/sidekick/##' | head -60
