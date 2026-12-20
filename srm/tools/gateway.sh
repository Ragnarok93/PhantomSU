#!/system/bin/sh
# srm gateway — the single entry point the manager app uses.
#
# The manager never speaks to srmd directly: it runs this script through
# Shizuku, and the script runs the same `srm` client a shell user would.
#
# The client always runs as the shell uid (2000). It cannot run as uid 0: when a
# GhostLock session is live the uid-0 shell can execute trusted system binaries
# (`a55_root_client -c id` -> uid=0), but exec'ing the srm client at uid 0 is
# killed by DEFEX (rc 137), because it is a foreign ELF. srmd therefore keeps
# running at uid 2000 and delegates only the privileged *work* to the root
# client (--root-exec). For that reason `grant <uid> <pkg>` for another app is
# performed by srmd itself: it accepts the request from a non-root client only
# after confirming, through that same delegation, that it can reach uid 0. The
# client never claims to be root, and without a live session the refusal stands.
#
# `gateway.sh session` reports that state so the app can display it.
export SRM_DB=${SRM_DB:-/data/local/tmp/srm/db}
G=/data/local/tmp/gl
S=/data/local/tmp/srm/srm

session_report() {
    if [ -f "$G/service.env" ] && [ -x "$G/a55_root_client" ]; then
        set -a
        . "$G/service.env" 2>/dev/null
        set +a
        # The service runs as uid 0, so `kill -0` fails with EPERM for the shell
        # user; /proc/<pid> is readable and is the liveness check that works.
        if [ -n "$IONSTACK_A55_EXPECT_SERVICE_PID" ] && [ -d "/proc/$IONSTACK_A55_EXPECT_SERVICE_PID" ]; then
            echo "live=1 pid=$IONSTACK_A55_EXPECT_SERVICE_PID client_uid=0 srm_uid=$(id -u) reason=defex"
            return 0
        fi
    fi
    echo "live=0 srm_uid=$(id -u) reason=no-session"
    return 0
}

if [ "$1" = "session" ]; then
    session_report
    exit 0
fi

exec "$S" "$@"
