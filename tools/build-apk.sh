#!/usr/bin/env bash
set -euo pipefail

root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
: "${ANDROID_HOME:?Set ANDROID_HOME to Android SDK}"
: "${JAVA_HOME:?Set JAVA_HOME to JDK 21}"
: "${THXC_KEYSTORE:?Set THXC_KEYSTORE to the Android signing keystore}"
: "${THXC_KEY_PASSWORD:?Set THXC_KEY_PASSWORD for the port signing key}"
: "${THXC_KEY_ALIAS:=thxc}"
out=${1:-"$root/out"}
native=${THUG2_NATIVE_BUILD:-"$out/native"}
version=$(tr -d '\r\n' < "$root/VERSION")
version=${THXC_VERSION_NAME:-$version}
apk=${THXC_APK_NAME:-"thxc-$version.apk"}
sdk_tools="$ANDROID_HOME/build-tools/36.0.0"
ndk="$ANDROID_HOME/ndk/28.2.13676358"
platform="$ANDROID_HOME/platforms/android-36/android.jar"
cmake_dir="$ANDROID_HOME/cmake/3.31.6/bin"
export PATH="$cmake_dir:$JAVA_HOME/bin:$PATH"

mkdir -p "$out"/{classes,dex}
sdl=${THXC_SDL_DIR:-"$root/third_party/SDL-3.4.18"}
if [[ ! -f "$sdl/CMakeLists.txt" ]]; then
    git clone --depth 1 --branch release-3.4.18 https://github.com/libsdl-org/SDL.git "$sdl"
fi
cmake -S "$root" -B "$native" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_shared \
    -DCMAKE_BUILD_TYPE=Release -DSDL_DIR="$sdl"
cmake --build "$native" --parallel "${THUG2_JOBS:-3}" --target main thug2_translate thug2_disc thps4_host thug_host thaw_host thps3_host

"$sdk_tools/aapt2" compile --dir "$root/app/src/main/res" -o "$out/resources.zip"
mkdir -p "$out/generated"
find "$out/generated" -type f -name '*.java' -delete
manifest="$root/app/src/main/AndroidManifest.xml"
if [[ -n "${THXC_PACKAGE_ID:-}" ]]; then
    manifest="$out/test-AndroidManifest.xml"
    THXC_APP_LABEL="${THXC_APP_LABEL:-THXC}" THXC_MANIFEST_SOURCE="$root/app/src/main/AndroidManifest.xml" THXC_MANIFEST_OUTPUT="$manifest" python3 - <<'PY'
import os
import xml.etree.ElementTree as ET
android = 'http://schemas.android.com/apk/res/android'
ET.register_namespace('android', android)
tree = ET.parse(os.environ['THXC_MANIFEST_SOURCE'])
root = tree.getroot()
original = root.get('package')
root.set('package', os.environ['THXC_PACKAGE_ID'])
app = root.find('application')
label = os.environ.get('THXC_APP_LABEL')
if label:
    app.set(f'{{{android}}}label', label)
for activity in app.findall('activity'):
    name = activity.get(f'{{{android}}}name')
    if name and name.startswith('.'):
        activity.set(f'{{{android}}}name', original + name)
    if label and name == '.LauncherActivity':
        activity.set(f'{{{android}}}label', label)
tree.write(os.environ['THXC_MANIFEST_OUTPUT'], encoding='utf-8', xml_declaration=True)
PY
fi
"$sdk_tools/aapt2" link --manifest "$manifest" --custom-package com.thxc.recomp -I "$platform" \
    --min-sdk-version 29 --target-sdk-version 36 --version-code 89 --version-name "$version" \
    "$out/resources.zip" -A "$root/app/src/main/assets" --java "$out/generated" -o "$out/resources.apk"

find "$root/app/src/main/java" "$sdl/android-project/app/src/main/java" "$out/generated" \
    -name '*.java' -print > "$out/java.txt"
find "$out/classes" -name '*.class' -delete
javac -source 17 -target 17 -encoding UTF-8 -classpath "$platform" -d "$out/classes" @"$out/java.txt"
find "$out/classes" -name '*.class' > "$out/classes.txt"
"$sdk_tools/d8" --min-api 29 --lib "$platform" --output "$out/dex" @"$out/classes.txt"

staged=$(mktemp -d "$out/apk.XXXXXXXX")
mkdir -p "$staged/lib/arm64-v8a"
cp "$out/dex/classes.dex" "$staged/"
cp "$root/app/src/main/jniLibs/arm64-v8a/"*.so "$staged/lib/arm64-v8a/"
cp "$native/libmain.so" "$native/libthps4_host.so" "$native/libthug_host.so" "$native/libthaw_host.so" "$native/libthps3_host.so" "$native/SDL/libSDL3.so" "$native/libthug2_translate.so" "$native/libthug2_disc.so" \
    "$ndk/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" \
    "$staged/lib/arm64-v8a/"
llvm_bin="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
"$llvm_bin/llvm-strip" --strip-unneeded "$staged/lib/arm64-v8a/"{libmain,libthps4_host,libthug_host,libthaw_host,libthps3_host,libSDL3,libthug2_translate,libthug2_disc}.so

python3 - "$out" "$staged" <<'PY'
from pathlib import Path
import sys
import zipfile

out = Path(sys.argv[1])
staged = Path(sys.argv[2])
with zipfile.ZipFile(out / 'resources.apk') as resources, zipfile.ZipFile(out / 'unaligned.apk', 'w') as result:
    for info in resources.infolist():
        result.writestr(info, resources.read(info))
    result.write(staged / 'classes.dex', 'classes.dex', compress_type=zipfile.ZIP_DEFLATED)
    for library in sorted(staged.glob('lib/*/*.so')):
        result.write(library, str(library.relative_to(staged)), compress_type=zipfile.ZIP_DEFLATED)
PY
rm -r -- "$staged"
"$sdk_tools/zipalign" -P 16 -f 4 "$out/unaligned.apk" "$out/aligned.apk"
rm "$out/unaligned.apk"
"$sdk_tools/apksigner" sign --ks "$THXC_KEYSTORE" --ks-key-alias "$THXC_KEY_ALIAS" \
    --ks-pass env:THXC_KEY_PASSWORD --key-pass env:THXC_KEY_PASSWORD \
    --out "$out/$apk" "$out/aligned.apk"
"$sdk_tools/apksigner" verify --verbose "$out/$apk"
rm "$out/aligned.apk"
