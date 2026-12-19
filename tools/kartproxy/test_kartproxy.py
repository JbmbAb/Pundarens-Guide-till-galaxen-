"""Tester för kartproxyn utan nät: python3 -m unittest tools/kartproxy/test_kartproxy.py"""
import datetime
import json
import os
import sys
import tempfile
import threading
import unittest
import urllib.error
import urllib.parse
import urllib.request

sys.path.insert(0, os.path.dirname(__file__))
import kartproxy as kp  # noqa: E402

HEMLIG_TOKEN = "tok-HEMLIG-123"


def falsk_token():
    return kp.Token("nyckelABC hemlighetXYZ", hamta=lambda: (HEMLIG_TOKEN, 3600))


class Uppstrom:
    def __init__(self):
        self.anrop = []

    def __call__(self, url, huvud):
        self.anrop.append((url, huvud))
        if "historiska" in url:
            return 200, "image/jpeg", b"\xff\xd8jpeg"
        return 200, "image/png", b"\x89PNGbild"


class Test(unittest.TestCase):
    def test_vagar_oversatts_och_valideras(self):
        url, typ = kp.uppstrom("/lm/topowebb/14/8857/4654.png", datetime.date(2026, 12, 1))
        self.assertEqual(url, "https://maps.lantmateriet.se/open/topowebb-ccby/v1/wmts/1.0.0/topowebb/default/3857/14/4654/8857.png")
        self.assertEqual(typ, "image/png")
        url, typ = kp.uppstrom("/lm/historiska/OI.Histortho_60/14/8857/4654.jpg")
        self.assertTrue(url.startswith(kp.WMS_HIST + "?"))
        self.assertIn("layers=OI.Histortho_60", url)
        self.assertIn("srs=EPSG%3A3857", url)
        for dålig in ["/lm/topowebb/16/1/1.png", "/lm/historiska/OI.Annat/1/0/0.jpg", "/lm/topowebb/1/5/0.png",
                      "/lm/../etc/passwd", "/lm/historiska/OI.Histortho_60/1/0/0.png", "/annat"]:
            with self.assertRaises(kp.Fel, msg=dålig):
                kp.uppstrom(dålig, datetime.date(2026, 12, 1))

    def test_terrangkartan_stangs_efter_2026_12_31(self):
        with self.assertRaises(kp.Fel) as e:
            kp.uppstrom("/lm/topowebb/1/0/0.png", datetime.date(2027, 1, 1))
        self.assertEqual(e.exception.status, 410)
        kp.uppstrom("/lm/historiska/OI.Histortho_75/1/0/0.jpg", datetime.date(2027, 1, 1))

    def test_bbox(self):
        self.assertEqual(kp.bbox3857(0, 0, 0), "-20037508.343,-20037508.343,20037508.343,20037508.343")

    def test_token_och_nyckel_lamnar_aldrig_proxyn(self):
        upp = Uppstrom()
        with tempfile.TemporaryDirectory() as d:
            proxy = kp.Proxy(falsk_token(), cache_dir=d, hamta=upp, idag=lambda: datetime.date(2026, 12, 1))
            srv = kp.ThreadingHTTPServer(("127.0.0.1", 0), kp.gor_handler(proxy))
            threading.Thread(target=srv.serve_forever, daemon=True).start()
            bas = f"http://127.0.0.1:{srv.server_address[1]}"
            try:
                for vag in ["/lm/topowebb/14/8857/4654.png", "/lm/topowebb/14/8857/4654.png", "/lm/historiska/OI.Histortho_bw_2002/15/17714/9308.jpg", "/halsa"]:
                    with urllib.request.urlopen(bas + vag) as r:
                        kropp = r.read()
                        huvud = str(r.headers)
                    for hemligt in [HEMLIG_TOKEN, "nyckelABC", "hemlighetXYZ"]:
                        self.assertNotIn(hemligt.encode(), kropp)
                        self.assertNotIn(hemligt, huvud)
                with self.assertRaises(urllib.error.HTTPError) as e:
                    urllib.request.urlopen(bas + "/lm/topowebb/99/0/0.png")
                self.assertEqual(e.exception.code, 404)
            finally:
                srv.shutdown()
            # Andra anropet för samma ruta kom ur cachen.
            self.assertEqual(len(upp.anrop), 2)
            self.assertEqual(upp.anrop[0][1], {"Authorization": "Bearer " + HEMLIG_TOKEN})

    def test_fel_nyckelform_stoppar_utan_att_visa_vardet(self):
        with self.assertRaises(SystemExit) as e:
            kp.Token("bara-en-del")
        self.assertNotIn("bara-en-del", str(e.exception))

    def test_samtidiga_missar_for_samma_ruta_lyckas_bada(self):
        # Två anrop för samma ocachade ruta hämtar samtidigt och skriver till cachen samtidigt.
        sparr = threading.Barrier(2)

        def hamta(url, huvud):
            sparr.wait(timeout=5)
            return 200, "image/png", b"\x89PNGbild"

        with tempfile.TemporaryDirectory() as d:
            proxy = kp.Proxy(falsk_token(), cache_dir=d, hamta=hamta, idag=lambda: datetime.date(2026, 12, 1))
            svar, fel = [], []

            def kor():
                try:
                    svar.append(proxy.ruta("/lm/topowebb/14/8857/4654.png"))
                except Exception as e:  # noqa: BLE001
                    fel.append(e)

            tradar = [threading.Thread(target=kor) for _ in range(2)]
            for t in tradar:
                t.start()
            for t in tradar:
                t.join(10)
            self.assertEqual(fel, [])
            self.assertEqual([s[1] for s in svar], [b"\x89PNGbild"] * 2)
            filer = os.listdir(d)
            self.assertEqual(len(filer), 1, filer)
            self.assertFalse(any(f.endswith(".tmp") for f in filer))

    def test_cachefel_stoppar_inte_svaret(self):
        with tempfile.TemporaryDirectory() as d:
            inte_mapp = os.path.join(d, "fil")
            open(inte_mapp, "w").close()
            proxy = kp.Proxy(falsk_token(), cache_dir=inte_mapp, hamta=Uppstrom(), idag=lambda: datetime.date(2026, 12, 1))
            typ, data, cache = proxy.ruta("/lm/topowebb/14/8857/4654.png")
            self.assertEqual((typ, data, cache), ("image/png", b"\x89PNGbild", "miss"))


