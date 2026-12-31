#!/bin/sh
# The installer's graphical screens: usb/installer/ui.sh, the pictures and keys of "dessert-splash panel" (tools/bootsplash/panel.c), and the
# start menu of usb/stage0_init.sh with them. No framebuffer here: a stand-in plays the panel for the shell side, and panel-render shows what
# the keys do. The real panel on a real kernel: tools/qemu_installer_ui_test.py.   Prints INSTALLER_UI_TEST_PASS.
set -u
ROOT=$(cd "$(dirname "$0")/.." && pwd); B=$ROOT/usb/installer/bin/dessert-splash; U=$ROOT/usb/installer/ui.sh
SH="$ROOT/kernel/out/busybox sh"; [ -x "$ROOT/kernel/out/busybox" ] || { echo "kernel/out/busybox is missing: tools/fetch_busybox.sh"; exit 1; }
T=$(mktemp -d "${TMPDIR:-/tmp}/instui.XXXXXX"); trap 'rm -rf "$T"' EXIT
bad=0 n=0
is() { n=$((n + 1)); if [ "$2" = "$3" ]; then echo "ok - $1"; else echo "FAIL $1: wanted '$2', got '$3'"; bad=$((bad + 1)); fi; }

# ---- keys: what a screen answers
key() { "$B" panel-render "$T/$1" "$T/o.ppm" 1280 720 1 "$(printf "$2")" 2>&1; }
up='\033[A' down='\033[B' esc='\033'
printf 'screen=menu\nid=1\ntitle=How\nitem=1|split||One|x\nitem=2|disk|d|Two|x\nitem=|x||Cancel|\nesc=\n' > "$T/menu"
printf 'screen=menu\nid=1\nitem=1|usb||A|\nitem=2|usb||B|\nitem=3|usb||C|\ndefault=3\ntimeout=9\n' > "$T/def"
printf 'screen=menu\nid=1\nitem=|x||Cancel|\nitem=yes|install||Go|\ndefault=\nesc=\n' > "$T/safe"
printf 'screen=input\nid=1\ncard=Serial|AbC-12|m\n' > "$T/input"
is "Enter takes the first line" "answer:1" "$(key menu '\r')"
is "down, Enter" "answer:2" "$(key menu "$down\r")"
is "up goes round to the last" "answer:" "$(key menu "$up\r")"
is "a number only moves" "" "$(key menu 2)"
is "a number and Enter" "answer:2" "$(key menu '2\r')"
is "a number that is not there" "answer:1" "$(key menu '9\r')"
is "Esc cancels" "answer:" "$(key menu "$esc")"
is "Esc does nothing without esc=" "" "$(key def "$esc")"
is "the default is chosen" "answer:3" "$(key def '\r')"
is "an empty default: Enter cancels" "answer:" "$(key safe '\r')"
is "letters do nothing in a menu" "answer:1" "$(key menu 'yes\r')"
is "function keys do nothing" "answer:1" "$(key menu '\033[[A\033[15~\r')"
is "typing" "answer:AbC-12" "$(key input 'AbC-12\r')"
is "typing, corrected" "answer:AbC-12" "$(key input 'AbX\177C-1222\177\b\r')"
is "arrows are not typed" "answer:Ab" "$(key input "A$up$down"'b\r')"
is "Enter on an empty line" "answer:" "$(key input '\r')"
is "Esc is an empty answer" "answer:" "$(key input "abc$esc")"

