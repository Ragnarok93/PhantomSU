#!/system/bin/sh
# PhantomSU boot stage runner for KernelSU-Next late-load (jailbreak) mode.
#
# Started by srmd through the root executor. The stage is passed as $1:
#   prepare        create /data/adb paths, /data/adb/modules symlink and helpers
#   late-load      common late-load.d scripts + module late-load.sh, system.prop
#   post-mount     common post-mount.d scripts + module post-mount.sh
#   service        common service.d scripts + module service.sh (background)
#   boot-completed common boot-completed.d + module boot-completed.sh (background)
# post-fs-data is not run in late-load mode (same as KernelSU-Next).
#
# Module scripts run through `sh` even when not executable, with the KernelSU
# environment (KSU, KSU_LATE_LOAD, KSU_MODULE, MODPATH, ASH_STANDALONE, PATH).
STAGE=${1:-prepare}
DB=${SRM_DB:-/data/local/tmp/srm/db}
MODULES=${SRM_MODULES:-/data/local/tmp/srm/db/modules}
PFD=${SRM_PFD_DIR:-/data/adb/post-fs-data.d}
HELPER=${SRM_HELPER:-/data/local/tmp/srm/libjailbreak.so}
SU=${SRM_SU:-/data/local/tmp/srm/su}
HOOK_DIR=${0%/*}
[ "$HOOK_DIR" = "$0" ] && HOOK_DIR=.
BUSYBOX=${SRM_BUSYBOX:-$HOOK_DIR/busybox}
ADB=${SRM_ADB_DIR:-/data/adb}
MODBASE="$ADB/modules"
[ -d "$MODBASE" ] || MODBASE="$MODULES"
LOG_DIR="$ADB/ksu/log"

export ASH_STANDALONE=1
export KSU=true
export KSU_LATE_LOAD=1
export KSU_RUNTIME_MODE=late-load
export KSU_VER=3.3.1
export KSU_VER_CODE=33000
export KSU_KERNEL_VER_CODE=33000
export KSU_UAPI_VER=2
export PATH="$PATH:$ADB/ksu/bin"
unset KSU_MODULE MODPATH

# KernelSU-Next metamodule rule: a module with metamount.sh at its root (for
# example meta-overlayfs), or metamodule=1/true in module.prop. One enabled
# metamodule is active; it is run separately and never in the regular module
# stage loop.
is_meta_module() {
    m=$1
    [ -f "$m/metamount.sh" ] && return 0
    [ -f "$m/module.prop" ] || return 1
    mm=$(grep -i '^[ 	]*metamodule[ 	]*=' "$m/module.prop" 2>/dev/null | head -n 1 | cut -d= -f2- | tr -d ' \t\r"')
    case "$mm" in 1|true|TRUE|True) return 0;; esac
    return 1
}

detect_metamodule() {
    META_ID=""
    for m in "$MODBASE"/*; do
        [ -d "$m" ] || continue
        [ -e "$m/disable" ] && continue
        [ -e "$m/remove" ] && continue
        if is_meta_module "$m"; then META_ID=${m##*/}; break; fi
    done
}

detect_metamodule

echo "STAGE_BEGIN stage=$STAGE uid=$(id -u) ctx=$(cat /proc/self/attr/current 2>/dev/null) modules=$MODULES metamodule=${META_ID:-none}"

write_helpers() {
    mkdir -p "$ADB/ksu/bin" "$ADB/ksu/log" "$ADB/ksu/tmp" 2>/dev/null
    mkdir -p "$ADB/late-load.d" "$ADB/post-mount.d" "$ADB/service.d" \
             "$ADB/boot-completed.d" "$ADB/post-fs-data.d" 2>/dev/null
    if [ ! -e "$ADB/modules" ] && [ ! -L "$ADB/modules" ]; then
        ln -s "$MODULES" "$ADB/modules" 2>/dev/null
    fi
    [ -e "$ADB/ksu/bin/resetprop" ] || cat > "$ADB/ksu/bin/resetprop" <<'RPROP_EOF'
#!/system/bin/sh
# resetprop shim for PhantomSU late-load mode. Updates existing properties
# through the preloaded helper (the uid-0 process cannot exec a foreign ELF);
# new writable properties fall back to setprop.
HELPER='@HELPER@'
[ $# -eq 0 ] && { getprop; exit 0; }
case "$1" in
  -h|--help) echo "usage: resetprop [options] NAME [VALUE]"; exit 0;;
  -v|--version) echo "resetprop (PhantomSU)"; exit 0;;
