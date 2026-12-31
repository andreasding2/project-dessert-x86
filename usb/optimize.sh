#!/system/bin/sh
# Settings made while Android runs, that hook.sh cannot make in Google's files before.
#   optimize.sh               dessert_optimize (dessert.rc), once after boot_completed
#   optimize.sh setup-done    only dessert_setup_done: Google's setup assistant is over (SKIP_SETUP=1)
#   optimize.sh talkback talkback  only dessert_talkback: the screen reader on, once (ACCESSIBILITY in dessert.cfg is the second word)
#   optimize.sh cpu MODE      only dessert_cpu_power MODE (dessert.rc runs "cpu balanced" at boot_completed)
#   optimize.sh cpu-limits [watch]  only dessert_cpu_limits; watch: again each time the charger is plugged in or out
#   optimize.sh touchpad      only dessert_touchpad_defaults (dessert.rc, when user 10's storage is unlocked)
#   optimize.sh battery-apps  only dessert_battery_apps (tests)
#   optimize.sh appcast       only dessert_appcast (tests)
#   optimize.sh bluetooth-chip 0|1  only dessert_bluetooth_chip (dessert.rc, as soon as Android starts)
#   optimize.sh app-images    only dessert_app_images (dessert.rc, at boot_completed)

# --- battery state of Chrome and the Google app (tested by tools/test_battery_apps.sh) ---
# gbOS86 issue 147: Settings shows both as "Unrestricted" on a fresh install. Neither is on Google's sysconfig power-save
# allowlists, so the cause is not known yet: dessert_battery_apps logs one "dessert-battery:" line per app to the kernel log
# (kmsg.log): its deviceidle allowlist entries (system / system-excidle / user) and RUN_ANY_IN_BACKGROUND for user 10.
# BATTERY_OPTIMIZE_GOOGLE=1 in dessert.cfg (ro.dessert.battery_optimize_google=1) also takes them off the deviceidle allowlist
# ("Optimized"); off by default: Chrome's web notifications and downloads and the Google app's assistant run in the background.
# DEVICEIDLE= (a command printing "dumpsys deviceidle whitelist") and KMSG= are only for tests.
DESSERT_BATTERY_APPS="com.android.chrome com.google.android.googlequicksearchbox"
dessert_battery_apps() {
    _bl=$(${DEVICEIDLE:-dumpsys deviceidle whitelist} 2>/dev/null)
    for _bp in $DESSERT_BATTERY_APPS; do
        _be=$(echo "$_bl" | awk -F, -v p="$_bp" '$2 == p { printf "%s%s", s, $1; s = "+" }')
        _br=$(cmd appops get --user 10 "$_bp" RUN_ANY_IN_BACKGROUND 2>/dev/null | head -n 1)
        _ba=
        if [ "$(getprop ro.dessert.battery_optimize_google)" = 1 ]; then
            case "+$_be+" in
                *+user+*) dumpsys deviceidle whitelist "-$_bp" >/dev/null 2>&1 && _ba="$_ba removed-user" ;;
            esac
            case "+$_be+" in
                *+system+*|*+system-excidle+*) dumpsys deviceidle sys-whitelist "-$_bp" >/dev/null 2>&1 && _ba="$_ba removed-system" ;;
            esac
            [ -n "$_be" ] || _ba=" not-allowlisted(nothing-to-do)"
        fi
        echo "dessert-battery: $_bp allowlist=${_be:-none} appops=[${_br:-?}]${_ba:+ action:$_ba}" >> "${KMSG:-/dev/kmsg}" 2>/dev/null
    done
}

