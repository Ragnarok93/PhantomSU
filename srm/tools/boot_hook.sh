#!/system/bin/sh
# PhantomSU boot stage runner for KernelSU-Next late-load (jailbreak) mode.
#
# Started by srmd through the root executor. The stage is passed as $1:
#   prepare        create /data/adb paths, /data/adb/modules symlink and helpers
#   emulated-soft-reboot
#                  common emulated-soft-reboot.d, metamodule and module cleanup
#                  hooks (scoped PhantomSU soft restart; shared 5 s limit;
#                  Zygisk Next's hook is skipped because zygote stays alive)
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
SOFT_CGROUP=${SRM_SOFT_REBOOT_CGROUP:-}
SOFT_GUARD=${SRM_SOFT_REBOOT_GUARD:-}
SOFT_EMULATED=${SRM_SOFT_REBOOT_EMULATED:-0}
SOFT_TIMEOUT=${SRM_SOFT_REBOOT_TIMEOUT:-5}
SHARED_DEADLINE=0
case "$SOFT_TIMEOUT" in ''|*[!0-9]*) SOFT_TIMEOUT=5;; esac
mkdir -p "$LOG_DIR" 2>/dev/null || true

# Soft-restart stages enter the dedicated cgroup so a later restart can stop
# only processes started by these stages. Normal boot stages leave it unset.
if [ -n "$SOFT_CGROUP" ] && [ -f "$SOFT_CGROUP/cgroup.procs" ] &&
   [ -w "$SOFT_CGROUP/cgroup.procs" ]; then
    if echo $$ > "$SOFT_CGROUP/cgroup.procs" 2>/dev/null; then
        echo "TRACK_CGROUP ok cgroup=$SOFT_CGROUP pid=$$"
    else
        echo "TRACK_CGROUP fail cgroup=$SOFT_CGROUP"
    fi
fi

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
    if [ ! -e "$ADB/ksu/bin/resetprop" ]; then
    sed "s|@HELPER@|$HELPER|g" > "$ADB/ksu/bin/resetprop" <<'RPROP_EOF'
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
    chmod 0755 "$ADB/ksu/bin/resetprop" 2>/dev/null
    fi
    if [ ! -e "$ADB/ksud" ] || grep -q "PhantomSU" "$ADB/ksud" 2>/dev/null; then
    cat > "$ADB/ksud" <<'KSUD_EOF'
#!/system/bin/sh
# Minimal /data/adb/ksud for module installers and scripts in late-load mode.
# KernelSU-Next module scripts call this wrapper; the compiled ksud binary is a
# foreign ELF and cannot be executed at uid 0 on this firmware (DEFEX rc 137).
ADB_DIR=${SRM_ADB_DIR:-/data/adb}
CFG_ROOT=${KSUD_MODULE_CONFIG_DIR:-$ADB_DIR/ksu/module_configs}

kcfg_validate() {
  case "$2" in *..*) echo "Error: invalid $1: '$2'" >&2; return 1;; esac
  printf '%s' "$2" | grep -Eq '^[A-Za-z0-9][A-Za-z0-9._-]+$' || {
    echo "Error: invalid $1: '$2'" >&2; return 1; }
  return 0
}

kcfg_dir() { printf '%s/%s/%s' "$CFG_ROOT" "$1" "$2"; }