esac
DEL=0; WAIT=0
while [ $# -gt 0 ]; do
  case "$1" in
    -n|-p|-f|-l|-t|-c|-a) shift;;
    --delete|-d) DEL=1; shift; break;;
    -w|--wait) WAIT=1; shift;;
    --) shift; break;;
    -*) shift;;
    *) break;;
  esac
done
KEY=$1; VAL=$2
[ -n "$KEY" ] || { echo "resetprop: missing name" >&2; exit 1; }
if [ "$DEL" = 0 ] && [ "$#" -lt 2 ]; then
  getprop "$KEY"
  exit 0
fi
[ "$DEL" = 1 ] && VAL=""
setprop_via_helper() {
  out=$(LD_PRELOAD="$HELPER" JB_OP=prop_set JB_KEY="$1" JB_VAL="$2" /system/bin/true 2>&1)
  rc=$?
  if [ $rc -ne 0 ]; then
    setprop "$1" "$2" 2>/dev/null || return 1
  fi
  return 0
}
setprop_via_helper "$KEY" "$VAL" || exit 1
if [ "$WAIT" = 1 ]; then
  i=0
  while [ $i -lt 50 ]; do
    cur=$(getprop "$KEY")
    if [ -n "$VAL" ]; then [ "$cur" = "$VAL" ] && exit 0
    else [ -z "$cur" ] && exit 0; fi
    sleep 0.1; i=$((i+1))
  done
  exit 1
fi
exit 0
RPROP_EOF
    sed -i "s|@HELPER@|$HELPER|g" "$ADB/ksu/bin/resetprop" 2>/dev/null
    chmod 0755 "$ADB/ksu/bin/resetprop" 2>/dev/null
    [ -e "$ADB/ksud" ] || cat > "$ADB/ksud" <<'KSUD_EOF'
#!/system/bin/sh
# Minimal /data/adb/ksud for module installers and scripts in late-load mode.
case "$1" in
  --version|-V|version) echo "ksud 3.3.1 (PhantomSU)"; exit 0;;
  sepolicy)
    if [ "$2" = "check" ]; then
      [ -n "$3" ] && [ -r "$3" ] && exit 0
      echo "ksud sepolicy check: unreadable rule file $3" >&2
      exit 1
    fi
    exit 0;;
  feature)
    if [ "$2" = "check" ]; then echo unsupported; exit 0; fi
    exit 0;;
  su)
    shift
    [ "$1" = "-c" ] && shift
    exec /system/bin/sh -c "$1";;
  late-load|post-fs-data|post-mount|service|boot-completed) exit 0;;
  info|debug)
    echo "Working: yes"
    echo "Mode: Jailbreak (late-load, userspace, no kernel driver, no boot image change)"
    echo "Hook mode: effective permissive uid-0 session (GhostLock) · protocol SRM1"
    echo "su path: /system/bin/su via the jailbreak overlay for approved apps"
    exit 0;;
  module)
    if [ "$2" = "list" ]; then
      for d in /data/adb/modules/*; do
        [ -d "$d" ] || continue
        echo "${d##*/}:enabled"
      done
      exit 0
    fi
    echo "ksud module $2: use PhantomSU Manager" >&2
    exit 1;;