MLY_TOKEN = "MLY|1234567890|hemligmapillarytoken"


class FalskMapillary:
    """Svarar som Mapillary: Graph API och rutor. Sparar anropen för att kontrollera var token hamnar."""

    def __init__(self):
        self.anrop = []

    def __call__(self, url, huvud):
        self.anrop.append((url, dict(huvud)))
        u = urllib.parse.urlsplit(url)
        q = urllib.parse.parse_qs(u.query)
        if u.netloc == "tiles.mapillary.com":
            return 200, "application/x-protobuf", b"\x1a\x05mvt!!"
        if u.netloc == "bilder.example":
            return 200, "image/jpeg", b"\xff\xd8jpeg"
        if u.path == "/images":
            nara = {"id": "111", "captured_at": 1722334892000, "creator": {"username": "fotografA"}, "sequence": "SEQ1",
                    "geometry": {"type": "Point", "coordinates": [14.6150, 61.1201]}, "compass_angle": 90.0}
            langre = dict(nara, id="222", geometry={"type": "Point", "coordinates": [14.6150, 61.1204]})
            utanfor = dict(nara, id="333", geometry={"type": "Point", "coordinates": [14.6170, 61.1200]})
            return 200, "application/json", json.dumps({"data": [langre, utanfor, nara]}).encode()
        if u.path == "/image_ids":
            return 200, "application/json", json.dumps({"data": [{"id": "100"}, {"id": "111"}, {"id": "222"}, {"id": "x;y"}]}).encode()
        if u.path == "/111":
            if q.get("fields") == ["thumb_1024_url"]:
                return 200, "application/json", json.dumps({"thumb_1024_url": "https://bilder.example/111.jpg", "id": "111"}).encode()
            return 200, "application/json", json.dumps({"id": "111", "captured_at": 1722334892000, "creator": {"username": "fotografA"},
                                                         "sequence": "SEQ1", "geometry": {"coordinates": [14.6150, 61.1201]}}).encode()
        return 404, "text/plain", b""