kcfg_module_config() {
  local internal="" action="" key="" value="" have_value=0 stdin_flag=0 temp_flag=0
  while [ $# -gt 0 ]; do
    case "$1" in
      --internal)
        [ $# -ge 2 ] || { echo "Error: --internal needs a value" >&2; return 1; }
        internal=$2; shift 2;;
      --internal=*) internal=${1#*=}; shift;;
      --stdin) stdin_flag=1; shift;;
      --temp|-t) temp_flag=1; shift;;
      --)
        shift
        while [ $# -gt 0 ]; do
          if [ -z "$action" ]; then action=$1
          elif [ -z "$key" ]; then key=$1
          elif [ $have_value -eq 0 ]; then value=$1; have_value=1
          else echo "Error: too many arguments" >&2; return 1; fi
          shift
        done; break;;
      -*) echo "ksud: unknown option $1" >&2; return 1;;
      *)
        if [ -z "$action" ]; then action=$1
        elif [ -z "$key" ]; then key=$1
        elif [ $have_value -eq 0 ]; then value=$1; have_value=1
        else echo "Error: too many arguments" >&2; return 1; fi
        shift;;
    esac
  done
  local module_id
  if [ -n "$internal" ]; then module_id="internal.$internal"
  elif [ -n "$KSU_MODULE" ]; then module_id=$KSU_MODULE
  else
    echo "Error: This command must be run in the context of a module or passed --internal <name>" >&2
    return 1
  fi
  kcfg_validate "module id" "$module_id" || return 1
  local pdir tdir tmpf cnt f k vlen
  pdir="$(kcfg_dir "$module_id" persist)"
  tdir="$(kcfg_dir "$module_id" tmp)"
  case "$action" in
    get)
      [ -n "$key" ] || { echo "usage: ksud module config get KEY" >&2; return 1; }
      kcfg_validate "config key" "$key" || return 1
      if [ -f "$tdir/$key" ]; then { cat "$tdir/$key"; printf '\n'; }
      elif [ -f "$pdir/$key" ]; then { cat "$pdir/$key"; printf '\n'; }
      else echo "Error: Key '$key' not found" >&2; return 1; fi;;
    set)
      [ -n "$key" ] || { echo "usage: ksud module config set KEY [VALUE] [--temp] [--stdin]" >&2; return 1; }
      kcfg_validate "config key" "$key" || return 1
      mkdir -p "$CFG_ROOT" 2>/dev/null
      tmpf="$CFG_ROOT/.ksud-tmp.$$"
      if [ "$stdin_flag" = 1 ] || [ "$have_value" = 0 ]; then
        cat > "$tmpf" || { rm -f "$tmpf"; return 1; }
      else
        printf '%s' "$value" > "$tmpf" || { rm -f "$tmpf"; return 1; }
      fi
      vlen=$(wc -c < "$tmpf" | tr -d ' ')
      if [ "${vlen:-0}" -gt 1048576 ]; then
        echo "Error: Config value too long (max 1MB)" >&2; rm -f "$tmpf"; return 1
      fi
      if [ "$temp_flag" = 1 ]; then local dest="$tdir"; else local dest="$pdir"; fi
      mkdir -p "$dest" 2>/dev/null || { rm -f "$tmpf"; return 1; }
      chgrp 2000 "$CFG_ROOT" "$CFG_ROOT/$module_id" "$dest" 2>/dev/null
      chmod 0770 "$CFG_ROOT" "$CFG_ROOT/$module_id" "$dest" 2>/dev/null
      if [ ! -f "$dest/$key" ]; then
        cnt=$(ls -1 "$dest" 2>/dev/null | grep -c .)
        if [ "${cnt:-0}" -ge 32 ]; then
          echo "Error: Too many config entries: max 32" >&2; rm -f "$tmpf"; return 1
        fi
      fi
      mv -f "$tmpf" "$dest/$key" || { rm -f "$tmpf"; return 1; }
      chgrp 2000 "$dest/$key" 2>/dev/null
      chmod 0660 "$dest/$key" 2>/dev/null;;
    list)
      local all any=0
      all=$(
        if [ -d "$pdir" ]; then for f in "$pdir"/*; do [ -f "$f" ] && printf '%s\n' "${f##*/}"; done; fi
        if [ -d "$tdir" ]; then for f in "$tdir"/*; do [ -f "$f" ] && printf '%s\n' "${f##*/}"; done; fi
      )
      all=$(printf '%s\n' "$all" | grep -v '^$' | sort -u)
      if [ -z "$all" ]; then echo "No config entries found"; return 0; fi
      printf '%s\n' "$all" | while IFS= read -r k; do
        [ -n "$k" ] || continue
        if [ -f "$tdir/$k" ]; then f="$tdir/$k"; else f="$pdir/$k"; fi
        [ -f "$f" ] || continue
        printf '%s=' "$k"; cat "$f"; printf '\n'
      done;;
    delete)
      [ -n "$key" ] || { echo "usage: ksud module config delete KEY [--temp]" >&2; return 1; }
      kcfg_validate "config key" "$key" || return 1
      if [ "$temp_flag" = 1 ]; then f="$tdir/$key"; else f="$pdir/$key"; fi
      [ -f "$f" ] || { echo "Error: Key '$key' not found in config" >&2; return 1; }
      rm -f "$f";;
    clear)
      if [ "$temp_flag" = 1 ]; then f="$tdir"; else f="$pdir"; fi
      rm -rf "$f";;
    *)
      echo "usage: ksud module config <get|set|list|delete|clear> [--temp] [--stdin] [--internal NAME]" >&2
      return 1;;
  esac
  return 0
}

