#!/usr/bin/env python3
"""Decode TPMS frames from an rf_rec.py log (OOK, Manchester, 104 us symbols; bench sensor, see CLAUDE.md).

usage: tpms_decode.py LOG... [--min-rssi DBM]
Each strong burst: edges -> symbols (1 or 2 x 104 us), the longest clean run, preamble 1010... stripped,
Manchester '10' = 1, '01' = 0. Prints every distinct frame (sync 0x9653 + 72 bits) with its count and first time.
"""
import argparse, collections, re

T = 104
ap = argparse.ArgumentParser()
ap.add_argument("logs", nargs="+")
ap.add_argument("--min-rssi", type=int, default=-50)
a = ap.parse_args()


def frame(line):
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


for path in a.logs:
    seen = collections.OrderedDict()
    for line in open(path):
        if " RF " not in line or int(re.search(r"rssi=(-?\d+)", line).group(1)) < a.min_rssi:
            continue
        fr = frame(line)
        if fr:
            seen.setdefault(fr, []).append(float(line.split()[0]))
    print(path)
    for fr, ts in seen.items():
        print(f"  {len(ts):3d}x t={ts[0]:7.1f}s  {int(fr, 2):022x}  payload {fr[16:]}")
