# The installer's screens, sourced by usb/install.sh and, for the start menu, by stage0 (usb/stage0_init.sh, from a copy in memory).
# installer/bin/dessert-splash panel draws them and reads the keyboard (tools/bootsplash/panel.c describes the file it is given). Everything
# here can fail: then UI=0, the console shows its text again, and whoever asked goes on with the text version.
#
#   ui_start PROGRAM          start the panel, or go on with the one that runs; returns 1 when there is no graphical screen
#   ui_stop                   end it; the text console is back
#   ui_q TYPE TITLE ACCENT [SUB]   begin a question (menu, input). Then what belongs to it:
#     ui_item VALUE ICON TITLE [DESCRIPTION] [d]      a line of the menu; d: dangerous
#     ui_set KEY VALUE                                any other line of the file
#   ui_ask [SECONDS]          show it; the answer is in REPLY. Returns 1 when the panel is gone: ask in text
#   ui_steps TITLE ACCENT SUB STEP...    the progress view; ui_step N: that step runs now; ui_detail TEXT; ui_pct DONE TOTAL TEXT
UI=${UI:-0} UI_DIR=${UI_DIR:-/ui} UI_ID=${UI_ID:-0} UI_Q= UI_NOW=0

ui_alive() { [ -f $UI_DIR/pid ] && kill -0 "$(cat $UI_DIR/pid)" 2>/dev/null; }
ui_start() { # PROGRAM
  UI=0
  if ! ui_alive; then
    mkdir -p $UI_DIR && rm -f $UI_DIR/ready $UI_DIR/pid $UI_DIR/screen $UI_DIR/answer.*
    [ "$1" = $UI_DIR/dessert-splash ] || cp "$1" $UI_DIR/dessert-splash || return 1
    chmod 755 $UI_DIR/dessert-splash
    $UI_DIR/dessert-splash panel $UI_DIR < /dev/null > /dev/null 2> $UI_DIR/log &
    echo $! > $UI_DIR/pid
    _uw=0
    until [ -f $UI_DIR/ready ]; do
      if [ $_uw -ge 100 ] || ! ui_alive; then ui_stop; return 1; fi
      sleep 0.1; _uw=$((_uw + 1))
    done
  fi
  UI=1
}
ui_stop() {
  if ui_alive; then
    _up=$(cat $UI_DIR/pid); kill $_up 2>/dev/null
    _uw=0; while kill -0 $_up 2>/dev/null && [ $_uw -lt 30 ]; do sleep 0.1; _uw=$((_uw + 1)); done
    kill -9 $_up 2>/dev/null
  fi
  [ ! -x $UI_DIR/dessert-splash ] || $UI_DIR/dessert-splash text 2>/dev/null      # when it could not do that itself
  rm -f $UI_DIR/pid $UI_DIR/ready
  UI=0 UI_NOW=0 UI_Q=
}
# One line of the file: no line breaks, and "|" separates fields.
ui_clean() { printf '%s' "$1" | tr '\n|' ' /'; }
ui_set() { UI_Q="$UI_Q$1=$(printf '%s' "$2" | tr '\n' ' ')
"; }
ui_q() { # TYPE TITLE ACCENT [SUB]
  UI_Q=
  ui_set screen "$1"; ui_set title "$2"; ui_set accent "$3"; ui_set sub "$4"
}
ui_item() { UI_Q="${UI_Q}item=$1|$2|$5|$(ui_clean "$3")|$(printf '%s' "$4" | tr '\n' ' ')
"; }
ui_show() { printf '%s' "$1" > $UI_DIR/screen.part && mv -f $UI_DIR/screen.part $UI_DIR/screen; }
ui_ask() { # [SECONDS until the menu's default is the answer]
  [ $UI = 1 ] && [ -n "$UI_Q" ] || { UI_Q=; return 1; }
  UI_ID=$((UI_ID + 1)); UI_NOW=0
  [ -z "$1" ] || ui_set timeout $1
  ui_set id $UI_ID
  ui_show "$UI_Q"; UI_Q=
  while [ ! -f $UI_DIR/answer.$UI_ID ]; do
    ui_alive || { ui_stop; return 1; }
    sleep 0.1
  done
  REPLY=$(cat $UI_DIR/answer.$UI_ID); rm -f $UI_DIR/answer.$UI_ID
}

ui_steps() { # TITLE ACCENT SUB STEP...
  UI_HEAD="screen=steps
title=$1
accent=$2
sub=$3
footer=Do not switch the computer off
"
  shift 3
  UI_STEPS=; for _us; do UI_STEPS="$UI_STEPS$_us
"; done
  ui_step 1
}
ui_step() { UI_NOW=$1 UI_DETAIL= UI_BAR=; ui_draw; }
ui_detail() { [ $UI_NOW = 0 ] || { UI_DETAIL=$(echo $1); ui_draw; }; }      # echo: without the spaces around it
ui_pct() { # DONE TOTAL TEXT
  _upc=$(( $1 * 100 / ($2 > 0 ? $2 : 1) )); [ $_upc -le 100 ] || _upc=100
  UI_BAR="pct=$_upc
left=$3
"; ui_draw; UI_BAR=
}
ui_draw() {
  [ $UI = 1 ] && [ $UI_NOW != 0 ] || return 0
  ui_alive || { ui_stop; return 0; }
  ui_show "$UI_HEAD$(printf '%s' "$UI_STEPS" | awk -v now=$UI_NOW '{ print "step=" (NR < now ? "done" : NR == now ? "now" : "next") "|" $0 }')
${UI_BAR}detail=$UI_DETAIL
"
}