kcfg_module_risk() {
  local usage="usage: ksud module risk <enable|disable|status>"
  if [ $# -ne 1 ]; then echo "$usage" >&2; return 1; fi
  local dir="$CFG_ROOT/internal.ksud.risk/persist"
  local file="$dir/risk.enabled"
  if [ "$1" = status ]; then
    if [ ! -r "$file" ]; then echo Enabled; return 0; fi
    local val
    val=$(cat "$file" 2>/dev/null)
    # Trim leading/trailing whitespace like the C reader; internal whitespace stays.
    val=${val#"${val%%[![:space:]]*}"}
    val=${val%"${val##*[![:space:]]}"}
    case "$val" in
      1|[Tt][Rr][Uu][Ee]) echo Enabled;;
      *) echo Disabled;;
    esac
    return 0
  fi
  case "$1" in
    enable|disable) ;;
    *) echo "$usage" >&2; return 1;;
  esac
  local value=false result=Disabled
  if [ "$1" = enable ]; then value=true; result=Enabled; fi
  mkdir -p "$dir" 2>/dev/null || {
    echo "Error: Failed to create risk config directory" >&2; return 1; }
  local tmpf="$CFG_ROOT/.ksud-risk-tmp.$$"
  printf '%s' "$value" > "$tmpf" || {
    rm -f "$tmpf"; echo "Error: Failed to write risk config" >&2; return 1; }
  chgrp 2000 "$CFG_ROOT" "$CFG_ROOT/internal.ksud.risk" "$dir" 2>/dev/null
  chmod 0770 "$CFG_ROOT" "$CFG_ROOT/internal.ksud.risk" "$dir" 2>/dev/null
  mv -f "$tmpf" "$file" || {
    rm -f "$tmpf"; echo "Error: Failed to write risk config" >&2; return 1; }
  chgrp 2000 "$file" 2>/dev/null
  chmod 0660 "$file" 2>/dev/null
  echo "$result"
}

case "$1" in
  --version|-V|version) echo "ksud 3.3.1 (PhantomSU)"; exit 0;;
  soft-reboot)
    if [ "${KSU_SOFT_REBOOT:-0}" = 1 ] || [ "${SRM_SOFT_REBOOT:-0}" = 1 ]; then
      echo "ksud: soft reboot is already running" >&2
      exit 1
    fi
    if [ "$#" -gt 2 ]; then
      echo "usage: ksud soft-reboot [--dry-run|--status]" >&2
      exit 2
    fi
    action=start
    if [ "$#" -eq 2 ]; then
      case "$2" in
        --dry-run) action=dry-run;;
        --status) action=status;;
        *) echo "usage: ksud soft-reboot [--dry-run|--status]" >&2; exit 2;;
      esac
    fi
    SRM_BIN=${SRM_BIN:-/data/local/tmp/srm/srm}
    [ -x "$SRM_BIN" ] || { echo "ksud: soft-reboot needs $SRM_BIN" >&2; exit 1; }
    exec "$SRM_BIN" soft-reboot "$action";;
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
    case "$2" in
      list)
        for d in "$ADB_DIR/modules"/*; do
          [ -d "$d" ] || continue
          echo "${d##*/}:enabled"
        done
        exit 0;;
      metamodule)
        if [ -d "$ADB_DIR/metamodule" ]; then echo "Installed"; exit 0; fi
        echo "Unsupported" >&2
        exit 1;;
      config)
        shift 2
        kcfg_module_config "$@"
        exit $?;;
      risk)
        shift 2
        kcfg_module_risk "$@"
        exit $?;;
    esac
    echo "ksud module $2: use PhantomSU Manager" >&2
    exit 1;;
esac
echo "ksud: minimal PhantomSU helper; unsupported verb: $1" >&2
exit 1
KSUD_EOF
    fi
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

stage_timeout() {
    if [ "$STAGE" = emulated-soft-reboot ]; then
        now=$(date +%s 2>/dev/null || echo 0)
        rem=$((SHARED_DEADLINE - now))
        [ "$rem" -lt 1 ] && rem=0
        echo "$rem"
    else
        echo 35
    fi
}

# The scoped soft restart keeps zygote alive. A provider's cleanup hook that
# exits its daemon (Zygisk Next runs `zygiskd exit`) would break the live
# injection path, so the engine asks for that module's hook to be skipped.
skip_emulated_module() {
    [ "$1" = emulated-soft-reboot ] || return 1
    case " ${SRM_SOFT_REBOOT_SKIP_EMULATED:-} " in
        *" $2 "*) return 0;;
    esac
    return 1
}

