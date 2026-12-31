#!/bin/sh
# test_quiet_boot.sh: "Start screen" not on Text is honoured when a start reaches early_patch.sh, wherever dessert.cfg has the setting. The Toolbox
# appends it at the end, after the line that sources early_patch.sh, so the shell variable is not set there yet (issue 168).
# The whole thing on a screen: tools/qemu_quiet_boot_test.py.
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd); T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
sed -n '/^dessert_quiet_console() {/,/^}/p' "$ROOT/usb/early_patch.sh" > "$T/f"
grep -q 'printf' "$T/f" || { echo "FAIL: dessert_quiet_console not found"; exit 1; }
# the test is not PID 1, and must not touch this machine's console
sed -i 's/\[ "\$\$" = 1 \]/true/; s#/dev/tty1#"$TTY"#; s#/sys/class/graphics/fbcon/cursor_blink#"$BLINK"#' "$T/f"
n=0; FROM=nvme
t() { # NAME WANT(quiet|text) CFG
  printf "$3" > "$T/dessert.cfg"; : > "$T/tty"
  G=$T FROM=$FROM TTY=$T/tty BLINK=$T/blink LEGACY_BOOT_SCREEN= sh -c 'log() { :; }; . "$1/f"; dessert_quiet_console' x "$T"
  got=text; [ ! -s "$T/tty" ] || got=quiet
  [ $got = "$2" ] || { echo "FAIL: $1: $got, wanted $2"; exit 1; }
  echo "ok   $1"; n=$((n+1))
}
S='[ -f x ] \&\& . early_patch.sh'
t "set by the Toolbox at the end of the file" quiet "#LEGACY_BOOT_SCREEN=1\n$S\nFOO=1\nLEGACY_BOOT_SCREEN=0\n"
t "set before the line that runs early_patch.sh" quiet "LEGACY_BOOT_SCREEN=0\n$S\n"
t "the last value counts: on again" text "LEGACY_BOOT_SCREEN=0\n$S\nLEGACY_BOOT_SCREEN=1\n"
t "not set: the default, quiet" quiet "#LEGACY_BOOT_SCREEN=0\n$S\n"
t "an empty file" quiet ""
FROM=stick
t "a USB stick keeps its text" text "#LEGACY_BOOT_SCREEN=0\n$S\n"
t "a USB stick with 2 in the file" quiet "$S\nLEGACY_BOOT_SCREEN=2\n"
t "a USB stick with 0 in the file" quiet "$S\nLEGACY_BOOT_SCREEN=0\n"
# the Dessert start screen: for an installed system, unless black or text is chosen, and never in the way of the start
sed -n '/^dessert_start_screen() {/,/^}/p' "$ROOT/usb/early_patch.sh" | sed 's/\[ "\$\$" = 1 \]/true/; s#/dessert-start#"$G/copy"#g; s#/dev/kmsg#/dev/null#' > "$T/s"
grep -q copy "$T/s" || { echo "FAIL: dessert_start_screen not found"; exit 1; }
mkdir -p "$T/installer/bin"
d() { # NAME WANT(drawn|none) FROM CFG
  printf "$4" > "$T/dessert.cfg"; rm -f "$T/drawn" "$T/copy"
  printf '#!/bin/sh\n[ "$1" = start ] && : > "%s/drawn"\n' "$T" > "$T/installer/bin/dessert-splash"
  [ "$1" != "no program" ] || rm "$T/installer/bin/dessert-splash"
  G=$T FROM=$3 DESSERT_START_SCREEN= sh -c 'log() { :; }; . "$1/s"; dessert_start_screen; dessert_start_screen' x "$T" || { echo "FAIL: $1: exit $?"; exit 1; }
  sleep .3; got=none; [ ! -e "$T/drawn" ] || got=drawn
  [ $got = "$2" ] || { echo "FAIL: start screen, $1: $got, wanted $2"; exit 1; }
  echo "ok   start screen: $1"; n=$((n+1))
}
d "the default" drawn nvme "#LEGACY_BOOT_SCREEN=0\n"
d "chosen" drawn nvme "LEGACY_BOOT_SCREEN=1\nLEGACY_BOOT_SCREEN=0\n"
d "black" none nvme "LEGACY_BOOT_SCREEN=2\n"
d "text" none nvme "LEGACY_BOOT_SCREEN=1\n"
d "a USB stick" none stick "LEGACY_BOOT_SCREEN=0\n"
d "no program" none nvme ""
ST="$ROOT/usb/stage0_init.sh"
[ "$(sed '1,/^node() {/d' "$ST" | grep -v '^\s*\[ -e' | grep -c 'mknod')" = 0 ] && grep -q '^  \[ -e "$2" \] || mknod .* 2>/dev/null$' "$ST" || { echo "FAIL: stage0's mknod may print on the screen"; exit 1; }
echo "QUIET_BOOT_TEST_PASS ($n cases)"
