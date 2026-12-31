#!/usr/bin/env python3
"""qemu_tablet_wake_test.py KERNEL INTEL_VBTN_KO -- a 2-in-1's tablet switch must not light the screen (kernel/small_changes.py, intel_vbtn).

Boots KERNEL in QEMU with the Intel virtual buttons (INT33D6) in an ACPI table of our own and lets an alarm wake it from S3, again and again. On the
way up, kernel/tablet_wake_test sends what the firmware of such laptops sends. Then the ACPI power button must stay quiet, or report KEY_WAKEUP, on
which Android turns the screen on. --old: expects the behaviour before the change, to show that the test can tell the two apart.
DESSERT_KERNEL_VOLUME: the docker volume KERNEL was built in. Prints TABLET_WAKE_TEST_PASS; about 40 seconds.
"""
import os
import pathlib
import re
import subprocess
import sys
import tempfile

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import guest  # noqa: E402

args = [a for a in sys.argv[1:] if a != '--old']
old = '--old' in sys.argv
kernel, vbtn = (pathlib.Path(a).resolve() for a in args)
# number the firmware sends: does the screen light up?
CASES = {'nothing': (0, False), 'tablet': (0xCC, old), 'laptop': (0xCD, old), 'docked': (0xCA, old), 'undocked': (0xCB, old),
         'power_press': (0xC0, True), 'power_release': (0xC1, old), 'volume_press': (0xC4, True), 'windows_release': (0xC3, old)}


def pkg(body):
    n = len(body) + 1
    if n < 64:
        return bytes([n]) + body
    n += 1
    return bytes([0x40 | (n & 15), n >> 4]) + body


def table():
    """Device (VBTN) { Name (_HID, "INT33D6")  Method (VBDL) {}  Method (TRIG, 1) { Notify (VBTN, Arg0) } } in \\_SB"""
    device = b'VBTN' + b'\x08_HID\x0dINT33D6\0' + b'\x14' + pkg(b'VBDL\x00') + b'\x14' + pkg(b'TRIG\x01' + b'\x86VBTN\x68')
    aml = b'\x10' + pkg(b'\\_SB_' + b'\x5b\x82' + pkg(device))
    t = bytearray(b'SSDT' + (36 + len(aml)).to_bytes(4, 'little') + b'\x02\0' + b'DESSRT' + b'VBTNTEST' + b'\x01\0\0\0' + b'TEST' + b'\x01\0\0\0' + aml)
    t[9] = -sum(t) & 255
    return bytes(t)


check = guest.Checks()
with tempfile.TemporaryDirectory() as tmp:
    work = pathlib.Path(tmp)
    subprocess.run(['docker', 'run', '--rm', '--network', 'none', '-v', os.environ.get('DESSERT_KERNEL_VOLUME', 'dessert-ksrc') + ':/build:ro',
                    '-v', f'{guest.ROOT}/kernel/tablet_wake_test:/t:ro', '-v', f'{work}:/dest', 'dessert-kbuild', 'sh', '-ec', f'''
      C=$(ls -d /build/inputs/clang-r* | tail -n 1); export PATH=$C/bin:$PATH LD_LIBRARY_PATH=$C/lib
      mkdir /tmp/t; cp /t/tablet_wake_test.c /tmp/t/; echo "obj-m += tablet_wake_test.o" > /tmp/t/Kbuild
      make -s -C /build/src O=/build/out ARCH=x86_64 LLVM=$C/bin/ CC=$(ls $C/bin/clang-[0-9]* | head -n 1) M=/tmp/t modules
      for m in sparse-keymap; do f=$(find /build/modroot_all/lib -name $m.ko); [ -z "$f" ] || cp $f /dest/; done
      cp /tmp/t/tablet_wake_test.ko /dest/; chown {os.getuid()} /dest/*'''], check=True)
    (work / 'ssdt.aml').write_bytes(table())
    files = {'init': guest.SHELL + r'''
[ ! -e /sparse-keymap.ko ] || insmod /sparse-keymap.ko
insmod /intel-vbtn.ko; insmod /tablet_wake_test.ko; sleep 1; mdev -s
grep -h . /sys/class/input/input*/name
for e in /sys/class/input/event*; do case "$(cat $e/device/phys)" in LNXPWRBN/*) P=/dev/${e##*/}; [ -e $P ] || P=/dev/input/${e##*/};; esac; done
echo "button $P"; echo deep > /sys/power/mem_sleep; cat /sys/power/mem_sleep
t() {
  echo $2 > /sys/module/tablet_wake_test/parameters/event
  cat $P > /tmp.k & R=$!; usleep 100000
  echo 0 > /sys/class/rtc/rtc0/wakealarm; echo +2 > /sys/class/rtc/rtc0/wakealarm
  echo mem > /sys/power/state; rc=$?
  usleep 1000000; kill $R; wait $R 2>/dev/null
  echo "PHASE $1 rc=$rc keys=$(od -A n -t u2 -w24 -v /tmp.k | awk '$9 == 1 { printf "%d:%d ", $10, $11 }')"
}
''' + ''.join(f't {name} {number}\n' for name, (number, _) in CASES.items()) + r'''
dmesg | grep -E 'BUG:|Oops|WARNING: CPU' && echo KERNEL_WARN || echo KERNEL_CLEAN
poweroff -f
''', 'intel-vbtn.ko': vbtn.read_bytes(), 'tablet_wake_test.ko': (work / 'tablet_wake_test.ko').read_bytes()}
    if (work / 'sparse-keymap.ko').exists():
        files['sparse-keymap.ko'] = (work / 'sparse-keymap.ko').read_bytes()
    text = guest.boot(work, kernel, guest.initramfs(files), ['-global', 'ICH9-LPC.disable_s3=0', '-acpitable', f'file={work}/ssdt.aml'],
                      'loglevel=7 no_console_suspend', kvm=os.access('/dev/kvm', os.W_OK), memory=512, seconds=150)
log = guest.ROOT / f'build/qemu_tablet_wake_test{"_old" if old else ""}.log'
log.parent.mkdir(exist_ok=True)
log.write_text(text)
check('Intel Virtual Buttons' in text, 'the driver took the simulated buttons')
for name, (number, lit) in CASES.items():
    found = re.search(rf'PHASE {name} rc=(\d+) keys=(.*)', text)
    sent = not number or f'sent 0x{number:x}, AE_OK' in text
    check(found and found[1] == '0' and sent and found[2].split() == (['143:1', '143:0'] if lit else []),
          f'{name}: the screen {"lights up" if lit else "stays off"} (got {found and found[0]})')
check('KERNEL_CLEAN' in text, 'no kernel warning')
check.finish('TABLET_WAKE_TEST')
