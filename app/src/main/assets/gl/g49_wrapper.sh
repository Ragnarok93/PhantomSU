#!/system/bin/sh
# Run the proven g49 four-phase chain from the app's "Start root session".
# The environment below is the device-proven g49 runner environment.  The R5
# AVC-node flag gives effective permissive SELinux without any enforce write.
cd /data/local/tmp/gl || exit 1
unset LD_PRELOAD
unset IONSTACK_STAGE
export GL_ALLOW_ARM=1
export GL_SKIP_CONSUME=0
export GL_SKIP_SETATTR=1
export GL_LOCK_OWNER_MODE=fake-task
export GL_ARM_REQUIRE_CHANNEL=0
export GL_SELINUX_CVE_STATE=read
export GL_SELINUX_AVC_NODE=1
export GL_INSTALL_ATTEMPTS=3
export GL_STAGE_TRIES=3
unset GL_WAITER_TASK_MODE
unset GL_FUTEX_TRIGGER
unset GL_FUTEX_TRIGGER_RELEASE_MS
unset GL_FUTEX_TRIGGER_TIMEOUT_MS
unset GL_FUTEX_TRIGGER_MAX_MS
unset GL_FUTEX_TRIGGER_GATE_MS
unset GL_SELINUX_DIRECT
unset GL_SELINUX_EL0MAP
unset GL_AVC_NODE_STORE
unset GL_AVC_NODE_MASK
unset GL_AVC_NODE_RESTORE
unset GL_AVC_RETRY
unset GL_AVC_LOAD_TEST
unset GL_AVC_PROBE
unset GL_AVC_DENY_ONLY
unset GL_PAGE_OBSERVE
unset GL_PAGE_OBSERVE_WAITERS
unset GL_STAGES
unset IONSTACK_SELINUX_CVE_STATE
unset IONSTACK_SELINUX_AVC_NODE
unset IONSTACK_SKIP_SETATTR
unset IONSTACK_SKIP_CONSUME
unset IONSTACK_FUTEX_TRIGGER
rm -f app_run_g49.log g49-app.rc service.env
sh ./app_run_g49.sh > app_run_g49.log 2>&1
rc=$?
echo "$rc" > g49-app.rc
cat app_run_g49.log
if [ "$rc" -eq 0 ] && [ -s service.g49.env ]; then
  cp -f service.g49.env service.env || rc=1
  chmod 600 service.env 2>/dev/null || true
fi
if [ "$rc" -eq 0 ]; then
  echo "[gl] g49 chain armed; service.env updated"
else
  echo "[gl] g49 chain failed rc=$rc"
fi
exit "$rc"