esac
echo "ksud: minimal PhantomSU helper; unsupported verb: $1" >&2
exit 1
KSUD_EOF
    chmod 0755 "$ADB/ksud" 2>/dev/null
    [ -e "$ADB/ksu/bin/ksud" ] || ln -s "$ADB/ksud" "$ADB/ksu/bin/ksud" 2>/dev/null
    if [ -x "$BUSYBOX" ]; then
        rm -f "$ADB/ksu/bin/busybox" 2>/dev/null
        ln -s "$BUSYBOX" "$ADB/ksu/bin/busybox" 2>/dev/null || cp "$BUSYBOX" "$ADB/ksu/bin/busybox" 2>/dev/null
    elif [ ! -e "$ADB/ksu/bin/busybox" ]; then
        cat > "$ADB/ksu/bin/busybox" <<'BB_EOF'
#!/system/bin/sh
exec /system/bin/toybox "$@"
BB_EOF
    fi
    chmod 0755 "$ADB/ksu/bin/busybox" 2>/dev/null
}

# common scripts: $1 stage, $2 block|bg
run_common_dir() {
    dir="$ADB/$1.d"
    [ -d "$dir" ] || { echo "COMMON_SKIP $dir"; return 0; }
    for f in "$dir"/*; do
        [ -f "$f" ] || continue
        [ -x "$f" ] || { echo "COMMON_SKIP_NONEXEC $f"; continue; }
        echo "SCRIPT_BEGIN $f"
        log="$LOG_DIR/common-$1-${f##*/}.log"
        if [ "$2" = bg ]; then
            ( unset KSU_MODULE MODPATH; cd "$dir" || exit 127; exec setsid /system/bin/sh "$f" ) </dev/null >"$log" 2>&1 &
            echo "SCRIPT_BG $f log=$log"
        else
            # Redirect stage output to a log file, then print it: a daemon a
            # script starts in the background keeps a file fd, not this pipe.
            # setsid puts the script in its own session so a daemon it starts
            # with plain `&` survives the root shell's process-group cleanup.
            ( unset KSU_MODULE MODPATH; cd "$dir" || exit 127; exec setsid timeout -s 9 35 /system/bin/sh "$f" ) </dev/null >"$log" 2>&1
            rc=$?
            cat "$log" 2>/dev/null
            echo "SCRIPT_END $f rc=$rc"
        fi
    done
}

# metamodule stage scripts run before regular module scripts (KernelSU-Next
# init_event order); the same rules for blocking/background and logging apply.
run_meta_stage() {
    stage=$1; mode=$2
    [ -n "$META_ID" ] || return 0
    m="$MODBASE/$META_ID"
    [ -d "$m" ] || return 0
    s="$m/$stage.sh"
    [ -f "$s" ] || return 0
    echo "SCRIPT_BEGIN $s"
    log="$LOG_DIR/$stage-meta-$META_ID.log"
    if [ "$mode" = bg ]; then
        ( export KSU_MODULE="$META_ID" MODPATH="$m" MODDIR="$m"; cd "$m" || exit 127; exec setsid /system/bin/sh "$s" ) </dev/null >"$log" 2>&1 &
        echo "SCRIPT_BG $s log=$log"
    else
        ( export KSU_MODULE="$META_ID" MODPATH="$m" MODDIR="$m"; cd "$m" || exit 127; exec setsid timeout -s 9 35 /system/bin/sh "$s" ) </dev/null >"$log" 2>&1
        rc=$?
        cat "$log" 2>/dev/null
        echo "SCRIPT_END $s rc=$rc"
    fi
}

