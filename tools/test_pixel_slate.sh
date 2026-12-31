#!/bin/sh
# Pixel Slate cover key layout and model scope. Optionally pass a real Android Generic.kl.
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
sed -n '/^dessert_dmi() {/p; /^# --- Pixel Slate keyboard and sleep ---/,/^# --- end Pixel Slate keyboard and sleep ---/p' "$ROOT/usb/hook.sh" > "$T/functions"
. "$T/functions"
DESSERT_DMI_DIR=$T
echo Google > "$T/sys_vendor"; echo Nocturne > "$T/product_name"
dessert_pixel_slate
echo Other > "$T/sys_vendor"
if dessert_pixel_slate; then exit 1; fi
echo Google > "$T/sys_vendor"; echo Other > "$T/product_name"
if dessert_pixel_slate; then exit 1; fi
# The source key mappings may follow the F-keys in Generic.kl.
printf 'key 59 F1\nkey 60 F2\nkey 68 F10\nkey 158 BACK\nkey 115 VOLUME_UP\nkey 30 A\n' > "$T/generic"
dessert_slate_layout "$T/generic" > "$T/out"
printf 'key 59 BACK\nkey 60 F2\nkey 68 VOLUME_UP\nkey 158 BACK\nkey 115 VOLUME_UP\nkey 30 A\n' | cmp - "$T/out"
if [ "$#" -gt 0 ]; then
  dessert_slate_layout "$1" > "$T/out"
  n=59
  for k in BACK REFRESH FULLSCREEN RECENT_APPS BRIGHTNESS_DOWN BRIGHTNESS_UP MEDIA_PLAY_PAUSE VOLUME_MUTE VOLUME_DOWN VOLUME_UP; do
    grep -qx "key $n $k" "$T/out" || { echo "Unexpected key $n"; exit 1; }
    n=$((n+1))
  done
fi
# Exercise the actual post-fs-data commands, including clearing a layout on the next boot.
echo Google > "$T/sys_vendor"; echo Nocturne > "$T/product_name"
L=$T
dessert_init_write_rc() { echo "write $2"; }
sed -n '/^  SLATE_SLEEP_RC=$/,/^  fi$/p' "$ROOT/usb/hook.sh" | sed 's|/new/system/usr/keylayout/Generic.kl|"$T/generic"|g' > "$T/rc"
KLRC=; FN_KEYS=1; DEEP_SLEEP=0; . "$T/rc"
echo "$KLRC" | grep -q 'write /data/system/devices/keylayout/Vendor_18d1_Product_5030.kl'
echo "$SLATE_SLEEP_RC" | grep -q wake_lock
KLRC=; FN_KEYS=0; DEEP_SLEEP=light; . "$T/rc"
echo "$KLRC" | grep -q 'rm /data/system/devices/keylayout/Vendor_18d1_Product_5030.kl'
echo "$SLATE_SLEEP_RC" | grep -q console_suspend
echo Other > "$T/product_name"; KLRC=; . "$T/rc"
[ -z "$KLRC$SLATE_SLEEP_RC" ]
echo PIXEL_SLATE_TEST_PASS
