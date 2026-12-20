#!/usr/bin/env python3
"""Builds the KernelSU-Next metamodule / WebUI device fixture ZIPs.

Usage:
  make_jailbreak_extra_zip.py meta OUT.zip   # id=metaprobe, metamount.sh overlay
  make_jailbreak_extra_zip.py web OUT.zip    # id=webprobe, action.sh + webroot

The metamodule has metamount.sh at its root and no metamodule=1 in module.prop,
so detection must use the metamount.sh rule. Its metamount.sh runs inside each
zygote mount namespace, mounts an overlayfs over /system with a visible file,
and logs the module environment and system.prop values to
/data/local/tmp/meta-stage.txt.

The web module provides action.sh (on-demand, uid 0) and webroot/index.html
plus webroot/assets/app.js. Both fixtures leave markers in /data/local/tmp.
"""
import base64
import sys
import zipfile

META_MARK = "/data/local/tmp/meta-stage.txt"
WEB_MARK = "/data/local/tmp/webprobe-action.txt"

META_CUSTOMIZE = r'''SKIPUNZIP=1
ui_print "- metaprobe customize uid=$(id -u) module=$KSU_MODULE"
unzip -o "$ZIPFILE" 'module.prop' 'metamount.sh' 'late-load.sh' 'post-mount.sh' \
  'service.sh' 'boot-completed.sh' 'system.prop' 'uninstall.sh' -d "$MODPATH" >&2
set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/metamount.sh" 0 0 0755
set_perm "$MODPATH/late-load.sh" 0 0 0755
set_perm "$MODPATH/post-mount.sh" 0 0 0755
set_perm "$MODPATH/service.sh" 0 0 0755
set_perm "$MODPATH/boot-completed.sh" 0 0 0755
set_perm "$MODPATH/uninstall.sh" 0 0 0755
'''

META_MOUNT = r'''#!/system/bin/sh
{
  echo "metamount uid=$(id -u) ctx=$(cat /proc/self/attr/current 2>/dev/null | tr -d '\000') module=$KSU_MODULE modpath=$MODPATH moddir=$MODDIR pwd=$(pwd) late=$KSU_LATE_LOAD runtime=$KSU_RUNTIME_MODE ash=$ASH_STANDALONE"
  echo "metamount props meta=$(getprop debug.metaprobe) web=$(getprop debug.webprobe)"
} >> /data/local/tmp/meta-stage.txt
ns=$(readlink /proc/self/ns/mnt 2>/dev/null | tr -c 'A-Za-z0-9' '_')
[ -n "$ns" ] || ns=unknown
upper="$MODPATH/meta-upper-$ns"
work="$MODPATH/meta-work-$ns"
rm -rf "$upper" "$work" 2>/dev/null
mkdir -p "$upper/etc" "$upper/bin" "$work" || exit 1
echo "META_OVERLAY_VISIBLE uid=$(id -u) ns=$ns" > "$upper/etc/meta-probe.txt"
printf '#!/system/bin/sh\necho META_BIN_PROBE\nexit 0\n' > "$upper/bin/meta-overlay-probe"
chmod 644 "$upper/etc/meta-probe.txt"
chmod 755 "$upper/bin/meta-overlay-probe"
chcon -R u:object_r:system_file:s0 "$upper" 2>/dev/null || true
out=$(mount -t overlay overlay -o "lowerdir=/system,upperdir=$upper,workdir=$work" /system 2>&1); rc=$?
echo "metamount mount ns=$ns rc=$rc out=$out" >> /data/local/tmp/meta-stage.txt
[ $rc -eq 0 ] || exit 1
echo "metamount done ns=$ns" >> /data/local/tmp/meta-stage.txt
exit 0
'''

META_LATE = r'''#!/system/bin/sh
echo "meta late-load uid=$(id -u) module=$KSU_MODULE pwd=$(pwd) meta=$(getprop debug.metaprobe) web=$(getprop debug.webprobe)" >> /data/local/tmp/meta-stage.txt
'''

META_POST = r'''#!/system/bin/sh
echo "meta post-mount uid=$(id -u) module=$KSU_MODULE pwd=$(pwd) meta=$(getprop debug.metaprobe) web=$(getprop debug.webprobe)" >> /data/local/tmp/meta-stage.txt
'''

META_SERVICE = r'''#!/system/bin/sh
echo "meta service uid=$(id -u) module=$KSU_MODULE pwd=$(pwd)" >> /data/local/tmp/meta-stage.txt
'''

META_BOOT = r'''#!/system/bin/sh
echo "meta boot-completed uid=$(id -u) module=$KSU_MODULE pwd=$(pwd)" >> /data/local/tmp/meta-stage.txt
'''

META_UNINSTALL = r'''#!/system/bin/sh
echo "meta uninstall uid=$(id -u) module=$KSU_MODULE modpath=$MODPATH" >> /data/local/tmp/meta-stage.txt
'''

WEB_CUSTOMIZE = r'''SKIPUNZIP=1
ui_print "- webprobe customize uid=$(id -u) module=$KSU_MODULE"
unzip -o "$ZIPFILE" 'module.prop' 'action.sh' 'system.prop' 'uninstall.sh' 'webroot/*' -d "$MODPATH" >&2
set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/action.sh" 0 0 0755
set_perm "$MODPATH/uninstall.sh" 0 0 0755
'''

