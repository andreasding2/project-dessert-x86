#!/usr/bin/env python3
"""Make the patch that shows the PIN page on a monitor without copy protection (LOGIN_ON_MONITOR, hook.sh dessert_login_on_monitor).

  patch_sysui_login.py SystemUITitan.apk [OUTDIR] [--binary FILE]      (default usb/patched: sysui-login.patch)

On lapis 17068098 also emit sysui-corners.patch and sysui-login-corners.patch.
Each starts from the same stock APK. --binary still outputs the login-only variant.

SystemUI marks the lock screen's window as protected (FLAG_SECURE) while the PIN, password or pattern page shows, and Android draws a
protected window black on a monitor without HDCP: with the lid closed nobody can log in. NotificationShadeWindowControllerImpl
.applyKeyguardFlags does it with "or-int/lit16 v0, v0, 0x2000"; the patch makes that "or-int/lit16 v0, v0, 0". The rest of the patch is
the checksums over it: the dex file's SHA-1 and Adler-32, and the CRC-32 the APK has of the dex (twice). ART compares that CRC with its
compiled code, so code compiled from Google's file is not used. The dex files are stored uncompressed; nothing moves.
The APK's signature no longer matches, which Android does not check for apps on the system partitions.
A patch is a small text file, not a copy of the app: hook.sh applies it at every start to a copy in memory, only when the original's
sha256 is "orig" and the result's is "new".
"""
import hashlib, io, os, struct, sys, zipfile, zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
# if-eqz v5, +9; iget v0, v4, flags; or-int/lit16 v0, v0, 0x2000; iput v0, v4, flags; goto +7; iget v0, v4, flags; and-int/lit16 v0, v0, ~0x2000
CODE = (b'\x38\x05\x09\x00\x52\x40', b'\xd6\x00\x00\x20\x59\x40', b'\x28\x07\x52\x40', b'\xd5\x00\xff\xdf\x59\x40')
AT = 8       # the or-int in it; its number is the last 2 bytes


def find(dex):
    """Offsets of every match (CODE's pieces are 2 bytes apart: the field number of LayoutParams.flags, the same in all four)."""
    out, i = [], dex.find(CODE[0])
    while i >= 0:
        f = dex[i + 6:i + 8]
        if dex[i:i + 30] == f.join(CODE) + f:
            out.append(i)
        i = dex.find(CODE[0], i + 1)
    return out


# DefaultWindowDecoration.getCornerRadiusId, lapis 17068098, code units 0x27..0x38.
# Keep shouldDecorateBorders, saving its result in v3 so p1 (v5) retains the caption.
# Replace the empty getInFullImmersive call with a comparison to APP_HEADER (field 3d17).
# Jump directly to the freeform radius at 0x48 for ordinary desktop headers. Only the
# stable-bounds match changes result. Pinned captions keep the original bounds check.
# Fold the null-layout goto into if-eqz to keep offsets fixed. Fullscreen still goes
# to 0x4c. Global corners and recents checks precede this block.
HEADER = bytes.fromhex('7110 2a3f 0500 0a05 3805 2100 6e10 233f 0400 5444 b239 6e20 f526 6400 0c04 3904 0300 280d')
ROUNDED = bytes.fromhex('7110 2a3f 0500 0a03 3803 2100 6202 173d 3225 1900 5444 b239 6e20 f526 6400 0c04 3804 1100')
LAPIS = '20c87c6ff32900e7c05c221607206b79ae9e8f7fbb5a6919d872fbcb753810f3'

def patch(apk, corners=False):
    if corners:
        if hashlib.sha256(apk).hexdigest() != LAPIS:
            raise SystemExit('Review caption field and branch targets for this SystemUI')
        z = zipfile.ZipFile(io.BytesIO(apk))
        d = z.read('classes3.dex')
        if d.count(HEADER) != 1 or len(HEADER) != len(ROUNDED):
            raise SystemExit('unexpected desktop decoration code')
        hits = [(z.getinfo('classes3.dex'), d.index(HEADER))]
    else:
        hits = login_hits(apk)
    return rewrite(apk, hits, corners)


