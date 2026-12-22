#!/usr/bin/env python3
"""Record packets of the CC1101 TPMS receiver (tyre pressure sensors, 'R' over USB) to a timestamped log in dumps/.

Purpose: only aftermarket 433 MHz tyre pressure/temperature sensors, to work out their protocol and show the
pressures on the OBC. Receive-only: the CC1101 never transmits. Other 433 MHz devices (keys, fobs, remotes) are
out of scope for this project and are not analysed.

usage: rf_rec.py [OUT.log] [--sec N] [--fsk] [--raw] [--prof N] [--sweep S] [--port P]
  OUT.log   default dumps/rf-<date>-<time>.log
  --sec N   stop after N seconds (default: until Ctrl-C)
  --fsk     start in 2-FSK instead of ASK/OOK ('M'; the firmware starts in OOK: the bench sensor is ASK)
  --raw     noise filter off ('Q'): every packet, not only those with a regular edge run
  --prof N  2-FSK only: start with demodulator preset N (0..4, 'Y' sent N times before the start)
  --sweep S 2-FSK only: next demodulator preset ('Y', deviation + bandwidth) every S seconds, 5 presets in a loop;
            the firmware's 'demodulator 2-FSK, profile N' lines in the log mark where each one starts
Line format: "<seconds since start> RF <ms> <FSK|OOK> rssi=<dBm> fe=<kHz> n=<edges>: <+high_us -low_us ...>"
(fe = CC1101 frequency offset estimate at the RSSI peak, FSK only)
(positive = GDO0 was high for that long, negative = low). Firmware log lines of the cc1101 module are kept too.
Opening the port resets the board, so the receiver is started here; it is switched off again on exit. Needs pyserial.
"""
import argparse, os, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from obc_serial import open_board

ap = argparse.ArgumentParser()
ap.add_argument("out", nargs="?")
ap.add_argument("--sec", type=float, default=0)
ap.add_argument("--fsk", action="store_true")
ap.add_argument("--raw", action="store_true")
ap.add_argument("--sweep", type=float, default=0)
ap.add_argument("--prof", type=int, default=0)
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


if a.fsk or a.prof or a.sweep:
    cmd(b"M", "demodulator")                     # the receiver runs from boot: M retunes it at once
if a.raw:
    cmd(b"Q", "noise filter")                    # firmware default is ON, this switches it OFF
for _ in range(a.prof):
    cmd(b"Y", "profile")                         # next 2-FSK preset, applied at once
if "tpms rx on" not in cmd(b"R", "tpms rx on"):
    sys.exit("CC1101 TPMS receiver did not start: check the module wiring (see README, no 'VERSION=0x14' in the log)")

print(f"recording to {path}  (Ctrl-C to stop)")
t0, n = time.time(), 0
next_sweep = t0 + a.sweep
try:
    while not a.sec or time.time() - t0 < a.sec:
        if a.sweep and time.time() >= next_sweep:
            s.write(b"Y\n")
            next_sweep += a.sweep
        line = s.readline().decode(errors="replace").rstrip()
        if not line or not ("RF " in line or "cc1101" in line):
            continue
        out.write(f"{time.time() - t0:8.3f} {line}\n")
        if line.startswith("RF "):
            n += 1
            print(f"{time.time() - t0:7.1f}s  {line[:90]}")
        elif "profile" in line:
            print(f"{time.time() - t0:7.1f}s  {line}")
except KeyboardInterrupt:
    pass
cmd(b"R", None)                                  # raw output off again (the receiver keeps decoding for the screen)
print(f"{n} bursts -> {path}")