WEB_ACTION = r'''#!/system/bin/sh
{
  echo "ACTION_OK uid=$(id -u) module=$KSU_MODULE modpath=$MODPATH pwd=$(pwd) late=$KSU_LATE_LOAD runtime=$KSU_RUNTIME_MODE ash=$ASH_STANDALONE"
  echo "ACTION_PROP web=$(getprop debug.webprobe)"
} >> /data/local/tmp/webprobe-action.txt
echo "webprobe-action-output uid=$(id -u) module=$KSU_MODULE late=$KSU_LATE_LOAD"
'''

WEB_INDEX = '''<!doctype html>
<html><head><title>webprobe</title>
<link rel="stylesheet" href="assets/app.css">
<script src="assets/app.js"></script>
</head><body>
<h1>WEBPROBE_INDEX_OK</h1>
<p id="asset-status">asset-pending</p>
<p id="fetch-status">fetch-pending</p>
<p id="image-status">image-pending</p>
<p id="css-status">css-pending</p>
</body></html>
'''

WEB_ASSET = '''console.log("WEBPROBE_ASSET_OK");
window.addEventListener("load", function () {
  var badge = document.getElementById("asset-status");
  var color = badge ? getComputedStyle(badge).color : "";
  console.log("WEBPROBE_CSS_COMPUTED " + color);
  var css = document.getElementById("css-status");
  if (css) css.textContent = "WEBPROBE_CSS_OK " + color;
  var asset = document.getElementById("asset-status");
  if (asset) asset.textContent = "WEBPROBE_ASSET_OK";
  var img = new Image();
  img.onload = function () {
    console.log("WEBPROBE_IMAGE_OK " + img.naturalWidth + "x" + img.naturalHeight);
    var s = document.getElementById("image-status");
    if (s) s.textContent = "WEBPROBE_IMAGE_OK";
  };
  img.onerror = function () { console.log("WEBPROBE_IMAGE_FAIL"); };
  img.src = "assets/logo.png";
  fetch("data/info.json").then(function (r) {
    if (!r.ok) throw new Error("http " + r.status);
    return r.text();
  }).then(function (t) {
    console.log("WEBPROBE_FETCH_OK " + t.trim());
    var s = document.getElementById("fetch-status");
    if (s) s.textContent = "WEBPROBE_FETCH_OK";
  }).catch(function (e) {
    console.log("WEBPROBE_FETCH_FAIL " + e);
  });
});
'''

WEB_CSS = '''body { background-color: rgb(240, 248, 255); }
#asset-status { color: rgb(0, 128, 0); }
'''

WEB_JSON = '{"module":"webprobe","ok":true}\n'

# 1x1 transparent PNG.
WEB_PNG = base64.b64decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
)

WEB_UNINSTALL = r'''#!/system/bin/sh
echo "web uninstall uid=$(id -u) module=$KSU_MODULE modpath=$MODPATH" >> /data/local/tmp/webprobe-action.txt
'''


def add(z, name, data, mode=0o644):
    if isinstance(data, str):
        data = data.encode()
    info = zipfile.ZipInfo(name)
    info.create_system = 3
    info.external_attr = (mode & 0xFFFF) << 16
    z.writestr(info, data)


def build_meta(out):
    prop = (
        "id=metaprobe\n"
        "name=PhantomSU Meta Probe\n"
        "version=v1.0\n"
        "versionCode=1\n"
        "author=PhantomSU\n"
        "description=KernelSU-Next metamodule metamount.sh overlay probe\n"
    )
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        add(z, "module.prop", prop)
        add(z, "customize.sh", META_CUSTOMIZE)
        add(z, "metamount.sh", META_MOUNT, 0o755)
        add(z, "late-load.sh", META_LATE, 0o755)
        add(z, "post-mount.sh", META_POST, 0o755)
        add(z, "service.sh", META_SERVICE, 0o755)
        add(z, "boot-completed.sh", META_BOOT, 0o755)
        add(z, "uninstall.sh", META_UNINSTALL, 0o755)
        add(z, "system.prop", "debug.metaprobe=from_meta_system_prop\n")


def build_web(out):
    prop = (
        "id=webprobe\n"
        "name=PhantomSU WebUI Probe\n"
        "version=v1.0\n"
        "versionCode=1\n"
        "author=PhantomSU\n"
        "description=KernelSU-Next action.sh and webroot probe\n"
    )
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        add(z, "module.prop", prop)
        add(z, "customize.sh", WEB_CUSTOMIZE)
        add(z, "action.sh", WEB_ACTION, 0o755)
        add(z, "uninstall.sh", WEB_UNINSTALL, 0o755)
        add(z, "system.prop", "debug.webprobe=from_system_prop\n")
        add(z, "webroot/index.html", WEB_INDEX)
        add(z, "webroot/assets/app.js", WEB_ASSET)
        add(z, "webroot/assets/app.css", WEB_CSS)
        add(z, "webroot/assets/logo.png", WEB_PNG)
        add(z, "webroot/data/info.json", WEB_JSON)


def main():
    if len(sys.argv) < 3 or sys.argv[1] not in ("meta", "web"):
        print("usage: make_jailbreak_extra_zip.py meta|web OUT.zip", file=sys.stderr)
        return 2
    if sys.argv[1] == "meta":
        build_meta(sys.argv[2])
    else:
        build_web(sys.argv[2])
    print("wrote", sys.argv[2])
    return 0


if __name__ == "__main__":
    sys.exit(main())
