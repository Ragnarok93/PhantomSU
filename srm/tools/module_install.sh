#!/system/bin/sh
# PhantomSU KernelSU-compatible module ZIP installer.
#
# Runs in the delegated uid-0 child (srmd -> root executor) with:
#   $1  path to the original module ZIP
#   $2  installer tag recorded in <db>/module_meta/<id>/srm_install.txt
# Environment: SRM_DB, SRM_MODULES, SRM_HELPER, SRM_SU, SRM_BOOT_HOOK.
#
# Emulates KernelSU-Next's installer.sh: module.prop extraction and checks,
# downgrade refusal, disable-flag preservation, customize.sh with SKIPUNZIP=1,
# TMPDIR, MODPATH, installer helper functions and /data/adb scripts. The module
# is staged in <modules>/.staging-<id> and renamed into place on success.

ZIPFILE=$1
INSTALLER=${2:-unknown}
[ -n "$ZIPFILE" ] && [ -r "$ZIPFILE" ] || { echo "module zip not readable: $ZIPFILE" >&2; exit 1; }

SCRIPT_DIR=${0%/*}
[ "$SCRIPT_DIR" = "$0" ] && SCRIPT_DIR=.
BUSYBOX=${SRM_BUSYBOX:-$SCRIPT_DIR/busybox}
# KernelSU module scripts run in BusyBox ash (process substitution, standalone
# applets). Re-exec the whole installer there when the bundled BusyBox exists.
if [ -z "${SRM_BUSYBOX_REEXEC:-}" ] && [ -x "$BUSYBOX" ]; then
    export SRM_BUSYBOX="$BUSYBOX" SRM_BUSYBOX_REEXEC=1 ASH_STANDALONE=1
    exec "$BUSYBOX" sh "$0" "$@"
fi

DB=${SRM_DB:-/data/local/tmp/srm/db}
MODULES_ROOT=${SRM_MODULES:-/data/local/tmp/srm/db/modules}
META_ROOT="$DB/module_meta"
HELPER=${SRM_HELPER:-/data/local/tmp/srm/libjailbreak.so}
SU=${SRM_SU:-/data/local/tmp/srm/su}
ADB=${SRM_ADB:-/data/adb}

if [ -n "$SRM_BOOT_HOOK" ] && [ -f "$SRM_BOOT_HOOK" ]; then
    sh "$SRM_BOOT_HOOK" prepare 2>&1 || true
fi

export BOOTMODE=true
export OUTFD=1
export KSU=true
export KSU_LATE_LOAD=1
export KSU_RUNTIME_MODE=late-load
export KSU_VER=3.3.1
export KSU_VER_CODE=33000
export KSU_KERNEL_VER_CODE=33000
export KSU_UAPI_VER=2
export ASH_STANDALONE=1
export MAGISK_VER=25.2
export MAGISK_VER_CODE=25200
export NVBASE="$ADB"
export PATH="$SCRIPT_DIR:$PATH:$ADB/ksu/bin"
unset KSU_MODULE MODPATH

TMPDIR="$ADB/ksu/tmp/install-$$"
STAGE=""
MODPATH=""
cleanup() {
    [ -n "$TMPDIR" ] && rm -rf "$TMPDIR" 2>/dev/null
    [ -n "$STAGE" ] && rm -rf "$STAGE" 2>/dev/null
}
trap cleanup EXIT

ui_print() { echo "$1"; }

print_title() {
    local len line1len line2len bar
    line1len=$(printf '%s' "$1" | wc -c | tr -d ' ')
    line2len=$(printf '%s' "$2" | wc -c | tr -d ' ')
    len=$line2len
    [ "$line1len" -gt "$line2len" ] && len=$line1len
    len=$((len + 2))
    bar=$(printf "%${len}s" "" | tr ' ' '*')
    ui_print "$bar"
    ui_print " $1 "
    [ -n "$2" ] && ui_print " $2 "
    ui_print "$bar"
}

abort() {
    ui_print "$1"
    cleanup
    trap - EXIT
    exit 1
}

grep_prop() {
    local REGEX="s/^$1=//p"
    shift
    local FILES="$*"
    [ -z "$FILES" ] && FILES='/system/build.prop'
    cat $FILES 2>/dev/null | tr -d '\r' | sed -n "$REGEX" | head -n 1 | xargs 2>/dev/null
}

grep_get_prop() {
    local result
    result=$(grep_prop "$@")
    if [ -z "$result" ]; then
        getprop "$1"
    else
        echo "$result"
    fi
}

is_mounted() {
    grep -q " $(readlink -f "$1") " /proc/mounts 2>/dev/null
}

recovery_actions() { :; }
recovery_cleanup() { :; }
ensure_bb() { :; }
setup_flashable() { :; }
boot_actions() { return 0; }
mount_partitions() { :; }

find_block() {
    local BLOCK DEVICE
    for BLOCK in "$@"; do
        DEVICE=$(find /dev/block \( -type b -o -type c -o -type l \) -iname "$BLOCK" 2>/dev/null | head -n 1)
        if [ -n "$DEVICE" ]; then
            readlink -f "$DEVICE"
            return 0
        fi
    done
    return 1
}

setup_mntpoint() {
    local POINT=$1
    [ -L "$POINT" ] && mv -f "$POINT" "${POINT}_link"
    if [ ! -d "$POINT" ]; then
        rm -f "$POINT"
        mkdir -p "$POINT"
    fi
}

mount_name() { :; }
mount_ro_ensure() { :; }

api_level_arch_detect() {
    API=$(grep_get_prop ro.build.version.sdk)
    ABI=$(grep_get_prop ro.product.cpu.abi)
    if [ "$ABI" = "x86" ]; then
        ARCH=x86; ABI32=x86; IS64BIT=false
    elif [ "$ABI" = "arm64-v8a" ]; then
        ARCH=arm64; ABI32=armeabi-v7a; IS64BIT=true
    elif [ "$ABI" = "x86_64" ]; then
        ARCH=x64; ABI32=x86; IS64BIT=true
    elif [ "$ABI" = "riscv64" ]; then
        ARCH=riscv64; ABI32=; IS64BIT=true
    else
        ARCH=arm; ABI=armeabi-v7a; ABI32=armeabi-v7a; IS64BIT=false
    fi
}

check_sepolicy() {
    if [ -x "$ADB/ksud" ]; then
        "$ADB/ksud" sepolicy check "$1"
        return $?
    fi
    return 0
}

check_managed_features() {
    local PROP_FILE=$1
    local MANAGED_FEATURES
    MANAGED_FEATURES=$(grep_prop managedFeatures "$PROP_FILE")
    [ -z "$MANAGED_FEATURES" ] && return 0
    ui_print "- Checking managed features: $MANAGED_FEATURES"
    echo "$MANAGED_FEATURES" | tr ',' '\n' | while read -r feature; do
        feature=$(echo "$feature" | xargs 2>/dev/null)
        [ -z "$feature" ] && continue
        local status
        if [ -x "$ADB/ksud" ]; then
            status=$("$ADB/ksud" feature check "$feature" 2>/dev/null)
        else
            status=""
        fi
        case "$status" in
            unsupported) ui_print "! WARNING: Feature '$feature' is NOT SUPPORTED by kernel";;
            managed) ui_print "! WARNING: Feature '$feature' is already MANAGED by another module";;
            supported) ui_print "- Feature '$feature' is supported and available";;
            *) ui_print "! WARNING: Unable to check feature '$feature' status";;
        esac
    done
}

set_perm() {
    chown "$2:$3" "$1" 2>/dev/null || true
    chmod "$4" "$1" || return 1
    local CON=$5
    [ -z "$CON" ] && CON=u:object_r:system_file:s0
    chcon "$CON" "$1" 2>/dev/null || true
    return 0
}

set_perm_recursive() {
    [ -e "$1" ] || return 0
    find "$1" -type d 2>/dev/null | while read -r dir; do
        set_perm "$dir" "$2" "$3" "$4" "$6"
    done
    find "$1" \( -type f -o -type l \) 2>/dev/null | while read -r file; do
        set_perm "$file" "$2" "$3" "$5" "$6"
    done
}

mktouch() {
    mkdir -p "${1%/*}" 2>/dev/null
    if [ -z "$2" ]; then touch "$1"; else echo "$2" > "$1"; fi
    chmod 644 "$1"
}

mark_remove() {
    mkdir -p "${1%/*}" 2>/dev/null
    mknod "$1" c 0 0 2>/dev/null || touch "$1"
    chmod 644 "$1" 2>/dev/null
}

mark_replace() {
    mkdir -p "${1%/*}" 2>/dev/null
    rm -rf "$1" 2>/dev/null
    touch "$1" 2>/dev/null
    chmod 644 "$1" 2>/dev/null
}

request_size_check() { reqSizeM=$(du -ms "$1" 2>/dev/null | cut -f1); }
request_zip_size_check() { reqSizeM=$(unzip -l "$1" 2>/dev/null | tail -n 1 | awk '{ print int(($1 - 1) / 1048576 + 1) }'); }

is_legacy_script() {
    unzip -l "$ZIPFILE" install.sh 2>/dev/null | grep -q install.sh
}

handle_partition() {
    [ -e "$MODPATH/system/$1" ] || return 0
    if [ -d "/$1" ] && [ ! -L "/$1" ]; then
        ui_print "- Handle partition /$1"
        mv -f "$MODPATH/system/$1" "$MODPATH/$1" && ln -sf "../$1" "$MODPATH/system/$1"
    fi
}

rm -rf "$TMPDIR"
mkdir -p "$TMPDIR" || abort "! Unable to create install tmpdir"
chmod 0755 "$TMPDIR" 2>/dev/null
cd "$TMPDIR" || abort "! Unable to enter install tmpdir"
[ -w "$TMPDIR" ] || abort "! Install tmpdir is not writable (is jailbreak mode active?)"

BOOTMODE=true
api_level_arch_detect

ui_print "- Unzip: $ZIPFILE"
unzip -o "$ZIPFILE" module.prop -d "$TMPDIR" >&2 || abort "! Unable to extract zip file!"
[ -f "$TMPDIR/module.prop" ] || abort "module.prop missing or invalid"
ORIGINAL_PROP="$TMPDIR/.srm-original-module.prop"
cp -f "$TMPDIR/module.prop" "$ORIGINAL_PROP" || abort "! Unable to preserve original module.prop"

MODID=$(grep_prop id "$TMPDIR/module.prop")
MODNAME=$(grep_prop name "$TMPDIR/module.prop")
MODAUTH=$(grep_prop author "$TMPDIR/module.prop")
MODVER=$(grep_prop version "$TMPDIR/module.prop")
MODVCODE=$(grep_prop versionCode "$TMPDIR/module.prop")

if [ -z "$MODID" ] || [ "${#MODID}" -ge 64 ] || \
   ! printf '%s' "$MODID" | grep -Eq '^[A-Za-z0-9][A-Za-z0-9._-]*$' || \
   printf '%s' "$MODID" | grep -q '\.\.'; then
    abort "invalid module id"
fi
if [ -z "$MODNAME" ] || [ -z "$MODVER" ] || ! printf '%s' "$MODVCODE" | grep -Eq '^[0-9]+$'; then
    abort "module.prop missing or invalid"
fi

DEST="$MODULES_ROOT/$MODID"
HAVE=""
if [ -f "$DEST/module.prop" ]; then
    HAVE=$(grep_prop versionCode "$DEST/module.prop")
fi
if [ -n "$HAVE" ] && printf '%s' "$HAVE" | grep -Eq '^[0-9]+$' && [ "$MODVCODE" -lt "$HAVE" ]; then
    abort "module already installed (downgrade refused)"
fi
WAS_DISABLED=0
[ -e "$DEST/disable" ] && WAS_DISABLED=1

STAGE="$MODULES_ROOT/.staging-$MODID"
rm -rf "$STAGE"
mkdir -p "$STAGE" || abort "! Unable to create module staging dir"
chmod 0770 "$STAGE" 2>/dev/null
MODPATH="$STAGE"
MODULEROOT="$MODULES_ROOT"

# KernelSU-Next: the default installation flow is a function so a metamodule's
# metainstall.sh can call it after its own preparation (or replace it).
install_module() {
check_managed_features "$TMPDIR/module.prop"

if is_legacy_script; then
    unzip -oj "$ZIPFILE" module.prop install.sh uninstall.sh 'common/*' -d "$TMPDIR" >&2
    [ -f "$TMPDIR/install.sh" ] || abort "! Legacy install.sh missing from zip"
    export KSU_MODULE="$MODID"
    . "$TMPDIR/install.sh"
    print_modname
    on_install
    [ -f "$TMPDIR/uninstall.sh" ] && cp -af "$TMPDIR/uninstall.sh" "$MODPATH/uninstall.sh"
    [ "$SKIPMOUNT" = true ] && touch "$MODPATH/skip_mount"
    [ "$PROPFILE" = true ] && cp -af "$TMPDIR/system.prop" "$MODPATH/system.prop"
    cp -af "$TMPDIR/module.prop" "$MODPATH/module.prop"
    [ "$POSTFSDATA" = true ] && cp -af "$TMPDIR/post-fs-data.sh" "$MODPATH/post-fs-data.sh"
    [ "$LATESTARTSERVICE" = true ] && cp -af "$TMPDIR/service.sh" "$MODPATH/service.sh"
    ui_print "- Setting permissions"
    set_permissions
else
    print_title "$MODNAME" "by $MODAUTH"
    print_title "Powered by KernelSU (PhantomSU late-load)"
    unzip -o "$ZIPFILE" customize.sh -d "$STAGE" >&2
    if ! grep -q '^SKIPUNZIP=1' "$STAGE/customize.sh" 2>/dev/null; then
        ui_print "- Extracting module files"
        unzip -o "$ZIPFILE" -x 'META-INF/*' -d "$STAGE" >&2
        set_perm_recursive "$STAGE" 0 0 0755 0644
        set_perm_recursive "$STAGE/system/bin" 0 2000 0755 0755
        set_perm_recursive "$STAGE/system/xbin" 0 2000 0755 0755
        set_perm_recursive "$STAGE/system/system_ext/bin" 0 2000 0755 0755
        set_perm_recursive "$STAGE/system/vendor" 0 2000 0755 0755 u:object_r:vendor_file:s0
    fi
    if [ -f "$STAGE/customize.sh" ]; then
        ui_print "- Running customize.sh"
        export KSU_MODULE="$MODID"
        . "$STAGE/customize.sh"
    fi
fi

[ -f "$STAGE/module.prop" ] || abort "module.prop missing after install scripts"

# Zygisk Next (id zygisksu) reads module.prop.orig when it stops and restores
# module.prop from it on the next start. Its customize.sh creates that copy, but
# if the copy is skipped or left empty, keep the ZIP's original prop as
# module.prop.orig. Do not infer this from the machikado marker: signed modules
# such as LSPosed also carry it, and an extra file in their directory fails
# their integrity check.
if [ "$MODID" = "zygisksu" ]; then
    if [ ! -s "$STAGE/module.prop.orig" ]; then
        cp -f "$ORIGINAL_PROP" "$STAGE/module.prop.orig" || abort "! Unable to create module.prop.orig"
    fi
    chmod 0644 "$STAGE/module.prop.orig" 2>/dev/null
    [ -s "$STAGE/module.prop.orig" ] || abort "! Unable to create module.prop.orig"
fi

for TARGET in $REPLACE; do
    ui_print "- Replace target: $TARGET"
    mark_replace "$STAGE$TARGET"
done
for TARGET in $REMOVE; do
    ui_print "- Remove target: $TARGET"
    mark_remove "$STAGE$TARGET"
done

handle_partition vendor
handle_partition system_ext
handle_partition product
handle_partition odm

rm -rf "$STAGE/system/placeholder" "$STAGE/customize.sh" \
       "$STAGE/README.md" "$STAGE/.git"* "$STAGE/update" "$STAGE/remove"
# PhantomSU metadata stays outside the module directory: signed modules such
# as LSPosed verify their file list and reject extra files.
META_DIR="$META_ROOT/$MODID"
mkdir -p "$META_DIR" || abort "! Unable to create module metadata directory"
chmod 0755 "$META_ROOT" "$META_DIR" 2>/dev/null
printf 'installer=%s\n' "$INSTALLER" > "$META_DIR/srm_install.txt" || abort "! Unable to write install marker"
chmod 0644 "$META_DIR/srm_install.txt" 2>/dev/null
}

# ---- KernelSU-Next metamodule hooks ------------------------------------
# A metamodule declares metamodule=1/true in module.prop or ships metamount.sh.
# Only one metamodule may be installed at a time. A regular module install is
# handed to the active metamodule's metainstall.sh (sourced, with install_module
# available); installing a metamodule itself always uses the default flow.
is_meta_module_shell() {
    local m=$1
    [ -f "$m/metamount.sh" ] && return 0
    [ -f "$m/module.prop" ] || return 1
    local mm
    mm=$(grep_prop metamodule "$m/module.prop" 2>/dev/null | tr 'A-Z' 'a-z')
    case "$mm" in 1|true) return 0;; esac
    return 1
}

NEW_IS_META=0
mmprop=$(grep_prop metamodule "$TMPDIR/module.prop" 2>/dev/null | tr 'A-Z' 'a-z')
case "$mmprop" in 1|true) NEW_IS_META=1;; esac
if [ "$NEW_IS_META" = 0 ] && unzip -l "$ZIPFILE" metamount.sh 2>/dev/null | grep -Eq '[[:space:]]metamount\.sh$'; then
    NEW_IS_META=1
fi
if [ "$NEW_IS_META" = 1 ]; then
    for md in "$MODULES_ROOT"/*; do
        [ -d "$md" ] || continue
        mid=${md##*/}
        [ "$mid" = "$MODID" ] && continue
        if is_meta_module_shell "$md"; then
            abort "! Cannot install multiple metamodules: existing metamodule $mid"
        fi
    done