# module scripts: $1 stage, $2 block|bg
run_module_stage() {
    stage=$1; mode=$2
    for m in "$MODBASE"/*; do
        [ -d "$m" ] || continue
        id=${m##*/}
        [ -e "$m/disable" ] && { echo "MODULE_SKIP $id disabled"; continue; }
        [ -e "$m/remove" ] && { echo "MODULE_SKIP $id remove"; continue; }
        if [ -n "$META_ID" ] && [ "$id" = "$META_ID" ]; then
            echo "MODULE_META $id stage=$stage separate"
            continue
        fi
        s="$m/$stage.sh"
        [ -f "$s" ] || continue
        echo "SCRIPT_BEGIN $s"
        log="$LOG_DIR/$stage-$id.log"
        if [ "$mode" = bg ]; then
            ( export KSU_MODULE="$id" MODPATH="$m"; cd "$m" || exit 127; exec setsid /system/bin/sh "$s" ) </dev/null >"$log" 2>&1 &
            echo "SCRIPT_BG $s log=$log"
        else
            # Redirect stage output to a log file, then print it: a daemon a
            # script starts in the background keeps a file fd, not this pipe.
            # setsid puts the script in its own session so a daemon it starts
            # with plain `&` survives the root shell's process-group cleanup.
            ( export KSU_MODULE="$id" MODPATH="$m"; cd "$m" || exit 127; exec setsid timeout -s 9 35 /system/bin/sh "$s" ) </dev/null >"$log" 2>&1
            rc=$?
            cat "$log" 2>/dev/null
            echo "SCRIPT_END $s rc=$rc"
        fi
    done
}

load_system_props() {
    for m in "$MODBASE"/*; do
        [ -d "$m" ] || continue
        id=${m##*/}
        [ -e "$m/disable" ] && continue
        [ -e "$m/remove" ] && continue
        sp="$m/system.prop"
        [ -f "$sp" ] || continue
        echo "PROP_FILE $sp"
        CR=$(printf '\r')
        while IFS= read -r line || [ -n "$line" ]; do
            line=${line%"$CR"}
            while [ "${line# }" != "$line" ]; do line=${line# }; done
            case "$line" in ''|\#*) continue;; esac
            key=${line%%=*}
            [ "$key" = "$line" ] && continue
            val=${line#*=}
            while [ "${key% }" != "$key" ]; do key=${key% }; done
            while [ "${val# }" != "$val" ]; do val=${val# }; done
            while [ "${val% }" != "$val" ]; do val=${val% }; done
            if [ -x "$ADB/ksu/bin/resetprop" ] && "$ADB/ksu/bin/resetprop" -n "$key" "$val"; then
                echo "PROP_OK $key=$val"
            else
                echo "PROP_FAIL $key=$val"
            fi
        done < "$sp"
    done
}

# KernelSU-Next metamodule mount hook: runs after system.prop and before
# post-mount. It runs once inside each live zygote mount namespace so its
# overlay is visible to new app processes and no mount propagates to init.
run_metamount() {
    if [ -z "$META_ID" ]; then
        rm -f "$ADB/metamodule" 2>/dev/null
        echo "META_SKIP none"
        return 0
    fi
    m="$MODBASE/$META_ID"
    script="$m/metamount.sh"
    if [ ! -f "$script" ]; then
        echo "META_SKIP $META_ID no-metamount"
        return 0
    fi
    rm -f "$ADB/metamodule" 2>/dev/null
    ln -s "$m" "$ADB/metamodule" 2>/dev/null || echo "META_SYMLINK warn id=$META_ID"
    zlist=""
    for n in zygote64 zygote zygote32; do
        for p in $(pidof "$n" 2>/dev/null); do
            c=$(cat "/proc/$p/attr/current" 2>/dev/null | tr -d '\000')
            case "$c" in
                u:r:zygote*)
                    case " $zlist " in *" $p "*) ;; *) zlist="${zlist:+$zlist }$p";; esac;;
            esac
        done
    done
    if [ -z "$zlist" ]; then
        echo "META_FAIL id=$META_ID error=no-zygote"
        return 1
    fi
    failed=0; ok=0
    for p in $zlist; do
        log="$LOG_DIR/metamount-$META_ID-$p.log"
        echo "META_BEGIN id=$META_ID pid=$p script=$script uid=$(id -u)"
        ( export KSU_MODULE="$META_ID" MODPATH="$m" MODDIR="$m"; cd "$m" || exit 127; exec setsid timeout -s 9 35 nsenter -t "$p" -m -- /system/bin/sh "$script" ) </dev/null >"$log" 2>&1
        rc=$?
        cat "$log" 2>/dev/null
        echo "META_END id=$META_ID pid=$p rc=$rc"
        if [ $rc -eq 0 ]; then ok=$((ok+1)); else failed=$((failed+1)); fi
    done
    if [ $failed -ne 0 ]; then
        echo "META_RESULT id=$META_ID script=$script ok=$ok failed=$failed"
        return 1
    fi
    echo "META_RESULT id=$META_ID script=$script ok=$ok failed=0"
    return 0
}

