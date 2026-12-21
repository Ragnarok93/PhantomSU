#!/bin/bash
# Build the bundled dynamic arm64 BusyBox 1.36.1 with the Android NDK.
#
# The tarball is downloaded once, checked against the pinned SHA-256 and
# cached under out/third_party, so later builds need no network. The Android
# bionic fix in tools/busybox_android.patch and the exact configuration in
# tools/busybox_android.config are applied on every build. The output is
# dynamic (bionic PIE) so libexecshim.so's LD_PRELOAD execve() translation also
# covers commands BusyBox spawns under DEFEX.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VERSION="1.36.1"
URL="https://busybox.net/downloads/busybox-${VERSION}.tar.bz2"
TARBALL_SHA256="b8cc24c9574d809e7279c3be349795c5d5ceb6fdf19ca709f80cde50e47de314"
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
    echo "build_busybox_android: set NDK_ROOT to an Android NDK" >&2
    exit 1
fi

TOOLCHAIN="$NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin"
CC="$TOOLCHAIN/aarch64-linux-android${API}-clang"
for tool in "$CC" "$TOOLCHAIN/llvm-ar" "$TOOLCHAIN/llvm-nm" "$TOOLCHAIN/llvm-strip" \
            "$TOOLCHAIN/llvm-objcopy" "$TOOLCHAIN/llvm-objdump"; do
    [ -x "$tool" ] || { echo "missing NDK tool: $tool" >&2; exit 1; }
done

THIRD="$ROOT/out/third_party"
OUT="$ROOT/out/android"
TARBALL="$THIRD/busybox-${VERSION}.tar.bz2"
WORK="$THIRD/busybox-${VERSION}"
mkdir -p "$THIRD" "$OUT"

if [ ! -f "$TARBALL" ]; then
    echo "downloading busybox ${VERSION}..."
    curl -fsSL "$URL" -o "$TARBALL.tmp"
    mv "$TARBALL.tmp" "$TARBALL"
fi
printf '%s  %s\n' "$TARBALL_SHA256" "$TARBALL" | sha256sum -c -

rm -rf "$WORK"
mkdir -p "$WORK"
tar -xjf "$TARBALL" -C "$WORK" --strip-components=1
cd "$WORK"
patch -p1 < "$ROOT/tools/busybox_android.patch"
cp -f "$ROOT/tools/busybox_android.config" .config
# `yes` exits with SIGPIPE when oldconfig reads the full config; temporarily
# disable pipefail so that is not treated as a build failure.
set +o pipefail
yes "" | make ARCH=arm64 oldconfig >/dev/null
set -o pipefail

make ARCH=arm64 -j"${JOBS:-$(nproc)}" \
    CC="$CC" \
    AR="$TOOLCHAIN/llvm-ar" \
    NM="$TOOLCHAIN/llvm-nm" \
    STRIP="$TOOLCHAIN/llvm-strip" \
    OBJCOPY="$TOOLCHAIN/llvm-objcopy" \
    OBJDUMP="$TOOLCHAIN/llvm-objdump" \
    HOSTCC="${HOSTCC:-gcc}" \
    > "$OUT/busybox-build.log" 2>&1
cp -f busybox "$OUT/busybox"
echo "built $OUT/busybox ($(wc -c < "$OUT/busybox") bytes)"
