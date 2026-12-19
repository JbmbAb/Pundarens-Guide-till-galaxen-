#!/usr/bin/env python3
"""Kartproxy för Pundarens Guide: håller nycklar och databasuppgifter på ägarens dator (t.ex. Mimer),
så att varken API-nycklar, tokens eller databaslösenord någonsin finns i APK:n.

Appen ber om vanliga XYZ-rutor:
    /lm/topowebb/{z}/{x}/{y}.png            Topografisk webbkarta (WMTS, EPSG:3857), CC0 t.o.m. 2026-12-31
    /lm/topowebb_nedtonad/{z}/{x}/{y}.png   samma, nedtonad
    /lm/historiska/{kod}/{z}/{x}/{y}.jpg    Historiska ortofoton (WMS GetMap per ruta), CC0
    /halsa                                  ok/inte ok, utan hemligheter

Mapillary (gatubilder, CC BY-SA 4.0), bara om MAPILLARY_TOKEN är satt:
    /mly/tiles/{z}/{x}/{y}.mvt              täckningsrutor (vektor, z 0–14), mellanlagras inte på disk
    /mly/nara?lat=..&lon=..                 närmaste bild inom ca 60 m, eller {"bild": null}
    /mly/bild/{id}                          en bild: plats, datum, fotograf, sekvens (JSON)
    /mly/bild/{id}.jpg                      bilden, 1024 px bred
    /mly/sekvens/{id}                       bildernas id i sekvensens ordning (för nästa/föregående)
Mapillarys token skickas bara till Mapillary och syns aldrig i svar, logg eller fil.

Lokal PostGIS (vektorrutor MVT), bara om POSTGIS_DSN är satt (kräver psycopg eller psycopg2):
    /postgis/lager                                       listar geometritabeller från geometry_columns
    /postgis/tiles/{schema}.{tabell}/{z}/{x}/{y}.mvt     vektorruta (ST_AsMVT/ST_AsMVTGeom, 204 om tom)
POSTGIS_DSN och databasuppgifter syns aldrig i svar, logg, felmeddelanden eller fil.

Proxyn byter nyckel + hemlighet (miljövariabeln LANTMATERIET_API_KEY, "nyckel hemlighet") mot en
OAuth2-token hos Lantmäteriet (client_credentials, giltig 1 h) och förnyar den själv. Varken nyckel
eller token skrivs till logg, svar eller fil. Utan POSTGIS_DSN används bara standardbiblioteket.

Lyssnar som standard bara på 127.0.0.1. Appen godtar bara https, så exponera proxyn i ditt tailnet
med Tailscale Serve (HTTPS med ts.net-certifikat), se README.md. Rutorna cachas på disk (standard 7 dygn).
"""
import argparse
import base64
import datetime
import gzip
import hashlib
import json
import math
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


MLY_TILES = "https://tiles.mapillary.com/maps/vtp/mly1_public/2/{z}/{x}/{y}"
MLY_GRAPH = "https://graph.mapillary.com"
MLY_FALT = "id,captured_at,creator,sequence,geometry,compass_angle,thumb_1024_url"
MLY_ID = re.compile(r"^[0-9]{1,20}$")
MLY_SEKVENS = re.compile(r"^[A-Za-z0-9_-]{1,64}$")
MLY_RUTA = re.compile(r"^/mly/tiles/(\d{1,2})/(\d{1,7})/(\d{1,7})\.mvt$")
MLY_RADIE_M = 60


def avstand_m(lat1, lon1, lat2, lon2):
    r = 6371008.8
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp, dl = p2 - p1, math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(math.sqrt(a))


def hamta_mly(url, huvud, maxbyte=4 * 1024 * 1024):
    """Hämtar från Mapillary. Inget om adressen (som kan bära token) hamnar i fel eller logg."""
    req = urllib.request.Request(url, headers={**huvud, "User-Agent": USER_AGENT, "Accept-Encoding": "gzip"})
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            data = r.read(maxbyte + 1)
            if r.headers.get("Content-Encoding", "") == "gzip" or data[:2] == b"\x1f\x8b":
                data = gzip.decompress(data)
            return r.status, r.headers.get("Content-Type", ""), data
    except urllib.error.HTTPError as e:
        return e.code, e.headers.get("Content-Type", ""), b""