class TestMapillary(unittest.TestCase):
    def _server(self, mly):
        proxy = kp.Proxy(falsk_token(), cache_dir=None, hamta=Uppstrom(), idag=lambda: datetime.date(2026, 12, 1), mapillary=mly)
        srv = kp.ThreadingHTTPServer(("127.0.0.1", 0), kp.gor_handler(proxy))
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        return srv, f"http://127.0.0.1:{srv.server_address[1]}"

    def test_vagar_svar_och_att_token_aldrig_lamnar_proxyn(self):
        upp = FalskMapillary()
        srv, bas = self._server(kp.Mapillary(MLY_TOKEN, hamta=upp))
        try:
            svar = {}
            for vag in ["/mly/tiles/14/8857/4654.mvt", "/mly/nara?lat=61.1200&lon=14.6150", "/mly/bild/111", "/mly/bild/111.jpg", "/mly/sekvens/SEQ1", "/halsa"]:
                with urllib.request.urlopen(bas + vag) as r:
                    kropp, huvud = r.read(), str(r.headers)
                self.assertNotIn(MLY_TOKEN.encode(), kropp, vag)
                self.assertNotIn(MLY_TOKEN, huvud, vag)
                svar[vag] = (r.headers.get("Content-Type"), kropp)
        finally:
            srv.shutdown()
        self.assertEqual(svar["/mly/tiles/14/8857/4654.mvt"], ("application/vnd.mapbox-vector-tile", b"\x1a\x05mvt!!"))
        nara = json.loads(svar["/mly/nara?lat=61.1200&lon=14.6150"][1])["bild"]
        # Närmaste inom radien väljs, oavsett ordningen i svaret; den utanför 60 m tas aldrig.
        self.assertEqual(nara["id"], "111")
        self.assertEqual(nara["fotograf"], "fotografA")
        self.assertEqual(nara["tagen"], "2024-07-30T10:21:32Z")
        self.assertEqual(nara["licens"], "CC BY-SA 4.0")
        self.assertEqual(nara["sida"], "https://www.mapillary.com/app/?pKey=111")
        self.assertEqual(json.loads(svar["/mly/sekvens/SEQ1"][1]), {"sekvens": "SEQ1", "bilder": ["100", "111", "222"]})
        self.assertEqual(svar["/mly/bild/111.jpg"], ("image/jpeg", b"\xff\xd8jpeg"))
        self.assertTrue(json.loads(svar["/halsa"][1])["mapillary"])
        # Token går till Mapillary: i rutadressen (enda sättet för rutor) och som OAuth-huvud till Graph API.
        for url, huvud in upp.anrop:
            host = urllib.parse.urlsplit(url).netloc
            if host == "graph.mapillary.com":
                self.assertEqual(huvud.get("Authorization"), "OAuth " + MLY_TOKEN)
                self.assertNotIn("access_token", url)
            elif host == "tiles.mapillary.com":
                self.assertIn("access_token=", url)
            else:
                self.assertEqual(host, "bilder.example")
                self.assertNotIn("Authorization", huvud)
                self.assertNotIn("access_token", url)

    def test_utan_token_svarar_503_och_ogiltiga_vagar_404(self):
        srv, bas = self._server(None)
        try:
            with self.assertRaises(urllib.error.HTTPError) as e:
                urllib.request.urlopen(bas + "/mly/tiles/1/0/0.mvt")
            self.assertEqual(e.exception.code, 503)
        finally:
            srv.shutdown()
        srv, bas = self._server(kp.Mapillary(MLY_TOKEN, hamta=FalskMapillary()))
        try:
            for vag, kod in [("/mly/tiles/15/0/0.mvt", 404), ("/mly/tiles/2/4/0.mvt", 404), ("/mly/bild/abc", 404),
                             ("/mly/bild/1;rm", 404), ("/mly/nara?lat=x&lon=1", 400), ("/mly/nara?lat=89&lon=1", 400), ("/mly/annat", 404)]:
                with self.assertRaises(urllib.error.HTTPError, msg=vag) as e:
                    urllib.request.urlopen(bas + vag)
                self.assertEqual(e.exception.code, kod, vag)
        finally:
            srv.shutdown()

    def test_ingen_bild_i_narheten(self):
        mly = kp.Mapillary(MLY_TOKEN, hamta=lambda url, h: (200, "application/json", b'{"data": []}'))
        self.assertEqual(mly.nara(60.0, 0.0), {"bild": None})

    def test_fel_tokenform_stoppar_utan_att_visa_vardet(self):
        for dalig in ["", "kort", "MLY|med mellanslag|1234567890123"]:
            with self.assertRaises(SystemExit) as e:
                kp.Mapillary(dalig)
            if dalig:
                self.assertNotIn(dalig, str(e.exception))

    def test_loggen_visar_inte_var_anvandaren_tryckte(self):
        import io
        upp = FalskMapillary()
        srv, bas = self._server(kp.Mapillary(MLY_TOKEN, hamta=upp))
        gammal, sys.stderr = sys.stderr, io.StringIO()
        try:
            urllib.request.urlopen(bas + "/mly/nara?lat=61.1200&lon=14.6150").read()
            logg = sys.stderr.getvalue()
        finally:
            sys.stderr = gammal
            srv.shutdown()
        self.assertIn("/mly/nara?…", logg)
        self.assertNotIn("61.12", logg)
        self.assertNotIn(MLY_TOKEN, logg)


