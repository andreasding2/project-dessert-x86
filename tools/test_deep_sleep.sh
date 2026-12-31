#!/bin/sh
# Host test for DEEP_SLEEP (hook.sh dessert_deep_sleep: ACPI S3 instead of s2idle), on a fake /sys/power/mem_sleep. Prints DEEP_SLEEP_TEST_PASS.
set -u
ROOT=$(cd "$(dirname "$0")/.." && pwd); H=$ROOT/usb/hook.sh; C=$ROOT/usb/dessert.cfg
T=$(mktemp -d "${TMPDIR:-/tmp}/deep.XXXXXX"); trap 'rm -rf "$T"' EXIT
FAILS=0; check() { if eval "$2"; then echo "ok - $1"; else echo "FAIL: $1"; FAILS=$((FAILS + 1)); fi; }
sed -n '/^# --- deep sleep/,/^# --- end deep sleep ---$/p' "$H" > "$T/fn.sh"; [ -s "$T/fn.sh" ] || { echo "FAIL: block not found in hook.sh"; exit 1; }
. "$T/fn.sh"
sed -n '/^dessert_slate_sleep_rc() {/,/^}$/p' "$H" > "$T/slate.sh"
. "$T/slate.sh"
check "Slate automatic: screen only" 'dessert_slate_sleep_rc 0 | grep -q "write /sys/power/wake_lock dessert-slate-nosuspend"'
for mode in light 1; do
  check "Slate $mode: no wake lock" '[ "$(dessert_slate_sleep_rc "$mode")" = "    write /sys/module/printk/parameters/console_suspend Y" ]'
done
F=$T/mem_sleep; go() { printf '%s\n' "$1" > "$F"; O=$(dessert_deep_sleep "$F" "$2" 2>&1); }
go '[s2idle] deep' 1; check "on: deep is chosen" "[ \"\$(cat $F)\" = deep ] && [ \"\$O\" = 'deep (DEEP_SLEEP=1)' ]"
go '[s2idle] deep' 0; check "off: nothing is written, the modes are reported" "[ \"\$(cat $F)\" = '[s2idle] deep' ] && [ \"\$O\" = '[s2idle] deep' ]"
go '[s2idle] deep' yes; check "any other value: nothing is written" "[ \"\$(cat $F)\" = '[s2idle] deep' ]"
go 's2idle [deep]' 0; check "off on a laptop whose own default is deep: stays deep" "[ \"\$(cat $F)\" = 's2idle [deep]' ]"
go '[s2idle]' 1; check "on without support: nothing is written, the log says so" "[ \"\$(cat $F)\" = '[s2idle]' ] && echo \"\$O\" | grep -q 'not supported'"
go '[s2idle] shallow' 1; check "shallow is not deep" "[ \"\$(cat $F)\" = '[s2idle] shallow' ]"
go 's2idle [deep]' light; check "light: s2idle is chosen on a laptop whose own default is deep" "[ \"\$(cat $F)\" = s2idle ] && [ \"\$O\" = 's2idle (DEEP_SLEEP=light)' ]"
go '[s2idle]' light; check "light on a laptop with nothing else" "[ \"\$(cat $F)\" = s2idle ]"
DESSERT_DMI=$T/dmi; mkdir "$DESSERT_DMI"; echo 'ThinkPad X13 Yoga Gen 2' > "$DESSERT_DMI/product_version"
go 's2idle [deep]' 0; check "ThinkPad X13 Yoga Gen 2, automatic: s2idle" "[ \"\$(cat $F)\" = s2idle ]"
go 's2idle [deep]' 1; check "ThinkPad X13 Yoga Gen 2, deep asked for: deep" "[ \"\$(cat $F)\" = deep ]"
echo 'ThinkPad X13 Yoga Gen 3' > "$DESSERT_DMI/product_version"
go 's2idle [deep]' 0; check "another ThinkPad: stays as it is" "[ \"\$(cat $F)\" = 's2idle [deep]' ]"
rm "$F"; O=$(dessert_deep_sleep "$F" 1 2>&1); check "no such file: no error, not created" "[ \"\$O\" = 'no sleep modes' ] && [ ! -e '$F' ]"
check "hook.sh runs it with DEEP_SLEEP, 0 when unset, and logs it" "grep -qF '\$(dessert_deep_sleep /sys/power/mem_sleep \"\${DEEP_SLEEP:-0}\")' '$H'"
B=$(sed -n '/^#@option DEEP_SLEEP$/,/^#DEEP_SLEEP=1$/p' "$C")
check "dessert.cfg: a choice of three, automatic by default" "printf '%s\n' \"\$B\" | grep -qx '#@values 0=Automatic | light=Light | 1=Deep' && printf '%s\n' \"\$B\" | grep -qx '#@default 0' && ! grep -q '^DEEP_SLEEP' '$C'"
check "dessert.cfg: the switch's text warns that waking can fail, and what to do" "printf '%s\n' \"\$B\" | grep '^#@help' | grep -q 'Warning: some laptops do not wake' && printf '%s\n' \"\$B\" | grep -q 'hold the power button'"
check "sh -n hook.sh" "sh -n '$H'"
[ $FAILS = 0 ] && { echo DEEP_SLEEP_TEST_PASS; exit 0; }
echo "$FAILS FAILED"; exit 1
