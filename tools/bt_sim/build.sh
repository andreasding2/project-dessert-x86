#!/bin/sh
# Builds bluetooth.ko and btsim.ko for tools/qemu_bt_sleep_test.py against the kernel in a docker volume; the volume's sources stay as they are.
#   DESSERT_KERNEL_VOLUME=... sh tools/bt_sim/build.sh DEST [--fixed|--tree]
# --fixed: bt_fixes.py of this checkout is applied to the copy first; without it: the sources as the volume has them.
# --tree: the bluetooth.ko that was built with the kernel, the one that is shipped.
set -eu
ROOT=$(cd "$(dirname "$0")/../.." && pwd); mkdir -p "$1"; DEST=$(cd "$1" && pwd); FIX=${2:-}
docker run --rm --network none -e FIX="$FIX" -v "${DESSERT_KERNEL_VOLUME:-dessert-ksrc}":/build:ro -v "$ROOT":/host:ro -v "$DEST":/dest dessert-kbuild sh -ec '
  C=$(ls -d /build/inputs/clang-r* | tail -n 1); export PATH=$C/bin:$PATH LD_LIBRARY_PATH=$C/lib
  W=/tmp/w; mkdir -p $W/k/net $W/k/drivers $W/k/include/net $W/sim
  cp -r /build/src/net/bluetooth $W/k/net/; cp -r /build/src/drivers/bluetooth $W/k/drivers/; cp -r /build/src/include/net/bluetooth $W/k/include/net/
  [ "$FIX" != --fixed ] || python3 /host/kernel/isa_emu_patch/bt_fixes.py $W/k
  cp /host/tools/bt_sim/btsim.c $W/sim/; echo "obj-m += btsim.o" > $W/sim/Kbuild
  # our copy of the headers before those of the tree: these flags come first on the command line
  M="make -C /build/src O=/build/out ARCH=x86_64 LLVM=$C/bin/ CC=$(ls $C/bin/clang-[0-9]* | head -n 1)"
  if [ "$FIX" = --tree ]; then $M M=$W/sim modules; cp /build/out/net/bluetooth/bluetooth.ko $W/sim/btsim.ko /dest/; strip -g /dest/*.ko; chmod 644 /dest/*.ko; chown '"$(id -u):$(id -g)"' /dest/*.ko; exit; fi
  $M NOSTDINC_FLAGS="-nostdinc -I$W/k/include" M=$W/k/net/bluetooth modules
  $M NOSTDINC_FLAGS="-nostdinc -I$W/k/include" M=$W/sim KBUILD_EXTRA_SYMBOLS=$W/k/net/bluetooth/Module.symvers modules
  cp $W/k/net/bluetooth/bluetooth.ko $W/sim/btsim.ko /dest/; strip -g /dest/*.ko; chmod 644 /dest/*.ko; chown '"$(id -u):$(id -g)"' /dest/*.ko'
ls -la "$DEST"
