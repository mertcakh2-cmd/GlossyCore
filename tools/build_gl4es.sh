#!/usr/bin/env bash
# Builds gl4es (MIT, by ptitSeb) for arm64 Android from its public source.
set -euo pipefail
ROOT=$PWD
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_LATEST_HOME:-}}"
if [ -z "$NDK" ] || [ ! -d "$NDK" ]; then NDK=$(ls -d "$ANDROID_HOME"/ndk/* | sort -V | tail -n1); fi
echo "NDK=$NDK"
BIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
rm -rf third_party/gl4es
mkdir -p third_party
git clone --depth 1 https://github.com/ptitSeb/gl4es.git third_party/gl4es
cd third_party/gl4es
git log -1 --format='gl4es commit %H'
OUT="$ROOT/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$OUT"
FLAGS="-DGL4ES_COMPILE_FOR_USE_IN_SHARED_LIB -DNO_INIT_CONSTRUCTOR -DDEFAULT_ES=2"

build_ndk() {
  [ -f Android.mk ] || return 1
  sed -i 's/include \$(BUILD_STATIC_LIBRARY)/include $(BUILD_SHARED_LIBRARY)/' Android.mk
  sed -i 's/^\([[:space:]]*\)LOCAL_CFLAGS += -DSTATICLIB/\1# LOCAL_CFLAGS += -DSTATICLIB/' Android.mk
  printf 'APP_ABI := arm64-v8a\nAPP_PLATFORM := android-26\nAPP_CFLAGS := %s\n' "$FLAGS" > Application.mk
  local ok=0 round changed s f b
  for round in 1 2 3 4; do
    echo "--- ndk-build round $round"
    if "$NDK/ndk-build" -j"$(nproc)" NDK_PROJECT_PATH="$PWD" APP_BUILD_SCRIPT="$PWD/Android.mk" \
         NDK_APPLICATION_MK="$PWD/Application.mk" NDK_OUT="$PWD/ndkout" NDK_LIBS_OUT="$PWD/ndklibs" > ndk.log 2>&1; then
      ok=1; break
    fi
    grep -h 'undefined symbol' ndk.log | sed 's/.*undefined symbol: //' | sort -u > undef.txt || true
    echo "undefined symbols:"; head -n 40 undef.txt
    if [ ! -s undef.txt ]; then echo "no undefined symbols – real error:"; grep -E 'error' ndk.log | head -n 20; return 1; fi
    changed=0
    while read -r s; do
      for f in $(grep -rlw -- "$s" src --include='*.c' 2>/dev/null | grep -v '^src/agl/' || true); do
        b=$(basename "$f")
        if ! grep -q "$b" Android.mk; then
          echo "adding $f to the build (needed for $s)"
          sed -i "s#include \$(BUILD_SHARED_LIBRARY)#LOCAL_SRC_FILES += $f\ninclude \$(BUILD_SHARED_LIBRARY)#" Android.mk
          changed=1
        fi
      done
    done < undef.txt
    if [ "$changed" = 0 ]; then echo "no unlisted source file defines these symbols"; return 1; fi
  done
  [ "$ok" = 1 ] || return 1
  local SO
  SO=$(find ndklibs -name '*.so' | head -n1)
  [ -n "$SO" ] || return 1
  cp "$SO" "$OUT/libgl4es.so"
}

build_direct() {
  local CC="$BIN/aarch64-linux-android26-clang" SRCS
  SRCS=$(find src -name '*.c' -not -path 'src/agl/*')
  "$CC" -shared -fPIC -O2 -w -DANDROID -DNOX11 -DNO_GBM $FLAGS -Iinclude -Isrc -Isrc/gl -Isrc/glx \
      $SRCS -o "$OUT/libgl4es.so" -ldl -llog -lm
}

if build_ndk; then echo "gl4es built with ndk-build"
elif build_direct; then echo "gl4es built by direct compile"
else echo "gl4es build FAILED"; exit 1; fi

ls -l "$OUT"
"$BIN/llvm-readelf" -d "$OUT/libgl4es.so" | grep -E 'NEEDED|SONAME' || true
"$BIN/llvm-nm" -D --defined-only "$OUT/libgl4es.so" | grep -E ' (initialize_gl4es|glBegin|glGenLists)$' || echo "WARNING: expected symbols not exported"
