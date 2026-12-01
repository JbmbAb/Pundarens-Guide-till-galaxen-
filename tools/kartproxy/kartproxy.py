#!/usr/bin/env python3
"""Kartproxy för Pundarens Guide: håller Lantmäteriets nyckel på ägarens dator (t.ex. Mimer),
så att varken nyckel eller token någonsin finns i APK:n.

Appen ber om vanliga XYZ-rutor:
    /lm/topowebb/{z}/{x}/{y}.png            Topografisk webbkarta (WMTS, EPSG:3857), CC0 t.o.m. 2026-12-31
    /lm/topowebb_nedtonad/{z}/{x}/{y}.png   samma, nedtonad
    /lm/historiska/{kod}/{z}/{x}/{y}.jpg    Historiska ortofoton (WMS GetMap per ruta), CC0
    /halsa                                  ok/inte ok, utan hemligheter

Proxyn byter nyckel + hemlighet (miljövariabeln LANTMATERIET_API_KEY, "nyckel hemlighet") mot en
OAuth2-token hos Lantmäteriet (client_credentials, giltig 1 h) och förnyar den själv. Varken nyckel
eller token skrivs till logg, svar eller fil. Bara standardbiblioteket används.

Lyssnar som standard bara på 127.0.0.1. Appen godtar bara https, så exponera proxyn i ditt tailnet
med Tailscale Serve (HTTPS med ts.net-certifikat), se README.md. Rutorna cachas på disk (standard 7 dygn).
"""
import argparse
import base64
import datetime
import hashlib
import json
import os
import re
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

TOKEN_URL = "https://apimanager.lantmateriet.se/oauth2/token"
WMTS = "https://maps.lantmateriet.se/open/topowebb-ccby/v1/wmts/1.0.0/{lager}/default/3857/{z}/{y}/{x}.png"
WMS_HIST = "https://maps.lantmateriet.se/historiska-ortofoton/wms/v1"
TOPOWEBB_SISTA_DAG = datetime.date(2026, 12, 31)
USER_AGENT = "PundarensGuide-kartproxy/1.0 (privat)"
HALV = 20037508.342789244

TOPO_LAGER = {"topowebb", "topowebb_nedtonad"}
HIST_KOD = re.compile(r"^OI\.Histortho_(60|75|(bw|color|ir)_(199[3-9]|200[0-5]))$")
VAG = re.compile(r"^/lm/(topowebb|topowebb_nedtonad)/(\d{1,2})/(\d{1,7})/(\d{1,7})\.png$|^/lm/historiska/([A-Za-z0-9._]+)/(\d{1,2})/(\d{1,7})/(\d{1,7})\.jpg$")


class Fel(Exception):
    def __init__(self, status, text):
        super().__init__(text)
        self.status = status
        self.text = text


class Token:
    """Hämtar och förnyar Lantmäteriets token. Värdet lämnar aldrig objektet utom i Authorization-huvudet."""

    def __init__(self, nyckel, hamta=None):
        delar = (nyckel or "").split()
        if len(delar) != 2:
            raise SystemExit("LANTMATERIET_API_KEY saknas eller har fel form (väntar 'nyckel hemlighet'). Värdet skrivs inte ut.")
        self._basic = base64.b64encode(f"{delar[0]}:{delar[1]}".encode()).decode()
        self._token = None
        self._giltig_till = 0.0
        self._las = threading.Lock()
        self._hamta = hamta or self._hamta_http

    def _hamta_http(self):
        req = urllib.request.Request(
            TOKEN_URL, data=b"grant_type=client_credentials", method="POST",
            headers={"Authorization": "Basic " + self._basic, "Content-Type": "application/x-www-form-urlencoded", "User-Agent": USER_AGENT},
        )
        with urllib.request.urlopen(req, timeout=20) as r:
            d = json.loads(r.read().decode())
        return d["access_token"], int(d.get("expires_in", 3600))

    def huvud(self):
        with self._las:
            if self._token is None or time.time() > self._giltig_till - 60:
                try:
                    self._token, livstid = self._hamta()
                except Exception as e:  # inget om nyckeln i felet
                    raise Fel(502, f"kunde inte hämta token ({type(e).__name__})")
                self._giltig_till = time.time() + livstid
            return {"Authorization": "Bearer " + self._token}

    def finns(self):
        return self._token is not None and time.time() < self._giltig_till


def bbox3857(z, x, y):
    n = 1 << z
    size = 2 * HALV / n
    minx = -HALV + x * size
    maxy = HALV - y * size
    return f"{minx:.3f},{maxy - size:.3f},{minx + size:.3f},{maxy:.3f}"


def uppstrom(path, idag=None):
    """Översätter appens väg till Lantmäteriets adress. Kastar Fel för allt som inte är tillåtet."""
    m = VAG.match(path)
    if not m:
        raise Fel(404, "okänd väg")
    if m.group(1):
        lager, z, x, y = m.group(1), int(m.group(2)), int(m.group(3)), int(m.group(4))
        if (idag or datetime.date.today()) > TOPOWEBB_SISTA_DAG:
            raise Fel(410, "Topografisk webbkarta Visning, översiktlig stängdes 2026-12-31")
        if z > 15:
            raise Fel(404, "zoom över 15 finns inte")
        typ = "image/png"
        url = WMTS.format(lager=lager, z=z, x=x, y=y)
    else:
        kod, z, x, y = m.group(5), int(m.group(6)), int(m.group(7)), int(m.group(8))
        if not HIST_KOD.match(kod):
            raise Fel(404, "okänt årtal")
        if z > 18:
            raise Fel(404, "zoom över 18 tillåts inte")
        typ = "image/jpeg"
        q = {"service": "WMS", "version": "1.1.1", "request": "GetMap", "layers": kod, "styles": "", "srs": "EPSG:3857",
             "bbox": bbox3857(z, x, y), "width": "256", "height": "256", "format": "image/jpeg"}
        url = WMS_HIST + "?" + urllib.parse.urlencode(q)
    if x >= (1 << z) or y >= (1 << z):
        raise Fel(404, "rutan finns inte")
    return url, typ


