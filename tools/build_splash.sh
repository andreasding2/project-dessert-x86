#!/bin/sh
# Build tools/bootsplash/dessert_splash.c (the update screen of stage0 when "Start screen" is not on Text, LEGACY_BOOT_SCREEN=0) into
# usb/installer/bin/dessert-splash: static (stage0 runs it before Android), stamped with the sources' sha256 (tools/test_splash.sh
# refuses a binary that does not match them). Needs libcairo2 and the DejaVu Sans font (tools/bootsplash/make_assets.py renders the
# glyphs and pictures with them; nothing generated is committed).
#   tools/build_splash.sh [OUT]
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)
SRC=$ROOT/tools/bootsplash
OUT=${1:-$ROOT/usb/installer/bin/dessert-splash}
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT HUP INT TERM
SHA=$(cat "$SRC/dessert_splash.c" "$SRC/panel.c" "$SRC/make_assets.py" "$ROOT/updater-app/res/drawable-night-nodpi/dessert_pattern.png" | sha256sum | cut -c1-64)
python3 "$SRC/make_assets.py" "$T/assets.h"
${CC:-gcc} ${SPLASH_CFLAGS:-} -std=gnu11 -O2 -Wall -Wextra -Werror -static -s -I"$T" -I"$SRC" -DDESSERT_SRC_SHA="\"$SHA\"" \
  -o "$OUT.tmp" "$SRC/dessert_splash.c" -lm
mv "$OUT.tmp" "$OUT"
"$OUT" version
ls -l "$OUT"