# Run a blocking stage script. Cleanup hooks get refusing command stubs; the
# private mount namespace masks regular system binaries that exist as files.
# Symlinked toybox applets stay protected only by PATH, never by replacing the
# shared toybox binary itself. The timeout kills scripts that overrun.
guarded_exec() {
    s=$1; t=$2
    if [ "$STAGE" = emulated-soft-reboot ] && [ -n "$SOFT_GUARD" ] && [ -d "$SOFT_GUARD" ]; then
        PATH="$SOFT_GUARD:$PATH"; export PATH
        if command -v unshare >/dev/null 2>&1 &&
           unshare -m /system/bin/sh -c 'exit 0' 2>/dev/null; then
            exec unshare -m /system/bin/sh -c '
                G=$1; S=$2; T=$3
                mount --make-rprivate / 2>/dev/null || mount --make-private / 2>/dev/null || true
                for c in stop start reboot svc setprop resetprop; do
                    for d in /system/bin /system/xbin; do
                        if [ -f "$G/$c" ] && [ -f "$d/$c" ] && [ ! -L "$d/$c" ]; then
                            mount -o bind "$G/$c" "$d/$c" 2>/dev/null || true
                        fi
                    done
                done
                if [ -f "$G/resetprop" ] && [ -f /data/adb/ksu/bin/resetprop ]; then
                    mount -o bind "$G/resetprop" /data/adb/ksu/bin/resetprop 2>/dev/null || true
                fi
                PATH="$G:$PATH"; export PATH
                exec setsid timeout -s 9 "$T" /system/bin/sh "$S"
            ' sh "$SOFT_GUARD" "$s" "$t"
        fi
    fi
    exec setsid timeout -s 9 "$t" /system/bin/sh "$s"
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
            TO=$(stage_timeout)
            if [ "$STAGE" = emulated-soft-reboot ] && [ "$TO" -le 0 ]; then
                echo "SCRIPT_TIMEOUT $f"; continue
            fi
            # Redirect stage output to a log file, then print it: a daemon a
            # script starts in the background keeps a file fd, not this pipe.
            # setsid puts the script in its own session so a daemon it starts
            # with plain `&` survives the root shell's process-group cleanup.
            ( unset KSU_MODULE MODPATH; cd "$dir" || exit 127; guarded_exec "$f" "$TO" ) </dev/null >"$log" 2>&1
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
    if skip_emulated_module "$stage" "$META_ID"; then
        echo "MODULE_SKIP $META_ID zygisknext-zygote-alive"
        return 0
    fi
    echo "SCRIPT_BEGIN $s"
            log="$LOG_DIR/$stage-meta-$META_ID.log"
    if [ "$mode" = bg ]; then
        ( export KSU_MODULE="$META_ID" MODPATH="$m" MODDIR="$m"; cd "$m" || exit 127; exec setsid /system/bin/sh "$s" ) </dev/null >"$log" 2>&1 &
        echo "SCRIPT_BG $s log=$log"
    else
        TO=$(stage_timeout)
        if [ "$stage" = emulated-soft-reboot ] && [ "$TO" -le 0 ]; then
            echo "SCRIPT_TIMEOUT $s"; return 0
        fi
        ( export KSU_MODULE="$META_ID" MODPATH="$m" MODDIR="$m"; cd "$m" || exit 127; guarded_exec "$s" "$TO" ) </dev/null >"$log" 2>&1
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
        if skip_emulated_module "$stage" "$id"; then
            echo "MODULE_SKIP $id zygisknext-zygote-alive"
            continue
        fi
        echo "SCRIPT_BEGIN $s"
        log="$LOG_DIR/$stage-$id.log"
        if [ "$mode" = bg ]; then
            ( export KSU_MODULE="$id" MODPATH="$m"; cd "$m" || exit 127; exec setsid /system/bin/sh "$s" ) </dev/null >"$log" 2>&1 &
            echo "SCRIPT_BG $s log=$log"
        else
            TO=$(stage_timeout)
            if [ "$stage" = emulated-soft-reboot ] && [ "$TO" -le 0 ]; then
                echo "SCRIPT_TIMEOUT $s"; continue
            fi
            # Redirect stage output to a log file, then print it: a daemon a
            # script starts in the background keeps a file fd, not this pipe.
            # setsid puts the script in its own session so a daemon it starts
            # with plain `&` survives the root shell's process-group cleanup.
            ( export KSU_MODULE="$id" MODPATH="$m"; cd "$m" || exit 127; guarded_exec "$s" "$TO" ) </dev/null >"$log" 2>&1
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
        CONFIG_ROOT="$DB/module_configs"
        mkdir -p "$CONFIG_ROOT" 2>/dev/null
        chown :2000 "$CONFIG_ROOT" 2>/dev/null
        chmod 0770 "$CONFIG_ROOT" 2>/dev/null
        if [ -L "$ADB/ksu/module_configs" ] || [ -e "$ADB/ksu/module_configs" ]; then
            rm -rf "$ADB/ksu/module_configs" 2>/dev/null
        fi
        ln -s "$CONFIG_ROOT" "$ADB/ksu/module_configs" 2>/dev/null
        for cfgd in "$CONFIG_ROOT"/*; do
            [ -d "$cfgd" ] || continue
            rm -rf "$cfgd/tmp" 2>/dev/null
        done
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
emulated-soft-reboot)
    now=$(date +%s 2>/dev/null || echo 0)
    SHARED_DEADLINE=$((now + SOFT_TIMEOUT))
    run_common_dir emulated-soft-reboot block
    run_meta_stage emulated-soft-reboot block
    run_module_stage emulated-soft-reboot block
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