def hamta_http(url, huvud):
    req = urllib.request.Request(url, headers={**huvud, "User-Agent": USER_AGENT})
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return r.status, r.headers.get("Content-Type", ""), r.read(4 * 1024 * 1024 + 1)
    except urllib.error.HTTPError as e:
        return e.code, e.headers.get("Content-Type", ""), b""


class Proxy:
    def __init__(self, token, cache_dir=None, cache_dygn=7, hamta=hamta_http, idag=None):
        self.token = token
        self.cache_dir = cache_dir
        self.cache_s = cache_dygn * 86400
        self.hamta = hamta
        self.idag = idag

    def _cachefil(self, path):
        return os.path.join(self.cache_dir, hashlib.sha256(path.encode()).hexdigest()) if self.cache_dir else None

    def ruta(self, path):
        url, typ = uppstrom(path, self.idag() if self.idag else None)
        fil = self._cachefil(path)
        if fil and os.path.exists(fil) and time.time() - os.path.getmtime(fil) < self.cache_s:
            with open(fil, "rb") as f:
                return typ, f.read(), "träff"
        status, ctyp, data = self.hamta(url, self.token.huvud())
        if status == 401:
            # Token kan ha återkallats: förnya en gång.
            self.token._token = None
            status, ctyp, data = self.hamta(url, self.token.huvud())
        if status != 200:
            raise Fel(502 if status >= 500 or status in (401, 403) else status, f"Lantmäteriet svarade {status}")
        if not ctyp.startswith("image/") or len(data) > 4 * 1024 * 1024:
            raise Fel(502, "Lantmäteriet svarade inte med en bild")
        if fil:
            self._spara(fil, data)
        return ctyp.split(";")[0], data, "miss"

    def _spara(self, fil, data):
        """Skriver rutan till cachen via en egen temporärfil per anrop, så att samtidiga missar för
        samma ruta inte skriver i samma fil. Fel i cachen stoppar aldrig svaret: rutan skickas ändå."""
        tmp = None
        try:
            os.makedirs(self.cache_dir, exist_ok=True)
            fd, tmp = tempfile.mkstemp(dir=self.cache_dir, prefix=os.path.basename(fil) + ".", suffix=".tmp")
            with os.fdopen(fd, "wb") as f:
                f.write(data)
            os.replace(tmp, fil)
            tmp = None
        except OSError as e:
            sys.stderr.write("cache: kunde inte spara rutan (%s)\n" % type(e).__name__)
        finally:
            if tmp is not None:
                try:
                    os.remove(tmp)
                except OSError:
                    pass


def gor_handler(proxy):
    class H(BaseHTTPRequestHandler):
        server_version = "kartproxy"
        sys_version = ""

        def _svara(self, status, typ, data, extra=None):
            self.send_response(status)
            self.send_header("Content-Type", typ)
            self.send_header("Content-Length", str(len(data)))
            for k, v in (extra or {}).items():
                self.send_header(k, v)
            self.end_headers()
            if self.command != "HEAD":
                self.wfile.write(data)

        def do_GET(self):
            path = urllib.parse.urlsplit(self.path).path
            if path == "/halsa":
                self._svara(200, "application/json", json.dumps({"ok": True, "token": proxy.token.finns()}).encode())
                return
            try:
                typ, data, cache = proxy.ruta(path)
                self._svara(200, typ, data, {"Cache-Control": "max-age=86400", "X-Kartproxy-Cache": cache})
            except Fel as e:
                self._svara(e.status, "text/plain; charset=utf-8", e.text.encode())
            except Exception as e:  # noqa: BLE001 - varje anrop ska få ett svar, utan detaljer som kan läcka
                sys.stderr.write("fel: %s\n" % type(e).__name__)
                self._svara(502, "text/plain; charset=utf-8", "Proxyn kunde inte hämta rutan".encode())

        do_HEAD = do_GET

        def log_message(self, fmt, *args):
            # Bara väg och status. Inga huvuden, alltså aldrig token.
            sys.stderr.write("%s %s\n" % (self.log_date_time_string(), fmt % args))

    return H


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--adress", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=8787)
    ap.add_argument("--cache", default=os.path.expanduser("~/.cache/pundaren-kartproxy"))
    ap.add_argument("--cache-dygn", type=int, default=7)
    a = ap.parse_args()
    proxy = Proxy(Token(os.environ.get("LANTMATERIET_API_KEY")), a.cache, a.cache_dygn)
    srv = ThreadingHTTPServer((a.adress, a.port), gor_handler(proxy))
    print(f"kartproxy lyssnar på http://{a.adress}:{a.port} (cache {a.cache}). Nyckeln skrivs aldrig ut.", file=sys.stderr)
    srv.serve_forever()


if __name__ == "__main__":
    main()
