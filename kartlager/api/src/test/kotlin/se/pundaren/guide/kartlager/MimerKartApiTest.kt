package se.pundaren.guide.kartlager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MimerKartApiTest {
    @Test
    fun rutMallKraverHttpsOchTillatenApiTilesVag() {
        assertEquals(
            "https://mimer.tail20d3ce.ts.net/api/tiles/sgu/jordarter/{z}/{x}/{y}.pbf",
            MimerKartApi.rutMall("https://mimer.tail20d3ce.ts.net/", "/api/tiles/sgu/jordarter/{z}/{x}/{y}.pbf"),
        )
        assertNull(MimerKartApi.rutMall("http://127.0.0.1:55435", "/api/tiles/sgu/jordarter/{z}/{x}/{y}.pbf"))
        assertNull(MimerKartApi.rutMall("https://mimer.tail20d3ce.ts.net", "/postgis/tiles/public.vagar/{z}/{x}/{y}.mvt"))
        assertNull(MimerKartApi.rutMall("https://mimer.tail20d3ce.ts.net", "/api/tiles/../secret/{z}/{x}/{y}.pbf"))
    }

    @Test
    fun displayLayersAdressKrympsInomMimersMaxgrans() {
        val url = MimerKartApi.displayLayersAdress(
            "https://mimer.tail20d3ce.ts.net:8443/",
            Omrade(syd = 60.0, vast = 13.0, nord = 62.0, ost = 16.0),
        )!!
        assertTrue(url.startsWith("https://mimer.tail20d3ce.ts.net:8443/api/map/display/layers?bbox="))
        val delar = url.substringAfter("bbox=").split(",").map { it.toDouble() }
        assertEquals(4, delar.size)
        assertTrue("lng span <= 0.2", delar[2] - delar[0] <= MimerKartApi.MAX_LNG_SPAN)
        assertTrue("lat span <= 0.1", delar[3] - delar[1] <= MimerKartApi.MAX_LAT_SPAN)
        assertNull(MimerKartApi.displayLayersAdress("http://mimer.tail20d3ce.ts.net"))
    }

    @Test
    fun parseDisplayLayersOchSammanforingRespekterarVisningsratt() {
        val json = """
            {
              "ok": true,
              "note_sv": "Visning",
              "layers": [
                {
                  "id": "jordarter",
                  "label_sv": "Jordarter (SGU)",
                  "group": "environment",
                  "color": "#34D399",
                  "relation": "governed.sgu_jordarter",
                  "status": "SHOWN",
                  "status_sv": "Visas",
                  "version_hash": "abc123",
                  "release_label": "2026-12",
                  "attribution": {
                    "publisher": "SGU",
                    "licence_name": "CC0",
                    "licence_url": "https://creativecommons.org/publicdomain/zero/1.0/",
                    "source_url": "https://www.sgu.se/"
                  },
                  "feature_count": 1,
                  "truncated": false,
                  "features": [{"type": "Feature"}]
                },
                {
                  "id": "fastighet",
                  "label_sv": "Fastighetsgränser",
                  "group": "topography",
                  "color": "#F59E0B",
                  "relation": "governed.lm_fastighet",
                  "status": "DISPLAY_RIGHTS_NOT_ESTABLISHED",
                  "status_sv": "Visningsrätt ej fastställd",
                  "version_hash": null,
                  "release_label": null,
                  "attribution": null,
                  "feature_count": 0,
                  "truncated": false,
                  "features": []
                }
              ]
            }
        """.trimIndent()

        val parsed = MimerKartApi.parseDisplayLayers(json)
        assertEquals(2, parsed.size)
        assertEquals(VisningsrattStatus.FASTSTALLD, parsed[0].visningsratt())
        assertEquals(VisningsrattStatus.EJ_FASTSTALLD, parsed[1].visningsratt())

        val katalog = MimerKartApi.sammanforMedKatalog(parsed)
        val jord = katalog.first { it.id == "mimer-sgu-jordarter" }
        val fast = katalog.first { it.id == "mimer-lm-fastighet" }
        assertTrue(jord.farVisas())
        assertEquals("SGU · CC0", jord.upphov)
        assertFalse(fast.farVisas())
    }

    @Test
    fun shownUtanAttributionEllerTrasigJsonAvvisas() {
        val utanAttr = """
            {
              "ok": true,
              "layers": [{
                "id": "jordarter",
                "label_sv": "Jordarter",
                "status": "SHOWN",
                "attribution": null,
                "features": [{"type": "Feature"}]
              }]
            }
        """.trimIndent()
        assertThrows(MimerKartFel::class.java) { MimerKartApi.parseDisplayLayers(utanAttr) }
        assertThrows(MimerKartFel::class.java) { MimerKartApi.parseDisplayLayers("""{"ok": false, "layers": []}""") }
        assertThrows(MimerKartFel::class.java) { MimerKartApi.parseDisplayLayers("inte json") }
    }

    @Test
    fun visningsrattArFailClosed() {
        assertEquals(VisningsrattStatus.FASTSTALLD, MimerKartApi.tolkaVisningsratt("ESTABLISHED"))
        assertEquals(VisningsrattStatus.EJ_FASTSTALLD, MimerKartApi.tolkaVisningsratt("DISPLAY_RIGHTS_NOT_ESTABLISHED"))
        assertEquals(VisningsrattStatus.EJ_TOLKBAR, MimerKartApi.tolkaVisningsratt("DISPLAY_RIGHTS_UNRESOLVED"))
        assertEquals(VisningsrattStatus.OKAND, MimerKartApi.tolkaVisningsratt(null))
        for (lager in MimerKartApi.KANDA_LAGER) {
            assertFalse("Lager ${lager.id} måste starta fail-closed", lager.farVisas())
        }
    }
}
