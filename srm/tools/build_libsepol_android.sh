#!/bin/bash
# Build a static arm64 libsepol 3.5 archive for the on-device jailbreak policy
# helper. The tarball is downloaded once, checked against the pinned SHA-256 and
# cached under out/third_party, so later builds need no network.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VERSION="3.5"
URL="https://codeload.github.com/SELinuxProject/selinux/tar.gz/refs/tags/${VERSION}"
TARBALL_SHA256="1c58370861615ca4de3956ec300da690c5d6a14e05c9955fc8cdec870c04579d"
API="${ANDROID_API:-29}"

if [ -z "${NDK_ROOT:-}" ]; then
    for d in "${ANDROID_NDK_HOME:-}" "${ANDROID_NDK_ROOT:-}" \
             "$HOME/Android/Sdk/ndk/27.2.12479018" \
             "$HOME/Android/Sdk/ndk/"*; do
        if [ -n "$d" ] && [ -x "$d/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android${API}-clang" ]; then
            NDK_ROOT="$d"
            break
        fi
    done
fi
if [ -z "${NDK_ROOT:-}" ]; then
    echo "build_libsepol_android: set NDK_ROOT to an Android NDK" >&2
    exit 1
fi

TOOLCHAIN="$NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin"
CC="$TOOLCHAIN/aarch64-linux-android${API}-clang"
AR="$TOOLCHAIN/llvm-ar"
RANLIB="$TOOLCHAIN/llvm-ranlib"
[ -x "$CC" ] || { echo "missing compiler: $CC" >&2; exit 1; }

THIRD="$ROOT/out/third_party"
OUT="$ROOT/out/android"
TARBALL="$THIRD/selinux-${VERSION}.tar.gz"
WORK="$THIRD/libsepol-${VERSION}"
mkdir -p "$THIRD" "$OUT"

if [ ! -f "$TARBALL" ]; then
    echo "downloading libsepol ${VERSION}..."
    curl -fsSL "$URL" -o "$TARBALL.tmp"
    mv "$TARBALL.tmp" "$TARBALL"
fi
printf '%s  %s\n' "$TARBALL_SHA256" "$TARBALL" | sha256sum -c -

if [ ! -d "$WORK/libsepol/src" ]; then
    rm -rf "$WORK"
    mkdir -p "$WORK"
    tar xzf "$TARBALL" -C "$WORK" --strip-components=1 "selinux-${VERSION}/libsepol"
fi

cd "$WORK/libsepol/src"
make clean >/dev/null 2>&1 || true
make DISABLE_CIL=y \
    CC="$CC" AR="$AR" RANLIB="$RANLIB" \
    CFLAGS="-O2 -std=gnu11 -fPIC -D_GNU_SOURCE -I. -I../include -Wno-unused-parameter -Wno-format -Wno-error" \
    libsepol.a > "$OUT/libsepol-build.log" 2>&1
cp -f libsepol.a "$OUT/libsepol.a"
echo "built $OUT/libsepol.a ($(wc -c < "$OUT/libsepol.a") bytes)"