def login_hits(apk):
    """The patched APK, or an exception that says why not."""
    z, hits = zipfile.ZipFile(io.BytesIO(apk)), []
    for e in z.infolist():
        if e.filename.endswith('.dex') and '/' not in e.filename:
            hits += [(e, o) for o in find(z.read(e))]
    if len(hits) != 1:
        raise SystemExit('the code that protects the PIN page was found %d times, not once: new SystemUI?' % len(hits))
    return hits


def rewrite(apk, hits, corners):
    z, out = zipfile.ZipFile(io.BytesIO(apk)), bytearray(apk)
    e, o = hits[0]
    if e.compress_type != zipfile.ZIP_STORED or e.flag_bits & 8:
        raise SystemExit('%s is compressed or has a data descriptor: cannot patch in place' % e.filename)
    h = e.header_offset
    start = h + 30 + sum(struct.unpack_from('<HH', apk, h + 26))
    dex = bytearray(apk[start:start + e.file_size])
    assert bytes(dex) == z.read(e)
    assert dex[12:32] == hashlib.sha1(dex[32:]).digest() and struct.unpack_from('<I', dex, 8)[0] == zlib.adler32(dex[12:]), 'dex checksums'
    if corners:
        dex[o:o + len(HEADER)] = ROUNDED
    else:
        dex[o + AT + 2:o + AT + 4] = b'\0\0'
    dex[12:32] = hashlib.sha1(dex[32:]).digest()
    struct.pack_into('<I', dex, 8, zlib.adler32(dex[12:]))
    out[start:start + len(dex)] = dex
    old, new = struct.pack('<I', e.CRC), struct.pack('<I', zlib.crc32(dex))
    assert out[h + 14:h + 18] == old
    out[h + 14:h + 18] = new
    c = z.start_dir
    while out[c:c + 4] == b'PK\1\2':
        n, x, m = struct.unpack_from('<HHH', out, c + 28)
        if struct.unpack_from('<I', out, c + 42)[0] == h:
            assert out[c + 16:c + 20] == old
            out[c + 16:c + 20] = new
            break
        c += 46 + n + x + m
    else:
        raise SystemExit('no central directory entry for ' + e.filename)
    assert zipfile.ZipFile(io.BytesIO(bytes(out))).testzip() is None
    return bytes(out)


def main(a):
    binary = None
    if '--binary' in a:
        i = a.index('--binary'); binary = a[i + 1]; del a[i:i + 2]
    if not 1 <= len(a) <= 2:
        raise SystemExit(__doc__)
    apk = open(a[0], 'rb').read()
    new = patch(apk)
    folder = a[1] if len(a) > 1 else os.path.join(ROOT, 'usb', 'patched')
    emit(apk, new, folder, 'sysui-login', 'SystemUI shows the PIN page on monitors without copy protection.', binary)
    if hashlib.sha256(apk).hexdigest() == LAPIS:
        rounded = patch(apk, True)
        emit(apk, rounded, folder, 'sysui-corners', 'Round maximized desktop windows.')
        emit(apk, patch(rounded), folder, 'sysui-login-corners', 'Monitor login and rounded maximized windows.')


def emit(apk, new, folder, name, description, binary=None):
    lines, i = [], 0
    while i < len(apk):
        if apk[i:i + 65536] == new[i:i + 65536]:
            i += 65536 - i % 65536
        elif apk[i] == new[i]:
            i += 1
        else:
            j = i
            while j < len(apk) and apk[j] != new[j]:
                j += 1
            lines.append('at %d %s' % (i, ''.join('\\%03o' % b for b in new[i:j])))
            i = j
    sha = lambda b: hashlib.sha256(b).hexdigest()
    text = (f'# {description} Made by tools/patch_sysui_login.py, do not edit.\n'
            'orig %s\nnew %s\n%s\n' % (sha(apk), sha(new), '\n'.join(lines)))
    out = os.path.join(folder, name + '.patch')
    open(out, 'w').write(text)
    if binary:
        open(binary, 'wb').write(new)
    print('%s: %d bytes changed in %d places' % (out, sum(l.count('\\') for l in lines), len(lines)))


if __name__ == '__main__':
    main(sys.argv[1:])
