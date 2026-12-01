"""Tester för kartproxyn utan nät: python3 -m unittest tools/kartproxy/test_kartproxy.py"""
import datetime
import os
import sys
import tempfile
import threading
import unittest
import urllib.error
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


if __name__ == "__main__":
    unittest.main()