# --- cpu power (tested by tools/test_power.sh) ---
# How eagerly the processor speeds up. hook.sh lets it run at full speed while Android starts; afterwards that would only cost battery.
# There are two kinds of drivers. Those with an "energy_performance_preference" (EPP: intel_pstate, amd-pstate-epp) choose the speed
# themselves, and "powersave" is their normal governor. With the others "powersave" means the lowest speed all the time, so they
# get a governor that follows the load.
# $1 = balanced     when Android has started, before Google's powertool: takes back what hook.sh set, and nothing a person or Google set
#      guard        after powertool: only frees a driver without EPP from "powersave"
#      performance  full speed for good: the processor draws the screen, or CPU_PERFORMANCE=1 (ro.dessert.cpu_performance)
# The result is one line in the kernel log. CPUFREQ and KMSG are set by the test only.
dessert_cpu_put() { [ -f "$1" ] && echo "$2" 2>/dev/null > "$1"; }
dessert_cpu_policy() { # $1 = mode, $2 = a cpufreq policy's folder
    read -r _cg < "$2/scaling_governor"
    _kind=plain; [ -f "$2/energy_performance_preference" ] && _kind=epp
    case "$1 $_kind $_cg" in
        "performance "*)
            dessert_cpu_put "$2/scaling_governor" performance
            dessert_cpu_put "$2/energy_performance_preference" performance;;
        "balanced epp "*)
            # In this order: while the governor is "performance", intel_pstate takes no other EPP.
            [ "$_cg" != performance ] || dessert_cpu_put "$2/scaling_governor" powersave
            read -r _ce < "$2/energy_performance_preference"
            [ "$_ce" != performance ] || dessert_cpu_put "$2/energy_performance_preference" balance_performance;;
        "balanced plain performance"|"balanced plain powersave"|"guard plain powersave")
            _ca=; [ ! -f "$2/scaling_available_governors" ] || read -r _ca < "$2/scaling_available_governors"
            case " $_ca " in
                *" schedutil "*) dessert_cpu_put "$2/scaling_governor" schedutil;;
                *" ondemand "*) dessert_cpu_put "$2/scaling_governor" ondemand;;
            esac;;
    esac
}
dessert_cpu_power() {
    set -- "$1" "${CPUFREQ:-/sys/devices/system/cpu/cpufreq}"
    _now=$(for _dir in "$2"/policy*; do
        [ -f "$_dir/scaling_governor" ] || continue
        dessert_cpu_policy "$1" "$_dir"
        echo $(cat "$_dir/scaling_driver" "$_dir/scaling_governor" "$_dir/energy_performance_preference" 2>/dev/null)
    done | sort | uniq -c | while read -r _count _what; do printf '; %s x %s' "$_count" "$_what"; done)
    echo "dessert-cpu: $1${_now:-; no cpufreq}" 2>/dev/null > "${KMSG:-/dev/kmsg}"
}
# --- end cpu power ---
# --- cpu limits (tested by tools/test_cpu_limits.sh) ---
# The user's own limits (Toolbox, "CPU on battery / plugged in"), one set for battery and one for the charger. dessert.cfg -> hook.sh ->
# ro.dessert.cpu_limits_battery and _ac = "MAX TURBO EPP", each "auto" (Android's own) or:
#   MAX    30-90: highest CPU speed, percent of the fastest speed (turbo included), for every core type by itself
#   TURBO  off: no Intel Turbo Boost / AMD boost
#   EPP    performance | balance_performance | balance_power | power: the CPU's energy preference; replaces the one POWER_MODE sets
# "auto" writes nothing, except to undo what the other set changed: the values from before the first change are kept in CPUSTATE (memory, gone
# at a restart). Only cpufreq files, no firmware call. Google's power HAL does not write any of them after its boot-time default (build
# 17068098: powerhint.json has only the SoC slider). One "dessert-cpu-limits:" line in the kernel log per change of the charger.
# CPUFREQ=, CPUSYS=, PSUPPLY=, CPUSTATE= and KMSG= are for tests.
dessert_on_ac() { # a charger is connected, or there is no battery at all. Batteries of mice and pens (scope Device) do not count
    _bat=
    for _ps in "${PSUPPLY:-/sys/class/power_supply}"/*; do
        [ "$(cat "$_ps/scope" 2>/dev/null)" = Device ] && continue
        case "$(cat "$_ps/type" 2>/dev/null):$(cat "$_ps/online" 2>/dev/null)" in
            Battery:*) _bat=1 ;;
            Mains:1|USB*:[12]) return 0 ;;   # (2: a USB-C charger with programmable voltage)
        esac
    done
    [ -z "$_bat" ]
}
dessert_cpu_put() { # FILE VALUE: written only when it differs
    [ "$(cat "$1" 2>/dev/null)" = "$2" ] || echo "$2" > "$1"
} 2>/dev/null
dessert_cpu_limits() { # [force]: apply the set for the present power source; without force only when the source changed
    _src=battery; dessert_on_ac && _src=ac
    [ "${1:-}" != force ] && [ "$(getprop sys.dessert.cpu_limits 2>/dev/null)" = "$_src" ] && return 0
    set -- $(getprop "ro.dessert.cpu_limits_$_src" 2>/dev/null)
    _max=${1:-auto}; _turbo=${2:-auto}; _pref=${3:-auto}
    _cf=${CPUFREQ:-/sys/devices/system/cpu/cpufreq}; _st=${CPUSTATE:-/dev/.dessert-cpu}; _said=
    mkdir -p "$_st" 2>/dev/null || return 0
    # The fastest speed of each core type, before turbo is touched: without turbo the driver reports a lower one.
    for _p in "$_cf"/policy*; do
        _k=$_st/${_p##*/}
        [ -f "$_p/cpuinfo_max_freq" ] && [ ! -s "$_k.top" ] && cat "$_p/cpuinfo_max_freq" > "$_k.top" 2>/dev/null
    done
    # Turbo first: turning it on again resets the highest speed.
    _tf=${CPUSYS:-/sys/devices/system/cpu}/intel_pstate/no_turbo; _on=0; _off=1
    [ -f "$_tf" ] || { _tf=$_cf/boost; _on=1; _off=0; }
    if [ ! -f "$_tf" ]; then [ "$_turbo" = off ] && _said="turbo: no switch on this CPU"
    elif [ "$_turbo" = off ]; then
        [ "$(cat "$_tf" 2>/dev/null)" = "$_off" ] || { : > "$_st/turbo"; dessert_cpu_put "$_tf" "$_off"; }
        [ "$(cat "$_tf" 2>/dev/null)" = "$_off" ] && _said="turbo off" || _said="turbo off refused"
    elif [ -f "$_st/turbo" ]; then
        dessert_cpu_put "$_tf" "$_on"; rm -f "$_st/turbo"; _said="turbo on again"
    fi
    for _p in "$_cf"/policy*; do
        [ -f "$_p/scaling_max_freq" ] || continue
        _k=$_st/${_p##*/}; _top=$(cat "$_k.top" 2>/dev/null)
        if [ "$_max" != auto ] && [ -n "$_top" ]; then
            _to=$((_top / 100 * _max)); _low=$(cat "$_p/cpuinfo_min_freq" 2>/dev/null)
            [ -n "$_low" ] && [ "$_to" -lt "$_low" ] && _to=$_low
            : > "$_k.max"; dessert_cpu_put "$_p/scaling_max_freq" "$_to"
        elif [ -f "$_k.max" ]; then
            dessert_cpu_put "$_p/scaling_max_freq" "$_top"; rm -f "$_k.max"
        fi
        _e=$_p/energy_performance_preference
        [ -f "$_e" ] || continue
        if [ "$_pref" != auto ]; then
            [ -f "$_k.epp" ] || cat "$_e" > "$_k.epp" 2>/dev/null
            dessert_cpu_put "$_e" "$_pref"   # (refused while the governor is "performance": CPU_PERFORMANCE=1)
        elif [ -f "$_k.epp" ]; then
            dessert_cpu_put "$_e" "$(cat "$_k.epp")"; rm -f "$_k.epp"
        fi
    done
    setprop sys.dessert.cpu_limits "$_src" 2>/dev/null
    # What the CPU has now, each distinct setting once: "2400000 kHz/balance_power"
    _all=$(for _p in "$_cf"/policy*; do [ -f "$_p/scaling_max_freq" ] && echo "$(cat "$_p/scaling_max_freq") kHz/$(cat "$_p/energy_performance_preference" 2>/dev/null || echo "no EPP")"; done | sort -u | tr '\n' ',' | sed 's/,$//; s/,/, /g')
    echo "dessert-cpu-limits: $_src: wanted max $_max, turbo $_turbo, EPP $_pref; now ${_all:-no cpufreq}${_said:+, $_said}" > "${KMSG:-/dev/kmsg}" 2>/dev/null
}
dessert_cpu_limits_epp() { # EPP: POWER_MODE has just set it for every CPU. Keep it as the value to go back to, and put the user's own over it
    [ -n "$(getprop sys.dessert.cpu_limits 2>/dev/null)" ] || return 0
    for _f in "${CPUSTATE:-/dev/.dessert-cpu}"/*.epp; do [ -f "$_f" ] && echo "$1" > "$_f"; done
    dessert_cpu_limits force
}
# --- end cpu limits ---
# --- device power saving (tested by tools/test_device_power.sh) ---
# DEVICE_POWER_SAVING=1 (ro.dessert.device_power_saving): what sits around the processor may sleep while nobody uses it. Until the next start.
#   PCI Express links   the kernel's deepest policy. Each link still only does what both of its ends say they can.
#   PCI devices         "auto": a device sleeps when its driver says that it is idle.
#   built-in USB        the same, for what the firmware calls "fixed". What you plug in stays awake.
# Left alone: ath11k Wi-Fi, which loses its connection then (hook.sh dessert_ath11k_wifi_tuning); graphics, USB controllers and bridges, for
# which the kernel or the driver has chosen already; keyboards, mice, touchscreens (the first touch would be lost) and disks on USB.
# One line in the kernel log. DEVSYS= and KMSG= are for tests.
dessert_device_power() {
    _ds=${DEVSYS:-/sys}; _np=0; _nu=0
    _pol=$_ds/module/pcie_aspm/parameters/policy
    # (a BIOS can forbid it: then the kernel refuses)
    { echo powersupersave > "$_pol"; } 2>/dev/null
    _link=$(sed 's/.*\[\(.*\)\].*/\1/' "$_pol" 2>/dev/null)
    for _d in "$_ds"/bus/pci/devices/*; do
        [ -e "$_d/driver" ] || continue
        case "$(readlink "$_d/driver")" in */ath11k_pci) continue;; esac
        case "$(cat "$_d/class" 2>/dev/null)" in 0x03*|0x06*|0x0c03*|'') continue;; esac
        [ "$(cat "$_d/power/control" 2>/dev/null)" = on ] || continue
        { echo auto > "$_d/power/control"; } 2>/dev/null && _np=$((_np + 1))
    done
    for _d in "$_ds"/bus/usb/devices/*; do
        [ "$(cat "$_d/removable" 2>/dev/null)" = fixed ] || continue
        [ "$(cat "$_d/power/control" 2>/dev/null)" = on ] || continue
        # 03 input, 08 storage, 09 hub
        case " $(cat "$_d/bDeviceClass" "$_d"/*:*/bInterfaceClass 2>/dev/null | tr '\n' ' ')" in *" 03 "*|*" 08 "*|*" 09 "*) continue;; esac
        { echo auto > "$_d/power/control"; } 2>/dev/null && _nu=$((_nu + 1))
    done
    echo "dessert-device-power: PCI Express links: ${_link:-no switch}; may sleep now: $_np PCI and $_nu built-in USB devices" > "${KMSG:-/dev/kmsg}" 2>/dev/null
}
# --- end device power saving ---
# --- power mode (tested by tools/test_power.sh) ---
# The laptop's own power/fan modes (the kernel's platform profile: dell-pc on Dell, thinkpad_acpi, hp-wmi, asus-wmi...), as
# Windows' vendor tools switch them. Google's power HAL sends Battery Saver and its boosts to an Intel "SoC slider" (property
# vendor.powerhal.socslider, run by powertool), which Tiger Lake and older have not: nothing changed on those laptops.
# POWER_MODE in dessert.cfg (hook.sh: ro.dessert.power_mode):
#   auto (default)  follow Battery Saver: quiet while it is on (the slider at "low-power" or "balanced 4/5 ..."), then back to the
#                   profile the laptop had before. Boosts ("performance", app launches) are ignored. Nothing else is touched.
#   quiet | cool | balanced | performance   that profile all the time, after powertool's boot-time default.
#   off             never touch it.
# Each mode falls back along a list when the laptop lacks it. EPP follows (balance_power, balance_performance, performance),
# except with CPU_PERFORMANCE=1. Logs one "dessert-power:" line to the kernel log. PPSYS=, CPUFREQ=, KMSG=, SLIDER= are for tests.
# The profile is read and written only when something has to change: on Dell every access is a firmware call (SMM), and 2 of about 100
# stopped a Latitude 7400 completely for 18 s (2026-12-18). sys.dessert.pp_done says what this boot has already applied.
dessert_pp_dir() { # the platform profile to drive: a dell-pc one, else the first that is not the SoC slider (Google's), else the legacy file
    _pd=
    for _c in "${PPSYS:-/sys}"/class/platform-profile/platform-profile-*; do
        [ -f "$_c/profile" ] || continue
        _cn=$(cat "$_c/name" 2>/dev/null)
        [ "$_cn" = dell-pc ] && { echo "$_c"; return 0; }
        case "$_cn" in *[Ss]lider*|*[Ss][Oo][Cc]*) ;; *) [ -z "$_pd" ] && _pd=$_c ;; esac
    done
    if [ -n "$_pd" ]; then echo "$_pd"; elif [ -f "${PPSYS:-/sys}/firmware/acpi/platform_profile" ]; then echo legacy; fi
}
dessert_pp_get() { if [ "$1" = legacy ]; then cat "${PPSYS:-/sys}/firmware/acpi/platform_profile" 2>/dev/null; else cat "$1/profile" 2>/dev/null; fi; }
dessert_pp_choices() { if [ "$1" = legacy ]; then cat "${PPSYS:-/sys}/firmware/acpi/platform_profile_choices" 2>/dev/null; else cat "$1/choices" 2>/dev/null; fi; }
dessert_pp_set() { if [ "$1" = legacy ]; then echo "$2" > "${PPSYS:-/sys}/firmware/acpi/platform_profile"; else echo "$2" > "$1/profile"; fi; } 2>/dev/null
dessert_pp_mark() { # $1 = what this boot has applied. Not before powertool's boot-time default (vendor.powertool.init=1 starts this again): it can still overwrite it
    [ "$(getprop vendor.powertool.init)" = 1 ] && setprop sys.dessert.pp_done "$1"
} 2>/dev/null
dessert_power_mode() { # $1 = POWER_MODE (default: ro.dessert.power_mode, else auto)
    _pm=${1:-$(getprop ro.dessert.power_mode 2>/dev/null)}; _pm=${_pm:-auto}
    [ "$_pm" = off ] && return 0
    _sl=; _done=$(getprop sys.dessert.pp_done 2>/dev/null)
    if [ "$_pm" = auto ]; then   # nothing to do for a boost, outside Battery Saver, or when Battery Saver is already applied
        _sl=${SLIDER-$(getprop vendor.powerhal.socslider 2>/dev/null)}
        case "$_sl" in
            low-power|"balanced 4"*|"balanced 5"*) [ "$_done" = low ] && return 0 ;;
            performance) return 0 ;;
            *) [ "$(getprop persist.sys.dessert.pp_low 2>/dev/null)" = 1 ] || return 0 ;;
        esac
    elif [ "$_done" = "$_pm" ]; then return 0   # a fixed mode: once per boot
    fi
    _pp=$(dessert_pp_dir)
    [ -n "$_pp" ] || { echo "dessert-power: $_pm: no platform profile on this laptop" > "${KMSG:-/dev/kmsg}" 2>/dev/null; dessert_pp_mark "$_pm"; return 0; }
    _now=$(dessert_pp_get "$_pp"); _ch=" $(dessert_pp_choices "$_pp") "
    _want=$_pm
    if [ "$_pm" = auto ]; then
        # The firmware keeps its profile across restarts: persist.sys.dessert.pp_low=1 says the current one is ours (Battery
        # Saver), and persist.sys.dessert.pp_normal is the one to go back to, even after a shutdown during Battery Saver.
        _low=$(getprop persist.sys.dessert.pp_low 2>/dev/null); _norm=$(getprop persist.sys.dessert.pp_normal 2>/dev/null)
        case "$_sl" in
            low-power|"balanced 4"*|"balanced 5"*)
                [ "$_low" = 1 ] && [ "$_now" = "$(getprop persist.sys.dessert.pp_set 2>/dev/null)" ] && { dessert_pp_mark low; return 0; }   # already done
                [ "$_low" = 1 ] || { setprop persist.sys.dessert.pp_normal "$_now"; setprop persist.sys.dessert.pp_low 1; } 2>/dev/null
                _want=quiet ;;
            *)  if [ "$_low" = 1 ] && [ -n "$_norm" ]; then _want=$_norm; setprop persist.sys.dessert.pp_low 0 2>/dev/null
                else return 0; fi ;;   # not in Battery Saver and nothing to undo: the laptop's own profile stays, EPP stays Google's
        esac
    fi
    case "$_want" in
        quiet) _try="quiet low-power cool balanced" ;;
        cool) _try="cool quiet low-power balanced" ;;
        performance) _try="performance balanced-performance balanced" ;;
        balanced) _try="balanced" ;;
        *) _try=$_want ;;
    esac
    _to=
    for _t in $_try; do case "$_ch" in *" $_t "*) _to=$_t; break ;; esac; done
    if [ -z "$_to" ]; then
        echo "dessert-power: $_pm: none of '$_try' in '$(echo $_ch)', $_now kept" > "${KMSG:-/dev/kmsg}" 2>/dev/null; dessert_pp_mark "$_pm"; return 0
    fi
    [ "$_to" = "$_now" ] || dessert_pp_set "$_pp" "$_to"
    if [ "$_pm" = auto ]; then
        setprop persist.sys.dessert.pp_set "$_to" 2>/dev/null
        case "$_sl" in low-power|"balanced 4"*|"balanced 5"*) dessert_pp_mark low ;; *) dessert_pp_mark normal ;; esac
    else
        dessert_pp_mark "$_pm"
    fi
    _epp=
    if [ "$(getprop ro.dessert.cpu_performance 2>/dev/null)" != 1 ]; then
        case "$_to" in quiet|low-power|cool) _epp=balance_power ;; performance|balanced-performance) _epp=performance ;; *) _epp=balance_performance ;; esac
        for _p in "${CPUFREQ:-/sys/devices/system/cpu/cpufreq}"/policy*; do
            [ -f "$_p/energy_performance_preference" ] && echo "$_epp" > "$_p/energy_performance_preference" 2>/dev/null
        done
        dessert_cpu_limits_epp "$_epp"
    fi
    _nm=legacy; [ "$_pp" = legacy ] || _nm=$(cat "$_pp/name" 2>/dev/null)
    echo "dessert-power: $_pm${_sl:+ (slider '$_sl')}: $_nm $_now -> $(dessert_pp_get "$_pp")${_epp:+, EPP $_epp} (choices: $(echo $_ch))" > "${KMSG:-/dev/kmsg}" 2>/dev/null
}
# Google's powertool writes its "SoC slider" to platform-profile-0, whatever that is: on laptops without Intel's slider it is the
# laptop's own profile (dell-pc, hp-wmi...), so every app launch switched it to performance and back. hook.sh sends the slider here
# instead; powertool runs only when platform-profile-0 really is the slider. POWERTOOL= is for tests.
dessert_soc_slider() { # the slider value, as in vendor.powerhal.socslider
    case "$(cat "${PPSYS:-/sys}/class/platform-profile/platform-profile-0/name" 2>/dev/null)" in
        *[Ss]lider*) "${POWERTOOL:-/vendor/bin/powertool}" set-soc-slider "$@" ;;
        *)  [ "$(getprop sys.dessert.no_slider 2>/dev/null)" = 1 ] && return 0
            setprop sys.dessert.no_slider 1 2>/dev/null
            echo "dessert-power: no Intel SoC slider here: powertool kept off the laptop's own profile" > "${KMSG:-/dev/kmsg}" 2>/dev/null ;;
    esac
}
# --- end power mode ---
# --- touchpad defaults (tested by tools/test_touchpad_defaults.sh) ---
# Two touchpad settings Android leaves off are what laptop users expect: tap dragging (tap, then tap and hold to drag) and a
# click in the bottom-right corner as a right click. Turned on for every user, only while the setting was never set ("null"),
# so a choice made in Settings > Touchpad always stays. Idea from Project Churro (features/touchpad-generic); our own code.
# TOUCHPAD_DEFAULTS=0 in dessert.cfg (hook.sh: ro.dessert.touchpad_defaults=0) leaves Google's defaults. KMSG= is only for tests.
dessert_touchpad_defaults() {
    [ "$(getprop ro.dessert.touchpad_defaults)" = 0 ] && return 0
    _set=
    for _u in $(pm list users 2>/dev/null | sed -n 's/.*UserInfo{\([0-9]*\):.*/\1/p'); do
        for _k in touchpad_tap_dragging touchpad_right_click_zone; do
            [ "$(settings get --user "$_u" system "$_k" 2>/dev/null)" = null ] || continue
            settings put --user "$_u" system "$_k" 1 2>/dev/null && _set="$_set $_u:$_k"
        done
    done
    echo "dessert-touchpad: defaults set:${_set:- none (already set)}" > "${KMSG:-/dev/kmsg}" 2>/dev/null
}
# --- end touchpad defaults ---
# --- quiet shutdown (tested by tools/test_quiet_shutdown.sh) ---
# When Android's display service stops, the text console comes back with whatever stage0 and the kernel wrote, and init's last steps
# (sysrq) and "reboot: Power down" print there at any log level. With "Start screen" Dessert (the default) or black (hook.sh:
# ro.dessert.legacy_boot_screen=0) make black that console's default text colour (ESC[8] stores it), so its text is black on black (issue 168).
# Not the palette (ESC]P): the kernel ignores that while Android owns the display. Only once Android runs: stage0's failure menu, before
# that, stays readable. A kernel crash is still saved to pstore. TTY1= is only for the test.
dessert_quiet_shutdown() {
    [ "$(getprop ro.dessert.legacy_boot_screen)" = 0 ] || return 0
    printf '\033[0;30;40m\033[8]\033[?25l\033[2J\033[H' > "${TTY1:-/dev/tty1}" 2>/dev/null
    return 0
}
# --- end quiet shutdown ---
# --- radio keys (tested by tools/test_pctool.sh) ---
# A laptop's airplane, Wi-Fi and Bluetooth keys, from dessert-pctool (hook.sh, RADIO_KEYS): the switches Quick Settings uses, so Android's
# state and the radios stay the same. From CapivaOS's wifi/pc-radios.sh (Apache-2.0).
dessert_radio_on() { # wifi_on and bluetooth_on are 1, or 2 for on in airplane mode, while they are on
    case "$(settings get global "$1" 2>/dev/null)" in 1|2) return 0 ;; esac
    return 1
}
dessert_radio_key() { # rfkill | wlan | bluetooth | switch-off | switch-on (a radio slider)
    [ "$(getprop sys.boot_completed)" = 1 ] || return 0
    case "$1" in
        rfkill) if [ "$(cmd connectivity airplane-mode)" = enabled ]; then cmd connectivity airplane-mode disable; else cmd connectivity airplane-mode enable; fi ;;
        switch-off) cmd connectivity airplane-mode enable ;;
        switch-on) cmd connectivity airplane-mode disable ;;
        wlan) if dessert_radio_on wifi_on; then cmd wifi set-wifi-enabled disabled; else cmd wifi set-wifi-enabled enabled; fi ;;
        bluetooth) if dessert_radio_on bluetooth_on; then cmd bluetooth_manager disable; else cmd bluetooth_manager enable; fi ;;
    esac
}
# --- end radio keys ---
if [ "$1" = radio ]; then
    dessert_radio_key "$2"
    exit 0