# ---- pictures: every kind, at every size, and files that are no use
printf 'screen=steps\naccent=Installing\nstep=done|A\nstep=now|B\nstep=next|C\npct=62\nleft=5 of 8 MB\n' > "$T/steps"
{ echo 'screen=menu'; echo 'accent=Not installed'; echo 'tone=danger'; printf 'text=%s\n' "$(printf 'word %.0s' $(seq 1 150))" "$(head -c 500 /dev/zero | tr '\0' x)"; echo 'item=|update||Restart|'; } > "$T/long"
{ echo screen=menu; for i in $(seq 1 30); do echo "item=$i|disk||Disk $i|x"; done; } > "$T/many"
head -c 6000 /dev/urandom > "$T/junk"; : > "$T/empty"
drawn() { # FILE SIZE: more than the background is there, and the file is whole
  "$B" panel-render "$T/$1" "$T/p.ppm" ${2%x*} ${2#*x} 3 > /dev/null 2>&1 || return 1
  [ "$(stat -c %s "$T/p.ppm")" = $((${2%x*} * ${2#*x} * 3 + 8 + ${#2})) ] || return 1
  [ -n "${3:-}" ] || { "$B" panel-render "$T/empty" "$T/e.ppm" ${2%x*} ${2#*x} 3 > /dev/null 2>&1; ! cmp -s "$T/p.ppm" "$T/e.ppm"; }
}
for s in 800x600 1366x768 1920x1080 1200x1920 2560x1600 3840x2160 7680x4320; do
  for f in menu input steps long; do drawn $f $s && r=yes || r=no; is "$f at $s" yes $r; done
done
for f in many junk; do drawn $f 1920x1080 x && r=yes || r=no; is "$f" yes $r; done

# ---- the shell side, with a stand-in for the panel: it answers question N with line N of $T/say; the line DIE ends it, NOSTART never starts
cat > "$T/fake" <<'E2'
#!/bin/sh
[ "$1" = panel ] || exit 0
grep -q NOSTART "$SAY" && exit 1
: > "$2/ready"
while :; do
  if [ -f "$2/screen" ]; then
    id=$(sed -n 's/^id=//p' "$2/screen")
    if [ -n "$id" ] && [ ! -f "$2/did.$id" ]; then
      cp "$2/screen" "$2/did.$id"; a=$(sed -n "${id}p" "$SAY")
      [ "$a" != DIE ] || exit 1
      echo "$a" > "$2/part"; mv "$2/part" "$2/answer.$id"
    fi
  fi
  sleep 0.05
done
E2
chmod 755 "$T/fake"; export SAY="$T/say"
ui() { # SAY-LINES SCRIPT
  rm -rf "$T/ui"; printf "$1" > "$SAY"
  timeout 20 $SH -c "UI_DIR=$T/ui; . '$U'; ui_start '$T/fake'; $2
    ui_stop" 2>&1
}
is "a question is answered" "1 yes" "$(ui 'yes\n' 'ui_q menu A B; ui_item yes x C; ui_ask; echo $UI $REPLY')"
is "two questions, each its own answer" "a b" "$(ui 'a\nb\n' 'ui_q menu A B; ui_ask; r=$REPLY; ui_q input A B; ui_ask; echo $r $REPLY')"
is "an answer keeps its spaces and signs" 'a  $b\c*' "$(ui 'a  $b\\\\c*\n' 'ui_q input A B; ui_ask; echo "$REPLY" | cat')"
is "the panel dies: ask in text" "text 0" "$(ui 'DIE\n' 'ui_q menu A B; ui_ask || echo text $UI')"
is "no panel: text" "text 0" "$(ui 'NOSTART\n' 'ui_q menu A B; ui_ask || echo text $UI')"
is "a separator and a line break in a name" "item=1|disk||My/disk 2|x y" "$(ui 'a\n' 'ui_q menu A B; ui_item 1 disk "My|disk
2" "x
y"; ui_ask; grep ^item= $UI_DIR/did.1')"
is "the progress view" "step=done|One step=now|Two step=next|Three pct=50 left=half" \
  "$(ui '' 'ui_steps "" T s One Two Three; ui_step 2; ui_pct 5 10 half; echo $(grep "^step\|^pct\|^left" $UI_DIR/screen)')"
is "no progress when it is over 100, and none of zero" "pct=100 pct=0" "$(ui '' 'ui_steps "" T s One; ui_pct 20 10 x; a=$(grep ^pct $UI_DIR/screen); ui_pct 0 0 x; echo $a $(grep ^pct $UI_DIR/screen)')"
is "a detail outside the progress view changes nothing" "none" "$(ui '' 'ui_detail x; [ -f $UI_DIR/screen ] || echo none')"

# ---- the start menu
{ sed -n '/^cfg_value() {/,/^START=installed$/p' "$ROOT/usb/stage0_init.sh" | sed "s#/ui/#$T/ui/#g; s#/a11y/#$T/a11y/#g; s#> */dev/tty1#>> $T/screen#; s#< */dev/tty1#< $T/keys#g"; } > "$T/menu.sh"
menu() { # SAY SYS KEYS
  rm -rf "$T/ui"; mkdir "$T/ui"; cp "$U" "$T/ui/ui.sh"; cp "$T/fake" "$T/ui/dessert-splash"; printf "$1" > "$SAY"; echo "$3" > "$T/keys"; : > "$T/screen"
  timeout 30 $SH -c "UI_DIR=$T/ui SYS=$2; log() { :; }; chvt() { :; }; clear() { :; }; . '$T/menu.sh'; boot_menu 5
    echo \$START \$([ -f $T/ui/pid ] && echo graphical || echo console) \$([ -s $T/screen ] && echo text)
    [ ! -f $T/ui/pid ] || ui_stop" 2>&1 | tail -n 1
}
is "start menu: try it" "live console" "$(menu '1\n' /dev/x '')"
is "start menu: install, the screen stays" "install graphical" "$(menu '2\n' /dev/x '')"
is "start menu: the installed system" "installed console" "$(menu '3\n' /dev/x '')"
is "start menu: the panel dies, text menu" "install console text" "$(menu 'DIE\n' /dev/x 2)"
is "start menu: no graphical screen" "live console text" "$(menu 'NOSTART\n' '' 1)"
menu '1\n' '' '' > /dev/null; is "no line for an installed system when there is none" "2 default=1" "$(grep -c ^item= "$T/ui/did.1") $(grep ^default "$T/ui/did.1")"
: > "$T/x"; mkdir -p "$T/a11y"; : > "$T/a11y/active"; is "the screen reader gets the text menu" "install console text" "$(menu '1\n' /dev/x 2)"; rm -r "$T/a11y"

# ---- install.sh: every answer it acts on can be given on the screen, and erasing takes typed words
I=$ROOT/usb/install.sh
for v in ENCRYPT CONTINUE GROW DOWNGRADE yes; do grep -q "ui_item $v " "$I" && r=yes || r=no; is "install.sh has a line for $v" yes $r; done
is "a full erase has no menu line that answers it" 0 "$(sed -n '/ui_q input "Erase"/,/ask "\$1"/p' "$I" | grep -c ui_item)"
is "ui.sh is part of a stick" yes "$(git -C "$ROOT" check-ignore -q usb/installer/ui.sh && echo ignored || echo yes)"
[ $bad = 0 ] && echo "INSTALLER_UI_TEST_PASS ($n cases)" || { echo "$bad of $n FAILED"; exit 1; }
