#!/usr/bin/env bash
# Builds Booru Grabber for Windows in an MSYS2 UCRT64 shell and packs a self-contained folder:
#   Booru Grabber/bin        booru-grabber.exe, booru-grabber-cli.exe and every DLL they need
#   Booru Grabber/lib        GIO TLS module, gdk-pixbuf loaders, GStreamer plugins
#   Booru Grabber/share      site sources, icons, GLib schemas
#   Booru Grabber/etc        default settings
# Output: dist/booru-grabber-<version>-windows-x86_64.zip
# Settings go to %LOCALAPPDATA%\booru-grabber; an empty file named "portable" next to the .exe keeps them in
# "Booru Grabber/bin/profile" instead.
#
# Usage: packaging/windows/make-windows-zip.sh <version> [build-dir]
set -euo pipefail

version=${1:?version}
build=${2:-build-windows}
root=$(cd "$(dirname "$0")/../.." && pwd)
prefix=${MINGW_PREFIX:?run this in an MSYS2 MINGW/UCRT64 shell}
stage="$root/dist/stage/Booru Grabber"
rm -rf "$root/dist/stage"
mkdir -p "$stage" "$root/dist"

# TypeScript compiler installed with npm (tsc.cmd, run through cmd.exe by CMake)
tsc=""
for d in "$(npm prefix -g 2>/dev/null)" "$(npm prefix -g 2>/dev/null)/bin" "$prefix/bin"; do
    if [ -f "$d/tsc.cmd" ]; then tsc=$(cygpath -m "$d/tsc.cmd"); break; fi
done
[ -n "$tsc" ] || { echo "tsc.cmd not found; run: npm install -g typescript" >&2; exit 1; }

cmake -S "$root" -B "$root/$build" -G Ninja -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_INSTALL_PREFIX="$(cygpath -m "$stage")" -DBOORU_GRABBER_TSC="$tsc" -DBOORU_GRABBER_TRAY=OFF
cmake --build "$root/$build"
cmake --install "$root/$build" --strip

# ---- runtime files of GLib, GTK and GStreamer ----------------------------------------------------
copy() {  # copy <path relative to the MSYS2 prefix>, keeping its place in the tree
    local rel=$1
    [ -e "$prefix/$rel" ] || { echo "missing: $rel (skipped)"; return 0; }
    mkdir -p "$stage/$(dirname "$rel")"
    cp -r "$prefix/$rel" "$stage/$rel"
}

# HTTPS (glib-networking) and the image loaders
copy lib/gio/modules/libgiognutls.dll
copy lib/gdk-pixbuf-2.0
# loaders.cache paths relative to the folder (gdk-pixbuf resolves them against its install directory)
for cache in "$stage"/lib/gdk-pixbuf-2.0/*/loaders.cache; do
    sed -i -E 's#^"[^"]*(lib[\\/]+gdk-pixbuf-2\.0)#"\1#' "$cache"
    grep -q '^"lib' "$cache" || echo "warning: no relative loaders in $cache"
done

# Schemas (file chooser settings), icons
mkdir -p "$stage/share/glib-2.0/schemas"
cp "$prefix"/share/glib-2.0/schemas/org.gtk.*.gschema.xml "$stage/share/glib-2.0/schemas/"
glib-compile-schemas "$stage/share/glib-2.0/schemas"
copy share/icons/Adwaita
copy share/icons/hicolor/index.theme
gtk-update-icon-cache -q -f "$stage/share/icons/Adwaita" || true

# GStreamer: what decodebin needs for mp4/webm/gif with Media Foundation (H.264, HEVC) and libvpx
copy libexec/gstreamer-1.0/gst-plugin-scanner.exe
for p in coreelements typefindfunctions playback app videoconvertscale videoconvert videoscale videorate audioconvert \
    audioresample volume autodetect wasapi wasapi2 directsound matroska isomp4 vpx opus vorbis ogg mediafoundation \
    d3d11 videoparsersbad audioparsers id3demux libav; do
    copy "lib/gstreamer-1.0/libgst$p.dll"
done

# ---- DLLs: everything the executables and modules link from the MSYS2 prefix ---------------------
mapfile -t binaries < <(find "$stage" -name '*.exe' -o -name '*.dll')
declare -A seen
queue=("${binaries[@]}")
while [ ${#queue[@]} -gt 0 ]; do
    file=${queue[0]}
    queue=("${queue[@]:1}")
    while read -r dll; do
        name=$(basename "$dll")
        [ -n "${seen[$name]:-}" ] && continue
        seen[$name]=1
        if [ ! -e "$stage/bin/$name" ]; then
            cp "$dll" "$stage/bin/"
            queue+=("$stage/bin/$name")
        fi
    done < <(ldd "$file" 2>/dev/null | awk '{print $3}' | grep -i "^$prefix/bin/" || true)
done

cp "$root/../LICENSE" "$root/NOTICE" "$root/CHANGELOG.md" "$stage/"
cat > "$stage/README.txt" <<EOF
Booru Grabber $version for Windows (x86_64)

Run bin\\booru-grabber.exe (bin\\booru-grabber-cli.exe from a terminal for the command line).
Settings and data are kept in %LOCALAPPDATA%\\booru-grabber. To keep them next to the program instead,
create an empty file named "portable" in the bin folder.
The window follows Windows' light or dark app mode.
https://github.com/TheElevatedOne/booru-grabber
EOF

zip="$root/dist/booru-grabber-$version-windows-x86_64.zip"
rm -f "$zip"
(cd "$root/dist/stage" && zip -qr9 "$zip" "Booru Grabber")
echo "Wrote $zip ($(du -h "$zip" | cut -f1))"
