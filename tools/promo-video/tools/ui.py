#!/usr/bin/env python3
"""Drives Laras Dev on the emulator: ui.py tap <text> | shot <name> | texts | swipe <left|right|up|down> | back"""
import re
import subprocess
import sys
import time
import pathlib

E = "emulator-5590"
SHOTS = pathlib.Path(__file__).resolve().parent / "shots"
SHOTS.mkdir(exist_ok=True)


def adb(*a, out=False):
    r = subprocess.run(["adb", "-s", E, *a], capture_output=True)
    return r.stdout if out else None


def nodes():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    xml = adb("exec-out", "cat", "/sdcard/ui.xml", out=True).decode("utf8", "replace")
    found = []
    for m in re.finditer(r'<node[^>]*?text="([^"]*)"[^>]*?content-desc="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml):
        text = m.group(1) or m.group(2)
        if text:
            found.append((text, *map(int, m.groups()[2:])))
    return found


def tap(text, nth=0):
    hits = [n for n in nodes() if n[0] == text] or [n for n in nodes() if text in n[0]]
    if not hits:
        sys.exit(f"no '{text}' on screen")
    _, x1, y1, x2, y2 = hits[nth]
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    time.sleep(1.2)


def shot(name):
    from PIL import Image, ImageDraw
    import io
    im = Image.open(io.BytesIO(adb("exec-out", "screencap", "-p", out=True))).convert("RGB")
    ImageDraw.Draw(im).rectangle([0, 0, im.width, 84], fill=(0, 0, 0))  # the status bar
    im.save(SHOTS / f"{name}.png")
    small = im.copy()
    small.thumbnail((420, 940))
    small.save(SHOTS / f"{name}-s.png")
    print(SHOTS / f"{name}.png")


def swipe(way):
    x1, y1, x2, y2 = {"left": (900, 1100, 180, 1100), "right": (180, 1100, 900, 1100),
                      "up": (540, 1700, 540, 700), "down": (540, 700, 540, 1700)}[way]
    adb("shell", "input", "swipe", str(x1), str(y1), str(x2), str(y2), "250")
    time.sleep(1.2)


args = sys.argv[1:]
while args:
    cmd = args.pop(0)
    if cmd == "tap":
        tap(args.pop(0))
    elif cmd == "shot":
        shot(args.pop(0))
    elif cmd == "swipe":
        swipe(args.pop(0))
    elif cmd == "back":
        adb("shell", "input", "keyevent", "4")
        time.sleep(1.0)
    elif cmd == "wait":
        time.sleep(float(args.pop(0)))
    elif cmd == "texts":
        for n in nodes():
            print(n)
