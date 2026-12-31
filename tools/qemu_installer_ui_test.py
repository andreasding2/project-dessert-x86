#!/usr/bin/env python3
"""qemu_installer_ui_test.py KERNEL [--stage0 usb/stage0_init.sh] [--gpu virtio-gpu.ko]
        [--shots DIR] [--only NAME] -- the graphical start menu and installer, used
with the keyboard of a virtual computer: whole installations from the first menu to "ready", with a picture of every screen.

The stick is the one of kernel/isa_emu_test/installer_qemu.py (small dummies for the big files), but the installer stays on /dev/tty1 and is
answered with keys, not from the kernel command line. Every file the screens are drawn from also goes to the serial port, which is how this
program knows what is asked. --stage0 lays a start script over the one inside the kernel (to try a change without building a kernel).
--gpu: build/qemu-gpu/virtio-gpu.ko of this kernel: a graphics driver that takes over from the firmware's picture after the menu, as on a laptop.
  whole    Windows disk; menu 2, whole disk, wrong words, an empty line that cancels; again with "yes"; then the update from the menu
  dual     next to Windows: Cancel is chosen first and writes nothing; then an installation with encryption, and Windows is as before
  serial   an empty disk: straight to the erase question, answered with the serial number
  broken   the graphics program is killed at the erase question: the text console comes back, with the question, and the installation goes on
  text     LEGACY_BOOT_SCREEN=1: the text menu and installer, nothing graphical
Needs what installer_qemu.py needs; run it in the image dessert-installertest. Prints QEMU_INSTALLER_UI_TEST_PASS."""
import argparse, json, os, pathlib, re, shutil, socket, subprocess, sys, tempfile, time

ROOT = pathlib.Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / 'kernel/isa_emu_test'))
import installer_qemu as t
from installer_qemu import GIB, MIB, check

p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
p.add_argument('kernel'); p.add_argument('--stage0'); p.add_argument('--shots'); p.add_argument('--only'); p.add_argument('--gpu')
args = p.parse_args()
t.kernel = pathlib.Path(args.kernel).resolve()
t.work = work = pathlib.Path(tempfile.mkdtemp(prefix='dessert-instui-'))
shots = pathlib.Path(args.shots).resolve() if args.shots else work / 'shots'
shots.mkdir(parents=True, exist_ok=True)
GPU = 'if [ "$$" = 1 ] && [ -f $G/virtio-gpu.ko ]; then for _v in virtio_pci_legacy_dev virtio_pci_modern_dev virtio_pci virtio_dma_buf; do insmod $G/$_v.ko; done; insmod $G/virtio-gpu.ko 2> /dev/ttyS0; sleep 1; echo "FB $(cat /sys/class/graphics/fb0/name)" > /dev/ttyS0; mdev -s; fi\n' if args.gpu else ''
SERIAL = 'S6xTEST-0123'
NAMES = {'\n': 'ret', ' ': 'spc', '-': 'minus', '\b': 'backspace', '\033': 'esc'}

def on_tty1():
    """edit() for make_stick: the installer on the real console, and what it shows on the serial port as well."""
    def edit(G):
        sh = (ROOT / 'usb/install.sh').read_text()
        assert sh.count('\nsay() {') == 1
        (G / 'install.sh').write_text(sh.replace('\nsay() {', '\nsay() { echo "SAY $*" > /dev/ttyS0;'))
        ui = (G / 'installer/ui.sh').read_text()
        assert ui.count('\nui_show() { ') == 1
        (G / 'installer/ui.sh').write_text(ui.replace('\nui_show() { ', '\nui_show() { printf "<<<\\n%s\\n>>>\\n" "$1" > /dev/ttyS0; '))
        if args.gpu:
            for f in 'virtio_dma_buf.ko', 'virtio-gpu.ko': shutil.copyfile(pathlib.Path(args.gpu).with_name(f), G / f)
            for f in (ROOT / 'usb/modules').rglob('virtio_pci*.ko'): shutil.copyfile(f, G / f.name)
    return edit

