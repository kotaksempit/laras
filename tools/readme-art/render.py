#!/usr/bin/env python3
"""Renders the pictures of the README into .github/readme/ from the pages here.

    python3 tools/readme-art/render.py

Needs Google Chrome and Pillow. src/ has screenshots of the app with invented data, taken on an emulator. The watches
on the main pages are Casio's product pictures.
"""
import pathlib
import subprocess
import tempfile

from PIL import Image

HERE = pathlib.Path(__file__).resolve().parent
OUT = HERE.parent.parent / ".github" / "readme"
CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"

OUT.mkdir(parents=True, exist_ok=True)
for page, width, height in (("hero", 1280, 640), ("pages", 1280, 690)):
    with tempfile.TemporaryDirectory() as tmp:
        shot = pathlib.Path(tmp) / "shot.png"
        subprocess.run([CHROME, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--allow-file-access-from-files",
                        "--force-device-scale-factor=2", "--virtual-time-budget=3000", f"--window-size={width},{height}",
                        f"--screenshot={shot}", (HERE / f"{page}.html").as_uri()], check=True, capture_output=True)
        file = OUT / f"{page}.webp"
        Image.open(shot).convert("RGB").save(file, quality=90, method=6)
        print(file.name, file.stat().st_size // 1024, "KB")
