#!/usr/bin/env python3
"""run_unpack.py -- does our RADV unpack every block of a game's texture? (tools/radv-android/unpack_blocks.c)

Builds RADV for this computer, with Mesa's assertions, and gives it Mesa's stand-in for an AMD card, once for each kind of chip. unpack_test.cpp
records copies into textures of many sizes. Checked: nothing asserts, sizes whose blocks are out of reach are found, and Vega's go through plain
memory, layer by layer. Nothing is drawn: whether the picture is right needs a real card. Uses the docker volume of build.sh, not at the same time.
"""
import pathlib
import re
import subprocess
import sys

TOOLS = pathlib.Path(__file__).resolve().parent.parent
MESA = re.search(r'amd\|amd_video\) MESA=(\w+)', (TOOLS / 'radv-android/build.sh').read_text())[1]
BUILD = r'''
. /tools/android_sources.sh
get_git /w/mesa https://gitlab.freedesktop.org/mesa/mesa.git $MESA
cd /w/mesa; python3 /tools/radv-android/patch_mesa.py > /dev/null
D=/w/drm-host; [ -f $D/lib/libdrm_amdgpu.so ] || { rm -rf $D $D-build; quietly drm-host meson setup $D-build /w/drm --prefix=$D --libdir=lib -Damdgpu=enabled \
  -Dintel=disabled -Dradeon=disabled -Dnouveau=disabled -Dtests=false -Dman-pages=disabled; quietly drm-host-build ninja -C $D-build install; }
export PKG_CONFIG_PATH=$D/lib/pkgconfig
B=/w/mesa-build-unpack
[ -d $B ] || quietly unpack-setup meson setup $B . --buildtype=debugoptimized -Dvulkan-drivers=amd -Dgallium-drivers= -Dplatforms= -Dtools=drm-shim -Dllvm=disabled \
  -Degl=disabled -Dgbm=disabled -Dglx=disabled -Dopengl=false -Dgles1=disabled -Dgles2=disabled -Dzstd=disabled -Dvalgrind=disabled -Dlibunwind=disabled -Dc_args=-DDESSERT_TEST
quietly unpack-build ninja -C $B
g++ -std=c++20 -O1 -Wall -Wextra -Wno-missing-field-initializers -I/w/mesa/include /tools/vulkan-test/unpack_test.cpp -ldl -o /tmp/t
DRIVER=$(find $B -name libvulkan_radeon.so) SHIM=$(find $B -name libamdgpu_noop_drm_shim.so)
for chip in polaris10 raven vega10 renoir navi21; do
  echo "CHIP $chip"
  vk_require_astc=true vk_require_etc2=true MESA_SHADER_CACHE_DISABLE=true AMDGPU_GPU_ID=$chip LD_LIBRARY_PATH=$D/lib LD_PRELOAD=$SHIM timeout 100 /tmp/t $DRIVER 2>&1 || echo "EXIT $?"
done
'''


def main():
    text = subprocess.run(['docker', 'run', '--rm', '-i', '-e', f'MESA={MESA}', '-v', 'dessert-swsr:/w', '-v', f'{TOOLS}:/tools:ro', 'dessert-radvbuild',
                           'bash', '-eu'], input=BUILD, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, errors='replace').stdout
    failed, chips = [], re.split(r'^CHIP ', text, flags=re.M)[1:]
    for chip in chips:
        name, out = chip.split('\n', 1)
        if not out.rstrip().endswith('END'):
            failed.append(f'{name}: ' + ' / '.join(out.rstrip().splitlines()[-4:]))
            continue
        out_of_reach = plain = 0
        for copy in re.split(r'^COPY ', out, flags=re.M)[1:]:
            layers = int(re.search(r'layers (\d+)', copy)[1])
            reach = re.search(r'^REACH (\d+)x(\d+) of (\d+)x(\d+)', copy, re.M)
            short = bool(reach) and (int(reach[1]) < int(reach[3]) or int(reach[2]) < int(reach[4]))
            made = re.findall(r'^PLAIN level \d+ layer (\d+) blocks (\d+)x(\d+)', copy, re.M)
            out_of_reach += short
            plain += len(made)
            wanted = [(str(i), reach[3], reach[4]) for i in range(layers)] if short and name in ('raven', 'vega10', 'renoir') else []
            if made != wanted:
                failed.append(f'{name}: {copy.splitlines()[0]}: {made} instead of {wanted}')
        print(f'{name}: {out_of_reach} sizes out of reach, {plain} layers through plain memory')
        if name == 'raven' and not plain or name == 'polaris10' and out_of_reach:
            failed.append(f'{name}: not what this chip needs')
    if len(chips) != 5:
        failed.append('did not run: ' + text[-1500:])
    print('\n'.join(failed[:12]))
    print('UNPACK_TEST_' + ('FAIL' if failed else 'PASS'))
    return bool(failed)


if __name__ == '__main__':
    sys.exit(main())
