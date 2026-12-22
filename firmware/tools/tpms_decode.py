#!/usr/bin/env python3
"""Decode TPMS frames from an rf_rec.py log: sensor ID, pressure, temperature (format: CLAUDE.md, CC1101 section).

usage: tpms_decode.py LOG... [--min-rssi DBM] [--frames] [--follow]
  default   one line per change of a sensor's reading (wheel, ID, pressure, temperature, times seen)
  --frames  every distinct raw frame instead (sync 0x9653 + 72 bits, hex) with its decoded values
  --follow  keep reading the (last) log as rf_rec.py writes it: live readings during a test drive

Signal: OOK, Manchester ('10' = 1, '01' = 0), 104 us symbols. Each strong burst: edges -> symbols (1 or 2 x 104 us),
the longest clean run, preamble 1010... stripped. Frame layout = rtl_433 src/devices/tpms_gear_hive.c: its sync
0x2594 sits 2 bits later than ours, so its 9-byte payload starts at our bit 14 (the last 2 bits of p[8] are lost).
"""
import argparse, collections, re, time

T = 104
WHEELS = {"054de2": "FR", "93693b": "RR", "1249b1": "RL", "054b6f": "FL"}     # known sensors (CLAUDE.md); others print as "??"

ap = argparse.ArgumentParser()
ap.add_argument("logs", nargs="+")
ap.add_argument("--min-rssi", type=int, default=-200)   # off: on-valve frames in the car come at -50..-60 dBm; sync + Manchester + fixed bits reject noise
ap.add_argument("--frames", action="store_true")
ap.add_argument("--follow", action="store_true")
a = ap.parse_args()


def frame(line):
    """88 bits starting with our sync 1001011001010011, or None"""
    e = [int(x) for x in re.findall(r"-?\d+", line.split(":", 1)[1].split("$")[0])]
    s = ""
    for d in e:
        n = round(abs(d) / T)
        s += ("1" if d > 0 else "0") * n if 1 <= n <= 2 else "|"
    seg = max(s.split("|"), key=len)
    k = 0
    while k + 2 <= len(seg) and seg[k:k + 2] == seg[0:2]:
        k += 2
    d = seg[k:]
    best = min((("".join({"10": "1", "01": "0"}.get(d[j:j + 2], "x") for j in range(off, len(d) - 1, 2)))
                for off in (0, 1)), key=lambda b: b.count("x"))
    i = best.find("1")
    fr = best[i:i + 88] if i >= 0 else ""
    if len(fr) == 87:       # last bit 1 = '10': its closing low merges into the silence after the frame
        fr += "1"
    return fr if len(fr) == 88 and "x" not in fr and fr.startswith("1001011001010011") else None


def decode(fr):
    """rtl_433 tpms_gear_hive: differential XOR seeded with 0x94"""
    bits = fr[14:] + "00"
    raw = [int(bits[i * 8:i * 8 + 8], 2) for i in range(9)]
    p = [raw[0] ^ 0x94] + [raw[i] ^ raw[i - 1] for i in range(1, 9)]
    cls = p[1] & 0x0F
    # rtl_433: base (80 + cls * 64) & 0xff; the class 10 sensor (RR) reads 0 bar only with (208 - 64 * cls) & 0xff,
    # the same for odd classes (hypothesis, 3 sensors; main/cc1101.c uses it too)
    kpa = ((p[5] - ((208 - 64 * cls) & 0xFF) + 256) & 0xFF) * 6.25
    if kpa > 1500:          # just below the zero of the scale (sensor off the valve): -6.25 kPa
        kpa -= 1600
    sid = f"{p[2]:02x}{p[3]:02x}{p[4]:02x}"
    return dict(id=sid, wheel=WHEELS.get(sid, "??"), cls=cls, counter=((p[1] >> 4) << 8) | p[0], kpa=kpa,
                temp=(((p[6] & 0x3F) << 2) | (p[7] >> 6)) - 107,   # rtl_433: 4 bits + 21; p[6] bits 5..2 are not fixed here
                flags=p[7] & 0x3F)


def fmt(v):
    return (f"{v['wheel']} {v['id']}  {max(v['kpa'], 0) / 100:4.2f} bar ({v['kpa']:6.2f} kPa)  {v['temp']:2d} C"
            f"  class {v['cls']:2d} flags {v['flags']:02x}")


def lines(path):
    with open(path) as f:
        while True:
            line = f.readline()
            if line:
                yield line
            elif a.follow and path == a.logs[-1]:
                time.sleep(0.3)
            else:
                return


for path in a.logs:
    print(path)
    seen = collections.OrderedDict()
    last = {}
    for line in lines(path):
        if " RF " not in line or int(re.search(r"rssi=(-?\d+)", line).group(1)) < a.min_rssi:
            continue
        fr = frame(line)
        if not fr:
            continue
        t, v = float(line.split()[0]), decode(fr)
        if a.frames:
            if fr not in seen:
                print(f"  t={t:7.1f}s  {int(fr, 2):022x}  {fmt(v)}", flush=True)
            seen.setdefault(fr, []).append(t)
            continue
        key = (round(v["kpa"]), v["temp"])
        if last.get(v["id"]) != key:
            print(f"  t={t:7.1f}s  {fmt(v)}", flush=True)
            last[v["id"]] = key
    if a.frames:
        print("  repeats: " + ", ".join(f"{int(fr, 2):022x} x{len(ts)}" for fr, ts in seen.items()))