fi
if [ "$1" = touchpad ]; then
    dessert_touchpad_defaults
    exit 0
fi
if [ "$1" = slider ]; then
    shift
    dessert_soc_slider "$@"
    exit 0
fi
if [ "$1" = cpu-limits ]; then
    if [ "$2" = watch ]; then
        dessert_cpu_limits force
        # busybox runs this script for every kernel event; anything but a power supply ends there and then
        exec /postinstall/busybox uevent /system/bin/sh -c '[ "$SUBSYSTEM" = power_supply ] && exec /system/bin/sh /postinstall/dessert/optimize.sh cpu-limits'
    fi
    dessert_cpu_limits "$2"
    exit 0
fi
if [ "$1" = mode ]; then
    dessert_power_mode "$2"
    exit 0
fi
# ---- App Cast and Phone Hub (tools/test_appcast_hide.sh) ----
# Both are in one app of Google's. App Cast shows a phone's apps on the laptop, but the phone asks for a certificate that only Google's laptops
# have, so its three entries lead nowhere and are taken away (but for one, see below), unless HIDE_APPCAST=0. Phone Hub works, and stays, unless DISABLE_PHONEHUB=1: then
# the whole app goes. Android remembers what is switched off, also when dessert.cfg says otherwise later. So a marker is left for each of the
# two, and only what has a marker is switched on again. User 0 is the system's, user 10 the person's.
PHONE_APP=com.google.ambient.streaming
dessert_phone_app() {   # enable|disable-user: the whole app
    _pa_failed=0
    for _pa_user in 0 10; do pm "$1" --user $_pa_user $PHONE_APP 2>/dev/null || _pa_failed=1; done
    return $_pa_failed
}
dessert_appcast_entries() {   # enable|disable: the entries of App Cast
    _pa_failed=0
    for _pa_entry in launcher.RemoteAppsLauncherActivity launcher.AppCastTrampolineActivity RemoteAppListActivity; do
        _pa_do=$1
        [ "$1" != disable ] || ! echo "$_pa_tap" | grep -qx "$_pa_entry" || _pa_do=enable
        pm $_pa_do --user 10 $PHONE_APP/.multidevicesync.appcast.receiver.$_pa_entry 2>/dev/null || _pa_failed=1
    done
    return $_pa_failed
}
# A tap on a phone's notification goes to App Cast too, and with nobody there to answer it the whole app crashed, Phone Hub with it (Surface Pro 7,
# report a4e76ed7, 2026-12-29). So the entry that answers that stays, if it shows no icon. Which one it is, Android says (512: also those that are
# switched off); the app comes from the Play Store and may change.
dessert_appcast_tap() {   # prints that entry's name
    _pa_ask="query-activities --components --query-flags 512 --user 10"
    _pa_icons=$(cmd package $_pa_ask -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p $PHONE_APP 2>/dev/null)
    cmd package $_pa_ask -a $PHONE_APP.multidevicesync.appcast.ACTION_LAUNCH_APP_CAST -p $PHONE_APP 2>/dev/null | tr -d ' ' | grep "^$PHONE_APP/" | while read -r _pa_c; do
        case "$_pa_icons" in *"$_pa_c"*) ;; *) echo "$_pa_c" | sed 's/.*multidevicesync[.]appcast[.]receiver[.]//' ;; esac
    done
}
dessert_appcast() {
    _pa_marks=${APPCAST_MARKS:-/data/local/tmp/dessert-appcast}
    mkdir -p "$_pa_marks"
    if [ "$(getprop ro.dessert.disable_phonehub)" = 1 ]; then
        : > "$_pa_marks/phonehub-disabled"
        am force-stop $PHONE_APP 2>/dev/null
        dessert_phone_app disable-user
        return 0
    fi
    [ ! -f "$_pa_marks/phonehub-disabled" ] || ! dessert_phone_app enable || rm -f "$_pa_marks/phonehub-disabled"
    if [ "$(getprop ro.dessert.hide_appcast)" != 0 ]; then
        : > "$_pa_marks/appcast-hidden"
        _pa_tap=$(dessert_appcast_tap)
        dessert_appcast_entries disable
    elif [ -f "$_pa_marks/appcast-hidden" ] && dessert_appcast_entries enable; then
        rm -f "$_pa_marks/appcast-hidden"
    fi
    return 0
}

