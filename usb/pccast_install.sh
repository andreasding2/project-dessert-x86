#!/system/bin/sh
# PC Cast boot task (started by hook.sh's gbos_pccast_install init service at boot_completed, as root). Two jobs:
#   1. Install/update the PC Cast laptop app (pc-cast.apk) with pm, only when its bytes changed (sha stored in /data).
#   2. Make the root uinput helper runnable and launch it (it listens on /dev/socket/pccast for the app's touches).
# Mirrors usb/apps_install.sh / usb/sysupdate.sh "install-app". The app itself is unprivileged; injection happens only
# in the helper, which this script (root) starts.
#   pccast_install.sh G [BOOTN]
G=${1:-/postinstall/dessert}
N=${2:-0}
LOG=$G/logs/boot-$N/pccast.txt
mkdir -p "$G/logs/boot-$N" 2>/dev/null
exec >>"$LOG" 2>&1
echo "=== pccast_install $(date) ==="

APK=$G/pc-cast.apk
HELPER_SRC=$G/pc-cast-uinput-helper
HELPER=/data/local/tmp/pc-cast-uinput-helper
STAMP=/data/local/tmp/.pc-cast.sha256

# 1. app
if [ -s "$APK" ]; then
  new=$(sha256sum "$APK" 2>/dev/null | cut -d' ' -f1)
  old=$(cat "$STAMP" 2>/dev/null)
  if [ "$new" != "$old" ]; then
    echo "installing pc-cast.apk ($new)"
    if pm install -r -g "$APK"; then echo "$new" > "$STAMP"; else echo "pm install failed"; fi
  else
    echo "pc-cast.apk unchanged"
  fi
else
  echo "no pc-cast.apk"
fi

# 2. helper: copy to an exec-capable path, make it runnable, launch if not already running
if [ -s "$HELPER_SRC" ]; then
  cp "$HELPER_SRC" "$HELPER" && chmod 0755 "$HELPER"
  if pgrep -f pc-cast-uinput-helper >/dev/null 2>&1; then
    echo "helper already running"
  else
    echo "starting helper"
    "$HELPER" &
  fi
else
  echo "no helper binary"
fi
echo "=== pccast_install done ==="
