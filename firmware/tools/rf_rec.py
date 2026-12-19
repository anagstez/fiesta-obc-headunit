#!/usr/bin/env python3
"""Record packets of the CC1101 TPMS receiver (tyre pressure sensors, 'R' over USB) to a timestamped log in dumps/.

Purpose: only aftermarket 433 MHz tyre pressure/temperature sensors, to work out their protocol and show the
pressures on the OBC. Receive-only: the CC1101 never transmits. Other 433 MHz devices (keys, fobs, remotes) are
out of scope for this project and are not analysed.

usage: rf_rec.py [OUT.log] [--sec N] [--ook] [--raw] [--port P]
  OUT.log   default dumps/rf-<date>-<time>.log
  --sec N   stop after N seconds (default: until Ctrl-C)
  --ook     start in ASK/OOK instead of 2-FSK ('M'); TPMS sensors use either
  --raw     noise filter off ('Q'): every packet, not only those with a regular edge run
Line format: "<seconds since start> RF <ms> <FSK|OOK> rssi=<dBm> n=<edges>: <+high_us -low_us ...>"
(positive = GDO0 was high for that long, negative = low). Firmware log lines of the cc1101 module are kept too.
Opening the port resets the board, so the receiver is started here; it is switched off again on exit. Needs pyserial.
"""
import argparse, os, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from obc_serial import open_board

ap = argparse.ArgumentParser()
ap.add_argument("out", nargs="?")
ap.add_argument("--sec", type=float, default=0)
ap.add_argument("--ook", action="store_true")
ap.add_argument("--raw", action="store_true")
ap.add_argument("--port")
a = ap.parse_args()

root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "dumps")
os.makedirs(root, exist_ok=True)
path = a.out or os.path.join(root, time.strftime("rf-%Y%m%d-%H%M.log"))
out = open(path, "w", buffering=1)
s = open_board(a.port)


def cmd(c, wait_for):
    """send one command line and wait for the firmware's answer containing wait_for (None: no answer expected)"""
    s.write(c + b"\n")
    t = time.time()
    while wait_for and time.time() - t < 3:
        line = s.readline().decode(errors="replace").rstrip()
        if wait_for in line:
            return line
    return ""


if a.ook:
    cmd(b"M", "next start")                      # receiver is off now: M only flips the modulation for the next start
if a.raw:
    cmd(b"Q", "noise filter")                    # firmware default is ON, this switches it OFF
if "tpms rx on" not in cmd(b"R", "tpms rx on"):
    sys.exit("CC1101 TPMS receiver did not start: check the module wiring (see README, no 'VERSION=0x14' in the log)")

print(f"recording to {path}  (Ctrl-C to stop)")
t0, n = time.time(), 0
try:
    while not a.sec or time.time() - t0 < a.sec:
        line = s.readline().decode(errors="replace").rstrip()
        if not line or not ("RF " in line or "cc1101" in line):
            continue
        out.write(f"{time.time() - t0:8.3f} {line}\n")
        if line.startswith("RF "):
            n += 1
            print(f"{time.time() - t0:7.1f}s  {line[:90]}")
except KeyboardInterrupt:
    pass
cmd(b"R", None)                                  # leave the receiver off
print(f"{n} bursts -> {path}")