if [ "$1" = battery-apps ]; then
    dessert_battery_apps
    exit 0
fi
# --- setup done and screen reader (tested by tools/test_ui_defaults.sh) ---
# User 0 is Android's own, without a screen; user 10 is the person at the computer.
dessert_setup_done() {
    sleep 1
    for _u in 0 10; do settings put --user $_u secure user_setup_complete 1; done
    # The assistant's own mark and Android's; windows that can be moved, for every app; and no attempts at Google's system updates.
    for _s in device_provisioned=1 setup_wizard_has_run=1 enable_freeform_support=1 force_resizable_activities=1 \
              ota_disable_automatic_update=1 auto_system_update=0; do
        settings put global ${_s%=*} ${_s#*=}
    done
    setprop ro.setupwizard.mode DISABLED
    am start --user 10 -a android.intent.action.MAIN -c android.intent.category.HOME
}
# Once for each /data: whoever switches it off in the settings afterwards must not hear it again after the next start. (Tried from the USB
# stick, /data is new each time.)
dessert_talkback() {
    _tm=${DESSERT_TALKBACK_MARK:-/data/local/tmp/.dessert_talkback}
    [ "$1" = talkback ] && [ ! -e "$_tm" ] || return 0
    sleep 3
    _ts=com.google.android.marvin.talkback
    for _u in 0 10; do
        settings put --user $_u secure enabled_accessibility_services $_ts/$_ts.TalkBackService
        settings put --user $_u secure accessibility_enabled 1
    done
    touch "$_tm"
}
# --- end setup done and screen reader ---

# --- Bluetooth without a chip (tested by tools/test_no_bluetooth.sh) ---
# $1 = 0: no chip. Android's restriction "no_bluetooth" for user 0: the Bluetooth manager is there, its app never starts.
# $1 = 1: takes the restriction back, but only if this script set it (the property), not one of an administrator.
dessert_bluetooth_chip() {
    _bo=$(getprop persist.dessert.bluetooth_off)
    [ "$1" = 0 ] || [ "$_bo" = 1 ] || return 0
    case "$1" in 0) _bv=1;; *) _bv=0;; esac
    _bi=0
    until pm set-user-restriction --user 0 no_bluetooth $_bv > /dev/null 2>&1; do
        _bi=$((_bi + 1)); [ $_bi -lt 240 ] || { echo "dessert: Bluetooth restriction could not be set to $_bv" > "${KMSG:-/dev/kmsg}"; return 1; }
        sleep "${BT_WAIT:-0.5}"
    done
    setprop persist.dessert.bluetooth_off $_bv
    echo "dessert: Bluetooth restriction set to $_bv (after $_bi tries)" > "${KMSG:-/dev/kmsg}"
}
# --- end Bluetooth without a chip ---
if [ "$1" = bluetooth-chip ]; then
    dessert_bluetooth_chip "$2"
    exit
