#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 4 ]; then
  echo "Usage: $0 <master.svg> <round.svg> <res_dir> <store-512.png>" >&2
  exit 2
fi

MASTER="$1"
ROUND="$2"
RES="$3"
STORE="$4"

command -v magick >/dev/null 2>&1 || { echo "ImageMagick (magick) is required" >&2; exit 1; }

for entry in mdpi:48 hdpi:72 xhdpi:96 xxhdpi:144 xxxhdpi:192; do
  density="${entry%%:*}"
  px="${entry##*:}"
  mkdir -p "$RES/mipmap-$density"
  magick -background none -density 1024 "$MASTER" -resize "${px}x${px}" "$RES/mipmap-$density/ic_launcher.png"
  magick -background none -density 1024 "$ROUND" -resize "${px}x${px}" "$RES/mipmap-$density/ic_launcher_round.png"
done

mkdir -p "$(dirname "$STORE")"
magick -background none -density 1024 "$MASTER" -resize 512x512 "$STORE"

magick identify "$RES"/mipmap-*/ic_launcher*.png "$STORE"