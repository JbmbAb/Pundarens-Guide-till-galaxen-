#!/usr/bin/env bash
# Gör ett flygbildspaket (MBTiles) för appens kartläge Flygbild av Lantmäteriets ortofoton.
#
#   tools/verkstad/10-flygbild.sh <mapp med GeoTIFF-filer> <ut.mbtiles> [högsta zoom, standard 17]
#
# Ortofotona ligger i SWEREF 99 TM. Här läggs de ihop till en mosaik, räknas om till kartplattornas
# projektion och sparas som WebP-plattor med genomskinlig kant, så att offlinekartan syns utanför bilden.
# Zoom 17 är ungefär 0,6 meter per bildpunkt i Dalarna, zoom 18 ungefär 0,3 meter och fyra gånger så stort.
#
# Färdig fil läggs på enheten i Android/data/se.pundaren.guide/files/flygbild/ (adb push). Mappen ska
# appen ha skapat själv, genom att ha startats en gång: en mapp som adb skapar kan appen inte läsa.
# Kräver GDAL 3.x med drivrutinerna MBTiles och WEBP. GDAL_BIN pekar ut mappen om den inte ligger i PATH.
set -euo pipefail

IN="${1:?mapp med GeoTIFF-filer saknas}"
OUT="${2:?utfil saknas}"
ZOOM="${3:-17}"
BIN="${GDAL_BIN:-}"
[ -n "$BIN" ] && BIN="${BIN%/}/"
# GDAL för Windows förstår inte Git Bash-sökvägar (/c/...). Finns cygpath görs de om till C:/...
p() { if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else echo "$1"; fi; }
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
WORK="$(p "$TMP")"
OUT="$(p "$OUT")"

for f in "$IN"/*.tif "$IN"/*.tiff; do [ -f "$f" ] && p "$f"; done > "$WORK/filer.txt" || true
[ -s "$WORK/filer.txt" ] || { echo "Inga GeoTIFF-filer i $IN" >&2; exit 1; }
echo "Mosaik av $(wc -l < "$WORK/filer.txt") filer, högsta zoom $ZOOM"

# Bara de tre färgbanden. En fil med infrarött eller alfa som fjärde band stör då inte.
"${BIN}gdalbuildvrt" -q -resolution highest -b 1 -b 2 -b 3 -input_file_list "$WORK/filer.txt" "$WORK/mosaik.vrt"

# Kartplattornas upplösning på vald zoomnivå, i projektionens egna meter.
RES="$(awk -v z="$ZOOM" 'BEGIN { printf "%.12f", 156543.03392804097 / (2 ^ z) }')"
"${BIN}gdalwarp" -q -of VRT -t_srs EPSG:3857 -tr "$RES" "$RES" -r bilinear -dstalpha -multi -wo NUM_THREADS=ALL_CPUS "$WORK/mosaik.vrt" "$WORK/plattor.vrt"

rm -f "$OUT"
"${BIN}gdal_translate" -q -of MBTILES -co TILE_FORMAT=WEBP -co QUALITY=80 -co ZOOM_LEVEL_STRATEGY=LOWER \
    -co NAME="Flygbild" -co TYPE=overlay "$WORK/plattor.vrt" "$OUT"

# Översiktsnivåer ner till ungefär zoom 9, så att bilden syns även när man zoomar ut.
LEVELS=""; f=2; z="$ZOOM"
while [ "$z" -gt 9 ]; do LEVELS="$LEVELS $f"; f=$((f * 2)); z=$((z - 1)); done
# shellcheck disable=SC2086
"${BIN}gdaladdo" -q -r average "$OUT" $LEVELS

"${BIN}gdalinfo" "$OUT" | grep -E "^Size is|ZOOM|Origin" || true
ls -l "$OUT"
