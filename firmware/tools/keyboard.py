#!/usr/bin/env python3
"""Keyboard control of the board over USB (no encoder/button needed). Run in a real terminal window.

  <- / A   encoder left          -> / D   encoder right
  Enter / E   click (DRIVE <-> ECO, menu select/edit, leave DTC list)
  V   demo data on/off (synthetic drive on all screens)
  B   hold 1.3 s: back to DRIVE / leave menu      C   hold 3.3 s: fault codes (DTC)     M   hold 5.3 s: menu
  O   door popup demo      N   next screen (old command)      F   frame as hex (use screenshot.py for a PNG)
  other capitals (D dump, G, ...) go to the firmware as the old line commands
  Ctrl+C   quit            Board log lines are printed as they arrive.

usage: keyboard.py [port]   e.g. keyboard.py /dev/cu.usbserial-A5069RR4 (UART bridge board) or /dev/cu.usbmodem101 (native USB);
       the firmware reads commands from both. /dev/tty.usbserial-* works as well as /dev/cu.*.
"""
import os, select, sys, termios, threading, tty
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from obc_serial import open_board

s = open_board(sys.argv[1] if len(sys.argv) > 1 else None, timeout=0.1)
stop = False


def reader():
    buf = b""
    while not stop:
        d = s.read(256)
        if d:
            sys.stdout.write(d.decode(errors="replace").replace("\n", "\r\n"))
            sys.stdout.flush()


threading.Thread(target=reader, daemon=True).start()
fd = sys.stdin.fileno()
old = termios.tcgetattr(fd)
tty.setcbreak(fd)
sys.stdout.write("keys: arrows/a/d turn, Enter/e click, b back, c DTC, m menu, O doors, F screenshot hex, Ctrl+C quit\r\n")
try:
    while True:
        ch = os.read(fd, 8)
        if ch == b"\x1b[D" or ch == b"\x1b[B": s.write(b"a")           # left / down
        elif ch == b"\x1b[C" or ch == b"\x1b[A": s.write(b"d")         # right / up
        elif ch == b"\x03": break
        elif ch in (b"\r", b"\n"): s.write(b"e")
        elif len(ch) == 1:
            c = ch.decode(errors="ignore")
            if c in "adebcmv": s.write(c.encode())
            elif c in "BCM": s.write(c.lower().encode())                # Caps Lock tolerance
            elif c.isupper() or c in "+-": s.write(c.encode() + b"\n")  # pass-through firmware commands (N, O, F, D, ...)
finally:
    stop = True
    termios.tcsetattr(fd, termios.TCSADRAIN, old)
    s.close()
