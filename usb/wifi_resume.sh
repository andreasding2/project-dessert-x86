#!/system/bin/sh
# Wi-Fi that crawls after sleep (gbOS86 #163: Intel BE201, Yoga 7 14ILL10, ~4 Mbps after a resume until Wi-Fi is switched off and on).
# Intel's Wi-Fi 7 driver (iwlmld) keeps a bad receive rate after s2idle. Once after a real suspend, when the screen is on, this
# disconnects wlan0 (wpa_supplicant connects again by itself) and it keeps Wi-Fi power saving off while the screen is on.
# Idea: n0white/gbos-x86 7ee1211 (Surface Laptop 7, where it was tested); our own code.
# Waiting for the screen matters: Android suspends many times a night, and each reconnect costs power and drops connections.
# Older Intel cards (iwlmvm: AX201, AX211 ...) crawl only now and then, and most never do. They are only watched: when data flows, the
# signal is good and the card still uses a very low speed for 40 seconds, power saving goes off and Wi-Fi reconnects. At most three times a
# start, ten minutes apart, so a slow access point is not disconnected again and again. The log has the link's speeds, never names or addresses.
# Usage: wifi_resume.sh LOG auto|1|0 (WIFI_RESUME in dessert.cfg): auto = iwlmld after each sleep, iwlmvm when it is slow; 1 = any Wi-Fi
# driver after each sleep; 0 = never.
# Run by the hook's dessert_wifi_resume service from boot_completed on. The DESSERT_* variables are for tools/test_wifi_resume.sh.
LOG=${1:-/dev/null}; MODE=${2:-auto}
IW=${DESSERT_IW:-/vendor/bin/iw}
SYS=${DESSERT_SYSFS_ROOT:-/sys}
MODS=${DESSERT_PROC_MODULES:-/proc/modules}
ROUNDS=${DESSERT_WIFI_ROUNDS:-0}   # 0 = forever
exec >> "$LOG" 2>&1
WATCH=0
case "$MODE" in
  0) echo "off (WIFI_RESUME=0)"; exit 0 ;;
  1) ;;
  *) i=0
     while ! grep -q '^iwlmld ' "$MODS"; do
       grep -q '^iwlmvm ' "$MODS" && { WATCH=1; break; }
       i=$((i+1)); [ $i -gt 15 ] && { echo "not needed: the Wi-Fi driver is not iwlmld or iwlmvm (WIFI_RESUME=1 turns it on anyway)"; exit 0; }
       sleep 2
     done ;;
esac
suspends() { cat "$SYS/power/suspend_stats/success" 2>/dev/null || echo 0; }
screen_on() { # a backlight above 0; a PC without a backlight counts as on
  _any=0
  for _b in "$SYS"/class/backlight/*/brightness; do
    [ -e "$_b" ] || continue
    _any=1; [ "$(cat "$_b" 2>/dev/null)" = 0 ] || return 0
  done
  [ $_any = 0 ]
}
# The link in whole numbers: FREQ (MHz) SIGNAL (dBm) RX TX (MBit/s) BYTES (received). Nothing when not connected, or when a number is missing.
link() {
  "$IW" dev wlan0 link 2>/dev/null | tr -d '\r' | {
    f= s= rx= tx= b= c=0
    while read -r _k _v _w _x; do
      case "$_k" in
        Connected) c=1 ;;
        freq:) f=${_v%%.*} ;;
        signal:) s=${_v%%.*} ;;
        RX:) b=$_v ;;
        rx) rx=${_w%%.*} ;;
        tx) tx=${_w%%.*} ;;
      esac
    done
    [ $c = 1 ] && [ -n "$f" ] && [ -n "$s" ] && [ -n "$rx" ] && [ -n "$tx" ] && [ -n "$b" ] && echo "$f $s $rx $tx $b"
  }
}
words() { echo "$1 MHz, signal $2 dBm, receives at $3, sends at $4 MBit/s"; }
# One look at the link, every 10 s with the screen on. Slow: more than 50 kB came since the last look, at 30 MBit/s or less in one direction, with
# a good signal. Broadcasts always come slowly, so one look says little; four in a row do.
check_speed() {
  _l=$(link); [ -n "$_l" ] || { bytes=; slow=0; return 0; }
  set -- $_l
  if [ $renew = 1 ]; then renew=0; echo "$(date) after sleep $now: $(words $_l)"; fi
  _d=0; [ -z "$bytes" ] || _d=$(($5 - bytes)); bytes=$5
  if [ $_d -gt 50000 ] && [ "$2" -ge -67 ] && { [ "$3" -le 30 ] || [ "$4" -le 30 ]; }; then slow=$((slow+1)); else slow=0; fi
  [ $slow -ge 4 ] || return 0
  slow=0
  [ $fixes -lt 3 ] && [ $r -ge $next ] || return 0
  fixes=$((fixes+1)); next=$((r+60)); bytes=
  echo "$(date) slow for 40 s (sleeps so far: $now): $(words $_l), power saving: $("$IW" dev wlan0 get power_save 2>/dev/null | sed 's/.*: *//')"
  "$IW" dev wlan0 set power_save off 2>/dev/null; psoff=1
  "$IW" dev wlan0 disconnect 2>/dev/null && echo "$(date) reconnected ($fixes of 3), power saving stays off until the restart"
}
[ $WATCH = 0 ] && echo "$(date) watching for resumes (WIFI_RESUME=$MODE)" || echo "$(date) watching the speed (iwlmvm)"
last=$(suspends); renew=0; r=0; bytes=; slow=0; fixes=0; next=0; psoff=0
while :; do
  now=$(suspends)
  [ "$now" = "$last" ] || { renew=1; last=$now; }
  if [ $WATCH = 1 ]; then
    if screen_on; then
      check_speed
      [ $psoff = 0 ] || ! "$IW" dev wlan0 get power_save 2>/dev/null | grep -q 'Power save: on' || "$IW" dev wlan0 set power_save off 2>/dev/null
    else
      bytes=; slow=0
    fi
  elif screen_on; then
    if [ $renew = 1 ]; then
      renew=0
      if "$IW" dev wlan0 link 2>/dev/null | grep -q '^Connected to'; then
        "$IW" dev wlan0 disconnect 2>/dev/null && echo "$(date) resumed (suspend $now): Wi-Fi reconnected"
        sleep 2
      fi
    fi
    "$IW" dev wlan0 get power_save 2>/dev/null | grep -q 'Power save: on' && "$IW" dev wlan0 set power_save off 2>/dev/null
  fi
  r=$((r+1)); [ "$ROUNDS" -gt 0 ] && [ $r -ge "$ROUNDS" ] && break
  sleep 10
done
exit 0