fi

META_DIR=""
if [ -d "$ADB/metamodule" ]; then
    META_DIR="$ADB/metamodule"
fi
if [ -z "$META_DIR" ]; then
    for md in "$MODULES_ROOT"/*; do
        [ -d "$md" ] || continue
        if is_meta_module_shell "$md"; then META_DIR="$md"; break; fi
    done
fi
USE_META_INSTALL=0
if [ "$NEW_IS_META" = 0 ] && [ -n "$META_DIR" ] && [ -f "$META_DIR/metainstall.sh" ]; then
    if [ -e "$META_DIR/disable" ] || [ -e "$META_DIR/update" ] || [ -e "$META_DIR/remove" ]; then
        abort "! Metamodule installation blocked: metamodule $META_DIR is disabled or has pending changes"
    fi
    USE_META_INSTALL=1
fi
if [ "$USE_META_INSTALL" = 1 ]; then
    ui_print "- Using metamodule installer: $META_DIR/metainstall.sh"
    ( export KSU_MODULE="$MODID" MODPATH="$STAGE"; . "$META_DIR/metainstall.sh"; exit 0 )
    mrc=$?
    [ "$mrc" -eq 0 ] || abort "! metainstall.sh failed rc=$mrc"
else
    install_module
fi

[ -f "$STAGE/module.prop" ] || abort "module.prop missing after install scripts"

rm -rf "$DEST"
mv "$STAGE" "$DEST" || abort "activate failed"
STAGE=""
chown :2000 "$DEST" 2>/dev/null
chmod 0770 "$DEST" 2>/dev/null
if [ "$WAS_DISABLED" = 1 ]; then
    touch "$DEST/disable"
    chmod 0644 "$DEST/disable" 2>/dev/null
fi
if [ "$NEW_IS_META" = 1 ]; then
    if [ -L "$ADB/metamodule" ]; then
        rm -f "$ADB/metamodule" 2>/dev/null
    elif [ -e "$ADB/metamodule" ]; then
        rm -rf "$ADB/metamodule" 2>/dev/null
    fi
    ln -s "$DEST" "$ADB/metamodule" 2>/dev/null || echo "! WARNING: cannot create metamodule symlink"
fi
cd /
rm -rf "$TMPDIR"
TMPDIR=""
ui_print "- Done"
echo "STEP installed id=$MODID version=$MODVER code=$MODVCODE disabled=$WAS_DISABLED"
exit 0
