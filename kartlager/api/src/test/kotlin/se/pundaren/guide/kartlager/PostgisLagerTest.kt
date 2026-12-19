package se.pundaren.guide.kartlager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PostgisLagerTest {
    @Test
    fun adresserKraverHttpsOchGiltigtLagerId() {
        assertEquals("https://mimer.tail20d3ce.ts.net/postgis/lager", Postgis.lagerAdress("https://mimer.tail20d3ce.ts.net/"))
        assertNull(Postgis.lagerAdress("http://192.168.50.132:33297"))
        assertNull(Postgis.lagerAdress(""))

        assertEquals(
            "https://mimer.tail20d3ce.ts.net/postgis/tiles/public.vagar/{z}/{x}/{y}.mvt",
            Postgis.rutMall("https://mimer.tail20d3ce.ts.net", "public.vagar"),
        )
        assertNull(Postgis.rutMall("https://mimer.tail20d3ce.ts.net", "public.vagar;DROP"))
        assertNull(Postgis.rutMall("https://mimer.tail20d3ce.ts.net", "../etc/passwd"))
        assertNull(Postgis.rutMall("http://mimer.tail20d3ce.ts.net", "public.vagar"))
    }

    @Test
    fun parseLagerLaserGiltigaLagerOchFiltrerarBortOgiltiga() {
        val json = """
            {
              "lager": [
                {
                  "id": "public.vagar",
                  "schema": "public",
                  "tabell": "vagar",
                  "geometri": "geom",
                  "srid": 3006,
                  "typ": "MULTILINESTRING",
                  "rutor": "/postgis/tiles/public.vagar/{z}/{x}/{y}.mvt"
                },
                {
                  "id": "public.ond;DROP",
                  "schema": "public",
                  "tabell": "ond;DROP",
                  "geometri": "geom",
                  "srid": 4326,
                  "typ": "POINT"
                },
                {
                  "id": "millbygard.skiften",
                  "schema": "millbygard",
                  "tabell": "skiften",
                  "geometri": "wkb_geometry",
                  "srid": 3006,
                  "typ": "MULTIPOLYGON"
                }
              ]
            }
        """.trimIndent()
        val lager = Postgis.parseLager(json)
        assertEquals(2, lager.size)
        assertEquals("public.vagar", lager[0].id)
        assertEquals(3006, lager[0].srid)
        assertEquals("millbygard.skiften", lager[1].id)
        assertEquals("/postgis/tiles/millbygard.skiften/{z}/{x}/{y}.mvt", lager[1].rutor)
    }

    @Test
    fun parseLagerKastarPostgisFelVidTrasigJsonEllerSaknatFalt() {
        assertThrows(PostgisFel::class.java) { Postgis.parseLager("inte json") }
        assertThrows(PostgisFel::class.java) { Postgis.parseLager("{}") }
    }
}
