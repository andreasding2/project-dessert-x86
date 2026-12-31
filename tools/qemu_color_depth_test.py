#!/usr/bin/env python3
"""qemu_color_depth_test.py KERNEL -- COLOR_DEPTH's switch in the kernel (kernel/small_changes.py, color_depth) with a virtual screen.

The kernel's own virtual screen (vkms) is built as a module, with the property "max bpc" (6 to 16) that Intel's and AMD's drivers have. The program
kernel/color_depth_test changes modes on it and reads the property back. Not covered: a real screen, and what a driver makes of the number.
DESSERT_KERNEL_VOLUME: the docker volume KERNEL was built in. Prints COLOR_DEPTH_TEST_PASS; about 15 seconds.
"""
import os
import pathlib
import subprocess
import sys
import tempfile

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import guest  # noqa: E402

kernel = pathlib.Path(sys.argv[1]).resolve()
check = guest.Checks()
with tempfile.TemporaryDirectory() as tmp:
    work = pathlib.Path(tmp)
    subprocess.run(['docker', 'run', '--rm', '--network', 'none', '-v', os.environ.get('DESSERT_KERNEL_VOLUME', 'dessert-ksrc') + ':/build:ro',
                    '-v', f'{guest.ROOT}/kernel/color_depth_test:/t:ro', '-v', f'{work}:/dest', 'dessert-kbuild', 'sh', '-ec', f'''
      C=$(ls -d /build/inputs/clang-r* | tail -n 1); export PATH=$C/bin:$PATH LD_LIBRARY_PATH=$C/lib
      mkdir /tmp/v; cp /build/src/drivers/gpu/drm/vkms/*.[ch] /tmp/v/
      python3 - <<'P'
p = '/tmp/v/vkms_output.c'; s = open(p).read(); a = '\\tdrm_mode_config_reset(dev);\\n'; assert s.count(a) == 1
open(p, 'w').write(s.replace(a, a + """\\t{{
		struct drm_connector_list_iter iter;
		struct drm_connector *c;

		drm_connector_list_iter_begin(dev, &iter);
		drm_for_each_connector_iter(c, &iter)
			if (c->connector_type != DRM_MODE_CONNECTOR_WRITEBACK)
				drm_connector_attach_max_bpc_property(c, 6, 16);
		drm_connector_list_iter_end(&iter);
	}}
"""))
P
      sed 's/$(CONFIG_DRM_VKMS)/m/' /build/src/drivers/gpu/drm/vkms/Makefile | grep -v KUNIT > /tmp/v/Kbuild
      echo 'ccflags-y += -Wno-initializer-overrides' >> /tmp/v/Kbuild
      make -s -C /build/src O=/build/out ARCH=x86_64 LLVM=$C/bin/ CC=$(ls $C/bin/clang-[0-9]* | head -n 1) M=/tmp/v modules
      cp /tmp/v/vkms.ko /dest/
      gcc -static -O2 -Wall -Werror -I/build/src/include/uapi -idirafter /usr/include -o /dest/test /t/color_depth_test.c 2>/dev/null || gcc -static -O2 -Wall -I/usr/include/libdrm -o /dest/test /t/color_depth_test.c
      chown {os.getuid()} /dest/*'''], check=True)
    files = {'init': guest.SHELL + '''
insmod /vkms.ko && echo VKMS_OK; sleep 1; mdev -s
/test $(ls /dev/dri/card* /dev/card* 2>/dev/null | head -n 1)
dmesg | grep -E 'BUG:|Oops|WARNING: CPU' && echo KERNEL_WARN || echo KERNEL_CLEAN
poweroff -f
''', 'vkms.ko': (work / 'vkms.ko').read_bytes(), 'test': (work / 'test').read_bytes()}
    text = guest.boot(work, kernel, guest.initramfs(files), cmdline='loglevel=4', kvm=os.access('/dev/kvm', os.W_OK), memory=512, seconds=90)
log = guest.ROOT / 'build/qemu_color_depth_test.log'
log.parent.mkdir(exist_ok=True)
log.write_text(text)
print('\n'.join(line for line in text.splitlines() if line.startswith(('ok  ', 'FAIL'))))
check('VKMS_OK' in text, 'the virtual screen is there')
check('COLOR_DEPTH_PASS' in text, 'every mode change has the right depth')
check('KERNEL_CLEAN' in text, 'no kernel warning')
check.finish('COLOR_DEPTH_TEST')
