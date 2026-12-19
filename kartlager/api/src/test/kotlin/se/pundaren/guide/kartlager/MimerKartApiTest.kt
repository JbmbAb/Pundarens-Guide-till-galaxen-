package se.pundaren.guide.kartlager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MimerKartApiTest {
    @Test
    fun displayLayersAdressAnvanderAktuelltUtsnittOchKlampasInomMaxgrans() {
        // Stort utsnitt runt Mora krymps kring mittpunkten (61.0, 14.5) till högst 0.1° lat × 0.2° lng.
        val url = MimerKartApi.displayLayersAdress(
            "https://mimer.tail20d3ce.ts.net:8443/",
            Omrade(syd = 60.0, vast = 13.5, nord = 62.0, ost = 15.5),
        )!!
        assertTrue(url.startsWith("https://mimer.tail20d3ce.ts.net:8443/api/map/display/layers?bbox="))
        val b = url.substringAfter("bbox=").split(",").map { it.toDouble() }
        assertEquals(4, b.size)
        assertEquals(14.5, (b[0] + b[2]) / 2.0, 1e-4)
        assertEquals(61.0, (b[1] + b[3]) / 2.0, 1e-4)
        assertTrue("lng span <= 0.2", b[2] - b[0] <= MimerKartApi.MAX_LNG_SPAN)
        assertTrue("lat span <= 0.1", b[3] - b[1] <= MimerKartApi.MAX_LAT_SPAN)

        // Litet utsnitt behålls oförändrat kring sin mittpunkt.
        val litet = MimerKartApi.displayLayersAdress(
            "https://mimer.tail20d3ce.ts.net",
            Omrade(syd = 59.30, vast = 18.00, nord = 59.34, ost = 18.08),
        )!!
        val lb = litet.substringAfter("bbox=").split(",").map { it.toDouble() }
        assertEquals(18.00, lb[0], 1e-4)
        assertEquals(59.30, lb[1], 1e-4)
        assertEquals(18.08, lb[2], 1e-4)
        assertEquals(59.34, lb[3], 1e-4)

        // HTTP nekas.
        assertNull(MimerKartApi.displayLayersAdress("http://mimer.tail20d3ce.ts.net", Omrade(syd = 60.0, vast = 14.0, nord = 60.05, ost = 14.05)))
    }

    @Test
    fun parseDisplayLayersByggerGeoJsonOchBevararVersionOchUpphov() {
        val json = """
            {
              "ok": true,
              "note_sv": "Visning",
              "layers": [
                {
                  "id": "naturreservat",
                  "label_sv": "Naturreservat",
                  "group": "environment",
                  "color": "#34D399",
                  "relation": "governed.nvr_naturreservat",
                  "status": "SHOWN",
                  "status_sv": "Visas",
                  "version_hash": "abcdef1234567890",
                  "release_label": "2026-12",
                  "attribution": {
                    "publisher": "Naturvårdsverket",
                    "licence_name": "CC0",
                    "licence_url": "https://creativecommons.org/publicdomain/zero/1.0/",
                    "source_url": "https://www.naturvardsverket.se/"
                  },
                  "feature_count": 1,
                  "truncated": false,
                  "features": [
                    {
                      "type": "Feature",
                      "geometry": {"type": "Point", "coordinates": [14.62, 61.12]},
                      "properties": {"namn": "Testreservat"}
                    }
                  ]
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
                },
                {
                  "id": "byggnad",
                  "label_sv": "Byggnader",
                  "group": "buildings",
                  "color": "#38BDF8",
                  "relation": "governed.lm_byggnad",
                  "status": "EMPTY",
                  "status_sv": "Inga objekt i utsnittet",
                  "version_hash": "9988776655",
                  "release_label": null,
                  "attribution": {
                    "publisher": "Lantmäteriet",
                    "licence_name": "CC BY 4.0"
                  },
                  "feature_count": 0,
                  "truncated": false,
                  "features": []
                }
              ]
            }
        """.trimIndent()

        val lager = MimerKartApi.parseDisplayLayers(json)
        assertEquals(3, lager.size)

        val nvr = lager[0]
        assertTrue(nvr.farVisas())
        assertEquals(VisningsrattStatus.FASTSTALLD, nvr.visningsratt())
        assertEquals("Naturvårdsverket · CC0", nvr.attribution?.text())
        assertEquals("2026-12 · abcdef12", nvr.versionText())
        assertNotNull(nvr.geoJson)
        assertTrue(nvr.geoJson!!.contains("FeatureCollection"))
        assertTrue(nvr.geoJson!!.contains("Testreservat"))

        val fast = lager[1]
        assertFalse(fast.farVisas())
        assertEquals(VisningsrattStatus.EJ_FASTSTALLD, fast.visningsratt())
        assertNull(fast.geoJson)

        val bygg = lager[2]
        assertFalse(bygg.farVisas())
        assertEquals("99887766", bygg.versionText())
        assertNull(bygg.geoJson)
    }

    @Test
    fun shownUtanAttributionEllerFeaturesEllerTrasigJsonAvvisas() {
        val utanAttr = """
            {
              "ok": true,
              "layers": [{
                "id": "nvr",
                "label_sv": "Naturreservat",
                "status": "SHOWN",
                "attribution": null,
                "features": [{"type": "Feature"}]
              }]
            }
        """.trimIndent()
        val utanFeatures = """
            {
              "ok": true,
              "layers": [{
                "id": "nvr",
                "label_sv": "Naturreservat",
                "status": "SHOWN",
                "attribution": {"publisher": "NV", "licence_name": "CC0"},
                "features": []
              }]
            }
        """.trimIndent()
        assertThrows(MimerKartFel::class.java) { MimerKartApi.parseDisplayLayers(utanAttr) }
        assertThrows(MimerKartFel::class.java) { MimerKartApi.parseDisplayLayers(utanFeatures) }
        assertThrows(MimerKartFel::class.java) { MimerKartApi.parseDisplayLayers("""{"ok": false, "layers": []}""") }
        assertThrows(MimerKartFel::class.java) { MimerKartApi.parseDisplayLayers("inte json") }
    }
}