fi

# --- damaged app images (tested by tools/test_app_images.sh) ---
# ART compiles apps to an image on /data. A damaged one crashes the app each time it starts, before any of its code runs, and nothing
# repairs it (report 89df4209: Contacts storage, 30 times in one start, always in ImageSpace::CreateFromAppImage). Three such crashes in
# this start: the app's compiled code is thrown away once, it then runs from its APK. Google's nightly job compiles it anew.
# Reads the crash log on stdin, prints the names of these processes.
dessert_app_image_crashes() {
    awk '/ Cmdline: / { p = $0; sub(/.* Cmdline: /, "", p); sub(/[: ].*/, "", p); seen = 0 }
        /ImageSpace::CreateFromAppImage/ && p != "" && !seen { seen = 1; if (++n[p] == 3) print p }'
}
_ad=   # done in this run
dessert_app_images() {
    for _ap in $(logcat -d -b crash 2>/dev/null | dessert_app_image_crashes); do
        case " $_ad " in *" $_ap "*) continue;; esac
        _ad="$_ad $_ap"
        # The process of Contacts storage holds several packages and has the name of none.
        case "$_ap" in android.process.acore) _al="com.android.providers.contacts com.android.providers.userdictionary";; *) _al=$_ap;; esac
        for _ak in $_al; do
            _ar=$(cmd package compile --reset "$_ak" 2>&1 | tail -n 1)
            echo "dessert: $_ak: damaged compiled image, thrown away: $_ar" > "${KMSG:-/dev/kmsg}"
        done
    done
}
# --- end damaged app images ---
if [ "$1" = app-images ]; then
    # soon after the start, and once more for apps that start later
    for _s in 30 270; do sleep $_s; dessert_app_images; done
    exit 0
