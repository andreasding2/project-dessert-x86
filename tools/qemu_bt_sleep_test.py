#!/usr/bin/env python3
"""Android's Bluetooth after a controller stopped answering or came back from deep sleep, with Google's real HAL and stack in QEMU
(bt_fixes.py no. 8). The controller is tools/bt_sim (its firmware takes 1.4 s, like Intel's). Android's stack may die once, of the lost
controller; what must not happen is a second crash because the HAL is still repairing ("BluetoothHciServer is not in Ready state").

  qemu_bt_sleep_test.py DISK DIR[:broken] ...   DIR: bluetooth.ko and btsim.ko of tools/bt_sim/build.sh; ":broken": must show the crash
  --running: use the Android that is up already, with the same DIRs; --keep: leave it running; -v: every log. DISK: made with DEBUG_LOGS=1 (qemu_encryption_test.build).

A minute for the start of Android (2.5 for the first start of the disk), then 90 seconds for each DIR."""
import os, re, socket, subprocess, sys, time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import qemu_boot_test as q
import qemu_encryption_test as t

I = '/postinstall/dessert/installer'
SIM = '/sys/module/btsim/parameters/'
BT = '/system/bin/cmd bluetooth_manager '
# off and on with a silent controller: the stack's first command, a reset, gets no answer and the stack gives up after 7 s
ASK = BT + 'disable; sleep 2; ' + BT + 'enable; '
GAVE_UP = 'timeout 20 logcat -m 1 -e abort_after_time_out; '
HAL = '$(pidof android.hardware.bluetooth-service.desktop)'
# deep sleep: the stack has given up, everything is frozen, and when the HAL goes on the chip is a new one that loads its firmware. On a real
# laptop (Intel 8265, i5-7200U) it was there 10 ms before user space ran again. Only the HAL is stopped here, so briefly: a new stack needs
# 0.5 s of running time. Whether the HAL then hears first of the dead stack (repair) or of the lost chip (none) is a race inside it, so three times.
SLEEP = ('stops answering, sleep, comes back new', 'echo 1 > %smute; %s%skill -STOP %s; sleep 0.25; echo 1 > %sreplug; sleep 0.03; kill -CONT %s; '
         % (SIM, ASK, GAVE_UP, HAL, SIM, HAL), 1)
CASES = [   # name, what happens, crashes of the stack that are fine
    ('comes back new while in use', 'echo 1 > %sreplug; ' % SIM, 1),
    ('comes back new twice in a row', 'echo 1 > %sreplug; sleep 4; echo 1 > %sreplug; ' % (SIM, SIM), 2),   # the HAL repairs after the second
    ('stops answering', 'echo 1 > %smute; %s%s' % (SIM, ASK, GAVE_UP), 1),
    SLEEP, SLEEP, SLEEP,
    # the reset is the only thing that helps then; two setups take longer than the 2 s that a new stack waits
    ('first setup fails, reset asked for', 'echo 1 > %ssetup_fails; echo 1 > %sreplug; sleep 0.7; echo 1 > /sys/class/bluetooth/hci0/reset; ' % (SIM, SIM), 3),
]


def put(disk, dirs):
    """The modules, as btN-NAME, into Android's own module folder on the disk (over the serial line it takes a minute each)."""
    off = q.gpt(disk)['DESSERTSYS']
    v = [x for n, d in enumerate(dirs) for x in ('-v', '%s:/m%d:ro' % (os.path.abspath(d), n))]
    do = ' && '.join('mcopy -o /m%d/%s x:/dessert/installer/bt%d-%s' % (n, f, n, f) for n in range(len(dirs)) for f in ('bluetooth.ko', 'btsim.ko'))
    subprocess.run(['docker', 'run', '--rm', '--network', 'none', '-e', 'MTOOLS_SKIP_CHECK=1', '-v', q.W + ':/q', *v, 'dessert-mtools', 'sh', '-c',
                    'echo \'drive x: file="/q/%s" offset=%d\' > /tmp/m; export MTOOLSRC=/tmp/m; %s' % (os.path.basename(disk), off, do)], check=True)


def load(g, n):
    m = '/postinstall/dessert/modules/lib/modules/$(uname -r)'
    g.sh(BT + 'disable; sleep 2; stop vendor.bluetooth-desktop; rmmod btsim; rmmod bluetooth; '
         'for d in $(sed -n "s#^kernel/net/bluetooth/bluetooth.ko: ##p" %s/modules.dep); do insmod %s/$d; done 2>/dev/null; '
         'dmesg -c >/dev/null; insmod %s/bt%d-bluetooth.ko; insmod %s/bt%d-btsim.ko; start vendor.bluetooth-desktop' % (m, m, I, n, I, n))
    print('  %s' % g.sh('dmesg | grep -E "btsim: |disagrees|Unknown symbol" | tail -3'), flush=True)
    time.sleep(3)
    g.sh(BT + 'enable')