if __name__ == "__main__":
    unittest.main()


PG_HEMLIG_DSN = "postgresql://hemlig_user:SUPER_HEMLIGT_LOSEN@192.168.50.132:33297/kartdb"


class FalskCursor:
    def __init__(self, conn):
        self.conn = conn
        self._rader = []

    def __enter__(self):
        return self

    def __exit__(self, *args):
        return False

    def execute(self, sql, params=()):
        self.conn.fragor.append((sql, params))
        if "FROM geometry_columns" in sql:
            self._rader = list(self.conn.tabeller)
        elif "ST_AsMVT" in sql:
            z, x, y = params[0], params[1], params[2]
            self._rader = [(self.conn.rutor.get((z, x, y), b""),)]
        else:
            self._rader = []

    def fetchall(self):
        return self._rader


class FalskPgConn:
    def __init__(self, tabeller=None, rutor=None, fel=None):
        self.tabeller = tabeller if tabeller is not None else [
            ("public", "vagar", "geom", 3006, "MULTILINESTRING"),
            ("millbygard", "skiften", "wkb_geometry", 3006, "MULTIPOLYGON"),
            ("pg_catalog", "systemtabell", "geom", 4326, "POINT"),
            ("public", "spatial_ref_sys", "geom", 4326, "POINT"),
            ("public", "ond;DROP TABLE x", "geom", 4326, "POINT"),
        ]
        self.rutor = rutor if rutor is not None else {(14, 8857, 4654): b"\x1a\x05mvtpg"}
        self.fel = fel
        self.fragor = []

    def cursor(self):
        if self.fel:
            raise self.fel
        return FalskCursor(self)

    def close(self):
        pass