class Mapillary:
    """Mapillarys täckningsrutor och Graph API bakom proxyn. Token finns bara här och i utgående anrop."""

    def __init__(self, token, hamta=hamta_mly):
        if not token or len(token) < 20 or any(c.isspace() for c in token):
            raise SystemExit("MAPILLARY_TOKEN har fel form. Värdet skrivs inte ut.")
        self._token = token
        self.hamta = hamta

    def _graph(self, vag, q):
        url = MLY_GRAPH + vag + ("?" + urllib.parse.urlencode(q) if q else "")
        status, ctyp, data = self.hamta(url, {"Authorization": "OAuth " + self._token})
        if status == 429:
            raise Fel(503, "Mapillary begränsar anropen just nu")
        if status != 200:
            raise Fel(502 if status >= 500 or status in (401, 403) else 404, f"Mapillary svarade {status}")
        try:
            return json.loads(data.decode("utf-8"))
        except ValueError:
            raise Fel(502, "Mapillary svarade inte med JSON")

    @staticmethod
    def _bild(d):
        try:
            lon, lat = d["geometry"]["coordinates"][:2]
            ms = int(d["captured_at"])
        except (KeyError, TypeError, ValueError):
            return None
        bid = str(d.get("id", ""))
        if not MLY_ID.match(bid):
            return None
        tagen = datetime.datetime.fromtimestamp(ms / 1000, datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        seq = d.get("sequence")
        seq = seq.get("id") if isinstance(seq, dict) else seq
        return {
            "id": bid, "lat": float(lat), "lon": float(lon), "tagen": tagen,
            "fotograf": ((d.get("creator") or {}).get("username") or "okänd fotograf"),
            "sekvens": str(seq) if seq else None,
            "kompass": d.get("compass_angle"),
            "sida": "https://www.mapillary.com/app/?pKey=" + bid,
            "licens": "CC BY-SA 4.0",
        }

    def ruta(self, path):
        m = MLY_RUTA.match(path)
        if not m:
            raise Fel(404, "okänd väg")
        z, x, y = int(m.group(1)), int(m.group(2)), int(m.group(3))
        if z > 14 or x >= (1 << z) or y >= (1 << z):
            raise Fel(404, "rutan finns inte")
        url = MLY_TILES.format(z=z, x=x, y=y) + "?" + urllib.parse.urlencode({"access_token": self._token})
        status, ctyp, data = self.hamta(url, {})
        if status == 429:
            raise Fel(503, "Mapillary begränsar anropen just nu")
        if status != 200:
            raise Fel(502 if status >= 500 or status in (401, 403) else 404, f"Mapillary svarade {status}")
        return "application/vnd.mapbox-vector-tile", data

    def nara(self, lat, lon):
        if not (-85 < lat < 85 and -180 <= lon <= 180):
            raise Fel(400, "ogiltig plats")
        dlat = MLY_RADIE_M / 111320.0
        dlon = dlat / max(0.01, math.cos(math.radians(lat)))
        bbox = f"{lon - dlon:.6f},{lat - dlat:.6f},{lon + dlon:.6f},{lat + dlat:.6f}"
        d = self._graph("/images", {"fields": MLY_FALT, "bbox": bbox, "limit": 500})
        bilder = [b for b in (self._bild(x) for x in d.get("data", [])) if b]
        bilder = [b for b in bilder if avstand_m(lat, lon, b["lat"], b["lon"]) <= MLY_RADIE_M]
        if not bilder:
            return {"bild": None}
        return {"bild": min(bilder, key=lambda b: avstand_m(lat, lon, b["lat"], b["lon"]))}

    def bild(self, bid):
        if not MLY_ID.match(bid):
            raise Fel(404, "ogiltigt id")
        b = self._bild(self._graph("/" + bid, {"fields": MLY_FALT}))
        if not b:
            raise Fel(502, "Mapillary gav ofullständig bild")
        return b

    def bildfil(self, bid):
        if not MLY_ID.match(bid):
            raise Fel(404, "ogiltigt id")
        d = self._graph("/" + bid, {"fields": "thumb_1024_url"})
        url = d.get("thumb_1024_url") or ""
        if not url.startswith("https://"):
            raise Fel(502, "bilden saknar adress")
        status, ctyp, data = self.hamta(url, {})
        if status != 200 or not ctyp.startswith("image/") or len(data) > 4 * 1024 * 1024:
            raise Fel(502, "bilden kunde inte hämtas")
        return ctyp.split(";")[0], data

    def sekvens(self, sid):
        if not MLY_SEKVENS.match(sid):
            raise Fel(404, "ogiltig sekvens")
        d = self._graph("/image_ids", {"sequence_id": sid})
        ids = [str(x.get("id")) for x in d.get("data", []) if MLY_ID.match(str(x.get("id", "")))]
        return {"sekvens": sid, "bilder": ids}


PG_NAMN = re.compile(r"^[A-Za-z_][A-Za-z0-9_]{0,62}$")
PG_RUTA = re.compile(r"^/postgis/tiles/([A-Za-z_][A-Za-z0-9_]{0,62})\.([A-Za-z_][A-Za-z0-9_]{0,62})/(\d{1,2})/(\d{1,7})/(\d{1,7})\.mvt$")
PG_MAX_ZOOM = 22
PG_MAX_OBJEKT = 50000
PG_SYSTEMSCHEMAN = {"pg_catalog", "information_schema"}


def _citera_pg(namn):
    if not PG_NAMN.match(namn):
        raise Fel(400, "ogiltigt lagernamn")
    return '"' + namn.replace('"', '""') + '"'


def _anslut_postgis(dsn):
    try:
        import psycopg  # type: ignore[import-not-found]
        conn = psycopg.connect(dsn, connect_timeout=10, autocommit=True, options="-c default_transaction_read_only=on")
        return conn
    except ImportError:
        pass
    try:
        import psycopg2  # type: ignore[import-not-found]
        conn = psycopg2.connect(dsn, connect_timeout=10, options="-c default_transaction_read_only=on")
        conn.autocommit = True
        return conn
    except ImportError:
        raise Fel(503, "PostGIS kräver psycopg eller psycopg2 i Python-miljön")


class Postgis:
    """Lokal PostGIS bakom proxyn: listar geometry_columns och levererar MVT-vektorrutor.
    DSN och databasuppgifter lämnar aldrig objektet och syns aldrig i svar, fel eller logg."""

    def __init__(self, dsn, anslut=None, katalog_ttl=60.0):
        s = (dsn or "").strip()
        if not s or not (s.startswith("postgresql://") or s.startswith("postgres://") or ("host=" in s and "dbname=" in s)):
            raise SystemExit("POSTGIS_DSN har fel form (väntar postgresql://... eller nyckel=värde). Värdet skrivs inte ut.")
        self._dsn = s
        self._anslut = anslut or _anslut_postgis
        self._katalog_ttl = float(katalog_ttl)
        self._las = threading.Lock()
        self._conn = None
        self._vitlista = {}
        self._vitlista_tid = 0.0

    def _stang(self):
        if self._conn is not None:
            try:
                self._conn.close()
            except Exception:  # noqa: BLE001
                pass
            self._conn = None

    def _kor_fraga(self, sql, params=()):
        with self._las:
            for forsok in range(2):
                try:
                    if self._conn is None:
                        self._conn = self._anslut(self._dsn)
                    with self._conn.cursor() as cur:
                        cur.execute(sql, params)
                        return cur.fetchall()
                except Fel:
                    raise
                except Exception as e:  # noqa: BLE001 - aldrig DSN eller SQL i felet
                    self._stang()
                    if forsok == 1:
                        raise Fel(502, f"PostGIS svarade med fel ({type(e).__name__})")
        return []

    def _uppdatera_vitlista(self):
        rader = self._kor_fraga(
            "SELECT f_table_schema, f_table_name, f_geometry_column, srid, type "
            "FROM geometry_columns "
            "WHERE f_table_schema NOT IN ('pg_catalog', 'information_schema') "
            "AND f_table_name <> 'spatial_ref_sys' "
            "ORDER BY f_table_schema, f_table_name, f_geometry_column"
        )
        ny = {}
        for rad in rader:
            if len(rad) < 5:
                continue
            schema, tabell, geom, srid, typ = str(rad[0]), str(rad[1]), str(rad[2]), int(rad[3] or 0), str(rad[4] or "GEOMETRY")
            if schema in PG_SYSTEMSCHEMAN or tabell == "spatial_ref_sys":
                continue
            if not (PG_NAMN.match(schema) and PG_NAMN.match(tabell) and PG_NAMN.match(geom)):
                continue
            nyckel = (schema, tabell)
            if nyckel in ny:
                continue
            lid = f"{schema}.{tabell}"
            ny[nyckel] = {
                "id": lid,
                "schema": schema,
                "tabell": tabell,
                "geometri": geom,
                "srid": srid,
                "typ": typ,
                "rutor": f"/postgis/tiles/{lid}/{{z}}/{{x}}/{{y}}.mvt",
            }
        self._vitlista = ny
        self._vitlista_tid = time.time()
        return ny

    def lager(self, tvinga=False):
        if tvinga or not self._vitlista or time.time() - self._vitlista_tid > self._katalog_ttl:
            self._uppdatera_vitlista()
        return list(self._vitlista.values())

    def ruta(self, path):
        m = PG_RUTA.match(path)
        if not m:
            raise Fel(404, "okänd väg")
        schema, tabell = m.group(1), m.group(2)
        z, x, y = int(m.group(3)), int(m.group(4)), int(m.group(5))
        if z > PG_MAX_ZOOM or x >= (1 << z) or y >= (1 << z):
            raise Fel(404, "rutan finns inte")
        if time.time() - self._vitlista_tid > self._katalog_ttl or ((schema, tabell) not in self._vitlista and time.time() - self._vitlista_tid > 5.0):
            self._uppdatera_vitlista()
        info = self._vitlista.get((schema, tabell))
        if info is None:
            raise Fel(404, "okänt PostGIS-lager")
        q_schema = _citera_pg(info["schema"])
        q_tabell = _citera_pg(info["tabell"])
        q_geom = _citera_pg(info["geometri"])
        srid = int(info["srid"])
        if srid > 0:
            sql = (
                "WITH bounds AS (SELECT ST_TileEnvelope(%s, %s, %s) AS geom), "
                "mvtgeom AS ("
                f"SELECT ST_AsMVTGeom(ST_Transform(t.{q_geom}, 3857), bounds.geom, 4096, 64, true) AS geom "
                f"FROM {q_schema}.{q_tabell} t, bounds "
                f"WHERE t.{q_geom} IS NOT NULL AND ST_Intersects(t.{q_geom}, ST_Transform(bounds.geom, %s)) "
                f"LIMIT {PG_MAX_OBJEKT}"
                ") "
                "SELECT ST_AsMVT(mvtgeom.*, %s, 4096, 'geom') FROM mvtgeom WHERE geom IS NOT NULL"
            )
            rader = self._kor_fraga(sql, (z, x, y, srid, info["id"]))
        else:
            sql = (
                "WITH bounds AS (SELECT ST_TileEnvelope(%s, %s, %s) AS geom), "
                "mvtgeom AS ("
                f"SELECT ST_AsMVTGeom(ST_Transform(t.{q_geom}, 3857), bounds.geom, 4096, 64, true) AS geom "
                f"FROM {q_schema}.{q_tabell} t, bounds "
                f"WHERE t.{q_geom} IS NOT NULL AND ST_SRID(t.{q_geom}) > 0 "
                f"AND ST_Intersects(ST_Transform(t.{q_geom}, 3857), bounds.geom) "
                f"LIMIT {PG_MAX_OBJEKT}"
                ") "
                "SELECT ST_AsMVT(mvtgeom.*, %s, 4096, 'geom') FROM mvtgeom WHERE geom IS NOT NULL"
            )
            rader = self._kor_fraga(sql, (z, x, y, info["id"]))
        if not rader or rader[0][0] is None:
            return b""
        data = bytes(rader[0][0])
        return data


class Proxy:
    def __init__(self, token=None, cache_dir=None, cache_dygn=7, hamta=hamta_http, idag=None, mapillary=None, postgis=None):
        self.token = token
        self.mapillary = mapillary
        self.postgis = postgis
        self.cache_dir = cache_dir
        self.cache_s = cache_dygn * 86400
        self.hamta = hamta
        self.idag = idag

    def _cachefil(self, path):
        return os.path.join(self.cache_dir, hashlib.sha256(path.encode()).hexdigest()) if self.cache_dir else None

    def ruta(self, path):
        if self.token is None:
            raise Fel(503, "Lantmäteriet är inte inställt i proxyn (LANTMATERIET_API_KEY saknas)")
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
            if typ is not None:
                self.send_header("Content-Type", typ)
            self.send_header("Content-Length", str(len(data)))
            for k, v in (extra or {}).items():
                self.send_header(k, v)
            self.end_headers()
            if self.command != "HEAD" and data:
                self.wfile.write(data)

        def do_GET(self):
            path = urllib.parse.urlsplit(self.path).path
            if path == "/halsa":
                self._svara(200, "application/json", json.dumps({
                    "ok": True,
                    "token": bool(proxy.token and proxy.token.finns()),
                    "mapillary": proxy.mapillary is not None,
                    "postgis": proxy.postgis is not None,
                }).encode())
                return
            if path.startswith("/mly/"):
                self._mly(path)
                return
            if path.startswith("/postgis/"):
                self._postgis(path)
                return
            try:
                typ, data, cache = proxy.ruta(path)
                self._svara(200, typ, data, {"Cache-Control": "max-age=86400", "X-Kartproxy-Cache": cache})
            except Fel as e:
                self._svara(e.status, "text/plain; charset=utf-8", e.text.encode())
            except Exception as e:  # noqa: BLE001 - varje anrop ska få ett svar, utan detaljer som kan läcka
                sys.stderr.write("fel: %s\n" % type(e).__name__)
                self._svara(502, "text/plain; charset=utf-8", "Proxyn kunde inte hämta rutan".encode())

        def _mly(self, path):
            mly = proxy.mapillary
            try:
                if mly is None:
                    raise Fel(503, "Mapillary är inte inställt i proxyn (MAPILLARY_TOKEN saknas)")
                if path.startswith("/mly/tiles/"):
                    typ, data = mly.ruta(path)
                    extra = {"Cache-Control": "max-age=3600"}
                    if "gzip" in (self.headers.get("Accept-Encoding") or ""):
                        data = gzip.compress(data, 6)
                        extra["Content-Encoding"] = "gzip"
                    self._svara(200, typ, data, extra)
                    return
                if path == "/mly/nara":
                    q = urllib.parse.parse_qs(urllib.parse.urlsplit(self.path).query)
                    try:
                        lat, lon = float(q["lat"][0]), float(q["lon"][0])
                    except (KeyError, ValueError, IndexError):
                        raise Fel(400, "lat och lon krävs")
                    svar = mly.nara(lat, lon)
                else:
                    m = re.match(r"^/mly/(bild|sekvens)/([A-Za-z0-9_-]{1,64})(\.jpg)?$", path)
                    if not m:
                        raise Fel(404, "okänd väg")
                    if m.group(1) == "bild" and m.group(3):
                        typ, data = mly.bildfil(m.group(2))
                        self._svara(200, typ, data, {"Cache-Control": "max-age=3600"})
                        return
                    if m.group(3):
                        raise Fel(404, "okänd väg")
                    svar = mly.bild(m.group(2)) if m.group(1) == "bild" else mly.sekvens(m.group(2))
                self._svara(200, "application/json; charset=utf-8", json.dumps(svar, ensure_ascii=False).encode(), {"Cache-Control": "no-store"})
            except Fel as e:
                self._svara(e.status, "text/plain; charset=utf-8", e.text.encode())
            except Exception as e:  # noqa: BLE001
                sys.stderr.write("fel: %s\n" % type(e).__name__)
                self._svara(502, "text/plain; charset=utf-8", "Proxyn kunde inte hämta från Mapillary".encode())

        def _postgis(self, path):
            pg = proxy.postgis
            try:
                if pg is None:
                    raise Fel(503, "PostGIS är inte inställt i proxyn (POSTGIS_DSN saknas)")
                if path == "/postgis/lager":
                    svar = {"lager": pg.lager(tvinga=True)}
                    self._svara(200, "application/json; charset=utf-8", json.dumps(svar, ensure_ascii=False).encode(), {"Cache-Control": "no-store"})
                    return
                if path.startswith("/postgis/tiles/"):
                    data = pg.ruta(path)
                    if not data:
                        self._svara(204, None, b"", {"Cache-Control": "max-age=300"})
                        return
                    extra = {"Cache-Control": "max-age=300"}
                    if "gzip" in (self.headers.get("Accept-Encoding") or ""):
                        data = gzip.compress(data, 6)
                        extra["Content-Encoding"] = "gzip"
                    self._svara(200, "application/vnd.mapbox-vector-tile", data, extra)
                    return
                raise Fel(404, "okänd väg")
            except Fel as e:
                self._svara(e.status, "text/plain; charset=utf-8", e.text.encode())
            except Exception as e:  # noqa: BLE001
                sys.stderr.write("fel: %s\n" % type(e).__name__)
                self._svara(502, "text/plain; charset=utf-8", "Proxyn kunde inte hämta från PostGIS".encode())

        do_HEAD = do_GET

        def log_message(self, fmt, *args):
            # Bara väg och status. Inga huvuden, alltså aldrig token eller DSN.
            # Frågedelen (t.ex. var användaren tryckte på kartan) skrivs inte ut.
            args = tuple(re.sub(r"\?[^ \"]*", "?…", a) if isinstance(a, str) else a for a in args)
            sys.stderr.write("%s %s\n" % (self.log_date_time_string(), fmt % args))

    return H


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--adress", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=8787)
    ap.add_argument("--cache", default=os.path.expanduser("~/.cache/pundaren-kartproxy"))
    ap.add_argument("--cache-dygn", type=int, default=7)
    a = ap.parse_args()
    lm_nyckel = os.environ.get("LANTMATERIET_API_KEY")
    mly_token = os.environ.get("MAPILLARY_TOKEN")
    pg_dsn = os.environ.get("POSTGIS_DSN")
    if not (lm_nyckel or mly_token or pg_dsn):
        raise SystemExit("Minst en av LANTMATERIET_API_KEY, MAPILLARY_TOKEN eller POSTGIS_DSN måste vara satt.")
    token = Token(lm_nyckel) if lm_nyckel else None
    mly = Mapillary(mly_token) if mly_token else None
    pg = Postgis(pg_dsn) if pg_dsn else None
    proxy = Proxy(token, a.cache, a.cache_dygn, mapillary=mly, postgis=pg)
    if token is None:
        print("LANTMATERIET_API_KEY saknas: Lantmäteri-vägarna svarar 503.", file=sys.stderr)
    if mly is None:
        print("MAPILLARY_TOKEN saknas: Mapillary-vägarna svarar 503.", file=sys.stderr)
    if pg is None:
        print("POSTGIS_DSN saknas: PostGIS-vägarna svarar 503.", file=sys.stderr)
    srv = ThreadingHTTPServer((a.adress, a.port), gor_handler(proxy))
    print(f"kartproxy lyssnar på http://{a.adress}:{a.port} (cache {a.cache}). Hemligheter skrivs aldrig ut.", file=sys.stderr)
    srv.serve_forever()


if __name__ == "__main__":
    main()
