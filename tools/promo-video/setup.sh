#!/bin/sh
# Brings in what git does not keep here. Run once after cloning, from anywhere.
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$HERE/assets/fonts" "$HERE/assets/audio"
cp "$HERE/../../app/src/main/res/font/urbanist.ttf" "$HERE/assets/fonts/urbanist.ttf"
echo "font copied"
for f in music.wav whoosh.mp3 tap.mp3; do
  [ -f "$HERE/assets/audio/$f" ] || echo "missing assets/audio/$f: see \"Sound\" in README.md"
done
