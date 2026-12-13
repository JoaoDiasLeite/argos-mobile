#!/usr/bin/env bash
# Builds proot and its loader from pinned source, and our own pty helper, and
# puts them where the APK packages them as native libraries (the only place
# Android 10+ lets an app exec from).
#
#   ANDROID_NDK_HOME=/path/to/ndk scripts/build-proot.sh     # arm64 Android
#   HOST_BUILD=1 scripts/build-proot.sh                      # local Linux, for testing
set -euo pipefail

PROOT_REPO=https://github.com/termux/proot
PROOT_COMMIT=313522956f1b189a231ae26e06b345c323eb8f44
TALLOC_VERSION=2.4.2
TALLOC_URL=http://archive.ubuntu.com/ubuntu/pool/main/t/talloc/talloc_${TALLOC_VERSION}.orig.tar.gz
TALLOC_SHA256=85ecf9e465e20f98f9950a52e9a411e14320bc555fa257d87697b7e7a9b1d8a6
ANDROID_API=29

root=$(cd "$(dirname "$0")/.." && pwd)
work=${WORK_DIR:-$root/build/proot}
mkdir -p "$work"

if [ -n "${HOST_BUILD:-}" ]; then
  cc=${CC:-gcc}; ar=ar; strip=strip; objcopy=objcopy; objdump=objdump
  out=$work/host
  extra_ldflags=
else
  : "${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME, or HOST_BUILD=1 for a local Linux build}"
  bin=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin
  cc=$bin/aarch64-linux-android${ANDROID_API}-clang
  ar=$bin/llvm-ar; strip=$bin/llvm-strip; objcopy=$bin/llvm-objcopy; objdump=$bin/llvm-objdump
  out=$root/app/src/main/jniLibs/arm64-v8a
  extra_ldflags="-Wl,-z,max-page-size=16384"
fi

# talloc: one C file, built with a small stand-in for Samba's libreplace.
if [ ! -f "$work/talloc/talloc.c" ]; then
  curl -fsSL -o "$work/talloc.tar.gz" "$TALLOC_URL"
  echo "$TALLOC_SHA256  $work/talloc.tar.gz" | sha256sum -c -
  mkdir -p "$work/talloc"
  tar xzf "$work/talloc.tar.gz" -C "$work/talloc" --strip-components=1
fi
"$cc" -c -O2 -fPIC -I"$root/third_party/talloc-compat" -I"$work/talloc" \
  "$work/talloc/talloc.c" -o "$work/talloc.o"
rm -f "$work/libtalloc.a"
"$ar" rcs "$work/libtalloc.a" "$work/talloc.o"

# proot at the pinned commit.
if [ "$(git -C "$work/proot" rev-parse HEAD 2>/dev/null || true)" != "$PROOT_COMMIT" ]; then
  rm -rf "$work/proot"
  git init -q "$work/proot"
  git -C "$work/proot" fetch -q --depth 1 "$PROOT_REPO" "$PROOT_COMMIT"
  git -C "$work/proot" checkout -q FETCH_HEAD
fi

# The loader is kept out of the proot binary: the bundled one is written to a
# temp dir and exec'd, which Android refuses. The app passes its real path in
# PROOT_LOADER. The 32-bit loader is not built.
make -C "$work/proot/src" clean >/dev/null 2>&1 || true
# CPPFLAGS and LDFLAGS go through the environment so the makefile's own
# "+=" still applies; on the command line they would replace it.
# The --eval line: one proot file uses memset and strcmp without string.h, which
# the NDK's clang rejects. A per-file flag keeps the pinned source untouched (it
# must not reach the freestanding loader, which defines its own basename).
CPPFLAGS="-I$work/talloc" LDFLAGS="-L$work $extra_ldflags" \
make -C "$work/proot/src" -j"$(nproc)" -k proot \
  --eval='extension/ashmem_memfd/ashmem_memfd.o: CFLAGS += -include string.h' \
  CC="$cc" STRIP="$strip" OBJCOPY="$objcopy" OBJDUMP="$objdump" \
  PROOT_UNBUNDLE_LOADER=/nonexistent HAS_LOADER_32BIT=

mkdir -p "$out"
cp "$work/proot/src/proot" "$out/libproot.so"
cp "$work/proot/src/loader/loader" "$out/libproot-loader.so"
"$strip" "$out/libproot.so" "$out/libproot-loader.so"
sha256sum "$out/libproot.so" "$out/libproot-loader.so"

# Our own pty helper, loaded by the app through JNI. Android builds only.
if [ -z "${HOST_BUILD:-}" ]; then
  "$cc" -shared -fPIC -O2 -Wall -Wextra $extra_ldflags \
    -o "$out/libargospty.so" "$root/app/src/main/c/pty.c"
  "$strip" "$out/libargospty.so"
  sha256sum "$out/libargospty.so"
fi
