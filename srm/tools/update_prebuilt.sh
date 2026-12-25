#!/bin/bash
# Rebuild the pinned arm64 SRM harness artifacts from source and refresh the
# copies packaged into the manager APK under srm/prebuilt/android/.
#
# Needs NDK_ROOT (or ANDROID_NDK_HOME / ANDROID_NDK_ROOT) pointing at an
# Android NDK. The libsepol tarball is pinned and cached under srm/out/.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
if [ -z "${NDK_ROOT:-}" ]; then
    for d in "${ANDROID_NDK_HOME:-}" "${ANDROID_NDK_ROOT:-}" \
             "$HOME/Android/Sdk/ndk/27.2.12479018" "$HOME/Android/Sdk/ndk/"*; do
        if [ -n "$d" ] && [ -x "$d/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang" ]; then
            NDK_ROOT="$d"
            break
        fi
    done
fi
if [ -z "${NDK_ROOT:-}" ]; then
    echo "update_prebuilt: set NDK_ROOT to an Android NDK" >&2
    exit 1
fi

make -C "$ROOT" NDK_ROOT="$NDK_ROOT" android
DEST="$ROOT/prebuilt/android"
mkdir -p "$DEST"
# busybox is a dynamic (bionic PIE) arm64 BusyBox 1.36.1 with
# ASH_BASH_COMPAT and SH_STANDALONE, built by build_busybox_android.sh from the
# pinned tarball, busybox_android.config and busybox_android.patch. It is
# dynamic so libexecshim.so's LD_PRELOAD execve() translation also covers
# commands BusyBox spawns under DEFEX.
FILES="srmd srm ksud su bpf_diag libjailbreak.so libexecshim.so libexecshim32.so busybox"
for f in $FILES; do
    cp -f "$ROOT/out/android/$f" "$DEST/$f"
done
(cd "$DEST" && sha256sum $FILES > SHA256SUMS)
echo "updated $DEST"
cat "$DEST/SHA256SUMS"
