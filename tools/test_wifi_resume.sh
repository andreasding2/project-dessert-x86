#!/bin/sh
# usb/wifi_resume.sh with a fake iw and sysfs: after a real suspend the Wi-Fi link is renewed once, when the screen is on, and
# power saving is switched off again. No suspend, no link, or a Wi-Fi driver without the problem: nothing is disconnected.
# Older Intel cards (iwlmvm): only when the link stays slow while data flows.
#   tools/test_wifi_resume.sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
fail() { echo "test_wifi_resume: FAIL: $*" >&2; [ ! -f "$T/log" ] || cat "$T/log" >&2; exit 1; }
mkdir -p "$T/bin" "$T/sys/power/suspend_stats" "$T/sys/class/backlight/intel_backlight"
# iw: $T/link = connected, $T/ps = on|off; disconnect and set are recorded. A disconnect drops the link.
cat > "$T/bin/iw" <<'IW'
#!/bin/sh
case "$*" in
  "dev wlan0 link") if [ -e "$T/link" ]; then echo "Connected to 00:11:22:33:44:55 (on wlan0)"; else echo "Not connected."; fi ;;
  "dev wlan0 disconnect") echo disconnect >> "$T/calls"; rm -f "$T/link" ;;
  "dev wlan0 get power_save") echo "Power save: $(cat "$T/ps")" ;;
  "dev wlan0 set power_save off") echo ps-off >> "$T/calls"; echo off > "$T/ps" ;;
  *) echo "unexpected: $*" >> "$T/calls" ;;
esac
IW
# Each "sleep 10" (one round of the loop) first runs the next line of $T/script: what happens to the laptop meanwhile.
cat > "$T/bin/sleep" <<'SLEEP'
#!/bin/sh
[ "$1" = 10 ] || exit 0
l=$(head -1 "$T/script"); sed -i 1d "$T/script"
[ -z "$l" ] || eval "$l"
SLEEP
chmod +x "$T/bin/iw" "$T/bin/sleep"
export T PATH="$T/bin:$PATH"
SUCC=$T/sys/power/suspend_stats/success; BL=$T/sys/class/backlight/intel_backlight/brightness
run() { # SCRIPT [WIFI_RESUME] [MODULE]: four rounds
  echo 3 > "$SUCC"; echo 400 > "$BL"; echo on > "$T/ps"; : > "$T/link"; : > "$T/calls"; rm -f "$T/log"
  printf '%s\n' "$1" > "$T/script"; echo "${3:-iwlmld} 500000 0 - Live 0x0" > "$T/modules"
  DESSERT_IW=iw DESSERT_SYSFS_ROOT="$T/sys" DESSERT_PROC_MODULES="$T/modules" DESSERT_WIFI_ROUNDS=4 \
    sh "$ROOT/usb/wifi_resume.sh" "$T/log" "${2:-auto}"
}
n() { grep -c "^$1\$" "$T/calls" || true; }

[ -f "$ROOT/usb/wifi_resume.sh" ] || fail "usb/wifi_resume.sh missing"
run ''
[ "$(n disconnect)" = 0 ] || fail "disconnected without a suspend"
[ "$(cat "$T/ps")" = off ] || fail "power saving not switched off while awake"
[ "$(n ps-off)" = 1 ] || fail "power saving set again although it was off"

run "echo 4 > $SUCC"
[ "$(n disconnect)" = 1 ] || fail "one suspend: $(n disconnect) reconnects instead of 1"
grep -q 'suspend 4' "$T/log" || fail "the reconnect is not logged"

run "echo 4 > $SUCC; rm -f $T/link"
[ "$(n disconnect)" = 0 ] || fail "disconnected although Wi-Fi was not connected"

run "echo 4 > $SUCC; echo 0 > $BL
echo 5 > $SUCC"
[ "$(n disconnect)" = 0 ] || fail "disconnected while the screen was off"
run "echo 4 > $SUCC; echo 0 > $BL
echo 5 > $SUCC
echo 400 > $BL"
[ "$(n disconnect)" = 1 ] || fail "two suspends with the screen off: $(n disconnect) reconnects instead of 1 when it came on"

run "echo 4 > $SUCC
echo on > $T/ps"
[ "$(cat "$T/ps")" = off ] || fail "power saving that came back after the resume was left on"
! grep -q unexpected "$T/calls" || fail "unexpected iw call: $(cat "$T/calls")"

# Which laptops: WIFI_RESUME=auto (iwlmld, Intel Wi-Fi 7) | 1 (any driver) | 0 (never)
run "echo 4 > $SUCC" auto iwlmvm; [ ! -s "$T/calls" ] || fail "iwlmvm: reconnected although nothing was slow"
grep -q 'watching the speed' "$T/log" || fail "iwlmvm: not watched"
run "echo 4 > $SUCC" auto mt7921e; [ ! -s "$T/calls" ] || fail "active by default with another driver"
grep -q 'not needed' "$T/log" || fail "another driver: not said"

