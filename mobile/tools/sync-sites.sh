#!/usr/bin/env bash
# Copies the compiled site sources (model.js, helper.js, sites.txt, defaults.ini, icons) from a built
# desktop Booru Grabber tree into the app's assets. Usage: tools/sync-sites.sh [path/to/desktop] (default: ../desktop in this repository)
set -euo pipefail
src="${1:-$(cd "$(dirname "$0")/../../desktop" && pwd)}"
share="$src/build/share/booru-grabber"
[[ -f "$share/sites/helper.js" ]] || { echo "Build the desktop project first (cmake --build build)" >&2; exit 1; }
dst="$(dirname "$0")/../app/src/main/assets"
# Sources updated here ahead of the desktop tree (2026-12-15, from recorded sessions), and ones only the app has
keep=(Sankaku NHentai ArtStation "Newgrounds Art" Moebooru "Danbooru (2.0)" E-Hentai "Gelbooru (0.2)" Pixilart "Alpha Coders" Hitomi Cum.st Kemono)
tmp="$(mktemp -d)"
for k in "${keep[@]}"; do [[ -d "$dst/sites/$k" ]] && cp -r "$dst/sites/$k" "$tmp/"; done
rm -rf "$dst/sites"
mkdir -p "$dst"
cp -r "$share/sites" "$dst/sites"
for k in "${keep[@]}"; do [[ -d "$tmp/$k" ]] && { rm -rf "$dst/sites/$k"; cp -r "$tmp/$k" "$dst/sites/"; }; done
rm -rf "$tmp"
cp "$share/words.txt" "$dst/words.txt"
find "$dst/sites" -name '*.ts' -delete
# Sources the Android app does not ship (Reddit refuses its requests, Anime pictures is gone)
for skip in Reddit "Anime pictures"; do rm -rf "$dst/sites/$skip"; done
echo "Copied $(find "$dst/sites" -name model.js | wc -l) sources"