class TestPostgis(unittest.TestCase):
    def _server(self, pg=None, token=None):
        proxy = kp.Proxy(token if token is not None else falsk_token(), postgis=pg)
        srv = kp.ThreadingHTTPServer(("127.0.0.1", 0), kp.gor_handler(proxy))
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        return srv, f"http://127.0.0.1:{srv.server_address[1]}"

    def test_utan_dsn_svarar_503_och_halsa_visar_false(self):
        srv, bas = self._server(pg=None)
        try:
            with urllib.request.urlopen(bas + "/halsa") as r:
                halsa = json.loads(r.read())
            self.assertFalse(halsa["postgis"])
            for vag in ["/postgis/lager", "/postgis/tiles/public.vagar/14/8857/4654.mvt"]:
                with self.assertRaises(urllib.error.HTTPError) as e:
                    urllib.request.urlopen(bas + vag)
                self.assertEqual(e.exception.code, 503)
        finally:
            srv.shutdown()

    def test_fel_dsn_stoppar_utan_att_visa_vardet(self):
        with self.assertRaises(SystemExit) as e:
            kp.Postgis("inte-en-dsn-HEMLIGT")
        self.assertNotIn("HEMLIGT", str(e.exception))

    def test_lager_och_rutor_och_vitlista_och_dsn_lacker_aldrig(self):
        conn = FalskPgConn()
        pg = kp.Postgis(PG_HEMLIG_DSN, anslut=lambda dsn: conn)
        srv, bas = self._server(pg=pg)
        try:
            with urllib.request.urlopen(bas + "/halsa") as r:
                halsa = json.loads(r.read())
            self.assertTrue(halsa["postgis"])

            with urllib.request.urlopen(bas + "/postgis/lager") as r:
                kropp = r.read()
                data = json.loads(kropp)
            self.assertEqual([l["id"] for l in data["lager"]], ["public.vagar", "millbygard.skiften"])
            self.assertEqual(data["lager"][0]["srid"], 3006)
            self.assertEqual(data["lager"][0]["rutor"], "/postgis/tiles/public.vagar/{z}/{x}/{y}.mvt")
            for hemligt in ["SUPER_HEMLIGT_LOSEN", "hemlig_user", "192.168.50.132", "33297"]:
                self.assertNotIn(hemligt.encode(), kropp)

            # Giltig ruta -> 200 MVT
            with urllib.request.urlopen(bas + "/postgis/tiles/public.vagar/14/8857/4654.mvt") as r:
                self.assertEqual(r.status, 200)
                self.assertEqual(r.headers["Content-Type"], "application/vnd.mapbox-vector-tile")
                self.assertEqual(r.read(), b"\x1a\x05mvtpg")

            # Tom ruta -> 204
            with urllib.request.urlopen(bas + "/postgis/tiles/public.vagar/14/0/0.mvt") as r:
                self.assertEqual(r.status, 204)
                self.assertEqual(r.read(), b"")

            # Otillåtna / ej vitlistade vägar -> 404
            for dalig in [
                "/postgis/tiles/public.finns_inte/14/8857/4654.mvt",
                "/postgis/tiles/pg_catalog.systemtabell/14/8857/4654.mvt",
                "/postgis/tiles/public.spatial_ref_sys/14/8857/4654.mvt",
                "/postgis/tiles/public.vagar;DROP/14/8857/4654.mvt",
                "/postgis/tiles/public.vagar/23/0/0.mvt",
                "/postgis/tiles/public.vagar/2/4/0.mvt",
                "/postgis/annat",
            ]:
                with self.assertRaises(urllib.error.HTTPError, msg=dalig) as e:
                    urllib.request.urlopen(bas + dalig)
                self.assertEqual(e.exception.code, 404, dalig)
        finally:
            srv.shutdown()

    def test_databasfel_lacker_inte_dsn(self):
        pg = kp.Postgis(PG_HEMLIG_DSN, anslut=lambda dsn: (_ for _ in ()).throw(RuntimeError("fel mot " + dsn)))
        srv, bas = self._server(pg=pg)
        try:
            with self.assertRaises(urllib.error.HTTPError) as e:
                urllib.request.urlopen(bas + "/postgis/lager")
            self.assertEqual(e.exception.code, 502)
            kropp = e.exception.read().decode()
            for hemligt in ["SUPER_HEMLIGT_LOSEN", "hemlig_user", "192.168.50.132", "33297"]:
                self.assertNotIn(hemligt, kropp)
        finally:
            srv.shutdown()

    def test_kan_koras_med_bara_postgis_utan_lantmateriet(self):
        conn = FalskPgConn()
        pg = kp.Postgis(PG_HEMLIG_DSN, anslut=lambda dsn: conn)
        proxy = kp.Proxy(token=None, postgis=pg)
        srv = kp.ThreadingHTTPServer(("127.0.0.1", 0), kp.gor_handler(proxy))
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        bas = f"http://127.0.0.1:{srv.server_address[1]}"
        try:
            with urllib.request.urlopen(bas + "/halsa") as r:
                halsa = json.loads(r.read())
            self.assertEqual(halsa, {"ok": True, "token": False, "mapillary": False, "postgis": True})
            with self.assertRaises(urllib.error.HTTPError) as e:
                urllib.request.urlopen(bas + "/lm/topowebb/14/8857/4654.png")
            self.assertEqual(e.exception.code, 503)
        finally:
            srv.shutdown()
