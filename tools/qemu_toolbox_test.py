#!/usr/bin/env python3
"""The Dessert Toolbox's home (dashboard and updates) in the whole system in QEMU.
  tools/qemu_toolbox_test.py DESSERT_TREE [IMAGE]    DESSERT_TREE: a dessert folder with the app to test (hard links are fine); IMAGE: a disk
                                                this test made before (KEEP_DISK=1, or after a failure)
Needs what tools/qemu_encryption_test.py needs, and: sh tests/icon-pack/build.sh. DESSERT_TEST_CFG='SELINUX_ENFORCE=1' tests with SELinux blocking. HOLD=1 leaves it running
after the start. Pictures in build/qemu-toolbox. Prints TOOLBOX_QEMU_TEST_PASS."""
import os, re, shutil, subprocess, sys, time
from xml.etree import ElementTree
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import qemu_boot_test as q
import qemu_encryption_test as t
import qemu_icons_test as icons_test

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
APP = 'org.dessert86.updater'
BLOCK = 'SELINUX_ENFORCE=1' in os.environ.get('DESSERT_TEST_CFG', '')
fails = []


def check(name, ok, detail=''):
    print('%s %s%s' % ('ok  ' if ok else 'FAIL', name, '' if ok else ': ' + str(detail)[-700:]), flush=True)
    if not ok:
        fails.append(name)
    return ok


def nodes(g):
    """What is on the screen: (text or description, class, enabled, selected, x1, y1, x2, y2)."""
    for _ in range(4):
        x = g.sh('rm -f /data/local/tmp/ui.xml; uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1; cat /data/local/tmp/ui.xml', 60)
        try:
            tree = ElementTree.fromstring(x[x.index('<hierarchy'):x.index('</hierarchy>') + 12])
        except (ValueError, ElementTree.ParseError):    # no answer, or a line of the system's log in the middle of it
            continue
        return [(a['text'] or a['content-desc'], a['class'], a['enabled'] == 'true', a['selected'] == 'true', *map(int, re.findall(r'\d+', a['bounds'])))
                for a in (n.attrib for n in tree.iter('node')) if a['package'] == APP]
    return []


def find(ns, text):
    return next((n for n in ns if text in n[0]), None)


def part(n):
    """The pixels of a node in the last picture of the screen."""
    d = open(os.path.join(q.W, 'screen.ppm'), 'rb').read()
    w, h = map(int, d.split(b'\n', 3)[1].split())
    px = d.split(b'\n', 3)[3]
    return b''.join(px[(y * w + n[4]) * 3:(y * w + n[6]) * 3] for y in range(n[5], n[7]))