def on(g, limit):
    t0 = time.time()
    while time.time() - t0 < limit:
        if re.search(r'State:\s+ON', g.sh('dumpsys bluetooth_manager | sed -n 2,2p')):
            return True
        time.sleep(0.5)
    return False


def case(g, name, do, fine):
    """-> (what is wrong for the user, the log)"""
    if not on(g, 20):
        if '-v' in sys.argv:
            print(g.sh('dumpsys bluetooth_manager | head -40; logcat -d | grep bt_hcihal | tail'))
        return ['Bluetooth was not on before'], ''
    time.sleep(1)
    g.sh('logcat -c; dmesg -c >/dev/null; ' + do)
    time.sleep(4)
    back = on(g, 14)
    log = g.sh('logcat -d | grep -E "bt_hcihal|Abort message|State transition|Process com.google.android.bluetooth" | cut -c1-190; '
               'dmesg | grep -E "btsim: |Bluetooth: hci.*reset|WARNING|BUG:|refcount|ida_free|debugfs"')
    bad = []
    if 'not in Ready state' in log and fine < 3:
        bad.append('the HAL turned the new stack away')
    n = log.count('Abort message')
    if not 0 < n <= fine:
        bad.append('%d crashes instead of %d' % (n, fine))
    if not back:
        bad.append('Bluetooth is not back')
    names = re.findall(r'btsim: (hci\d+) is', log)
    if len(set(names)) > 1:
        bad.append('another number: ' + ' '.join(names))
    if re.search('WARNING|BUG:|refcount|ida_free|already present', log):
        bad.append('kernel warning')
    return bad, log


class Shell:
    """The guest's only shell is a serial line: "cmd" would read from it and hold it, so each command gets an empty input and a limit."""
    def sh(self, cmd, limit=50):
        assert "'" not in cmd
        return super().sh("timeout %d sh -c '%s' </dev/null" % (limit - 10, cmd), limit)


class Guest(Shell, t.Guest):
    pass


class Running(Shell, t.Guest):
    def __init__(self):
        self.n, self.port, self.k, self.up = 1, 5640, 0, True
        self.s = socket.create_connection(('127.0.0.1', self.port), 5)
        self.s.settimeout(3)


def main():
    a = [x for x in sys.argv[1:] if not x.startswith('-')]
    if len(a) < 2:
        sys.exit(__doc__)
    q.NAME, q.W = 'dessert-qemu-bt', os.path.dirname(os.path.abspath(a[0]))
    if '--running' not in sys.argv:
        subprocess.run(['docker', 'rm', '-f', q.NAME], capture_output=True)
        put(a[0], [x.split(':')[0] for x in a[1:]])
    g = Running() if '--running' in sys.argv else Guest(a[0], 1, 300)
    if not g.up:
        sys.exit('Android did not start')
    # (the shell repeats the command it is given, so the word looked for must not be in it)
    if not g.wait('[ "$(getprop sys.boot_completed)" = 1 ] && echo boot""ed', 'booted', 200):
        sys.exit('Android did not finish its start')
    time.sleep(15)
    fail = False
    for n, arg in enumerate(a[1:]):
        d, _, broken = arg.partition(':')
        load(g, n)
        loaded = g.sh('md5sum < %s/bt%d-bluetooth.ko; lsmod | grep -E "^(bluetooth|btsim) "' % (I, n))
        want = subprocess.run(['md5sum', os.path.join(d, 'bluetooth.ko')], capture_output=True, text=True).stdout.split()[0]
        if want not in loaded or 'btsim' not in loaded:
            sys.exit('modules of %s not loaded: %s' % (d, loaded))
        seen = 0
        for name, do, fine in CASES:
            bad, log = case(g, name, do, fine)
            seen += 'the HAL turned the new stack away' in bad
            print('%s  %-38s %s' % (os.path.basename(d.rstrip('/')), name, '; '.join(bad) or 'ok'), flush=True)
            if (bad and not broken) or '-v' in sys.argv:
                print(log, flush=True)
            fail |= bool(bad) and not broken
        if broken and not seen:
            print('%s: the crash did not show: this run proves nothing' % d)
            fail = True
    if '--keep' not in sys.argv:
        subprocess.run(['docker', 'rm', '-f', q.NAME], capture_output=True)
    print('QEMU_BT_SLEEP_TEST_' + ('FAIL' if fail else 'PASS'))
    sys.exit(fail)


if __name__ == '__main__':
    main()
