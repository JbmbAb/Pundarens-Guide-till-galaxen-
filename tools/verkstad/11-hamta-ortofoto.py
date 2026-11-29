#!/usr/bin/env python3
"""Hämtar Lantmäteriets ortofoton genom appen på enheten och sparar dem som GeoTIFF på datorn.

Nedladdningen kräver inloggning, och den finns bara i appens nyckellager. Felsökningsbyggets hämtare
(LmFetchReceiver) gör därför själva anropen, och det här skriptet styr den över adb. Nycklarna lämnar
aldrig enheten.

Ortofotona är GeoTIFF med färdiga förminskningar, och förminskningarna ligger först i filen. Med nivå 1
(halva upplösningen) hämtas ungefär en fjärdedel av varje fil, med nivå 2 en sextondel. Nivå 0 är hela
filen. Det som hämtas skrivs om till en vanlig, fristående GeoTIFF med de tre färgbanden.

    python3 tools/verkstad/11-hamta-ortofoto.py <adb-serie> <utmapp> <nivå> <adress> [<adress> ...]

Adresserna är filernas "data"-adresser ur bildkatalogen (https://api.lantmateriet.se/stac-bild/v1/search).
En fil som redan finns i utmappen hoppas över, så en avbruten körning kan startas om.
Miljövariabler: ADB (sökväg till adb), GDAL_BIN (mappen med gdal_translate).
"""
import os
import struct
import subprocess
import sys
import time

ADB = os.environ.get("ADB", "adb")
GDAL = os.environ.get("GDAL_BIN", "")
REMOTE = "/sdcard/Android/data/se.pundaren.guide/files/lm"
RECEIVER = "se.pundaren.guide/se.pundaren.guide.app.LmFetchReceiver"
CHUNK = 48 * 1024 * 1024  # Små delar: appen hinner klart innan systemet fryser den i bakgrunden.


def adb(serial, *args, binary=False):
    out = subprocess.run([ADB, "-s", serial, *args], capture_output=True).stdout
    return out if binary else out.decode("utf-8", "replace")


def fetch(serial, url, first, last, tries=4):
    """Ber appen hämta byten first..last och svarar med dem."""
    name = "del.bin"
    for attempt in range(tries):
        adb(serial, "shell", f"rm -f {REMOTE}/{name} {REMOTE}/{name}.status; am broadcast -n {RECEIVER} --es url '{url}' --es out {name} --es range {first}-{last}")
        status = ""
        deadline = time.time() + 180
        while time.time() < deadline:
            time.sleep(0.7)
            status = adb(serial, "shell", f"cat {REMOTE}/{name}.status 2>/dev/null").strip()
            if status.startswith(("KLAR", "FEL")):
                break
        if status.startswith("KLAR"):
            data = adb(serial, "exec-out", f"cat {REMOTE}/{name}", binary=True)
            if len(data) == last - first + 1:
                return data
            status = f"fel längd {len(data)}"
        print(f"    försök {attempt + 1}: {status or 'inget svar'}", flush=True)
        # En enhet som har somnat stryper nätet för appar i bakgrunden. Skärmen väcks, inget låses upp.
        adb(serial, "shell", "input keyevent KEYCODE_WAKEUP")
        time.sleep(3)
    raise SystemExit(f"Gav upp: {url} byte {first}-{last}")


def levels(header):
    """Var varje nivås bilddata slutar i filen, finast först. Klassisk TIFF och BigTIFF."""
    e = "<" if header[:2] == b"II" else ">"
    big = struct.unpack(e + "H", header[2:4])[0] == 43
    word, count = ("Q", 8) if big else ("I", 4)
    off = struct.unpack(e + word, header[8:16] if big else header[4:8])[0]
    ends = []
    while off:
        n = struct.unpack(e + ("Q" if big else "H"), header[off:off + (8 if big else 2)])[0]
        p = off + (8 if big else 2)
        arrays = {}
        for _ in range(n):
            tag, kind = struct.unpack(e + "HH", header[p:p + 4])
            cnt = struct.unpack(e + word, header[p + 4:p + 4 + count])[0]
            if tag in (324, 325):
                size = {3: 2, 4: 4, 16: 8}[kind]
                at = p + 4 + count if size * cnt <= count else struct.unpack(e + word, header[p + 4 + count:p + 4 + 2 * count])[0]
                arrays[tag] = struct.unpack(e + {3: "H", 4: "I", 16: "Q"}[kind] * cnt, header[at:at + size * cnt])
            p += 20 if big else 12
        ends.append(max(o + c for o, c in zip(arrays[324], arrays[325])))
        off = struct.unpack(e + word, header[p:p + count])[0]
    return ends


def main():
    serial, outdir, level = sys.argv[1], sys.argv[2], int(sys.argv[3])
    os.makedirs(outdir, exist_ok=True)
    urls = sys.argv[4:]
    started = time.time()
    total = 0
    for i, url in enumerate(urls, 1):
        name = url.rsplit("/", 1)[1]
        target = os.path.join(outdir, name)
        if os.path.exists(target):
            print(f"[{i}/{len(urls)}] {name} finns redan", flush=True)
            continue
        header = fetch(serial, url, 0, 262143)
        ends = levels(header)
        level_here = min(level, len(ends) - 1)
        end = ends[level_here]
        print(f"[{i}/{len(urls)}] {name}: nivå {level_here}, {end / 1e6:.0f} MB av {ends[0] / 1e6:.0f} MB", flush=True)
        part = target + ".del"
        # En halv fil från en avbruten körning fortsätter där den slutade. Bara hela delar skrivs till den.
        have = os.path.getsize(part) if os.path.exists(part) else 0
        resume = len(header) <= have <= end
        if resume:
            print(f"    fortsätter från {have / 1e6:.0f} MB", flush=True)
        with open(part, "ab" if resume else "wb") as f:
            if not resume:
                f.write(header[:min(len(header), end)])
            at = have if resume else len(header)
            while at < end:
                last = min(at + CHUNK, end) - 1
                f.write(fetch(serial, url, at, last))
                at = last + 1
        total += end
        # Den avkortade filen har bara förminskningarna. Här skrivs vald nivå om till en fristående fil.
        translate = os.path.join(GDAL, "gdal_translate")
        cmd = [translate, "-q", "-b", "1", "-b", "2", "-b", "3", "-co", "COMPRESS=JPEG", "-co", "JPEG_QUALITY=90",
               "-co", "PHOTOMETRIC=YCBCR", "-co", "TILED=YES"]
        if level_here > 0:
            cmd += ["-oo", f"OVERVIEW_LEVEL={level_here - 1}"]
        done = subprocess.run(cmd + [part, target + ".tmp.tif"], capture_output=True, text=True)
        if done.returncode != 0 or not os.path.exists(target + ".tmp.tif"):
            raise SystemExit(f"gdal_translate misslyckades för {name}: {done.stderr[-400:]}")
        os.replace(target + ".tmp.tif", target)
        os.remove(part)
        rate = total / 1e6 / max(1.0, time.time() - started)
        print(f"    klar, {os.path.getsize(target) / 1e6:.0f} MB på disk, snitt {rate:.1f} MB/s", flush=True)
    adb(serial, "shell", f"rm -f {REMOTE}/del.bin {REMOTE}/del.bin.status")
    print(f"Allt klart: {len(urls)} filer, {total / 1e9:.2f} GB hämtat på {(time.time() - started) / 60:.1f} min")


if __name__ == "__main__":
    main()