# On-demand module action.sh: runs as uid 0 in the delegated root child with
# the standard KernelSU module environment and a blocking timeout.
run_action() {
    id=${SRM_ACTION_MODULE:-}
    case "$id" in ''|*[!A-Za-z0-9._-]*) echo "ACTION_FAIL error=bad-module-id id=$id"; exit 2;; esac
    m="$MODBASE/$id"
    [ -d "$m" ] || { echo "ACTION_FAIL error=not-installed id=$id"; exit 2; }
    [ -e "$m/disable" ] && { echo "ACTION_FAIL error=module-disabled id=$id"; exit 2; }
    [ -e "$m/remove" ] && { echo "ACTION_FAIL error=remove-pending id=$id"; exit 2; }
    script="$m/action.sh"
    [ -f "$script" ] || { echo "ACTION_FAIL error=no-action-script id=$id"; exit 2; }
    log="$LOG_DIR/action-$id.log"
    echo "ACTION_BEGIN id=$id script=$script uid=$(id -u)"
    ( export KSU_MODULE="$id" MODPATH="$m"; cd "$m" || exit 127; exec setsid timeout -s 9 60 /system/bin/sh "$script" ) </dev/null >"$log" 2>&1
    rc=$?
    cat "$log" 2>/dev/null
    echo "ACTION_END id=$id rc=$rc"
    exit $rc
}

case "$STAGE" in
prepare)
    mkdir -p "$ADB" 2>&1
    if [ -d "$ADB" ]; then
        echo "STEP data_adb=ok"
        write_helpers
        echo "STEP helpers_ready"
        if [ -f "$HELPER" ] && [ -x "$SU" ]; then
            echo "STEP tools helper=$HELPER su=$SU"
        else
            echo "STEP tools warn helper=$HELPER su=$SU"
        fi
        for d in "$MODULES"/*; do
            [ -d "$d" ] || continue
            # Existing module dirs from older installs may still be 0737. Keep
            # their owner, give the GID 2000 daemon group ownership, and remove
            # all access for other local uids.
            chown :2000 "$d" 2>/dev/null
            chmod 0770 "$d" 2>/dev/null
            if [ -f "$d/update" ]; then
                rm -f "$d/update" && echo "STEP update-cleared ${d##*/}"
            fi
        done
    else
        echo "STEP data_adb=denied"
    fi
    ;;
late-load)
    run_common_dir late-load block
    run_meta_stage late-load block
    run_module_stage late-load block
    load_system_props
    ;;
metamount)
    run_metamount || exit 1
    ;;
post-mount)
    run_common_dir post-mount block
    run_meta_stage post-mount block
    run_module_stage post-mount block
    ;;
service)
    run_common_dir service bg
    run_meta_stage service bg
    run_module_stage service bg
    # Let the background jobs exec setsid and detach their session before the
    # root shell exits and its process group is cleaned up.
    sleep 1
    ;;
boot-completed)
    run_common_dir boot-completed bg
    run_meta_stage boot-completed bg
    run_module_stage boot-completed bg
    sleep 1
    ;;
action)
    run_action
    ;;
*)
    echo "RESULT error=unknown-stage stage=$STAGE"
    exit 2
    ;;
esac

echo "STAGE_END stage=$STAGE rc=0"
exit 0