fi
if [ "$1" = setup-done ]; then
    dessert_setup_done
    exit 0
fi
if [ "$1" = talkback ]; then
    dessert_talkback "$2"
    exit 0
fi
if [ "$1" = appcast ]; then
    dessert_appcast
    exit 0
fi
if [ "$1" = cpu ]; then
    dessert_cpu_power "${2:-balanced}"
    exit 0
fi

sleep 4

# The processor's speed again, now that Google's powertool has set its own (it says so in a property; without it we go on after 15 s).
for _s in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do
    [ "$(getprop vendor.powertool.init)" = 1 ] && break
    sleep 1
done
case "$(getprop ro.dessert.cpu_performance)" in
    1) dessert_cpu_power performance;;
    *) dessert_cpu_power guard;;
esac
[ "$(getprop ro.dessert.device_power_saving)" != 1 ] || dessert_device_power
dessert_touchpad_defaults
dessert_battery_apps
dessert_quiet_shutdown

# Not done here, although it looks like it would help: the CPU at full power for everybody (heat, battery), USB devices kept awake, or stopping
# touchpad-inhibitor (it switches the touchpad off while the keyboard is folded away). Google's compressed swap stays too, 8 GB need it.

# The screen service writes a line for every picture on Intel (HANDOFF.md); hook.sh sets this too, in vendor/build.prop.
for _p in log.tag.drmhwc persist.log.tag.drmhwc; do setprop $_p WARN; done