def tap(g, n):
    g.sh('input tap %d %d' % ((n[4] + n[6]) // 2, (n[5] + n[7]) // 2))
    time.sleep(1.5)


def cpuidle(g):
    """A laptop's processor folder instead of this computer's: idle times that stand still for two threads and run for two."""
    d, c = '/data/local/tmp/cpu', '/sys/devices/system/cpu'
    g.sh('mkdir -p %s; mount -t tmpfs none %s; cd %s; for f in possible present online; do cat %s/$f > $f; done' % (d, d, d, c))
    g.sh('for i in 0 1 2 3; do mkdir -p cpu$i/cpuidle/state1 cpu$i/cpufreq; echo 0 > cpu$i/cpuidle/state1/time; echo 3400000 > cpu$i/cpufreq/scaling_cur_freq; done; cd /')
    g.sh('chmod -R a+rX %s; chcon -R u:object_r:sysfs_devices_system_cpu:s0 %s; mount -o bind %s %s' % (d, d, d, c))
    g.sh('(for k in $(seq 1 90); do for i in 0 1; do echo $((k * 1000000)) > %s/cpu$i/cpuidle/state1/time; done; sleep 1; done) >/dev/null 2>&1 </dev/null & true' % d)   # (sh() adds "; echo", which must not follow a bare &)


def trust_test_key(tree):
    """SELinux knows the Toolbox by its signature: a copy of the tree in which that is the signature of the app to test."""
    cert = subprocess.run([sys.executable, os.path.join(ROOT, 'tools', 'apk_cert.py'), os.path.join(tree, 'dessert86-updater.apk')], check=True, capture_output=True, text=True).stdout.strip()
    new = os.path.join(q.W, 'tree')
    shutil.rmtree(new, ignore_errors=True)
    q.run(['cp', '-al', tree, new])
    p = os.path.join(new, 'selinux_enforce.sh')
    text, n = re.subn(r'(?m)^DESSERT_SELINUX_CERT=.*$', 'DESSERT_SELINUX_CERT=' + cert, open(p).read())
    assert n == 1 and re.fullmatch('[0-9a-f]+', cert)
    os.unlink(p)            # (a hard link: the tree given stays as it is)
    open(p, 'w').write(text)
    os.chmod(p, 0o755)
    return new


def down_to(g, text, tries=8):
    """Scrolls the page until text is well inside the window."""
    for _ in range(tries):
        ns = nodes(g)
        n = find(ns, text)
        if n and n[7] < H * 0.83:
            return n
        g.sh('input swipe %d %d %d %d 400' % (W // 2, H * 3 // 4, W // 2, H * 2 // 5))
        time.sleep(1)
    return None


def answer_wait(g):
    """Android's own "Process system isn't responding" after a slow first start covers the app."""
    if 'Application Not Responding' in g.sh('dumpsys window | grep mCurrentFocus'):
        x = g.sh('uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1; cat /data/local/tmp/ui.xml')
        m = re.search(r'text="Wait"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
        if m:
            tap(g, (0, 0, 0, 0, *map(int, m.groups())))


def laptop(g):
    """What this computer does not have: Secure Boot on, and turbo (after cpuidle())."""
    g.sh('cd /data/local/tmp; cat /sys/kernel/boot_params/data > bp; printf "\\003" | dd of=bp bs=1 seek=492 conv=notrunc 2>/dev/null; chmod 644 bp; '
         'chcon u:object_r:sysfs:s0 bp; mount -o bind bp /sys/kernel/boot_params/data; mkdir -p cpu/intel_pstate; echo 0 > cpu/intel_pstate/no_turbo; chmod -R a+rX cpu; cd /')


def steps(g):
    global W, H
    W, H = map(int, re.findall(r'(\d+)x(\d+)', g.sh('wm size'))[-1])
    g.sh('pm grant --user 10 %s android.permission.POST_NOTIFICATIONS; logcat -c' % APP)
    check('install the test icon pack', 'Success' in icons_test.install(g, open(os.path.join(ROOT, 'build/testpack.apk'), 'rb').read()))
    g.sh('am start --user 10 -n %s/.LauncherEntry' % APP)
    time.sleep(12)
    answer_wait(g)
    n = find(nodes(g), "Don't send")    # the question of the first start
    if n:
        tap(g, n)
    n = find(nodes(g), 'Dessert Toolbox')
    if n and n[5] + n[7] > 240:         # a window, not the whole screen: its button is in the system's title bar
        g.sh('input tap %d %d' % (W - 258, (n[5] + n[7]) // 2 - 46))
        time.sleep(5)
    ns = nodes(g)
    g.screen('light')
    tab = find(ns, 'Dashboard'), find(ns, 'Updates')
    check('the launcher icon opens the dashboard', all(tab) and find(ns, 'PC information') and find(ns, 'Processor') and not find(ns, 'Check for updates'), ns)
    check('a load is shown', find(ns, '% busy'), [n[0] for n in ns])
    check('the graphics chip has its name', find(ns, 'Graphics'), [n[0] for n in ns])
    m = down_to(g, 'Preset: Automatic')
    check('the sound card shows its preset, with nothing to save', m and not find(nodes(g), 'Use this sound'))
    g.screen('sound-auto')
    if m:
        tap(g, m)
    ns = nodes(g)
    g.screen('sound-list')
    check('the pill opens the list of presets', all(find(ns, p) for p in ('Automatic', 'Balanced', 'More bass', 'Voices and calls', 'Movies', 'Music', 'Flat')), [n[0] for n in ns])
    tap(g, find(ns, 'More bass') or (0, 0, 0, 0, 0, 0, 0, 0))
    b = down_to(g, 'Use this sound')
    g.screen('sound-bass')
    check('another preset can be saved', b and b[2], b)
    tap(g, b)
    for _ in range(10):
        time.sleep(1)
        if find(nodes(g), 'You hear it after'):
            break
    check('it is saved', 'SPEAKER_PROFILE=bass' in g.sh('grep -h ^SPEAKER_PROFILE /postinstall/dessert/dessert.cfg'), [n[0] for n in nodes(g)])
    down_to(g, 'Clean up')
    ns = nodes(g)
    check('the disk card has its speeds', find(ns, 'Read ') and find(ns, ' used, ') and find(ns, 'Logs'), [n[0] for n in ns])
    check('the icon card is there', down_to(g, 'Use these icons'))
    n = find(nodes(g), "Preview of Each app's own icon")
    check('it shows the apps\' own icons', n)
    g.screen('bottom')
    before = part(n) if n else b''
    tap(g, find(nodes(g), "Each app's own icon"))
    tap(g, find(nodes(g), 'Dessert test pack') or (0, 0, 0, 0, 0, 0, 0, 0))
    time.sleep(4)
    down_to(g, 'Use these icons')
    n = find(nodes(g), 'Preview of Dessert test pack')
    g.screen('preview')
    after = part(n) if n else b''
    check('a preview of the chosen pack', len(before) == len(after) > 0 and sum(x != y for x, y in zip(before, after)) > len(after) // 20)
    check('and nothing is changed yet', icons_test.icons(g) == 0, icons_test.icons(g))
    # a finger from right to left, then back
    g.sh('input swipe %d %d %d %d 150' % (W * 7 // 10, H // 2, W * 2 // 10, H // 2))
    time.sleep(2)
    ns = nodes(g)
    g.screen('updates')
    check('a swipe shows the updates', find(ns, 'Installed system') and not find(ns, 'PC information'), [n[0] for n in ns])
    check('and not the other page', not find(ns, 'Use these icons'))
    g.sh('cmd uimode night yes')
    time.sleep(6)
    ns = nodes(g)
    g.screen('updates-dark')
    check('the dark theme keeps the page', find(ns, 'Installed system'), [n[0] for n in ns])
    g.sh('input swipe %d %d %d %d 150' % (W * 2 // 10, H // 2, W * 7 // 10, H // 2))
    time.sleep(4)
    check('a swipe back shows the dashboard', find(nodes(g), 'RAM') or find(nodes(g), 'PC information'))
    for _ in range(6):
        g.sh('input swipe %d %d %d %d 200' % (W // 2, H * 2 // 5, W // 2, H * 4 // 5))
    time.sleep(3)
    g.screen('dark')
    tap(g, find(nodes(g), 'Updates'))
    check('a click on the bar', find(nodes(g), 'Installed system'))
    tap(g, find(nodes(g), 'Dashboard'))
    g.sh('input keyevent 3; sleep 2; am start --user 10 -n %s/.MainActivity' % APP)
    time.sleep(4)
    check('Settings and notifications open the updates', find(nodes(g), 'Installed system'))
    tap(g, find(nodes(g), 'Dashboard'))
    n = [x for x in nodes(g) if x[0] == 'Settings']
    check('Settings is in the bar', n)
    if n:
        tap(g, n[-1])
        time.sleep(3)
        ns = nodes(g)
        g.screen('settings')
        check('the everyday settings', find(ns, 'Background updates') and find(ns, 'Laptop options') and not find(ns, 'Release repository'), [n[0] for n in ns])
        check('two columns, and nothing to apply', find(ns, 'Background updates')[4] < W // 2 and not find(ns, 'Apply') and not find(ns, 'Restart now'), [n[0] for n in ns])
        n = down_to(g, 'Round maximized windows')
        check('a setting of the laptop', n)
        if n:
            tap(g, n)
            for _ in range(3):      # the header stays when the page is scrolled
                g.sh('input swipe %d %d %d %d 300' % (W // 2, H * 3 // 4, W // 2, H // 3))
            time.sleep(2)
            ns = nodes(g)
            g.screen('settings-apply')
            n = [x for x in ns if x[0] == 'Apply']
            check('a change: Apply is in the header', n and n[0][7] < H // 5 and find(ns, '1 change not applied yet') and find(ns, 'Undo'), [x[0] for x in ns])
            tap(g, n[0] if n else (0,) * 8)
            for _ in range(10):
                time.sleep(1)
                if find(nodes(g), 'Restart now'):
                    break
            ns = nodes(g)
            g.screen('settings-restart')
            n = find(ns, 'Restart now')
            check('saved: Restart now is in the header', n and n[7] < H // 5 and not [x for x in ns if x[0] == 'Apply'], [x[0] for x in ns])
            check('and in dessert.cfg', 'ROUND_MAXIMIZED=1' in g.sh('grep -h ^ROUND_MAXIMIZED /postinstall/dessert/dessert.cfg'))
            tap(g, find(ns, 'Dashboard'))
            check('the other pages show it too', find(nodes(g), 'Restart now'))
            g.screen('dashboard-restart')
            tap(g, [x for x in nodes(g) if x[0] == 'Settings'][-1])
            time.sleep(2)
        n = None
        for _ in range(30):     # (the end of a column: slow swipes, so that it does not fly past)
            n = [x for x in nodes(g) if x[0] == 'Developer settings' and x[7] - x[5] > 0]
            if len(n) > 1:
                break
            g.sh('input swipe %d %d %d %d 700' % (W // 2, H * 3 // 4, W // 2, H // 3))
            time.sleep(1)
        g.screen('settings-end')
        check('the button for developers', len(n) > 1, n)
        tap(g, n[-1])
        time.sleep(4)
        ns = nodes(g)
        g.screen('developer')
        check('the developer page', find(ns, 'For development') and find(ns, 'Release repository'), [n[0] for n in ns])
        check('its options', down_to(g, 'Compressed memory') and not find(nodes(g), 'Speaker sound'))
        g.sh('input keyevent 4')
        time.sleep(2)
        check('Back returns to Settings', [x for x in nodes(g) if x[0] == 'Settings'])
        tap(g, find(nodes(g), 'Dashboard'))
    n = down_to(g, 'Clean up')
    if n:
        tap(g, n)
        g.screen('clean-ask')
        n = [x for x in nodes(g) if x[0] == 'Clean up']
        if n:
            tap(g, n[-1])
    for _ in range(12):
        time.sleep(2)
        n = find(nodes(g), 'freed.') or find(nodes(g), 'next to nothing') or find(nodes(g), 'Not cleared')
        if n:
            break
    g.screen('clean-done')
    check('the clean-up button clears caches', n and 'Not' not in n[0], n)
    # a busy screen gets a whole swipe as one event: it has to count all the same
    g.sh('am force-stop --user 10 %s; am start --user 10 -n %s/.MainActivity; sleep 3; input swipe %d %d %d %d 150' % (APP, APP, W * 2 // 10, H // 2, W * 7 // 10, H // 2))
    time.sleep(3)
    check('a swipe while the app is still starting', not find(nodes(g), 'Installed system'))
    g.sh('cmd uimode night no; cmd battery set level 80; cmd battery set status 2; cmd battery set present 1; wm size 640x800')   # (the level first: 0% turns Android off)
    time.sleep(6)
    g.sh('am force-stop --user 10 ' + APP)
    if BLOCK:
        cpuidle(g)
        laptop(g)
    g.sh('am start --user 10 -n %s/.LauncherEntry' % APP)
    time.sleep(12)
    ns = nodes(g)
    g.screen('narrow')
    check('a narrow window, with a battery', find(ns, 'Battery 80%, charging') and find(ns, 'PC information') and find(ns, '80% • Charging') and find(ns, 'BIOS') and find(ns, 'Secure Boot on') and find(ns, 'Turbo on'), [n[0] for n in ns])
    W, H = 640, 800
    n = down_to(g, 'Each core')
    ns = nodes(g)
    g.screen('narrow-cpu')
    check('the load in the narrow window', n and find(ns, '% busy'), [n[0] for n in ns])
    if BLOCK:
        check('the clock from the processor folder', find(ns, '3.4 GHz'), [n[0] for n in ns])
    crash = g.sh("logcat -d -b crash | grep -A8 'Process: %s'" % APP)
    check('no crash', not crash, crash)
    check('SELinux as asked for', g.sh('getenforce') == ('Enforcing' if BLOCK else 'Permissive'), g.sh('getenforce'))


def main():
    q.W = os.path.join(ROOT, 'build', 'qemu-toolbox')
    q.NAME = 'dessert-qemu-toolbox'
    os.makedirs(q.W, exist_ok=True)
    img, disk = sys.argv[2] if len(sys.argv) > 2 else t.build(trust_test_key(sys.argv[1]), True), os.path.join(q.W, 'run.img')
    q.run(['cp', '--sparse=always', img, disk])
    shutil.copy(os.path.join(sys.argv[1], 'out', 'BOOTX64.EFI'), os.path.join(q.W, 'BOOTX64.EFI'))
    g = t.Guest(disk, 1, 480)
    if check('the system starts', g.up):
        g.wait('dumpsys window | grep mCurrentFocus', 'nexuslauncher', 120)
        g.wait('pm path --user 10 ' + APP, 'package:', 120)
        if os.environ.get('HOLD'):
            print('holding: port %d, container %s' % (g.port, q.NAME), flush=True)
            return
        time.sleep(45)      # Android is still busy with its first start
        g.sh('settings put global hide_error_dialogs 1')     # its own "isn't responding" question would cover the app; crashes are read from the log
        steps(g)
    g.off()
    print('TOOLBOX_QEMU_TEST_PASS' if not fails else 'failed: ' + ', '.join(fails))
    q.tidy(not fails)
    sys.exit(bool(fails))


if __name__ == '__main__':
    main()