class Computer:
    def __init__(self, name, stick, disk, serial=SERIAL):
        self.name, self.log, self.at, self.n = name, work / f'{name}.log', 0, 0
        sock = work / 'qmp'; sock.unlink(missing_ok=True)
        cmd = ['qemu-system-x86_64', '-machine', 'q35,accel=kvm:tcg', '-cpu', 'Skylake-Client', '-m', '1536', '-smp', '2', '-vga', 'virtio' if args.gpu else 'std', '-display', 'none',
               '-no-reboot', '-nic', 'none', '-serial', f'file:{self.log}', '-qmp', f'unix:{sock},server=on,wait=off', '-device', 'qemu-xhci',
               *t.drive('stick', stick), 'usb-storage,drive=stick', *t.nvme(disk, serial), '-kernel', str(t.kernel),
               '-append', 'rdinit=/init console=ttyS0 8250.nr_uarts=1 loglevel=4 panic=-1 vga=0x344']
        if args.stage0:
            (work / 'init.cpio').write_bytes(t.cpio_file('init', pathlib.Path(args.stage0).read_bytes()))
            cmd += ['-initrd', str(work / 'init.cpio')]
        self.q = subprocess.Popen(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
        for _ in range(100):
            if sock.exists(): break
            time.sleep(.1)
        self.s = socket.socket(socket.AF_UNIX); self.s.connect(str(sock)); self.f = self.s.makefile('rw'); self.f.readline(); self.qmp('qmp_capabilities')
    def qmp(self, what, **a):
        self.f.write(json.dumps({'execute': what, 'arguments': a}) + '\n'); self.f.flush()
        while True:
            line = self.f.readline()
            if not line: return None
            r = json.loads(line)
            if 'return' in r or 'error' in r: return r
    def text(self): return self.log.read_bytes().decode(errors='replace').replace('\r', '')
    def wait(self, what, secs=60):
        """until WHAT comes after everything waited for before; returns the text up to there"""
        end = time.time() + secs
        while time.time() < end:
            m = re.compile(what, re.S).search(self.text(), self.at)
            if m:
                self.at = m.end(); return m.group(0)
            if self.q.poll() is not None: break
            time.sleep(.1)
        check(False, f'{self.name}: waited for "{what}"')
        print('   | ' + '\n   | '.join(self.text().splitlines()[-25:]), flush=True)
        self.shot('stuck'); self.off()
        raise SystemExit('RESULT: FAILED')
    def screen(self, accent, secs=60, pause=1.3):
        """until the screen with this coloured title is there and takes keys; a picture of it; returns its file"""
        s = self.wait(rf'<<<\n(?:(?!>>>).)*?\naccent={re.escape(accent)}\n.*?>>>', secs)
        time.sleep(pause); self.shot(re.sub(r'\W+', '-', accent).strip('-').lower())
        return s[s.rindex('<<<'):]
    def shot(self, name):
        self.n += 1
        out = shots / f'{self.name}-{self.n}-{name}.ppm'
        self.qmp('screendump', filename=str(out)); return out
    def keys(self, text):
        for c in text:
            k = [{'type': 'qcode', 'data': NAMES.get(c, c.lower())}]
            if c.isupper(): k.insert(0, {'type': 'qcode', 'data': 'shift'})
            self.qmp('send-key', keys=k, **{'hold-time': 25}); time.sleep(.07)
    def down(self): self.qmp('send-key', keys=[{'type': 'qcode', 'data': 'down'}]); time.sleep(.25)
    def off(self, wait=0):
        """switched off, by itself within WAIT seconds or by us"""
        try: self.q.wait(wait or .1); return True
        except subprocess.TimeoutExpired: pass
        try: self.qmp('quit')
        except OSError: pass
        self.q.wait(20); return False

def pixels(path):
    d = path.read_bytes(); parts = d.split(b'\n', 3); w, h = map(int, parts[1].split()); return w, h, parts[3]
def graphical(path):
    """the cupcake's frosting and toolbox are there"""
    w, h, d = pixels(path); s = min(w / 1920, h / 1080); ox, oy = (w - 1920 * s) / 2, (h - 1080 * s) / 2
    at = lambda x, y: tuple(d[(int(oy + y * s) * w + int(ox + x * s)) * 3:][:3])
    near = lambda a, b: all(abs(x - y) < 14 for x, y in zip(a, b))
    return near(at(1475, 420), (47, 92, 148)) and near(at(1350, 625), (110, 76, 23))

def windows(disk):
    """100 MB EFI partition, Windows' reserved one, 4 GB of Windows, 27 GB free"""
    esp = work / 'esp'; (esp / 'EFI/Microsoft/Boot').mkdir(parents=True, exist_ok=True)
    (esp / 'EFI/Microsoft/Boot/bootmgfw.efi').write_bytes(b'windows' * 999)
    t.make_fat('SYSTEM', 100, esp, work / 'esp.fat')
    disk.unlink(missing_ok=True); disk.write_bytes(b''); os.truncate(disk, 32 * GIB)
    with open(disk, 'r+b') as f:
        f.seek(MIB); f.write((work / 'esp.fat').read_bytes())
        f.seek(117 * MIB); f.write(b'WINDOWS' * 9999)
        t.write_gpt(f, 32 * GIB, [(t.ESP_GUID, 'EFI system partition', 2048, 101 * 2048 - 1),
            ('E3C9E316-0B5C-4DB8-817D-F92DF00215AE', 'Microsoft reserved partition', 101 * 2048, 117 * 2048 - 1),
            (t.MSDATA_GUID, 'Basic data partition', 117 * 2048, 117 * 2048 + 4 * GIB // 512 - 1)])
def start(disk):
    with open(disk, 'rb') as f: return f.read(118 * MIB)
def same_windows(disk):
    with open(disk, 'rb') as f: f.seek(117 * MIB); return f.read(69993) == b'WINDOWS' * 9999
def names(disk): return [x[0] for x in t.gpt(disk) or []]
DESSERT = ['DESSERT_EFI', 'DESSERTSYS', 'DESSERT_META', 'DESSERT_DATA']
def files_right(disk):
    out = work / 'x'; shutil.rmtree(out, ignore_errors=True); out.mkdir()
    at = {n: a for n, a, _ in t.gpt(disk)}['DESSERTSYS']
    t.run(['mcopy', '-n', '-s', '-i', f'{disk}@@{at}', '::dessert', str(out)])
    bad = [f for f in t.installed_files_differ(out / 'dessert') if not f.startswith('virtio')]; check(not bad, f'every file of the stick is installed, the same {bad[:4]}')
def first_menu(c, graphic=True):
    s = c.screen('Dessert', 60); check(graphical(sorted(shots.glob(f'{c.name}-1-*.ppm'))[-1]), 'the start menu is graphical'); return s
def install_shots(c):
    c.wait('step=now.Copy the system.*?>>>'); time.sleep(.6); c.shot('copy')
    c.wait('step=now.Check every file.*?>>>', 120); time.sleep(.4); c.shot('check')

def whole():
    stick, disk = work / 'stick.img', work / 'disk.raw'
    windows(disk); t.make_stick(stick, 'MODE=ask\n' + GPU, on_tty1()); before = start(disk)
    c = Computer('whole-a', stick, disk)
    s = first_menu(c)
    check('item=3' not in s and 'default=1' in s, 'no installed system: two lines, and trying it is the default')
    c.keys('2'); time.sleep(.4); c.shot('second-line'); c.keys('\n')
    s = c.screen('install', 90)
    check('Next to Windows' in s and 'Recommended. Uses the free 27 GB' in s, 'it knows Windows and the free space')
    check(graphical(max(shots.glob('whole-a-*'), key=os.path.getmtime)), 'still graphical after the graphics driver changed')
    if args.gpu: check('FB virtio_gpudrmfb' in c.text(), 'and the driver did change')
    c.keys('2\n'); s = c.screen('this disk?')
    check(f'Serial number|{SERIAL}|m' in s, 'the serial number is shown')
    c.keys('y\n'); s = c.screen('this disk?'); check('error=That does not match: you typed 1 character' in s, 'y is not enough')
    c.keys('s6Xtest-0123\n'); s = c.screen('this disk?'); check('error=Almost' in s, 'small letters for capitals: asked again')
    c.keys('yes\b\b\b\n'); s = c.screen('Stopped')
    check('Cancelled. Nothing was written' in s and start(disk) == before, 'an empty line cancels, nothing was written')
    c.keys('\n'); check(c.off(30), 'Restart restarts')

    c = Computer('whole-b', stick, disk); first_menu(c)
    c.keys('2\n'); c.screen('install', 90); c.down(); c.keys('\n'); c.screen('this disk?'); c.keys('yes'); time.sleep(.3); c.shot('typed'); c.keys('\n')
    s = c.screen('your files?'); check('default=ENCRYPT' not in s, 'encryption is not the default'); c.keys('\n')
    install_shots(c); s = c.screen('ready', 120)
    check('timeout=30' in s, 'it starts by itself after a while'); c.keys('2\n'); check(c.off(40), 'and can be switched off')
    check(names(disk) == DESSERT, f'the disk has {names(disk)}'); files_right(disk)

    t.make_stick(stick, 'MODE=ask\n', lambda G: (on_tty1()(G), t.CHANGE_HOOK(G)))
    c = Computer('whole-c', stick, disk); s = first_menu(c)
    check('item=3|play||Start the installed system' in s and 'default=3' in s, 'the installed system is in the start menu, and its default')
    c.keys('2\n'); c.screen('here already', 60); c.keys('1\n'); c.wait('step=now.Copy what is new'); time.sleep(.5); c.shot('update')
    c.screen('Update done.', 120); c.keys('\n'); check(c.off(40), 'updated and switched off'); files_right(disk)

def dual():
    stick, disk = work / 'stick.img', work / 'disk.raw'
    windows(disk); t.make_stick(stick, 'MODE=install\n' + GPU, on_tty1()); before = start(disk)
    c = Computer('dual-a', stick, disk); c.screen('install', 90); c.keys('\n'); c.screen('next to it?')
    c.keys('\n'); c.screen('Stopped'); check(start(disk) == before, 'Enter alone cancels, nothing was written'); c.off()
    c = Computer('dual-b', stick, disk); c.screen('install', 90); c.keys('\n'); c.screen('next to it?'); c.down(); c.keys('\n')
    c.screen('your files?'); c.down(); c.keys('\n'); install_shots(c); c.screen('ready', 120); c.keys('2\n'); check(c.off(40), 'installed and switched off')
    check(names(disk) == ['EFI system partition', 'Microsoft reserved partition', 'Basic data partition', 'DESSERTSYS', 'DESSERT_DATA'], f'the disk has {names(disk)}')
    check(same_windows(disk), 'Windows is as it was'); files_right(disk)
    t.ENCRYPT = True; at = {n: a for n, a, _ in t.gpt(disk)}['DESSERT_DATA']
    t.check_encryption(disk, at, c.text())

def serial():
    stick, disk = work / 'stick.img', work / 'disk.raw'
    disk.unlink(missing_ok=True); t.fresh_disk(disk); t.make_stick(stick, 'MODE=install\n' + GPU, on_tty1())
    c = Computer('serial-a', stick, disk); c.screen('this disk?', 90); c.keys(SERIAL + '\n'); c.screen('your files?'); c.keys('\n')
    c.screen('ready', 180); c.keys('1\n'); check(c.off(40), 'installed with the serial number, and restarted'); check(names(disk) == DESSERT, 'the partitions are there')

def broken():
    stick, disk = work / 'stick.img', work / 'disk.raw'
    disk.unlink(missing_ok=True); t.fresh_disk(disk)
    kill = 'if [ "$$" = 1 ]; then ( until grep -qs "accent=this disk" /ui/screen; do sleep 1; done; sleep 4; kill -9 $(cat /ui/pid); echo KILLED > /dev/ttyS0 ) & fi\n'
    t.make_stick(stick, 'MODE=install\n' + kill, on_tty1())
    c = Computer('broken-a', stick, disk); c.screen('this disk?', 90); check(graphical(c.shot('before')), 'graphical first'); c.wait('KILLED'); time.sleep(1.5)
    after = c.shot('after'); w, h, d = pixels(after)
    check(not graphical(after) and sum(1 for i in range(0, len(d), 21) if d[i] > 150) > 150, 'then text')
    c.keys('yes\n'); c.wait('SAY Encrypt your apps'); time.sleep(.5); c.keys('\n'); c.wait('SAY  Done. Project Dessert x86 is on', 120); time.sleep(2.5); c.shot('done'); c.keys('2\n')
    check(c.off(40), 'installed in text and switched off'); check(names(disk) == DESSERT, 'the partitions are there')

def text():
    stick, disk = work / 'stick.img', work / 'disk.raw'
    windows(disk); t.make_stick(stick, 'MODE=ask\nLEGACY_BOOT_SCREEN=1\n', on_tty1()); before = start(disk)
    c = Computer('text-a', stick, disk); time.sleep(3)
    for _ in range(20):      # the text menu says nothing on the serial port: its picture has light letters on black
        time.sleep(1); shot = c.shot('menu'); w, h, d = pixels(shot)
        if sum(1 for i in range(0, len(d), 3 * 7) if d[i] > 150) > 150: break
    time.sleep(2.5); c.keys('2\n')
    c.wait('SAY How do you want to install', 90); time.sleep(1); check(not graphical(c.shot('text')), 'text, not graphical')
    c.keys('2\n'); c.wait('SAY An empty line cancels'); time.sleep(.5); c.keys('\n'); c.wait('SAY Cancelled'); check('<<<' not in c.text() and start(disk) == before, 'the text installer works as before')
    c.off()

try:
    for f in (whole, dual, serial, broken, text):
        if args.only in (None, f.__name__):
            print(f'== {f.__name__}', flush=True); f()
finally:
    for f in work.glob('*.log'): shutil.copy(f, shots)      # what each computer said
    shutil.rmtree(work, ignore_errors=True)
print('RESULT:', 'FAILED: ' + '; '.join(t.FAIL) if t.FAIL else 'QEMU_INSTALLER_UI_TEST_PASS')
sys.exit(bool(t.FAIL))