# iwlmvm: the speed. speed SIGNAL RX TX: what "iw link" says from then on; every round 1 MB arrives, or $T/perround
cat > "$T/bin/iw2" <<'IW'
#!/bin/sh
if [ "$*" = "dev wlan0 link" ] && [ -e "$T/link" ]; then
  b=$(($(cat "$T/bytes") + $(cat "$T/perround"))); echo $b > "$T/bytes"; read -r s rx tx < "$T/speed"
  printf 'Connected to 00:11:22:33:44:55 (on wlan0)\n\tSSID: My tx bitrate: 1.0 net\n\tfreq: 5180.0\n\tRX: %s bytes (900 packets)\n\tTX: 77 bytes (3 packets)\n\tsignal: %s dBm\n\trx bitrate: %s MBit/s\n\ttx bitrate: %s MBit/s 80MHz HE-MCS 11\n\n' $b $s $rx $tx
else exec iw "$@"; fi
IW
chmod +x "$T/bin/iw2"
watch() { # ROUNDS SPEED [SCRIPT] [BYTES PER ROUND]
  echo 3 > "$SUCC"; echo 400 > "$BL"; echo on > "$T/ps"; : > "$T/link"; : > "$T/calls"; rm -f "$T/log"; echo 5000 > "$T/bytes"
  echo "$2" > "$T/speed"; echo "${4:-1000000}" > "$T/perround"; printf '%s\n' "${3:-}" > "$T/script"; echo "iwlmvm 500000 0 - Live 0x0" > "$T/modules"
  DESSERT_IW=iw2 DESSERT_SYSFS_ROOT="$T/sys" DESSERT_PROC_MODULES="$T/modules" DESSERT_WIFI_ROUNDS=$1 sh "$ROOT/usb/wifi_resume.sh" "$T/log" auto
}
watch 12 "-50 1200.9 1080.6"; [ ! -s "$T/calls" ] || fail "a fast link was touched"
watch 12 "-50 6.0 1080.6"; [ "$(n disconnect)" = 1 ] && [ "$(cat "$T/ps")" = off ] || fail "slow receiving: not repaired once"
grep -q 'slow for 40 s.*signal -50 dBm, receives at 6, sends at 1080 MBit/s, power saving: on' "$T/log" || fail "the slow link is not described"
! grep -qi 'My tx\|00:11' "$T/log" || fail "the log has the network's name or address"
watch 12 "-50 1200.9 6.5"; [ "$(n disconnect)" = 1 ] || fail "slow sending: not repaired"
watch 4 "-50 6.0 6.0"; [ ! -s "$T/calls" ] || fail "repaired after less than 40 s"
watch 12 "-80 6.0 6.0"; [ ! -s "$T/calls" ] || fail "a weak signal was taken for the fault"
watch 12 "-50 6.0 6.0" "" 2000; [ ! -s "$T/calls" ] || fail "judged without traffic"
watch 12 "-50 6.0 6.0" "

echo '-50 1200.9 1080.6' > $T/speed
echo '-50 6.0 6.0' > $T/speed


echo 0 > $BL"; [ ! -s "$T/calls" ] || fail "four slow looks that were not in a row, or with the screen off, counted"
watch 400 "-50 6.0 6.0" "$(i=0; while [ $i -lt 399 ]; do echo ": > $T/link"; i=$((i+1)); done)"
[ "$(n disconnect)" = 3 ] || fail "an access point that stays slow: $(n disconnect) reconnects instead of 3"
watch 6 "-50 1200.9 1080.6" "echo 4 > $SUCC"; grep -q 'after sleep 4: 5180 MHz, signal -50 dBm, receives at 1200, sends at 1080 MBit/s' "$T/log" || fail "the link after a sleep is not logged"
watch 12 "-50 6.0 6.0" "




: > $T/link; echo on > $T/ps"; [ "$(cat "$T/ps")" = off ] || fail "power saving that came back after a repair was left on"
run "echo 4 > $SUCC" 1 iwlmvm; [ "$(n disconnect)" = 1 ] || fail "WIFI_RESUME=1 ignored"
run "echo 4 > $SUCC" 0; [ ! -s "$T/calls" ] || fail "WIFI_RESUME=0 ignored"

# Wiring: the service (init refuses one without a seclabel), its start, and every list of files that go on a stick
sed -n '/^service dessert_wifi_resume /,/^$/p' "$ROOT/usb/hook.sh" > "$T/rc"
grep -q 'wifi_resume\.sh /postinstall/dessert/logs/boot-\$N/wifi-resume\.txt ' "$T/rc" || fail "hook.sh has no dessert_wifi_resume service"
grep -qx '    seclabel u:r:shell:s0' "$T/rc" || fail "service without a seclabel"
grep -qx '    start dessert_wifi_resume' "$ROOT/usb/hook.sh" || fail "the service is never started"
for f in tools/build_windows.py tools/deploy_stick.sh tools/install_dualboot.sh tools/make_dessert86_image.sh usb/install.sh; do
  grep -q 'wifi_resume\.sh' "$ROOT/$f" || fail "$f does not copy wifi_resume.sh"
done
grep -q '^#WIFI_RESUME=' "$ROOT/usb/dessert.cfg" || fail "WIFI_RESUME is not in dessert.cfg"
echo WIFI_RESUME_TEST_PASS
