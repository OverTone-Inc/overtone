#!/bin/sh
set -eu
cd "$(dirname "$0")"
for size in 16 32 48 64 128 256 512 1024; do
    file=overtone-app-$size.png
    if [ "$size" = 1024 ]; then file=overtone-app.png; fi
    inkscape overtone.svg -w "$size" -h "$size" -o "$file"
    if [ "$size" -le 256 ] && [ "$size" != 16 ] && [ "$size" != 48 ]; then cp "$file" "overtone-$size.png"; fi
done
inkscape overtone.svg -b black -y 1 -w 1024 -o overtone-avatar.png
