#!/usr/bin/env python3
"""qemu_start_screen_test.py IMAGE: the Dessert start screen (dessert-splash start) in a whole start, from simpledrm to Android's picture.

IMAGE is an installed disk made from this tree (tools/qemu_toolbox_test.py with KEEP_DISK=1); nothing is written to it (-snapshot). The guest has a
virtio-vga: simpledrm first, as UEFI gives it (vga=0x344), then virtio-gpu.ko takes the same device over, as i915, xe or amdgpu do on a laptop.
Five pictures a second. Checks: the start screen comes, it is still there after the driver change, there is no text and no black gap longer than
a second before Android has the display, and Android's own picture follows. (The program's messages are in kmsg.log of the installed system.) Pictures: build/start-screen/NNN.ppm.
Prints START_SCREEN_QEMU_TEST_PASS. Needs what tools/qemu_encryption_test.py needs; ends as soon as Android draws."""
import os, re, shutil, subprocess, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import qemu_boot_test as q
NAME, LIMIT = 'dessert-qemu-start-%d' % os.getpid(), 240
SHOOT = ('use IO::Socket::UNIX; my $s; for (0..200) { $s = IO::Socket::UNIX->new(Peer => "/q/mon.sock") and last; select(undef, undef, undef, 0.05); } '
         'for my $i (0..%d) { printf $s "screendump /q/%%04d.ppm\\n", $i; $s->flush; select(undef, undef, undef, 0.2); }' % (LIMIT * 5))


def look(path):
    """(size, lit pixels, blue frosting in the middle, like the start screen's background at the sides)"""
    try:
        d = open(path, 'rb').read().split(b'\n', 3); w, h = map(int, d[1].split()); p = d[3]
    except (OSError, IndexError, ValueError):
        return None
    if len(p) < w * h * 3:
        return None
    lit = sum(1 for x in p[::21] if x > 24)
    mid = blue = 0
    for y in range(h // 2 - 70, h // 2 + 20, 3):
        row = p[(y * w + w // 2 - 45) * 3:(y * w + w // 2 + 45) * 3]
        for i in range(0, len(row), 9):
            r, g, b = row[i], row[i + 1], row[i + 2]
            if max(abs(r - 47), abs(g - 92), abs(b - 148)) < 12 or max(abs(b - 47), abs(g - 92), abs(r - 148)) < 12:   # either order: 24-bit virtio pictures
                blue += 1
            mid += 1
    return (w, h), lit, blue


def main():
    out = os.path.join(q.ROOT, 'build', 'start-screen'); shutil.rmtree(out, ignore_errors=True); os.makedirs(out)
    kernel = os.path.join(q.W, 'BOOTX64.EFI') if os.path.exists(os.path.join(q.W, 'BOOTX64.EFI')) else os.path.join(q.ROOT, 'build/qemu-toolbox/BOOTX64.EFI')
    shutil.copy(kernel, os.path.join(out, 'kernel'))
    subprocess.run(['docker', 'run', '-d', '--rm', '--name', NAME, '--device', '/dev/kvm', '--network', 'none', '-v', out + ':/q', '-v', os.path.abspath(sys.argv[1]) + ':/disk.img:ro',
                    'dessert-qemu', 'qemu-system-x86_64', '-machine', 'q35,accel=kvm', '-cpu', 'host', '-m', '4608', '-smp', '4', '-vga', 'none', '-device', 'virtio-vga',
                    '-display', 'none', '-snapshot', '-drive', 'file=/disk.img,if=none,id=nv,format=raw', '-device', 'nvme,drive=nv,serial=QEMU-NVME-0001', '-nic', 'none',
                    '-kernel', '/q/kernel', '-append', 'vga=0x344 console=ttyS0,115200 loglevel=7', '-serial', 'file:/q/serial.log', '-monitor', 'unix:/q/mon.sock,server,nowait', '-no-reboot'],
                   check=True, stdout=subprocess.DEVNULL)
    ours = done = 0; t0 = time.time()
    try:
        shooter = subprocess.Popen(['docker', 'exec', NAME, 'perl', '-e', SHOOT])
        while time.time() - t0 < LIMIT and shooter.poll() is None and done < 3:
            time.sleep(2)
            new = sorted(f for f in os.listdir(out) if re.fullmatch(r'\d{4}\.ppm', f))[-2:-1]      # (the last one may be half written)
            x = look(os.path.join(out, new[0])) if new else None
            if x and x[2] > 40:
                ours += 1
            elif x and ours > 2 and x[1] >= 40:
                done += 1
        shooter.kill()
        subprocess.run(['docker', 'exec', NAME, 'chown', '-R', '%d:%d' % (os.getuid(), os.getgid()), '/q'])
    finally:
        subprocess.run(['docker', 'kill', NAME], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    seen = [(int(f[:4]), look(os.path.join(out, f))) for f in sorted(os.listdir(out)) if re.fullmatch(r'\d{4}\.ppm', f)]
    seen = [(n, *x) for n, x in seen if x]
    last = None
    for n, size, lit, blue in seen:
        kind = 'start screen' if blue > 40 else 'black' if lit < 40 else 'something else'
        if (kind, size) != last:
            print('  %5.1f s %s %s (lit %d, blue %d)' % (n / 5, size, kind, lit, blue))
        last = (kind, size)
    ours = [n for n, _, _, b in seen if b > 40]
    q.check('the start screen comes', len(ours) > 10, seen[-1:])
    if len(ours) > 10:
        sizes = list(dict.fromkeys(size for _, size, _, b in seen if b > 40))
        q.check('it changes to the new driver\'s framebuffer', len(sizes) == 2, sizes)
        dark = [n for n, _, lit, b in seen if ours[0] < n < ours[-1] and b <= 40]
        run = longest = 0; before = None
        for n in dark:
            run = run + 1 if before == n - 1 else 1; before = n; longest = max(longest, run)
        q.check('no gap longer than a second in it (%d pictures)' % longest, longest <= 5)
        text_seen = [n for n, _, lit, b in seen if ours[0] < n < ours[-1] and b <= 40 and lit >= 40]
        q.check('no text in between', not text_seen, text_seen[:5])
        after = [(n, lit) for n, _, lit, b in seen if n > ours[-1]]
        q.check('then Android\'s own picture', any(lit >= 40 for _, lit in after), after[:3])
    print('START_SCREEN_QEMU_TEST_%s' % ('FAIL' if q.FAIL else 'PASS'))
    return 1 if q.FAIL else 0


if __name__ == '__main__':
    sys.exit(main())
