"""Repairs the 64-bit hex formatter embedded in libapp_run.so.

On device, toybox printf prints a value >= 2**31 with a 64-bit sign extension,
so `printf "0x%08x%08x" 0xffffff80 0x0ae0f9c0` yields
"0xffffffffffffff800ae0f9c0" instead of "0xffffff800ae0f9c0". The exploit was
therefore launched with malformed kernel pointers and the kernel died. Splitting
each half into two 16-bit fields keeps every printf argument below 2**31.
"""
import hashlib
import sys

p = sys.argv[1] if len(sys.argv) > 1 else "libapp_run.so"
d = bytearray(open(p, "rb").read())
i = d.find(b"hexadd()")
if i < 0:
    raise SystemExit("hexadd not found")
start = d.rfind(b"\x00", 0, i) + 1
end = d.find(b"\x00", i)
n = 0
while end + n < len(d) and d[end + n] == 0:
    n += 1
blob = bytes(d[start:end])
old = b'  printf "0x%08x%08x" $hi $lo'
new = (b'  printf "0x%04x%04x%04x%04x" '
       b'$((hi>>16)) $((hi&0xffff)) $((lo>>16)) $((lo&0xffff))')
print("blob", start, end, "slack", n, "growth", len(new) - len(old))
if blob.count(old) != 1:
    raise SystemExit("formatter line not found exactly once")
if n < len(new) - len(old) + 8:
    raise SystemExit("not enough slack in the string table")
j = blob.find(old)
d[start + j:start + j + len(old)] = new
open(p, "wb").write(bytes(d))
print("sha256", hashlib.sha256(bytes(d)).hexdigest())
print("md5", hashlib.md5(bytes(d)).hexdigest())
