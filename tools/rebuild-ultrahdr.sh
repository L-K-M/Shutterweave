#!/bin/sh
# Rebuild the four API-29 native libraries. Uses network for pinned upstream sources.
set -eu
if [ "$#" -ne 1 ]; then echo "usage: $0 /path/to/new-build-directory" >&2; exit 2; fi
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
out=$1
ndk="$ANDROID_HOME/ndk/28.2.13676358"
[ -f "$ndk/build/cmake/android.toolchain.cmake" ] || { echo 'NDK 28.2.13676358 is required' >&2; exit 1; }
[ ! -e "$out/source" ] || { echo 'Use a new output directory' >&2; exit 1; }
mkdir -p "$out"
git clone https://github.com/google/libultrahdr.git "$out/source"
git -C "$out/source" checkout --detach e5f5a022fe96fc4dc2ee35c19f733a50df807abe
python3 - "$out/source/CMakeLists.txt" <<'PY'
import pathlib,sys
p=pathlib.Path(sys.argv[1]); s=p.read_text()
assert s.count('GIT_TAG 3.1.0') == 2
assert s.count('-DENABLE_SHARED=0 -DWITH_CRT_DLL=ON') == 1
s=s.replace('GIT_TAG 3.1.0','GIT_TAG 20ade4dea9589515a69793e447a6c6220b464535')
s=s.replace('-DENABLE_SHARED=0 -DWITH_CRT_DLL=ON','-DENABLE_SHARED=0 -DWITH_CRT_DLL=ON -DWITH_SIMD=0')
p.write_text(s)
PY
stripper="$ndk/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-strip"
[ -x "$stripper" ] || { echo 'This rebuild script currently targets macOS hosts' >&2; exit 1; }
for abi in arm64-v8a armeabi-v7a x86 x86_64; do
    cmake -S "$out/source" -B "$out/build-$abi" -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-29 -DUHDR_BUILD_DEPS=ON -DUHDR_BUILD_EXAMPLES=OFF -DUHDR_ENABLE_HEIF=OFF -DUHDR_WRITE_XMP=ON -DUHDR_WRITE_ISO=ON -DCMAKE_BUILD_TYPE=Release
    cmake --build "$out/build-$abi" -j 4
    [ "$(git -C "$out/source/third_party/turbojpeg" rev-parse HEAD)" = 20ade4dea9589515a69793e447a6c6220b464535 ]
    mkdir -p "$out/lib/$abi"
    "$stripper" --strip-unneeded -o "$out/lib/$abi/libuhdr.so" "$out/build-$abi/libuhdr.so"
done
printf '%s\n' 'Built libraries under output/lib. Validate and compare before replacing packaged files.'
