#!/bin/sh
# Build the Dessert Cast phone app (pc-cast/phone/ + the shared core pc-cast/common/src) into build/pc-cast/dessert-cast.apk.
# It is sideloaded (shared like the Xposed module), NOT placed in the Dessert image. No Gradle, no libraries: javac, aapt2,
# d8, zipalign, apksigner (same toolchain as updater-app/build.sh).
#   sh pc-cast/phone/build.sh                 release build, signed with the Dessert app key
#   sh pc-cast/phone/build.sh --test-key      signed with a throwaway key in build/ (for trying it)
#
# Needs a JDK 17+ and the Android SDK (ANDROID_HOME, default ~/Android/Sdk) with platforms/android-$API and build-tools.
# Signing key: DESSERT_APP_KEYSTORE (default ~/.config/dessert86/pc-cast-app.p12); the key must never live in a git work tree.
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$HERE/../.." && pwd)
COMMON=$ROOT/pc-cast/common/src
API=${API:-35}
MIN_SDK=30
VERSION_CODE=${VERSION_CODE:-1}
VERSION_NAME=${VERSION_NAME:-1.0}
OUT=$ROOT/build/pc-cast/phone
APK=${APK_OUT:-$ROOT/build/pc-cast/dessert-cast.apk}
TESTKEY=0; [ "${1:-}" = --test-key ] && TESTKEY=1

missing=
[ -n "${JAVA_HOME:-}" ] && PATH=$JAVA_HOME/bin:$PATH
for t in javac keytool java; do command -v "$t" >/dev/null 2>&1 || missing="$missing $t"; done
SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}
JAR=$SDK/platforms/android-$API/android.jar
[ -f "$JAR" ] || missing="$missing $JAR"
BT=$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -n 1)
for t in aapt2 d8 zipalign apksigner; do [ -n "$BT" ] && [ -x "$BT/$t" ] || missing="$missing build-tools/$t"; done
if [ -n "$missing" ]; then
  echo "missing:$missing" >&2
  echo "Install a JDK 17+ and the Android SDK (platform android-$API, build-tools) first." >&2
  exit 1
fi

rm -rf "$OUT"; mkdir -p "$OUT/classes" "$OUT/dex"
RES_ZIP=""
if [ -d "$HERE/res" ]; then
  echo "== aapt2 compile"
  "$BT/aapt2" compile --dir "$HERE/res" -o "$OUT/res.zip"
  RES_ZIP="$OUT/res.zip"
fi
echo "== aapt2 link"
# shellcheck disable=SC2086
"$BT/aapt2" link -o "$OUT/base.apk" -I "$JAR" ${RES_ZIP:+"$RES_ZIP"} --manifest "$HERE/AndroidManifest.xml" \
  --min-sdk-version $MIN_SDK --target-sdk-version $API --version-code "$VERSION_CODE" --version-name "$VERSION_NAME"
echo "== javac"
javac -encoding UTF-8 -source 1.8 -target 1.8 -Xlint:-options -bootclasspath "$JAR" -classpath "$BT/core-lambda-stubs.jar" \
  -d "$OUT/classes" $(find "$HERE/src" "$COMMON" -name '*.java')
echo "== d8"
"$BT/d8" --release --min-api $MIN_SDK --lib "$JAR" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')
python3 -I - "$OUT/base.apk" "$OUT/dex/classes.dex" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], 'a', zipfile.ZIP_DEFLATED) as z:
    z.write(sys.argv[2], 'classes.dex')
PY
"$BT/zipalign" -p -f 4 "$OUT/base.apk" "$OUT/aligned.apk"

if [ $TESTKEY = 1 ]; then
  KS=$ROOT/build/pc-cast-testkey.p12; PASS=pccast-test
  [ -f "$KS" ] || keytool -genkeypair -keystore "$KS" -storetype PKCS12 -storepass "$PASS" -alias pccast -keyalg RSA -keysize 3072 \
    -validity 10000 -dname "CN=PC Cast test key" >/dev/null
  SIGN="--ks $KS --ks-pass pass:$PASS"
else
  KS=${DESSERT_APP_KEYSTORE:-$HOME/.config/dessert86/pc-cast-app.p12}
  KSDIR=$(mkdir -p "$(dirname "$KS")" && cd "$(dirname "$KS")" && pwd)
  if git -C "$KSDIR" rev-parse --show-toplevel >/dev/null 2>&1; then
    echo "refusing: the keystore $KS is inside a git work tree; keep it outside every repository" >&2; exit 1
  fi
  if [ ! -f "$KS" ]; then
    echo "== making the signing key $KS (back it up somewhere safe)"
    keytool -genkeypair -keystore "$KS" -storetype PKCS12 ${DESSERT_APP_KEYSTORE_PASS:+-storepass "$DESSERT_APP_KEYSTORE_PASS"} \
      -alias pccast -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=PC Cast"
    chmod 600 "$KS"
  fi
  SIGN="--ks $KS${DESSERT_APP_KEYSTORE_PASS:+ --ks-pass env:DESSERT_APP_KEYSTORE_PASS}"
fi
echo "== apksigner"
# shellcheck disable=SC2086
"$BT/apksigner" sign $SIGN --ks-key-alias pccast --v4-signing-enabled false --out "$APK" "$OUT/aligned.apk"
"$BT/apksigner" verify --print-certs "$APK" | head -n 3
echo "built $APK ($(stat -c %s "$APK") bytes). Sideload it to the phone (share it like the Xposed module)."