# --- animations and blur (tested by tools/test_ui_defaults.sh) ---
# Off while the processor draws the screen (hook.sh: ro.dessert.software_rendering=1). A graphics card does them easily, and then they are the
# user's to choose: Google's values are put back just once, on computers where our versions from 2026-11-04 had switched them off for everybody.
dessert_animations() { # 1 or 0
    settings put global disable_window_blurs $((1 - $1))
    cmd window disable-blur $((1 - $1))
    setprop persist.sys.sf.disable_blurs $((1 - $1))
    for _a in window_animation transition_animation animator_duration; do settings put global ${_a}_scale $1; done
}
if [ "$(getprop ro.dessert.software_rendering)" = 1 ]; then
    dessert_animations 0
elif [ "$(getprop persist.dessert.anim_restored)" != 1 ]; then
    dessert_animations 1
    setprop persist.dessert.anim_restored 1
fi 2>/dev/null
# --- end animations and blur ---

# --- apps nobody uses ---
# User 0 has no screen, but Google installs every app for it as well, and there they run and fill 2 to 3 GB of memory. Off for user 0 only.
# Two that look alike must stay: TalkBack (dessert_talkback switches it on there), and the Play Store, whose copy for user 0 the one of user
# 10 asks before each download. Versions of 2026-11-04 had it off, and updates stayed "Pending" (2026-11-17), so it is switched on again.
pm enable --user 0 com.android.vending > /dev/null 2>&1
_off() { am force-stop --user $1 $2; pm disable-user --user $1 $2; }
for _p in com.android.chrome com.google.android.youtube com.google.android.keep com.google.android.aicore \
          com.google.android.googlequicksearchbox com.google.android.apps.bard com.google.android.apps.photos \
          com.google.android.apps.messaging com.google.android.apps.recorder; do
    _off 0 $_p
done > /dev/null 2>&1
# For nobody: the demonstration for shops, statistics for Google, and what belongs to a phone.
for _p in com.google.android.retaildemo com.google.android.federatedcompute com.google.android.ondevicepersonalization.services; do
    _off 0 $_p; _off 10 $_p
done > /dev/null 2>&1
for _p in com.google.android.snapshotservice com.android.simappdialog com.android.emergency com.android.eyedropper; do
    _off 10 $_p
done > /dev/null 2>&1

# More apps may stay open in the background than on a phone, and drawing goes before everything else.
setprop ro.sys.fw.bg_apps_limit 64
setprop persist.sys.max_cached_processes 64
setprop sys.use_fifo_ui 1

dessert_appcast
if [ "$(getprop ro.dessert.disable_phonehub)" != 1 ]; then
    pm grant --user 10 com.google.ambient.streaming android.permission.ACCESS_LOCAL_NETWORK 2>/dev/null   # finds the phone
fi

sync
